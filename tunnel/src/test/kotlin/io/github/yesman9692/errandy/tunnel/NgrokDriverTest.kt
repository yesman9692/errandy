package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.TunnelErrors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 가짜 라이브러리: 시험이 여는 순간·끊기는 순간·끝나는 이유를 정한다. 토큰은 시험이 "표시용 가짜 값"으로만 넣는다.
 * 닫기는 Go와 같다 — Run이 Go 안에 들어서기 전([enterDelayMs] 동안)에 온 Close는 잃는다(기억하지 않는다, 검수 L-4). 그래서 부르는 쪽이 되풀이해야 한다.
 */
private class FakeEngine(private val enterDelayMs: Long = 0) : NgrokEngine {
    @Volatile var present = true
    val open = AtomicInteger(0)
    val closeCalls = AtomicInteger(0)
    @Volatile var seenToken: String? = null
    /** 닫기를 받아도 돌아오지 않는 막힌 라이브러리. */
    @Volatile var ignoreClose = false
    private val lock = Any()
    private var entered = false
    private val gate = java.util.concurrent.Semaphore(0)
    /** null을 돌려주면 닫기가 올 때까지 붙잡는다(켜진 채). */
    @Volatile var script: (NgrokEvents) -> String? = { null }

    override fun available() = present
    override fun run(port: Int, token: ByteArray, events: NgrokEvents): String {
        if (enterDelayMs > 0) Thread.sleep(enterDelayMs)   // 호출이 Go에 닿기까지
        synchronized(lock) { entered = true }
        open.incrementAndGet()
        try {
            seenToken = String(token)
            val r = script(events)
            if (r != null) return r
            gate.acquire()
            return "closed"
        } finally {
            synchronized(lock) { entered = false }
            open.decrementAndGet()
        }
    }
    override fun close() {
        closeCalls.incrementAndGet()
        synchronized(lock) { if (entered && !ignoreClose) gate.release() }
    }
    /** 막혀 있던 호출을 마침내 풀어 준다. */
    fun releaseNow() = gate.release()
}

private const val FAKE_TOKEN = "TESTTOKEN_not_a_real_secret_0001"

private fun driver(engine: NgrokEngine, probe: QuotaProbe = QuotaProbe { QuotaAnswer.OK }, clock: Clock = Clock { 1_700_000_000_000 }, store: NgrokUsageStore = InMemoryNgrokUsageStore()) =
    NgrokDriver(engine, NgrokUsageMeter(store, clock), probe, NgrokTiming(firstProbeDelayMs = 5, probeEveryMs = 20, warnCheckEveryMs = 20))

class NgrokDriverTest {
    private fun runOnce(engine: FakeEngine, d: NgrokDriver = driver(engine)): Pair<String, List<String>> = runBlocking {
        val urls = mutableListOf<String>()
        val reason = withTimeout(10_000) { d.run(8080, FAKE_TOKEN.toByteArray()) { urls += it } }
        reason to urls
    }

    // ---------- NG-AC-1: 4.3 표의 번호 → 코드·다시 열기 ----------
    @Test fun `every ngrok number maps to the code in the table (NG-AC-1)`() {
        val table = mapOf(
            "ERR_NGROK_105" to TunnelErrors.AUTH_REJECTED, "ERR_NGROK_106" to TunnelErrors.AUTH_REJECTED, "ERR_NGROK_107" to TunnelErrors.AUTH_REJECTED,
            "ERR_NGROK_334" to TunnelErrors.ADDRESS_IN_USE, "ERR_NGROK_108" to TunnelErrors.AGENT_LIMIT,
            "ERR_NGROK_725" to TunnelErrors.QUOTA_EXCEEDED, "ERR_NGROK_727" to TunnelErrors.QUOTA_EXCEEDED,
            "ERR_NGROK_1234" to TunnelErrors.START_FAILED, "start_failed" to TunnelErrors.START_FAILED, "network" to TunnelErrors.NETWORK,
        )
        for ((raw, want) in table) {
            val e = FakeEngine().apply { script = { raw } }
            val d = driver(e)
            val (reason, urls) = runOnce(e, d)
            assertEquals(want, reason, raw)
            assertTrue(urls.isEmpty(), raw)
            // 번호를 아는 그 밖의 오류만 글 끝에 번호가 붙는다(NG-FR-34)
            assertEquals(if (raw == "ERR_NGROK_1234") "1234" else null, d.lastDetail(), raw)
        }
    }

