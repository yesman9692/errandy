package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.TunnelUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ngrok 통로(기획서 NG-FR-4·5). 라이브러리(ngrok-go를 gomobile로 묶은 것)는 [NgrokEngine] 뒤에 있어 시험에서는 가짜로 바꾼다.
 * 라이브러리가 넘기는 것은 공개 주소, 오류 번호, 요청 수, 바이트 수뿐이다(요청 경로·머리말·업체의 오류 글은 받지 않는다).
 * ⛔ 주소 나눠 쓰기(pooling)를 켜지 않고, ngrok이 보내는 원격 명령(멈추기·다시 켜기·업데이트)을 받는 처리기를 두지 않는다(NG-FR-11·15) — Go 껍데기에도 없다.
 */
interface NgrokEngine {
    fun available(): Boolean

    /**
     * 터널을 열고 **닫힐 때까지 붙잡는다**. 끝난 이유를 돌려준다: `"closed"`(닫음), `"network"`, `"ERR_NGROK_nnn"`, `"start_failed"`.
     * [token]은 이 호출 동안 쓰이고 호출한 쪽이 지운다(Go 안의 사본은 터널이 열려 있는 동안 남는다 — 다시 붙을 때 필요해서, NG-FR-22).
     */
    fun run(port: Int, token: ByteArray, events: NgrokEvents): String

    /** 열려 있는 터널을 닫는다(없으면 아무 일도 없다). [run]이 돌아온다. */
    fun close()
}

interface NgrokEvents {
    fun onReady(url: String)
    /** `"up"` 또는 `"reconnecting"`(끊겨 라이브러리가 다시 붙는 중). */
    fun onState(state: String)
    /** 지난 알림 이후 늘어난 값. [bytesOut]은 바깥으로 나간 바이트(한도 1GB 쪽). */
    fun onTraffic(requests: Long, bytesIn: Long, bytesOut: Long)
}

/**
 * gomobile이 만든 `ngrokshell.Ngrokshell`을 리플렉션으로 부른다 — 라이브러리가 없는 빌드에서는 [available]이 false라 카드가 나오지 않는다(NG-FR-5).
 * 네이티브 라이브러리는 [run]을 부를 때(사용자가 ngrok을 골랐을 때) 처음 불러온다. 만들기·[available]·[close]는 불러오지 않는다:
 * 클래스는 초기화하지 않고 찾고, 라이브러리 파일이 있는지는 [libraryPresent]로만 본다.
 */
class GomobileNgrokEngine(
    private val shellName: String = "ngrokshell.Ngrokshell",
    private val listenerName: String = "ngrokshell.Listener",
    private val libraryPresent: () -> Boolean = { true },
) : NgrokEngine {
    private val shell: Class<*>? by lazy { find(shellName) }
    private val listener: Class<*>? by lazy { find(listenerName) }
    /** [run]이 라이브러리에 손을 댄 적이 있는가. 없으면 [close]가 할 일이 없다. */
    @Volatile private var started = false

    private fun find(name: String): Class<*>? = try { Class.forName(name, false, javaClass.classLoader) } catch (_: Throwable) { null }

    /** 마지막 실패의 **종류 이름만**(예 UnsatisfiedLinkError) — 글은 담지 않는다. 개발판 연기 시험이 원인을 알리는 데 쓴다. */
    @Volatile var lastFailure: String? = null
        private set

    override fun available(): Boolean = libraryPresent() && shell != null && listener != null

    override fun run(port: Int, token: ByteArray, events: NgrokEvents): String {
        val shell = shell ?: return "start_failed"
        val listener = listener ?: return "start_failed"
        val proxy = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { _, m, args ->
            when (m.name) {
                "onReady" -> events.onReady(args[0] as String)
                "onState" -> events.onState(args[0] as String)
                "onTraffic" -> events.onTraffic(args[0] as Long, args[1] as Long, args[2] as Long)
                "toString" -> return@newProxyInstance "NgrokListener"
                "hashCode" -> return@newProxyInstance System.identityHashCode(this)
                "equals" -> return@newProxyInstance (args?.getOrNull(0) === this)
            }
            null
        }
        started = true
        return try {
            shell.getMethod("run", java.lang.Long.TYPE, ByteArray::class.java, listener).invoke(null, port.toLong(), token, proxy) as? String ?: "start_failed"
        } catch (e: InvocationTargetException) {
            lastFailure = (e.targetException ?: e).javaClass.simpleName // 글은 넘기지 않는다(업체 글·토큰을 로그에 남기지 않는다)
            "start_failed"
        } catch (e: ReflectiveOperationException) {
            lastFailure = e.javaClass.simpleName
            "start_failed"
        } catch (e: LinkageError) { // 여기서 처음 불러온다: 못 불러오면 열기 실패
            lastFailure = e.javaClass.simpleName
            "start_failed"
        }
    }

    override fun close() {
        if (!started) return
        val shell = shell ?: return
        try { shell.getMethod("close").invoke(null) } catch (_: Throwable) { /* 이미 닫힘 */ }
    }
}

