package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.testing.FakeAuthenticator
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 실제 소켓(CIO)으로 띄운 서버 + 공식 MCP 코틀린 SDK 클라이언트(규약 호환 확인).
 * 실제 시간 130초 시험은 `-Perrandy.slowTests=true`일 때만(V-AC-018 실측, 결과는 docs/notes/P2.md).
 */
class SocketTest {
    private val core = FakeSafetyCore()
    private val auth = FakeAuthenticator(mapOf("full" to TestPrincipals.FULL))
    private var server: McpHttpServer? = null

    @AfterTest fun tearDown() = runBlocking { server?.stop(); Unit }

    private fun start(opts: McpOptions): Int = runBlocking {
        val s = McpHttpServer(core, auth, FixedClock(), emptyList(), opts)
        server = s
        s.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        val st = s.state()
        assertIs<ServerState.Running>(st)
        st.port
    }

    private suspend fun sdkClient(port: Int): Client {
        val http = HttpClient(CIO) { install(SSE); install(HttpTimeout) { requestTimeoutMillis = 300_000 } }
        val transport = StreamableHttpClientTransport(http, "http://127.0.0.1:$port/mcp", requestBuilder = { header(HttpHeaders.Authorization, "Bearer full") })
        return Client(Implementation("sdk-test", "1")).also { it.connect(transport) }
    }

    @Test
    fun `official SDK client lists, calls and gets an image over a real socket`() = runBlocking {
        val port = start(McpOptions(progressIntervalMs = 200))
        core.replyGolden("screenshot", "ok")
        val c = sdkClient(port)
        assertEquals(io.modelcontextprotocol.kotlin.sdk.types.LATEST_PROTOCOL_VERSION, Protocol.LATEST)
        val tools = c.listTools().tools
        assertEquals(17, tools.size)
        assertTrue(tools.first { it.name == "phone_status" }.annotations?.readOnlyHint == true)
        val st = c.callTool("phone_status", emptyMap())
        assertTrue((st.content.first() as TextContent).text.startsWith("[phone data ")) // 첫 phone_status에는 규칙 블록이 한 개 더 붙는다(alpha.6)
        val shot = c.callTool("phone_screen", mapOf("mode" to "image"))
        assertIs<ImageContent>(shot.content[0])
        assertEquals("image/jpeg", (shot.content[0] as ImageContent).mimeType)
        val bad = c.callTool("phone_tap", mapOf("approved" to true, "index" to 1, "does" to "none"))
        assertEquals(true, bad.isError)
        c.close()
    }

    @Test
    fun `SDK client follows SSE progress to the end of a long call`() = runBlocking {
        val port = start(McpOptions(progressIntervalMs = 200))
        core.replyGolden("tap", "ok_by_index")
        core.beforeReply = { if (it.command == InternalCommands.TAP) delay(2_000) }
        val c = sdkClient(port)
        val progress = CopyOnWriteArrayList<Double>()
        val r = c.callTool(
            io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest(
                io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams(name = "phone_tap", arguments = kotlinx.serialization.json.buildJsonObject { put("index", kotlinx.serialization.json.JsonPrimitive(12)); put("does", kotlinx.serialization.json.JsonPrimitive("none")) }),
            ),
            RequestOptions(onProgress = { progress += it.progress }, timeout = 30.seconds),
        )
        assertTrue(r.isError != true, r.toString())
        assertTrue(progress.size >= 5, "progress notifications seen by the SDK client: ${progress.size}")
        assertEquals(progress.sorted(), progress.toList())
        c.close()
    }

