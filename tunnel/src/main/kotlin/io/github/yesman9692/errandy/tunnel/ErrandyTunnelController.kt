package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.TunnelController
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.TunnelUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/** 떠 있던 터널이 끊겼을 때의 다시 열기 규칙. */
data class RestartPolicy(
    val firstDelayMs: Long = 2_000,
    val maxDelayMs: Long = 60_000,
    /** 내리 이만큼 실패하면 그만둔다(상태는 Failed로 남음). */
    val maxRestarts: Int = 8,
    /** 이만큼 버틴 뒤에 끊기면 실패 횟수를 0부터 다시 센다. */
    val stableAfterMs: Long = 60_000,
) {
    /** [failure]번째 실패 뒤에 기다릴 시간: 2 → 4 → 8 → … → [maxDelayMs]. */
    fun delayFor(failure: Int): Long = (firstDelayMs shl (failure - 1).coerceIn(0, 20)).coerceAtMost(maxDelayMs)
}

/** 지난번 공개 주소(V-FR-050: 바뀌었는지 앱 재시작 뒤에도 알아야 한다). */
interface PublicUrlMemory {
    fun load(kind: ChannelKind): String?
    fun save(kind: ChannelKind, url: String)
}

class InMemoryUrlMemory : PublicUrlMemory {
    private val map = HashMap<ChannelKind, String>()
    @Synchronized override fun load(kind: ChannelKind): String? = map[kind]
    @Synchronized override fun save(kind: ChannelKind, url: String) { map[kind] = url }
}

fun interface PublicUrlChangeListener {
    fun onChanged(kind: ChannelKind, previous: String, current: String)
}

/**
 * 통로 상태 기계. 끔 → 시작 중 → 켜짐(Up) / 실패(Failed). 내장 터널([TunnelDriver])이 끊기면
 * Failed → (대기) → Starting → Up을 [RestartPolicy]대로 되풀이한다.
 *
 * ⚠️ 부르는 쪽(:app)은 상태 알림을 들어야 한다: 다시 열리면 **공개 주소가 바뀔 수 있어**
 * 서버를 새 주소로 다시 띄워야 한다(Host 검사·OAuth 발급자).
 * 알림은 빨리 돌려줘야 하고, 그 안에서 [stop]·[start]를 기다리면 안 된다.
 */