/** ngrok 오류 번호 → 우리 이유(기획서 4.3 표). */
object NgrokErrors {
    /** 인증 거절(토큰 틀림·폐기). */
    private val AUTH = setOf("105", "106", "107")
    private val NUMBER = Regex("""ERR_NGROK_(\d{1,5})""")

    fun number(raw: String): String? = NUMBER.matchEntire(raw)?.groupValues?.get(1)

    /** [raw]는 [NgrokEngine.run]이 돌려준 값. 닫혀서 돌아온 `"closed"`는 부르는 쪽이 판단한다. */
    fun reasonFor(raw: String): String = when (val n = number(raw)) {
        null -> if (raw == "network") TunnelErrors.NETWORK else TunnelErrors.START_FAILED
        "334" -> TunnelErrors.ADDRESS_IN_USE
        "108" -> TunnelErrors.AGENT_LIMIT
        "725", "727" -> TunnelErrors.QUOTA_EXCEEDED
        in AUTH -> TunnelErrors.AUTH_REJECTED
        else -> TunnelErrors.START_FAILED
    }
}

/** 이번 달 사용량 저장소(앱을 다시 켜도 이어 센다, NG-FR-40). */
interface NgrokUsageStore {
    fun load(): Stored?
    fun save(s: Stored)
    class Stored(val periodStartMs: Long, val requests: Long, val bytesOut: Long)
}

class InMemoryNgrokUsageStore : NgrokUsageStore {
    private var s: NgrokUsageStore.Stored? = null
    @Synchronized override fun load() = s
    @Synchronized override fun save(s: NgrokUsageStore.Stored) { this.s = s }
}

/** 요청 수·나간 바이트를 세어 [TunnelUsage]로 준다. 한도는 2만 요청·1GB, 매달 1일(UTC)에 0부터 다시 센다. 앱이 센 값은 이 앱의 몫만이다(NG-FR-42). */
class NgrokUsageMeter(private val store: NgrokUsageStore, private val clock: Clock) {
    private var period = 0L
    private var requests = 0L
    private var bytesOut = 0L
    private var loaded = false

    @Synchronized private fun roll() {
        val now = clock.nowMs()
        val start = monthStartUtc(now)
        if (!loaded) {
            loaded = true
            store.load()?.let { period = it.periodStartMs; requests = it.requests; bytesOut = it.bytesOut }
        }
        if (period != start) { period = start; requests = 0; bytesOut = 0; persist() }
    }

    private fun persist() = store.save(NgrokUsageStore.Stored(period, requests, bytesOut))

    @Synchronized fun add(requests: Long, bytesOut: Long) {
        if (requests <= 0 && bytesOut <= 0) return
        roll()
        this.requests += requests.coerceAtLeast(0)
        this.bytesOut += bytesOut.coerceAtLeast(0)
        persist()
    }

    @Synchronized fun current(): TunnelUsage {
        roll()
        return TunnelUsage(period, requests, bytesOut, REQUEST_LIMIT, BYTES_OUT_LIMIT)
    }