    @Test
    fun `progress arrives while the call is still running, and a dropped stream cancels the call`() = runBlocking {
        val log = CopyOnWriteArrayList<AccessEntry>()
        val port = start(McpOptions(progressIntervalMs = 200, accessLog = { log += it }))
        core.replyGolden("tap", "ok_by_index")
        @Suppress("VARIABLE_WITH_REDUNDANT_INITIALIZER") var cancelled = false
        core.beforeReply = {
            if (it.command == InternalCommands.TAP) {
                try { delay(5_000) } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e }
            }
        }
        val http = HttpClient(CIO)
        val t0 = System.nanoTime()
        var firstEventMs = -1L
        // 첫 진행 알림만 읽고 흐름을 끊는다(클라이언트가 떠남)
        http.preparePost("http://127.0.0.1:$port/mcp") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            header(HttpHeaders.Authorization, "Bearer full")
            setBody("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_tap","arguments":{"index":12,"does":"none"},"_meta":{"progressToken":7}}}""")
        }.execute { resp ->
            val ch = resp.bodyAsChannel()
            while (firstEventMs < 0) {
                val line = ch.readUTF8Line() ?: break
                if (line.startsWith("data:")) firstEventMs = (System.nanoTime() - t0) / 1_000_000
            }
        }
        http.close()
        assertTrue(firstEventMs in 150..1_500, "first progress at $firstEventMs ms (call would take 5000 ms)")
        // 취소 규칙: 흐름이 끊기면 다음 진행 알림 쓰기에서 알아채고 코어 호출을 취소한다(승인 창이 닫힘)
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!cancelled && System.nanoTime() < deadline) delay(50)
        assertTrue(cancelled, "core call must be cancelled after the stream dropped")
        assertEquals("cancelled", log.single { it.tool == "phone_tap" }.outcome)
    }

    @Test
    fun `127_0_0_1 is not trusted without a token (V-AC-016)`() = runBlocking {
        val port = start(McpOptions())
        val http = HttpClient(CIO)
        val r = http.post("http://127.0.0.1:$port/mcp") {
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        }
        assertEquals(401, r.status.value)
        assertEquals(auth.wwwAuthenticate, r.headers[HttpHeaders.WWWAuthenticate])
        assertTrue(auth.seen.last().second in setOf("127.0.0.1", "localhost"), auth.seen.last().toString())
        http.close()
    }

    @Test
    fun `server control states and stop ends plan grants (V-FR-034)`() = runBlocking {
        val states = CopyOnWriteArrayList<ServerState>()
        val s = McpHttpServer(core, auth, FixedClock(), emptyList())
        server = s
        s.addListener { states += it }
        s.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        val port = (s.state() as ServerState.Running).port
        // 같은 포트에 두 번째 서버 → port_in_use
        val s2 = McpHttpServer(core, auth, FixedClock(), emptyList())
        s2.start(ServerConfig("127.0.0.1", port, null, emptySet()))
        assertEquals(ServerState.Failed("port_in_use"), s2.state())
        s.stop()
        assertEquals(ServerState.Stopped, s.state())
        assertTrue(core.serverStoppedCount >= 1)
        assertIs<ServerState.Running>(states.first())
        assertEquals(ServerState.Stopped, states.last())
    }

    /** V-AC-018 실측: 실제 시간 130초 승인 대기를 기본 설정(10초 진행 알림)으로 SDK 클라이언트가 끝까지 받는다. */
    @Test
    fun `real 130 second approval wait over SSE (slow)`() = runBlocking {
        if (System.getProperty("errandy.slowTests") != "true") return@runBlocking
        val port = start(McpOptions())
        core.replyGolden("tap", "ok_by_index")
        core.beforeReply = { if (it.command == InternalCommands.TAP) delay(130_000) }
        val c = sdkClient(port)
        val progress = CopyOnWriteArrayList<Double>()
        val t0 = System.nanoTime()
        val r = c.callTool(
            io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest(
                io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams(name = "phone_tap", arguments = kotlinx.serialization.json.buildJsonObject { put("index", kotlinx.serialization.json.JsonPrimitive(12)); put("does", kotlinx.serialization.json.JsonPrimitive("none")) }),
            ),
            RequestOptions(onProgress = { progress += it.progress }, timeout = 200.seconds),
        )
        val sec = (System.nanoTime() - t0) / 1e9
        println("SLOW: 130s call finished in ${"%.1f".format(sec)} s, progress=${progress.size}, isError=${r.isError}")
        assertTrue(r.isError != true)
        assertTrue(progress.size >= 12)
        c.close()
    }

    /** 진짜 소켓으로 tools/call을 보낸다. 닫으면 "클라이언트가 떠남"이다. */
    private fun send(port: Int, params: String, accept: String = "application/json, text/event-stream", token: String = "full"): java.net.Socket {
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":$params}""".toByteArray()
        val sock = java.net.Socket("127.0.0.1", port)
        val out = sock.getOutputStream()
        out.write(("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nAccept: $accept\r\n" +
            "Authorization: Bearer $token\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
        out.write(body); out.flush()
        return sock
    }

    /** 응답에서 [marker]가 든 줄이 나올 때까지 읽고 그 줄을 돌려준다. */
    private fun java.net.Socket.readUntil(marker: String): String {
        soTimeout = 10_000
        val r = getInputStream().bufferedReader()
        while (true) {
            val line = r.readLine() ?: error("closed before $marker")
            if (marker in line) return line
        }
    }

    /** JSON 응답 하나를 Content-Length만큼 읽는다(연결은 열려 있어 줄 단위로는 끝을 모른다). */
    private fun java.net.Socket.readJson(): String {
        soTimeout = 10_000
        val input = getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it >= 0) { "closed in headers" } }.toChar())
        val length = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
        return input.readNBytes(length).toString(Charsets.UTF_8)
    }

    private suspend fun waitFor(ms: Long, done: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + ms * 1_000_000
        while (!done() && System.nanoTime() < deadline) delay(10)
        return done()
    }

    /** 코어의 tap이 [ms] 동안 승인을 기다리는 흉내. 취소되면 [cancelled]가 선다. */
    private fun slowTap(ms: Long): java.util.concurrent.atomic.AtomicBoolean {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        core.replyGolden("tap", "ok_by_index")
        core.beforeReply = {
            if (it.command == InternalCommands.TAP) {
                try { delay(ms) } catch (e: kotlinx.coroutines.CancellationException) { cancelled.set(true); throw e }
            }
        }
        return cancelled
    }

    private val tap = """{"name":"phone_tap","arguments":{"index":12,"does":"none"}}"""
    private val tapWithProgress = """{"name":"phone_tap","arguments":{"index":12,"does":"none"},"_meta":{"progressToken":7}}"""

    /**
     * M6 종단 시험에서 승인 창이 끊긴 뒤 45초쯤 남았다(진행 알림 쓰기가 4~5번 실패해야 알았음).
     * 이제는 다음 진행 알림을 기다리지 않고 접속이 닫히는 즉시 취소한다 — 간격 3초에서 2초 안(다음 쓰기를 기다리면 12초 안팎).
     */
    @Test
    fun `a dropped SSE stream cancels the core call at once, not at a later progress write`() = runBlocking {
        val log = CopyOnWriteArrayList<AccessEntry>()
        val port = start(McpOptions(progressIntervalMs = 3_000, accessLog = { log += it }))
        val cancelled = slowTap(30_000)
        send(port, tapWithProgress).use { it.readUntil("data:") }
        assertTrue(waitFor(2_000) { cancelled.get() }, "core call must be cancelled within 2 s of the disconnect")
        assertTrue(waitFor(1_000) { log.isNotEmpty() })
        assertEquals("cancelled", log.single { it.tool == "phone_tap" }.outcome)
    }

    /** 검수 L-10이던 것: 진행 알림이 없는 길에서 TCP만 끊겨도 바로 취소한다. */
    @Test
    fun `TCP drop while waiting on the plain JSON path cancels the call`() = runBlocking {
        val log = CopyOnWriteArrayList<AccessEntry>()
        val port = start(McpOptions(ticketAfterMs = 20_000, accessLog = { log += it }))
        val cancelled = slowTap(30_000)
        send(port, tap, "application/json").use { delay(300) }   // 응답을 읽지 않고 끊는다
        assertTrue(waitFor(2_000) { cancelled.get() }, "core call must be cancelled within 2 s of the disconnect")
        assertTrue(waitFor(1_000) { log.isNotEmpty() })
        assertEquals("cancelled", log.single { it.tool == "phone_tap" }.outcome)
    }

    /** 표 번호를 받아 간 뒤의 접속 종료는 취소가 아니다(취소 규칙 — 명시적 취소만). */
    @Test
    fun `closing the connection after a ticket was handed out leaves the call running`() = runBlocking {
        val log = CopyOnWriteArrayList<AccessEntry>()
        val port = start(McpOptions(ticketAfterMs = 300, accessLog = { log += it }))
        val cancelled = slowTap(1_500)
        send(port, tap, "application/json").use { it.readJson() }
        assertTrue(waitFor(4_000) { log.isNotEmpty() })
        assertEquals("ok", log.single { it.tool == "phone_tap" }.outcome)
        assertTrue(!cancelled.get())
    }

    /** 표 번호 결과를 기다리던 조회가 끊기면 표 번호가 남아, 다시 물어 결과를 받는다. */
    @Test
    fun `a dropped ticket poll does not consume the ticket`() = runBlocking {
        val port = start(McpOptions(ticketAfterMs = 300, ticketPollWaitMs = 10_000))
        val cancelled = slowTap(1_500)
        val line = send(port, tap, "application/json").use { it.readJson() }
        val ticket = Regex("t[0-9a-f]{16}").find(line)!!.value
        val poll = """{"name":"phone_status","arguments":{"ticket":"$ticket"}}"""
        send(port, poll, "application/json").use { delay(300) }   // 결과가 나오기 전에 끊는다
        delay(2_000)                                             // 맡긴 호출은 그사이 끝난다
        assertTrue(!cancelled.get())
        val again = send(port, poll, "application/json").use { it.readJson() }
        assertTrue("ticket_not_found" !in again, again)
        assertTrue("\"isError\":true" !in again, again)
    }

    /** M6 통합 검수 M-1: 끊은 연결 기기의 승인 창이 남아 지문을 대면 실행됐다. */
    @Test
    fun `cancelClient cancels that client's running calls and leaves others alone`() = runBlocking {
        auth.tokens["other"] = TestPrincipals.OAUTH
        val log = CopyOnWriteArrayList<AccessEntry>()
        val port = start(McpOptions(progressIntervalMs = 500, ticketAfterMs = 20_000, accessLog = { log += it }))
        val cancelled = CopyOnWriteArrayList<String>()
        core.replyGolden("tap", "ok_by_index")
        core.beforeReply = {
            if (it.command == InternalCommands.TAP) {
                try { delay(30_000) } catch (e: kotlinx.coroutines.CancellationException) { cancelled += it.principal.clientId.value; throw e }
            }
        }
        send(port, tapWithProgress).use { streaming ->
            send(port, tap, "application/json", token = "other").use {
                streaming.readUntil("data:")
                assertTrue(waitFor(2_000) { core.calls.size == 2 })
                assertEquals(1, server!!.cancelClient(TestPrincipals.FULL.clientId))
                assertTrue(waitFor(2_000) { cancelled.isNotEmpty() })
                assertEquals(listOf(TestPrincipals.FULL.clientId.value), cancelled.toList())
                assertTrue(waitFor(1_000) { log.isNotEmpty() })
                assertEquals("cancelled", log.single { e -> e.clientId == TestPrincipals.FULL.clientId.value }.outcome)
                // 흐름은 결과 없이 닫힌다(청크의 끝)
                var sawResult = false
                val r = streaming.getInputStream().bufferedReader()
                while (true) {
                    val line = r.readLine() ?: break
                    if ("\"result\"" in line) sawResult = true
                    if (line == "0") break
                }
                assertTrue(!sawResult)
                assertEquals(0, server!!.cancelClient(TestPrincipals.FULL.clientId))
            }
        }
    }

    @Test
    fun `cancelClient reaches a call already handed out as a ticket`() = runBlocking {
        val port = start(McpOptions(ticketAfterMs = 300))
        val cancelled = slowTap(30_000)
        send(port, tap, "application/json").use { it.readJson() }
        assertTrue(!cancelled.get())
        assertEquals(1, server!!.cancelClient(TestPrincipals.FULL.clientId))
        assertTrue(waitFor(2_000) { cancelled.get() })
    }

    /** 인증을 통과한 직후 끊긴 경우 — 표에 오르기 전이어도 코어에 닿지 않는다. */
    @Test
    fun `a client revoked between authentication and dispatch never reaches the core`() = runBlocking {
        core.replyGolden("tap", "ok_by_index")
        val revoking = object : io.github.yesman9692.errandy.contracts.Authenticator {
            override fun authenticate(authorizationHeader: String?, remoteAddr: String?) =
                auth.authenticate(authorizationHeader, remoteAddr).also { server!!.cancelClient(TestPrincipals.FULL.clientId) }
        }
        val s = McpHttpServer(core, revoking, FixedClock(), emptyList())
        server = s
        s.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        val port = (s.state() as ServerState.Running).port
        val body = send(port, tap, "application/json").use { it.readJson() }
        assertTrue("-32800" in body, body)
        assertTrue(core.calls.isEmpty())
    }

    @Test
    fun `request ids longer than 128 characters are refused and never reach the core (review M-3)`() = runBlocking {
        val port = start(McpOptions())
        core.replyGolden("tap", "ok_by_index")
        val http = HttpClient(CIO)
        suspend fun call(id: String) = http.post("http://127.0.0.1:$port/mcp") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer full")
            setBody("""{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":$tap}""")
        }
        for (id in listOf("\"" + "a".repeat(129) + "\"", "1".repeat(129))) {
            val r = call(id)
            assertEquals(400, r.status.value)
            assertTrue("-32600" in r.bodyAsText(), r.bodyAsText())
        }
        assertTrue(core.calls.isEmpty(), "refused calls must not reach the core")
        assertEquals(200, call("\"" + "a".repeat(128) + "\"").status.value)
        assertEquals(1, core.calls.size)
        // 긴 requestId의 취소 알림은 202로 받고 무시한다
        val cancel = http.post("http://127.0.0.1:$port/mcp") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer full")
            setBody("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":"${"b".repeat(129)}"}}""")
        }
        assertEquals(202, cancel.status.value)
        http.close()
    }

    @Test
    fun `a cancel for an over-long id is not remembered (review M-3)`() {
        val inflight = Inflight(FixedClock())
        val long = kotlinx.serialization.json.JsonPrimitive("b".repeat(129))
        val ok = kotlinx.serialization.json.JsonPrimitive("b".repeat(128))
        inflight.cancel(TestPrincipals.FULL, long)
        inflight.cancel(TestPrincipals.FULL, ok)   // 먼저 온 취소는 30초 기억한다
        assertTrue(!inflight.reserve(TestPrincipals.FULL, long)!!.cancelled)
        assertTrue(inflight.reserve(TestPrincipals.FULL, ok)!!.cancelled)
    }
}
