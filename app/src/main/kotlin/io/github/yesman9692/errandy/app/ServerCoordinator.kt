package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerControl
import io.github.yesman9692.errandy.contracts.ServerSetup
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelController
import io.github.yesman9692.errandy.contracts.TunnelErrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.CopyOnWriteArrayList

/** 연결 설정과 "사람이 켜 둔 상태"를 남기는 곳(:app이 SharedPreferences로 구현). */
interface ConfigStore {
    var config: ChannelConfig?
    /** 사람이 켜 둔 상태인가. 끄기를 누르면 false — 접근성 지킴이·부팅이 되살리지 않는다. */
    var desiredOn: Boolean
}

/**
 * 통로와 HTTP 서버를 함께 켜고 끄는 한 곳(계약 [ServerSetup]). 안드로이드에 기대지 않는다(JVM 시험).
 *
 * 규칙:
 * - 순서는 통로 → 서버. 서버는 통로가 알려 준 `Up`의 주소·포트·공개 주소로 띄운다(`Host` 검사가 그 값을 쓴다).
 * - 서버가 그 포트에 묶이지 못하면 통로도 곧바로 닫는다(남의 프로그램이 터널 뒤에 서는 일이 없게).
 * - 서버가 그 설정으로 떠 있기 전에는 [channelState]가 `Up`을 내지 않는다(주소를 보이거나 복사할 수 없게).
 * - 통로가 다시 열려 주소가 바뀌면 새 값으로 서버를 다시 띄운다.
 * - 통로의 상태 알림 안에서는 신호만 보내고, 실제 일은 [scope]의 코루틴이 [mutex] 안에서 한다.
 */