    @Test fun `address in use and agent limit are retried even on the first open but auth and quota are not (NG-FR-30~33)`() = runBlocking {
        // 컨트롤러 규칙(ErrandyTunnelController)은 닫힌 목록으로 정한다 — 그 목록이 표와 같은지 글자로 본다.
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/tunnel/ErrandyTunnelController.kt").readText()
        assertTrue(Regex("""RETRY_EVEN_FIRST\s*=\s*setOf\(TunnelErrors\.ADDRESS_IN_USE,\s*TunnelErrors\.AGENT_LIMIT\)""").containsMatchIn(src))
        assertTrue(Regex("""PERMANENT\s*=\s*setOf\([^)]*AUTH_REJECTED[^)]*QUOTA_EXCEEDED""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(src))
    }

    // ---------- NG-AC-2: 끊겼다 돌아오면 켜짐 그대로, 주소 바뀜 없음 ----------
    @Test fun `reconnect inside the window keeps the state up and gives the address only once (NG-AC-2)`() {
        val e = FakeEngine().apply {
            script = { ev ->
                ev.onReady("https://same-address.ngrok-free.app"); ev.onState("up")
                ev.onState("reconnecting"); ev.onState("up")           // 끊겼다 2분 안에 라이브러리가 다시 붙음
                ev.onState("reconnecting"); ev.onState("up")
                null
            }
        }
        val d = driver(e)
        val urls = mutableListOf<String>()
        runBlocking {
            val job = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) { urls += it } }
            withTimeout(5_000) { while (urls.isEmpty()) delay(5) }
            delay(50)
            assertEquals(listOf("https://same-address.ngrok-free.app"), urls) // 주소 알림은 한 번뿐
            job.cancel(); job.join()
        }
    }

    @Test fun `when the library gives up after the window the driver ends with network so the existing restart rule decides (NG-AC-2)`() {
        val e = FakeEngine().apply { script = { ev -> ev.onReady("https://x.ngrok-free.app"); ev.onState("reconnecting"); "network" } }
        val (reason, urls) = runOnce(e)
        assertEquals(TunnelErrors.NETWORK, reason); assertEquals(1, urls.size)
    }

    // ---------- NG-AC-3: 열린 세션이 0개로 끝난다 ----------
    @Test fun `cancel while opening, cancel after up and rapid on-off all end with zero open sessions (NG-AC-3)`() = runBlocking {
        // 여는 중 취소
        val opening = FakeEngine()
        val job1 = launch(Dispatchers.Default) { driver(opening).run(8080, FAKE_TOKEN.toByteArray()) {} }
        withTimeout(5_000) { while (opening.open.get() == 0) delay(2) }
        job1.cancel(); job1.join()
        assertEquals(0, opening.open.get()); assertTrue(opening.closeCalls.get() >= 1)
        // 켜진 뒤 끄기
        val up = FakeEngine().apply { script = { ev -> ev.onReady("https://a.ngrok-free.app"); null } }
        val urls = mutableListOf<String>()
        val job2 = launch(Dispatchers.Default) { driver(up).run(8080, FAKE_TOKEN.toByteArray()) { urls += it } }
        withTimeout(5_000) { while (urls.isEmpty()) delay(2) }
        job2.cancel(); job2.join()
        assertEquals(0, up.open.get())
        // 연달아 켜고 끄기
        repeat(20) {
            val e = FakeEngine().apply { script = { ev -> if (it % 2 == 0) ev.onReady("https://b.ngrok-free.app"); null } }
            val j = launch(Dispatchers.Default) { driver(e).run(8080, FAKE_TOKEN.toByteArray()) {} }
            withTimeout(5_000) { while (e.open.get() == 0) delay(1) }
            j.cancel(); j.join()
            assertEquals(0, e.open.get(), "round $it")
        }
    }

    // ---------- 검수 H-1: 켜자마자 끄기·연결 중 끄기·끄고 바로 다시 켜기 ----------
    @Test fun `stop right after start - the close that arrives before the library is entered must not leave the tunnel open (H-1)`() = runBlocking {
        run {
            val rule = "lost-close"
            val e = FakeEngine(enterDelayMs = 150)                 // 호출이 Go에 닿기 전에 취소가 온다
            val d = driver(e)
            val job = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) {} }
            delay(10)
            job.cancel()
            withTimeout(5_000) { job.join() }                       // 멈추지 않는다
            withTimeout(5_000) { while (e.open.get() != 0) delay(5) }
            assertEquals(0, e.open.get(), "$rule: 터널이 열린 채 남음")
            assertTrue(e.closeCalls.get() >= 1, "$rule")
            assertFalse(d.mayStillBeOpen(), "$rule")
        }
    }

    @Test fun `stop while connecting and stop then start again at once (H-1)`() = runBlocking {
        run {
            val rule = "lost-close"
            val e = FakeEngine(enterDelayMs = 30)
            val d = driver(e)
            // 연결 중(켜진 주소 알림 전)에 끄기
            val j1 = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) {} }
            withTimeout(5_000) { while (e.open.get() == 0) delay(2) }
            j1.cancel(); withTimeout(5_000) { j1.join() }
            assertEquals(0, e.open.get(), "$rule 연결 중 끄기")
            // 곧바로 다시 켜기: 묵은 Close가 새 연결을 죽이지 않는다
            val urls = mutableListOf<String>()
            e.script = { ev -> ev.onReady("https://again.ngrok-free.app"); null }
            val j2 = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) { urls += it } }
            withTimeout(5_000) { while (urls.isEmpty()) delay(2) }
            assertEquals(1, e.open.get(), "$rule 다시 켜기")
            j2.cancel(); withTimeout(5_000) { j2.join() }
            assertEquals(0, e.open.get(), "$rule")
        }
    }

    @Test fun `stop and start again within two seconds keeps the new connection alive (L-4)`() = runBlocking {
        val e = FakeEngine(enterDelayMs = 20)
        val d = driver(e)
        repeat(15) { round ->
            e.script = { ev -> ev.onReady("https://r$round.ngrok-free.app"); null }
            val urls = mutableListOf<String>()
            val j = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) { urls += it } }
            withTimeout(5_000) { while (urls.isEmpty()) delay(2) }
            delay(80)
            assertEquals(1, e.open.get(), "round $round: 새 연결이 살아 있어야 한다")
            j.cancel(); withTimeout(5_000) { j.join() }
            assertEquals(0, e.open.get(), "round $round")
        }
    }

    @Test fun `a library that ignores close does not hold the stop forever and is reported as maybe open until it returns (H-1)`() = runBlocking {
        val e = FakeEngine().apply { ignoreClose = true }
        val d = NgrokDriver(e, NgrokUsageMeter(InMemoryNgrokUsageStore(), Clock { 1 }), QuotaProbe { QuotaAnswer.OK }, NgrokTiming(closeRetryMs = 10, closeGiveUpMs = 300))
        val job = launch(Dispatchers.Default) { d.run(8080, FAKE_TOKEN.toByteArray()) {} }
        withTimeout(5_000) { while (e.open.get() == 0) delay(2) }
        val t0 = System.nanoTime()
        job.cancel(); withTimeout(5_000) { job.join() }              // 상한(0.3초) 뒤에는 돌아온다
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 3_000)
        assertTrue(d.mayStillBeOpen(), "아직 열려 있을 수 있다")
        e.releaseNow()                                               // 라이브러리가 마침내 돌아오면
        withTimeout(5_000) { while (d.mayStillBeOpen()) delay(5) }
        assertEquals(0, e.open.get())
    }

    @Test fun `no secret or no library gives the matching reason without opening anything`() = runBlocking {
        val e = FakeEngine()
        assertEquals(TunnelErrors.SECRET_MISSING, driver(e).run(8080, null) {})
        e.present = false
        assertEquals(TunnelErrors.BINARY_MISSING, driver(e).run(8080, FAKE_TOKEN.toByteArray()) {})
        assertEquals(0, e.open.get())
    }

    // ---------- NG-AC-4: 토큰이 어디에도 안 나온다 ----------
    @Test fun `fake token never appears in any reason detail or usage after every failure (NG-AC-4)`() {
        for (raw in listOf("ERR_NGROK_105", "ERR_NGROK_334", "ERR_NGROK_108", "ERR_NGROK_725", "ERR_NGROK_9999", "network", "start_failed")) {
            val e = FakeEngine().apply { script = { raw } }
            val d = driver(e)
            val (reason, _) = runOnce(e, d)
            val all = listOf(reason, d.lastDetail().orEmpty(), d.usage().toString(), NgrokErrors.reasonFor(raw)).joinToString("\n")
            assertFalse(all.contains(FAKE_TOKEN), raw)
            assertEquals(FAKE_TOKEN, e.seenToken) // 라이브러리에는 그대로 갔다
        }
    }

    // ---------- NG-AC-5: 사용량 ----------
    private fun utc(y: Int, m: Int, d: Int, h: Int = 12) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(y, m - 1, d, h, 0, 0) }.timeInMillis

    @Test fun `usage continues after restart rolls over on the first of the month and warns at 80 percent (NG-AC-5)`() {
        val store = InMemoryNgrokUsageStore()
        var now = utc(2026, 12, 22)
        val clock = Clock { now }
        NgrokUsageMeter(store, clock).apply { add(100, 5_000) }
        val again = NgrokUsageMeter(store, clock)            // 앱을 다시 켠 것
        assertEquals(100L, again.current().requests); assertEquals(5_000L, again.current().bytesOut)
        again.add(1, 1)
        assertEquals(101L, again.current().requests)
        assertEquals(utc(2026, 12, 1, 0), again.current().periodStartMs)
        // 80%: 요청 16,000 또는 나간 바이트 0.8GB
        assertFalse(again.current().warn)
        again.add(15_899, 0); assertTrue(again.current().warn)   // 101 + 15,899 = 16,000
        // 달이 바뀌면 0부터(UTC 1일 0시)
        now = utc(2027, 1, 1, 0)
        assertEquals(0L, NgrokUsageMeter(store, clock).current().requests)
        assertEquals(utc(2027, 1, 1, 0), NgrokUsageMeter(store, clock).current().periodStartMs)
        assertEquals(20_000L, again.current().requestLimit); assertEquals(1_073_741_824L, again.current().bytesOutLimit)
        // 나간 바이트 쪽 80%
        val m2 = NgrokUsageMeter(InMemoryNgrokUsageStore(), clock)
        m2.add(0, 858_993_460L); assertTrue(m2.current().warn)
    }

    @Test fun `traffic direction - only bytes that left the phone count as out (NG-AC-5)`() {
        val store = InMemoryNgrokUsageStore()
        val e = FakeEngine().apply { script = { ev -> ev.onReady("https://t.ngrok-free.app"); ev.onTraffic(3, 700, 9_000); Thread.sleep(150); "closed" } }
        val d = driver(e, store = store)
        runOnce(e, d)
        val u = d.usage()
        assertEquals(3L + 1L, u.requests) // 센 3번 + 우리가 불러 본 1번(NG-FR-35)
        assertEquals(9_000L, u.bytesOut)  // 들어온 700은 더하지 않는다
    }

    // ---------- NG-AC-6: 725·727은 가짜 403 응답으로만 ----------
    @Test fun `quota exceeded found by the self check closes the tunnel and ends with quota_exceeded and no retry (NG-AC-6)`() {
        val e = FakeEngine().apply { script = { ev -> ev.onReady("https://q.ngrok-free.app"); null } }
        val d = driver(e, probe = QuotaProbe { QuotaAnswer.EXCEEDED })
        val (reason, urls) = runOnce(e, d)
        assertEquals(TunnelErrors.QUOTA_EXCEEDED, reason); assertEquals(1, urls.size)
        assertTrue(e.closeCalls.get() >= 1); assertEquals(0, e.open.get())
    }

    @Test fun `http probe reads 403 with 725 or 727 in the header or the body and nothing else (NG-AC-6)`() {
        // 안드로이드 시험 환경에는 com.sun 서버가 없어 소켓으로 직접 답한다
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val serving = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { c ->
                        val reader = c.getInputStream().bufferedReader()
                        val line = reader.readLine().orEmpty()
                        while (true) { val h = reader.readLine() ?: break; if (h.isEmpty()) break } // 요청 머리를 다 읽고 답한다(안 읽고 닫으면 연결이 끊긴다)
                        val path = line.split(" ").getOrNull(1).orEmpty()
                        val reply = httpReply(path)
                        c.getOutputStream().write(reply.toByteArray()); c.getOutputStream().flush()
                    }
                } catch (_: java.io.IOException) { /* 닫힘 */ }
            }
        }.apply { isDaemon = true; start() }
        try {
            val base = "http://127.0.0.1:${server.localPort}"
            val p = HttpQuotaProbe(timeoutMs = 3_000)
            runBlocking {
                assertEquals(QuotaAnswer.EXCEEDED, p.check("$base/header"))
                assertEquals(QuotaAnswer.EXCEEDED, p.check("$base/body"))
                assertEquals(QuotaAnswer.OK, p.check("$base/other403"))
                assertEquals(QuotaAnswer.OK, p.check("$base/ok"))
            }
        } finally { server.close(); serving.join(2_000) }
        // 서버가 아직 안 떠서 나는 오류는 "모름"(닿은 것으로 본다)
        runBlocking { assertEquals(QuotaAnswer.UNKNOWN, HttpQuotaProbe(timeoutMs = 500).check("http://127.0.0.1:9/")) }
    }

    // ---------- NG-AC-7: 주소 나눠 쓰기·원격 명령이 없다 ----------
    @Test fun `no pooling and no remote command handler anywhere in the sources (NG-AC-7)`() {
        val files = File("src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() +
            File("native/ngrokshell").walkTopDown().filter { it.isFile && it.extension == "go" }.toList()
        assertTrue(files.size >= 5, "소스를 못 찾음: ${files.size}")
        for (f in files) {
            val code = f.readLines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }.joinToString("\n")
            for (word in listOf("WithPoolingEnabled", "WithRPCHandler", "RPCHandler", "poolingEnabled")) assertFalse(code.contains(word), "${f.name}에 $word")
        }
    }

    @Test fun `ngrok never logs or prints the token (NG-FR-21)`() {
        for (f in listOf(File("src/main/kotlin/io/github/yesman9692/errandy/tunnel/NgrokDriver.kt"), File("native/ngrokshell/ngrokshell.go"))) {
            val code = f.readLines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }.joinToString("\n")
            for (word in listOf("Log.", "println(", "Printf(", "log.Print", "fmt.Print", "String(token)")) {
                if (f.extension == "go" && word == "String(token)") continue // Go 안의 사본은 라이브러리에 넘기는 데만 쓴다(NG-FR-22)
                assertFalse(code.contains(word), "${f.name}에 $word")
            }
        }
        assertTrue(File("native/ngrokshell/ngrokshell.go").readText().contains("slog.SetDefault(slog.New(slog.NewTextHandler(io.Discard"))
    }

    /** 진짜 계정 시험에서 발견: Connect에 준 컨텍스트를 연결 성공 뒤에 취소하면 세션이 "session closed"로 닫힌다. 시간 상한은 타이머로 건다. */
    @Test fun `the context given to connect is never cancelled after a successful connect (real-account finding)`() {
        val go = File("native/ngrokshell/ngrokshell.go").readText()
        assertFalse(go.contains("context.WithTimeout(ctx, connectTimeout)"), "WithTimeout으로 건 컨텍스트는 성공 뒤 취소돼 세션을 닫는다")
        assertTrue(go.contains("time.AfterFunc(connectTimeout, cancelConnect)"))
        assertTrue(Regex("""err = agent\.Connect\(connectCtx\)\s*
\s*timeout\.Stop\(\)""").containsMatchIn(go), "성공 뒤에는 타이머만 멈춘다")
    }

    @Test fun `kind is ngrok and a secret is required`() {
        val d = driver(FakeEngine())
        assertEquals(ChannelKind.NGROK, d.kind); assertTrue(d.requiresSecret)
    }
}

/** 시험 서버의 응답: 경로로 고른다. */
private fun httpReply(path: String): String {
    fun resp(status: String, extra: String = "", body: String = ""): String =
        "HTTP/1.1 $status"+CRLF+extra+"Content-Length: ${body.length}"+CRLF+"Connection: close"+CRLF+CRLF+body
    return when (path) {
        "/header" -> resp("403 Forbidden", "Ngrok-Error-Code: ERR_NGROK_725"+CRLF)
        "/body" -> resp("403 Forbidden", body = "Error ERR_NGROK_727: too many requests")
        "/other403" -> resp("403 Forbidden", body = "forbidden by app")
        else -> resp("200 OK")
    }
}

private const val CRLF = "\r\n"