class ErrandyTunnelController(
    drivers: List<TunnelDriver> = emptyList(),
    private val interfaces: InterfaceSource = SystemInterfaceSource,
    private val ports: PortProbe = SystemPortProbe,
    private val secrets: SecretStore? = null,
    private val urls: PublicUrlMemory = InMemoryUrlMemory(),
    /** 얼마나 버텼는지 재는 데만 쓴다 — 뒤로 가지 않는 시계를 준다. */
    private val clock: Clock = Clock { System.nanoTime() / 1_000_000 },
    private val restart: RestartPolicy = RestartPolicy(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : TunnelController {
    private val drivers = drivers.associateBy { it.kind }
    private val mutex = Mutex()
    private var job: Job? = null
    /** 다시 열기를 다 써서 포기한 내장 터널. */
    @Volatile private var abandoned: Plan.Driven? = null
    private val notifyLock = Any()
    @Volatile private var current: ChannelState = ChannelState.Off
    private val listeners = CopyOnWriteArrayList<(ChannelState) -> Unit>()
    private val urlListeners = CopyOnWriteArrayList<PublicUrlChangeListener>()

    override fun supported(): Set<ChannelKind> =
        setOf(ChannelKind.WIFI, ChannelKind.VPN, ChannelKind.USER_TUNNEL) +
            drivers.values.filter { it.available() }.map { it.kind }

    override fun bindCandidates(): List<BindCandidate> = BindAddresses.candidates(interfaces.interfaces())

    override fun state(): ChannelState = current
    override fun addListener(l: (ChannelState) -> Unit) { listeners += l }
    override fun removeListener(l: (ChannelState) -> Unit) { listeners -= l }
    fun addUrlChangeListener(l: PublicUrlChangeListener) { urlListeners += l }
    fun removeUrlChangeListener(l: PublicUrlChangeListener) { urlListeners -= l }

    override fun usage(): TunnelUsage? = when (val s = current) {
        is ChannelState.Up -> drivers[s.kind]?.usage()
        else -> null
    }

    /**
     * 켜짐 또는 첫 실패까지 기다린다(빠른 터널은 주소가 퍼지는 몇 분 동안 Starting — 길면 15분 넘게).
     * **처음 열기에 실패하면 저절로 다시 하지 않는다** — 다시 열기는 한 번 켜졌던 터널만.
     */
    override suspend fun start(cfg: ChannelConfig): ChannelState {
        val first = CompletableDeferred<ChannelState>()
        var mine: Job? = null
        // 부른 쪽이 정리 도중 취소돼도 상태가 낡은 채 남지 않게 끝까지 한다(검수 M-1).
        mutex.withLock { withContext(NonCancellable) {
            stopSession()
            set(ChannelState.Starting(cfg.kind))
            val plan = try {
                plan(cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Plan.Fail(TunnelErrors.INTERNAL)
            }
            when (plan) {
                is Plan.Fail -> set(ChannelState.Failed(cfg.kind, plan.reason))
                is Plan.Direct -> set(ChannelState.Up(cfg.kind, plan.bind, plan.port, plan.publicUrl))
                is Plan.Driven -> mine = launchSession(plan, first, everUp = false)
            }
            if (mine == null) first.complete(current)
        } }
        return try {
            first.await()
        } catch (e: CancellationException) {
            // 기다리던 쪽이 그만두면 띄운 터널도 남기지 않는다.
            withContext(NonCancellable) {
                mutex.withLock {
                    if (mine != null && job === mine) {
                        stopSession()
                        set(offOrUnsure())
                    }
                }
            }
            throw e
        }
    }

    override suspend fun stop() = withContext(NonCancellable) {
        mutex.withLock {
            stopSession()
            set(offOrUnsure())
        }
    }

    /** 내장 터널이 닫혔다고 확신할 수 없으면 "꺼짐"이 아니라 문제로 알린다(검수 H-1) — 열려 있는데 꺼졌다고 하지 않는다. */
    private fun offOrUnsure(): ChannelState =
        drivers.values.firstOrNull { it.mayStillBeOpen() }?.let { ChannelState.Failed(it.kind, TunnelErrors.INTERNAL) } ?: ChannelState.Off

    /**
     * :app이 네트워크 변화 알림에서 부른다.
     * - 묶어 둔 와이파이·VPN 주소가 사라졌으면 실패로 알린다.
     * - 다시 열기를 [RestartPolicy.maxRestarts]번 다 쓰고 포기한 내장 터널이 있으면 처음부터 다시 센다(검수 M-5).
     */
    suspend fun onNetworkChanged() = mutex.withLock {
        val gaveUp = abandoned
        if (gaveUp != null) {
            job?.join()
            abandoned = null
            set(ChannelState.Starting(gaveUp.driver.kind))
            launchSession(gaveUp, CompletableDeferred(), everUp = true)
            return@withLock
        }
        val up = current as? ChannelState.Up ?: return@withLock
        if (up.kind != ChannelKind.WIFI && up.kind != ChannelKind.VPN) return@withLock
        if (up.bindAddress == BindAddresses.ANY) return@withLock
        if (!BindAddresses.accepts(interfaces.interfaces(), up.kind, up.bindAddress)) {
            set(ChannelState.Failed(up.kind, TunnelErrors.NO_INTERFACE))
        }
    }

    private fun launchSession(plan: Plan.Driven, first: CompletableDeferred<ChannelState>, everUp: Boolean): Job {
        val session = scope.launch { supervise(plan, first, everUp) }
        job = session
        session.invokeOnCompletion { cause ->
            if (cause != null && cause !is CancellationException) set(ChannelState.Failed(plan.driver.kind, TunnelErrors.INTERNAL))
            first.complete(if (cause is CancellationException) ChannelState.Off else current)
        }
        return session
    }

    private suspend fun stopSession() {
        job?.cancelAndJoin()
        job = null
        abandoned = null
    }

    private sealed interface Plan {
        data class Fail(val reason: String) : Plan
        data class Direct(val bind: String, val port: Int, val publicUrl: String?) : Plan
        data class Driven(val driver: TunnelDriver, val port: Int, val secretRef: String?) : Plan
    }

    private fun plan(cfg: ChannelConfig): Plan {
        if (cfg.port !in 1..65535) return Plan.Fail(TunnelErrors.INTERNAL)
        return when (cfg.kind) {
            ChannelKind.WIFI, ChannelKind.VPN -> {
                val wanted = cfg.bindAddress
                val bind = when {
                    wanted == BindAddresses.ANY -> wanted
                    wanted == null -> bindCandidates().firstOrNull { it.kind == cfg.kind }?.address
                    else -> wanted.takeIf { BindAddresses.accepts(interfaces.interfaces(), cfg.kind, it) }
                } ?: return Plan.Fail(TunnelErrors.NO_INTERFACE)
                val port = freePort(bind, cfg.port) ?: return Plan.Fail(TunnelErrors.PORT_IN_USE)
                Plan.Direct(bind, port, null)
            }
            ChannelKind.USER_TUNNEL -> {
                val url = cfg.userPublicUrl?.let { PublicUrl.normalize(it) } ?: return Plan.Fail(TunnelErrors.BAD_PUBLIC_URL)
                // 사람의 통로가 이 포트를 가리키고 있으므로 다른 포트로 옮기지 않는다.
                if (!ports.isFree(BindAddresses.LOOPBACK, cfg.port)) return Plan.Fail(TunnelErrors.PORT_IN_USE)
                Plan.Direct(BindAddresses.LOOPBACK, cfg.port, url)
            }
            ChannelKind.CLOUDFLARE_QUICK, ChannelKind.NGROK, ChannelKind.CLOUDFLARE_NAMED -> {
                val driver = drivers[cfg.kind] ?: return Plan.Fail(TunnelErrors.UNSUPPORTED)
                if (!driver.available()) return Plan.Fail(TunnelErrors.BINARY_MISSING)
                if (driver.requiresSecret && !hasSecret(cfg.secretRef)) return Plan.Fail(TunnelErrors.SECRET_MISSING)
                val port = freePort(BindAddresses.LOOPBACK, cfg.port) ?: return Plan.Fail(TunnelErrors.PORT_IN_USE)
                Plan.Driven(driver, port, cfg.secretRef)
            }
        }
    }

    private fun hasSecret(ref: String?): Boolean {
        val value = ref?.let { secrets?.get(it) } ?: return false
        value.fill(0)
        return true
    }

    /** [wanted]부터 [PORT_TRIES]개 안의 첫 빈 포트(설계서 3.4). */
    private fun freePort(address: String, wanted: Int): Int? =
        (wanted until wanted + PORT_TRIES).firstOrNull { it <= 65535 && ports.isFree(address, it) }

    private suspend fun supervise(plan: Plan.Driven, first: CompletableDeferred<ChannelState>, everUp: Boolean) {
        val kind = plan.driver.kind
        var everUp = everUp
        var failures = 0
        var lastReason: String? = null
        while (true) {
            var upSince: Long? = null
            var secret: ByteArray? = null
            val reason = try {
                // 저장소(키스토어)가 던질 수 있어 try 안에서 읽는다(검수 M-3).
                if (plan.driver.requiresSecret) secret = plan.secretRef?.let { secrets?.get(it) }
                if (plan.driver.requiresSecret && secret == null) {
                    TunnelErrors.SECRET_MISSING
                } else {
                    plan.driver.run(plan.port, secret) { raw ->
                        val url = checkNotNull(PublicUrl.normalize(raw)) { "공개 주소 꼴이 아님" }
                        upSince = clock.nowMs()
                        everUp = true
                        set(ChannelState.Up(kind, BindAddresses.LOOPBACK, plan.port, url))
                        first.complete(current)
                        remember(kind, url)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                TunnelErrors.INTERNAL
            } finally {
                secret?.fill(0)
            }
            val since = upSince
            if (since != null && clock.nowMs() - since >= restart.stableAfterMs) failures = 0
            // 요청 횟수 제한(RATE_LIMITED)은 짧은 간격으로 다시 두드리면 더 막힌다: 여기서는 접고, 긴 간격 재시도는 서버 조정자가 맡는다
            // 처음 열기 실패는 저절로 다시 하지 않는다. 단 ngrok의 "같은 주소를 다른 곳에서 씀(334)"·"켜 둔 수 초과(108)"는 그쪽을 끄면 풀리므로
            // 처음이어도 다시 연다(NG-FR-31·32): 앱이 갑자기 죽었다 살아나면 내 옛 연결이 잠깐 남아 334가 날 수 있다.
            val retryFirst = reason in RETRY_EVEN_FIRST
            // 334·108은 횟수 제한 없이 계속 다시 연다(최대 간격 [RestartPolicy.maxDelayMs]) — 화면 글이 "끄면 저절로 다시 이어요"라 약속한 대로, 남이 풀어 주는 날이 정해져 있지 않다(검수 L-1).
            var giveUp = (!everUp && !retryFirst) || reason in PERMANENT || reason == TunnelErrors.RATE_LIMITED
            // 334·108이 길게 이어지다 **처음** 다른 이유로 바뀔 때만 실패 횟수를 다시 센다(검수 L-6·L-8): 그 이유로 곧바로 포기하지 않게.
            // 다른 이유들이 번갈아 나는 경우(network↔process_died)는 다시 세지 않아 상한과 간격이 그대로 적용된다.
            if (reason != lastReason && lastReason in RETRY_EVEN_FIRST) failures = 0
            lastReason = reason
            if (!giveUp) { failures++; if (failures > restart.maxRestarts && !retryFirst) giveUp = true }
            // 알림을 받은 쪽이 곧바로 onNetworkChanged를 불러도 보이게, 알리기 전에 적는다.
            // 요청 횟수 제한은 "포기한 통로"로 남기지 않는다 - 남기면 네트워크가 바뀌자마자 다시 열어 제한을 더 쌓는다
            if (giveUp && everUp && reason !in PERMANENT && reason != TunnelErrors.RATE_LIMITED) abandoned = plan
            set(ChannelState.Failed(kind, reason, plan.driver.lastDetail()))
            first.complete(current)
            if (giveUp) return
            delay(restart.delayFor(failures))
            set(ChannelState.Starting(kind))
        }
    }

    private fun remember(kind: ChannelKind, url: String) {
        val previous = urls.load(kind)
        urls.save(kind, url)
        if (previous != null && previous != url) {
            urlListeners.forEach { runCatching { it.onChanged(kind, previous, url) } }
        }
    }

    private fun set(s: ChannelState) = synchronized(notifyLock) {
        current = s
        listeners.forEach { runCatching { it(s) } }
    }

    companion object {
        const val PORT_TRIES = 20

        /** 처음 열기에서도 다시 여는 이유(풀리는 날이 정해져 있지 않고, 남이 풀어 주면 저절로 이어져야 하는 것). */
        private val RETRY_EVEN_FIRST = setOf(TunnelErrors.ADDRESS_IN_USE, TunnelErrors.AGENT_LIMIT)

        /** 다시 해도 같은 결과인 이유(업체 한도도 두드리지 않는다). */
        private val PERMANENT = setOf(
            TunnelErrors.SECRET_MISSING, TunnelErrors.AUTH_REJECTED, TunnelErrors.QUOTA_EXCEEDED,
            TunnelErrors.BINARY_MISSING, TunnelErrors.UNSUPPORTED,
        )
    }
}