class ServerCoordinator(
    private val tunnel: TunnelController,
    private val server: ServerControl,
    private val store: ConfigStore,
    private val allowedOrigins: Set<String>,
    private val scope: CoroutineScope,
    private val retryDelaysMs: List<Long> = listOf(15_000, 30_000, 60_000, 120_000, 300_000),
    /** 빠른 터널 요청 횟수 제한(RATE_LIMITED) 전용 긴 간격(5·10·20분). 목록 길이가 최대 시도 횟수다. */
    private val rateLimitedDelaysMs: List<Long> = listOf(300_000, 600_000, 1_200_000),
) : ServerSetup {
    private val mutex = Mutex()
    private val lock = Any()
    private var applying: Job? = null
    private var retrying: Job? = null
    private var attempts = 0
    private var rateAttempts = 0
    @Volatile private var running: ServerConfig? = null
    @Volatile private var bindFailure: ChannelState.Failed? = null
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    init {
        tunnel.addListener { signals.trySend(Unit); changed() }
        server.addListener { changed() }
        scope.launch {
            for (signal in signals) {
                runCatching { mutex.withLock { reconcile() } }
                // 켜진 뒤에 닫힌 경우(주소 바뀜 뒤 포트를 못 잡음·통로가 다시 열기를 포기함)도 다시 해 본다
                scheduleRetry()
                changed()
            }
        }
    }

    /** 상태가 바뀔 때마다. 빨리 돌아와야 한다(통로의 알림 안에서도 불린다). */
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.forEach { runCatching { it() } }

    override fun savedConfig(): ChannelConfig? = store.config
    override fun serverState(): ServerState = server.state()

    override fun channelState(): ChannelState {
        bindFailure?.let { return it }
        val t = tunnel.state()
        if (t is ChannelState.Up && (running != configFor(t) || server.state() !is ServerState.Running)) return ChannelState.Starting(t.kind)
        return t
    }

    /** 지금 접속할 수 있는 주소. 서버까지 떠 있지 않으면 null. */
    fun address(): String? {
        val up = channelState() as? ChannelState.Up ?: return null
        up.publicBaseUrl?.let { return it }
        // 0.0.0.0(사람이 고른 "모든 주소")은 그대로 쓸 수 없으므로 첫 후보 주소를 보여 준다
        val host = if (up.bindAddress == "0.0.0.0") tunnel.bindCandidates().firstOrNull()?.address ?: up.bindAddress else up.bindAddress
        return "http://$host:${up.port}"
    }

    /** 서버까지 떠 있을 때의 https 공개 주소(OAuth 안내용). */
    fun publicBaseUrl(): String? = (channelState() as? ChannelState.Up)?.publicBaseUrl

    /** 설정을 저장하고 켜기를 시작한다. 돌려주는 [Job]은 부른 쪽을 그만둬도 계속 돈다(빠른 터널은 약 2분). */
    fun submit(cfg: ChannelConfig): Job = synchronized(lock) {
        sameQuickTunnel(cfg)?.let { return@synchronized it }
        attempts = 0
        rateAttempts = 0    // 사람이 다시 켜면 긴 간격 재시도도 처음부터 센다
        store.config = cfg
        store.desiredOn = true
        start(cfg)
    }

    /**
     * 빠른 터널은 다시 열 때마다 주소가 바뀐다 → 같은 설정으로 이미 열렸거나 여는 중이면 다시 열지 않는다
     * (다시 열려면 끄고 켠다). [lock] 안에서 부른다.
     */
    private fun sameQuickTunnel(cfg: ChannelConfig): Job? {
        if (cfg.kind != ChannelKind.CLOUDFLARE_QUICK || !store.desiredOn || cfg != store.config) return null
        val job = applying ?: return null
        return job.takeIf { channelState().let { s -> s is ChannelState.Up || (s is ChannelState.Starting && s.kind == cfg.kind && job.isActive) } }
    }

    /** [lock] 안에서 부른다. */
    private fun start(cfg: ChannelConfig): Job {
        retrying?.cancel(); retrying = null
        applying?.cancel()
        return scope.launch {
            mutex.withLock { open(cfg) }
            ensureActive()      // 그사이 취소됐으면(끄기·새 설정) 재시도를 걸지 않는다
            scheduleRetry()
        }.also { applying = it }
    }

    override suspend fun apply(cfg: ChannelConfig): ChannelState {
        submit(cfg).join()
        return channelState()
    }

    /** 프로세스가 새로 떴을 때 저장된 설정으로 다시 켠다. 이미 무언가 하고 있으면 아무것도 하지 않는다. */
    fun resume() = synchronized(lock) {
        val cfg = store.config ?: return@synchronized
        if (!store.desiredOn) return@synchronized
        if (applying?.isActive == true || retrying?.isActive == true) return@synchronized
        if (tunnel.state() != ChannelState.Off) return@synchronized
        start(cfg)
        Unit
    }

    /**
     * 네트워크가 새로 잡히거나 사라진 뒤: 켜 둔 상태인데 닫혀 있으면 곧바로 다시 연다. 주소를 따로 고르지 않은
     * 와이파이·VPN 통로는 더 앞선 후보가 생기면(와이파이가 다시 켜짐) 그 주소로 옮긴다.
     */
    fun onNetworkChanged() = synchronized(lock) {
        val cfg = store.config ?: return@synchronized
        if (!store.desiredOn || applying?.isActive == true) return@synchronized
        val s = channelState()
        // 요청 횟수 제한은 네트워크가 바뀌었다고 곧바로 다시 두드리지 않는다(긴 간격 재시도가 맡는다)
        val closed = s == ChannelState.Off || (s is ChannelState.Failed && s.reason !in PERMANENT && s.reason != TunnelErrors.RATE_LIMITED)
        if (closed || betterAddressAppeared(cfg, s)) { attempts = 0; rateAttempts = 0; start(cfg) }
        Unit
    }

    private fun betterAddressAppeared(cfg: ChannelConfig, s: ChannelState): Boolean {
        if (cfg.bindAddress != null || (cfg.kind != ChannelKind.WIFI && cfg.kind != ChannelKind.VPN)) return false
        val up = s as? ChannelState.Up ?: return false
        val best = tunnel.bindCandidates().firstOrNull { it.kind == cfg.kind } ?: return false
        return best.address != up.bindAddress
    }

    override suspend fun stopAll() {
        val current = synchronized(lock) {
            store.desiredOn = false
            retrying?.cancel(); retrying = null
            applying?.cancel()
            applying
        }
        current?.join()
        mutex.withLock {
            bindFailure = null
            tunnel.stop()
            stopServer()
        }
        changed()
    }

    private suspend fun open(cfg: ChannelConfig) {
        bindFailure = null
        stopServer()                // 통로 전환 = 서버를 다시 띄움 → 작업 승인 소멸(V-FR-034)
        tunnel.start(cfg)
        reconcile()
        changed()
    }

    /** [mutex] 안에서 부른다. 통로 상태에 서버를 맞춘다. */
    private suspend fun reconcile() {
        if (!store.desiredOn) { stopServer(); return }
        when (val t = tunnel.state()) {
            is ChannelState.Up -> {
                val want = configFor(t)
                if (want == running && server.state() is ServerState.Running) return
                running = null
                server.start(want)
                val after = server.state()
                if (after is ServerState.Running) {
                    running = want
                } else {
                    val reason = (after as? ServerState.Failed)?.reason
                    bindFailure = ChannelState.Failed(t.kind, if (reason == TunnelErrors.PORT_IN_USE) TunnelErrors.PORT_IN_USE else TunnelErrors.INTERNAL)
                    tunnel.stop()
                }
            }
            // 묶어 둔 와이파이·VPN 주소가 사라졌으면 서버도 내린다. 내장 터널은 통로가 스스로 다시 연다(루프백 서버는 그대로).
            is ChannelState.Failed -> if (t.kind == ChannelKind.WIFI || t.kind == ChannelKind.VPN) stopServer()
            ChannelState.Off -> stopServer()
            is ChannelState.Starting -> Unit
        }
    }

    private suspend fun stopServer() {
        if (running != null || server.state() !is ServerState.Stopped) server.stop()
        running = null
    }

    private fun configFor(up: ChannelState.Up) = ServerConfig(up.bindAddress, up.port, up.publicBaseUrl, allowedOrigins)

    /**
     * 닫혀 있으면(다시 해 볼 만한 이유) 기다렸다가 다시 연다. 걸어 둔 재시도가 있으면 그대로 둔다. 기다린 뒤에도
     * 여전히 닫혀 있을 때만 연다 — 그사이 통로가 스스로 다시 여는 중이면(내장 터널의 재시작) 건드리지 않는다.
     */
    private fun scheduleRetry() = synchronized(lock) {
        if (!store.desiredOn || retrying?.isActive == true) return@synchronized
        val s = channelState()
        if (s is ChannelState.Up) { attempts = 0; rateAttempts = 0; return@synchronized }
        if (s !is ChannelState.Failed || s.reason in PERMANENT) return@synchronized
        val rateLimited = s.reason == TunnelErrors.RATE_LIMITED
        val wait = if (rateLimited) {
            // 요청 횟수 제한: 5·10·20분 간격으로 3번만, 그 뒤엔 멈춘다(실패한 시도도 제한을 더 쌓는다)
            if (rateAttempts >= rateLimitedDelaysMs.size) return@synchronized
            rateLimitedDelaysMs[rateAttempts++]
        } else {
            if (retryDelaysMs.isEmpty()) return@synchronized
            retryDelaysMs[attempts.coerceAtMost(retryDelaysMs.lastIndex)].also { attempts++ }
        }
        retrying = scope.launch {
            delay(wait)
            synchronized(lock) {
                retrying = null
                val cfg = store.config ?: return@synchronized
                val now = channelState()
                if (store.desiredOn && now is ChannelState.Failed && now.reason !in PERMANENT) start(cfg)
                Unit
            }
        }
    }

    companion object {
        /** 다시 해도 같은 결과인 이유 — 사람이 설정을 바꿔야 한다. */
        val PERMANENT = setOf(
            TunnelErrors.SECRET_MISSING, TunnelErrors.AUTH_REJECTED, TunnelErrors.QUOTA_EXCEEDED,
            TunnelErrors.BINARY_MISSING, TunnelErrors.UNSUPPORTED, TunnelErrors.BAD_PUBLIC_URL,
        )
    }
}