    companion object {
        const val REQUEST_LIMIT = 20_000L
        const val BYTES_OUT_LIMIT = 1_073_741_824L

        /** [ms]가 든 달의 첫날 0시(UTC). */
        fun monthStartUtc(ms: Long): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = ms; set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}

enum class QuotaAnswer { OK, EXCEEDED, UNKNOWN }

/**
 * 한도 초과는 앱이 저절로 알 수 없다(터널은 붙어 있는데 바깥 요청만 403이 된다, NG-FR-35). 그래서 자기 공개 주소를 직접 한 번 불러 본다.
 * 403이면서 ngrok 번호 725·727이 머리말이나 본문 앞부분에 있으면 [QuotaAnswer.EXCEEDED]. 서버가 아직 안 떠서 나는 오류는 닿은 것으로 본다.
 */
fun interface QuotaProbe {
    suspend fun check(publicUrl: String): QuotaAnswer
}

class HttpQuotaProbe(private val timeoutMs: Int = 10_000) : QuotaProbe {
    override suspend fun check(publicUrl: String): QuotaAnswer = withContext(Dispatchers.IO) {
        try {
            val c = (URL(publicUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs; readTimeout = timeoutMs; instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Errandy-selfcheck") // 브라우저가 아니라서 경고 페이지가 끼지 않는다
            }
            try {
                val code = c.responseCode
                if (code != 403) return@withContext QuotaAnswer.OK
                val header = c.getHeaderField("Ngrok-Error-Code").orEmpty()
                val body = c.errorStream?.use { it.readNBytes(4096).toString(Charsets.UTF_8) }.orEmpty() // 403은 본문이 없으면 errorStream이 null이다(inputStream을 부르면 던진다)
                if (isQuota(header) || isQuota(body)) QuotaAnswer.EXCEEDED else QuotaAnswer.OK
            } finally {
                c.disconnect()
            }
        } catch (_: java.io.IOException) {
            QuotaAnswer.UNKNOWN
        }
    }

    private fun isQuota(text: String): Boolean = Regex("""ERR_NGROK_(725|727)\b""").containsMatchIn(text)
}

data class NgrokTiming(
    /** 열린 직후 첫 확인까지(서버가 뜰 시간). */
    val firstProbeDelayMs: Long = 3_000,
    /** 앱이 센 양이 80%를 넘은 뒤의 확인 간격. */
    val probeEveryMs: Long = 3_600_000,
    /** 80% 아래일 때 다시 보는 간격(문턱을 넘었는지). */
    val warnCheckEveryMs: Long = 60_000,
    /** 닫기를 되풀이하는 간격(Run이 끝날 때까지). */
    val closeRetryMs: Long = 50,
    /** 닫기를 기다리는 상한. 넘기면 [NgrokDriver.mayStillBeOpen]이 true. */
    val closeGiveUpMs: Long = 10_000,
    /** 상한을 넘긴 뒤 계속 닫는 간격. */
    val slowCloseMs: Long = 1_000,
)

class NgrokDriver(
    private val engine: NgrokEngine,
    private val meter: NgrokUsageMeter,
    private val probe: QuotaProbe = HttpQuotaProbe(),
    private val timing: NgrokTiming = NgrokTiming(),
) : TunnelDriver {
    override val kind: ChannelKind = ChannelKind.NGROK
    override val requiresSecret: Boolean = true
    @Volatile private var detail: String? = null
    /** 라이브러리 호출은 이 드라이버가 쥔 범위에서 돈다 — 취소된 [run]이 끝나도 아직 안 돌아온 호출이 [run]을 붙잡지 않는다(기다림에 상한을 두기 위해). */
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var stuck = false

    override fun available(): Boolean = engine.available()
    override fun usage(): TunnelUsage = meter.current()
    override fun lastDetail(): String? = detail

    override fun mayStillBeOpen(): Boolean = stuck

    /**
     * [job](engine.run)이 돌아올 때까지 닫기를 되풀이한다(검수 H-1). 한 번만 부르면, Run이 아직 취소를 받을 자리에 들어서기 전이면 효과가 없다.
     * 기다림에는 상한([NgrokTiming.closeGiveUpMs])이 있다 — 넘기면 false: 터널이 아직 열려 있을 수 있다.
     */
    private suspend fun closeUntilDone(job: Deferred<String>): Boolean =
        withTimeoutOrNull(timing.closeGiveUpMs) {
            while (!job.isCompleted) {
                engine.close()
                delay(timing.closeRetryMs)
            }
            true
        } == true

    override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String {
        detail = null
        val token = secret ?: return TunnelErrors.SECRET_MISSING
        if (!available()) return TunnelErrors.BINARY_MISSING
        val ready = CompletableDeferred<String>()
        val quotaHit = AtomicBoolean(false)
        val events = object : NgrokEvents {
            override fun onReady(url: String) { ready.complete(url) }
            override fun onState(state: String) {}
            override fun onTraffic(requests: Long, bytesIn: Long, bytesOut: Long) { meter.add(requests, bytesOut) }
        }
        return coroutineScope {
            val engineJob = engineScope.async { engine.run(localPort, token, events) }
            val watcher = launch {
                val url = ready.await()
                try {
                    onReady(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    closeUntilDone(engineJob) // 주소 꼴이 잘못되면 터널을 붙잡아 두지 않는다
                    return@launch
                }
                delay(timing.firstProbeDelayMs)
                var first = true
                while (true) {
                    if (first || meter.current().warn) {
                        meter.add(1, 0) // 우리가 부른 한 번도 사용량에 더한다
                        if (probe.check(url) == QuotaAnswer.EXCEEDED) { quotaHit.set(true); closeUntilDone(engineJob); return@launch }
                        first = false
                    }
                    delay(if (meter.current().warn) timing.probeEveryMs else timing.warnCheckEveryMs)
                }
            }
            val raw = try {
                engineJob.await()
            } catch (e: CancellationException) {
                // Go의 Close는 Run이 취소를 받을 자리에 들어서기 전에 오면 효과가 없다(열기 직전에 취소된 경우). 그래서 Run이 끝날 때까지 되풀이해 닫는다(NG-FR-14, 검수 H-1).
                withContext(NonCancellable) {
                    if (!closeUntilDone(engineJob)) {
                        // 상한을 넘겼다: 터널이 아직 열려 있을 수 있다. 그동안은 "꺼짐"이라고 하지 않는다(컨트롤러가 [mayStillBeOpen]을 본다).
                        stuck = true
                        engineJob.invokeOnCompletion { stuck = false }
                        // 상한 뒤에도 드라이버 범위에서 느린 간격으로 계속 닫는다(검수 L-5) — 라이브러리가 늦게라도 받으면 터널이 남지 않는다
                        engineScope.launch { while (!engineJob.isCompleted) { engine.close(); delay(timing.slowCloseMs) } }
                    }
                }
                throw e
            } finally {
                watcher.cancel()
            }
            when {
                quotaHit.get() -> TunnelErrors.QUOTA_EXCEEDED
                raw == "closed" -> TunnelErrors.PROCESS_DIED
                else -> NgrokErrors.reasonFor(raw).also { r -> if (r == TunnelErrors.START_FAILED) detail = NgrokErrors.number(raw) }
            }
        }
    }
}
