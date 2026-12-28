package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.testing.FakeAuthenticator
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * V-AC-018 / V-FR-020: 긴 호출. 시간을 1/100로 줄여 돌린다(진행 알림 간격 100ms = 실제 10초, 1,300ms 대기 = 실제 130초).
 * 실제 시간·실제 소켓 시험은 [SocketTest].
 */
class LongCallTest {
    private val core = FakeSafetyCore()
    private val auth = FakeAuthenticator(mapOf("full" to TestPrincipals.FULL, "other" to TestPrincipals.OAUTH))
    private val opts = McpOptions(progressIntervalMs = 100, ticketAfterMs = 400, ticketPollWaitMs = 3_000)
    private val cfg = ServerConfig("127.0.0.1", 8765, null, emptySet())

    private fun app(o: McpOptions = opts, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        val s = McpHttpServer(core, auth, FixedClock(), emptyList(), o)
        application { s.install(this, cfg) }
        block()
    }

    /** 코어 호출이 취소됐는지(안전 코어가 승인 창을 닫았다는 뜻 — 취소 규칙). */
    @Volatile private var coreCancelled = false

    init {
        core.replyGolden("tap", "ok_by_index")
        core.beforeReply = {   // 사람 승인을 130 "초" 기다리는 흉내
            if (it.command == InternalCommands.TAP) {
                try { delay(1_300) } catch (e: kotlinx.coroutines.CancellationException) { coreCancelled = true; throw e }
            }
        }
    }

    private suspend fun HttpClient.notify(body: String, who: String = "full") = post("/mcp") {
        header(HttpHeaders.Host, "127.0.0.1")
        contentType(ContentType.Application.Json)
        header(HttpHeaders.Authorization, "Bearer $who")
        setBody(body)
    }

    private fun cancelBody(id: Int) = """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":$id,"reason":"user"}}"""

    private suspend fun HttpClient.call(id: Int, tool: String, args: String, token: String? = null, sse: Boolean = true, who: String = "full"): HttpResponse =
        post("/mcp") {
            header(HttpHeaders.Host, "127.0.0.1")
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, if (sse) "application/json, text/event-stream" else "application/json")
            header(HttpHeaders.Authorization, "Bearer $who")
            val meta = if (token != null) ""","_meta":{"progressToken":"$token"}""" else ""
            setBody("""{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$tool","arguments":$args$meta}}""")
        }

    private fun events(body: String): List<JsonObject> =
        body.split("\n\n").filter { it.isNotBlank() }.map { ev ->
            val lines = ev.lines()
            assertEquals("event: message", lines[0])
            Json.parseToJsonElement(lines[1].removePrefix("data: ")).jsonObject
        }

    private fun resultText(r: JsonObject) = r["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    @Test
    fun `long call streams progress every interval then the result (V-AC-018, SSE)`() = app {
        val r = client.call(21, "phone_tap", """{"index":12,"does":"none"}""", token = "pt-1")
        assertEquals(ContentType.Text.EventStream, r.contentType()?.withoutParameters())
        assertEquals("no-cache", r.headers[HttpHeaders.CacheControl])
        val ev = events(r.bodyAsText())
        val progress = ev.dropLast(1)
        assertTrue(progress.size >= 8, "progress events: ${progress.size}")
        progress.forEachIndexed { i, p ->
            assertEquals("notifications/progress", p["method"]!!.jsonPrimitive.content)
            val params = p["params"]!!.jsonObject
            assertEquals("pt-1", params["progressToken"]!!.jsonPrimitive.content)
            assertEquals(i + 1, params["progress"]!!.jsonPrimitive.content.toInt())
            assertEquals("Waiting for the user on the phone", params["message"]!!.jsonPrimitive.content)
        }
        val last = ev.last()
        assertEquals(21, last["id"]!!.jsonPrimitive.content.toInt())
        assertTrue(last["result"]!!.jsonObject["isError"] == null)
        assertEquals("""{"done":true,"changed":true}""", resultText(last).let { Json.parseToJsonElement(it).toString() })
    }

    @Test
    fun `short call answers plain JSON even when SSE is possible`() = app {
        val r = client.call(1, "phone_finish", "{}", token = "pt-2")
        assertEquals(ContentType.Application.Json, r.contentType()?.withoutParameters())
        val res = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertTrue(res["result"]!!.jsonObject["isError"] == null && resultText(res).startsWith("{"))
    }

    @Test
    fun `no progressToken falls back to a ticket bound to the connection (V-FR-020 fallback)`() = app {
        val r = client.call(2, "phone_tap", """{"index":12,"does":"none"}""", token = null)
        assertEquals(ContentType.Application.Json, r.contentType()?.withoutParameters())
        val pending = Json.parseToJsonElement(resultText(Json.parseToJsonElement(r.bodyAsText()).jsonObject)).jsonObject
        assertEquals("true", pending["pending"]!!.jsonPrimitive.content)
        val ticket = pending["ticket"]!!.jsonPrimitive.content
        // 다른 연결 기기는 같은 번호로 결과를 받지 못한다
        val other = resultText(Json.parseToJsonElement(client.call(3, "phone_status", """{"ticket":"$ticket"}""", who = "other").bodyAsText()).jsonObject)
        assertTrue(other.startsWith("ticket_not_found:"), other)
        // 주인은 받는다(결과가 날 때까지 기다려 줌)
        val got = resultText(Json.parseToJsonElement(client.call(4, "phone_status", """{"ticket":"$ticket"}""").bodyAsText()).jsonObject)
        assertEquals("""{"done":true,"changed":true}""", Json.parseToJsonElement(got).toString())
        // 한 번 받으면 끝
        val again = resultText(Json.parseToJsonElement(client.call(5, "phone_status", """{"ticket":"$ticket"}""").bodyAsText()).jsonObject)
        assertTrue(again.startsWith("ticket_not_found:"))
    }

    @Test
    fun `client without SSE gets a ticket too, and polling before the end says pending again`() =
        app(opts.copy(ticketPollWaitMs = 100)) {
            val r = client.call(6, "phone_tap", """{"index":12,"does":"none"}""", token = "pt-3", sse = false)
            assertEquals(ContentType.Application.Json, r.contentType()?.withoutParameters())
            val ticket = Json.parseToJsonElement(resultText(Json.parseToJsonElement(r.bodyAsText()).jsonObject)).jsonObject["ticket"]!!.jsonPrimitive.content
            val p2 = Json.parseToJsonElement(resultText(Json.parseToJsonElement(client.call(7, "phone_status", """{"ticket":"$ticket"}""").bodyAsText()).jsonObject)).jsonObject
            assertEquals(ticket, p2["ticket"]!!.jsonPrimitive.content)
            var done: String? = null
            repeat(40) {
                if (done == null) {
                    val t = resultText(Json.parseToJsonElement(client.call(8, "phone_status", """{"ticket":"$ticket"}""").bodyAsText()).jsonObject)
                    if (!t.contains("\"pending\"")) done = t
                }
            }
            assertEquals("""{"done":true,"changed":true}""", Json.parseToJsonElement(done!!).toString())
        }

    @Test
    fun `wait_text runs wait then read as one long call`() = app {
        core.beforeReply = { if (it.command == InternalCommands.WAIT) delay(300) }
        val r = client.call(9, "phone_screen", """{"wait_text":"예시"}""", token = "pt-4")
        val ev = events(r.bodyAsText())
        assertTrue(ev.size >= 2)
        assertEquals(listOf(InternalCommands.WAIT, InternalCommands.READ_SCREEN), core.calls.map { it.command })
        assertTrue(resultText(ev.last()).contains("\"wait\""))
    }

    @Test
    fun `notifications cancelled from the same connection cancels a streaming call (review M-1)`() {
        val log = java.util.concurrent.CopyOnWriteArrayList<AccessEntry>()
        app(opts.copy(accessLog = { log += it })) {
            val running = kotlinx.coroutines.coroutineScope {
                val call = async { client.call(31, "phone_tap", """{"index":12,"does":"none"}""", token = "pt-c") }
                delay(300)   // SSE로 바뀐 뒤
                // 다른 연결 기기의 취소는 무시
                assertEquals(202, client.notify(cancelBody(31), who = "other").status.value)
                delay(150)
                assertTrue(!coreCancelled)
                assertEquals(202, client.notify(cancelBody(31)).status.value)
                call.await()
            }
            val ev = events(running.bodyAsText())
            assertTrue(ev.isNotEmpty() && ev.all { it["method"]?.jsonPrimitive?.content == "notifications/progress" }, "no result after cancel")
            assertTrue(coreCancelled, "the core call (approval window) must be cancelled")
            assertEquals("cancelled", log.single { it.tool == "phone_tap" }.outcome)
        }
    }

    @Test
    fun `cancel during the plain JSON wait answers request cancelled`() = app {
        val r = kotlinx.coroutines.coroutineScope {
            val call = async { client.call(32, "phone_tap", """{"index":12,"does":"none"}""") }
            delay(150)
            client.notify(cancelBody(32))
            call.await()
        }
        val o = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(-32800, o["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertTrue(coreCancelled)
    }

    @Test
    fun `a ticketed call is only cancelled explicitly, and status lists uncollected tickets (review M-2)`() = app {
        val r = client.call(33, "phone_tap", """{"index":12,"does":"none"}""")
        val ticket = Json.parseToJsonElement(resultText(Json.parseToJsonElement(r.bodyAsText()).jsonObject)).jsonObject["ticket"]!!.jsonPrimitive.content
        // 표 번호 없는 phone_status에 이 연결의 받지 않은 번호가 보인다(다른 연결 기기에는 안 보임)
        val st = resultText(Json.parseToJsonElement(client.call(34, "phone_status", "{}").bodyAsText()).jsonObject)
        assertTrue(st.contains(""""pending_tickets":["$ticket"]"""), st)
        val other = resultText(Json.parseToJsonElement(client.call(35, "phone_status", "{}", who = "other").bodyAsText()).jsonObject)
        assertTrue(!other.contains("pending_tickets"))
        // 같은 연결의 다른 호출이 busy면 detail에 번호가 붙는다
        core.reply(InternalCommands.FINISH, io.github.yesman9692.errandy.contracts.CoreResult.Err(io.github.yesman9692.errandy.contracts.ErrorCodes.BUSY))
        val busy = resultText(Json.parseToJsonElement(client.call(36, "phone_finish", "{}").bodyAsText()).jsonObject)
        assertTrue(busy.startsWith("busy:") && busy.contains("phone_status ticket=$ticket"), busy)
        // 명시적 취소(원래 요청 id)
        assertTrue(!coreCancelled)
        client.notify(cancelBody(33))
        delay(100)
        assertTrue(coreCancelled)
        val got = resultText(Json.parseToJsonElement(client.call(37, "phone_status", """{"ticket":"$ticket"}""").bodyAsText()).jsonObject)
        assertTrue(got.startsWith("ticket_not_found:"), got)
    }

    @Test
    fun `a collected ticket disappears from pending_tickets`() = app {
        val r = client.call(38, "phone_tap", """{"index":12,"does":"none"}""")
        val ticket = Json.parseToJsonElement(resultText(Json.parseToJsonElement(r.bodyAsText()).jsonObject)).jsonObject["ticket"]!!.jsonPrimitive.content
        client.call(39, "phone_status", """{"ticket":"$ticket"}""")
        val st = resultText(Json.parseToJsonElement(client.call(40, "phone_status", "{}").bodyAsText()).jsonObject)
        assertTrue(!st.contains("pending_tickets"), st)
    }

    @Test
    fun `a cancel that arrives before its request stops it before the core (review L-8)`() = app {
        client.notify(cancelBody(41))
        val r = Json.parseToJsonElement(client.call(41, "phone_tap", """{"index":12,"does":"none"}""", token = "pt-e").bodyAsText()).jsonObject
        assertEquals(-32800, r["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertTrue(core.calls.isEmpty(), "the core must not be reached")
        // 다른 연결 기기의 같은 id는 영향 없음
        client.notify(cancelBody(42), who = "other")
        val ok = Json.parseToJsonElement(client.call(42, "phone_finish", "{}").bodyAsText()).jsonObject
        assertTrue(ok["result"] != null)
    }

    @Test
    fun `cancel between reserve and start, in either order, cancels the job (review L-8)`() = kotlinx.coroutines.runBlocking {
        val inflight = Inflight(FixedClock())
        val id = kotlinx.serialization.json.JsonPrimitive(7)
        // 취소가 자리 잡기와 작업 붙이기 사이에 옴
        val s1 = inflight.reserve(TestPrincipals.FULL, id)!!
        assertTrue(inflight.cancel(TestPrincipals.FULL, id))
        val j1 = kotlinx.coroutines.CompletableDeferred<ToolOutput>()
        s1.attach(j1)
        assertTrue(j1.isCancelled)
        // 작업을 붙인 뒤 취소
        val s2 = inflight.reserve(TestPrincipals.FULL, kotlinx.serialization.json.JsonPrimitive(8))!!
        val j2 = kotlinx.coroutines.CompletableDeferred<ToolOutput>()
        s2.attach(j2)
        assertTrue(!j2.isCancelled)
        inflight.cancel(TestPrincipals.FULL, kotlinx.serialization.json.JsonPrimitive(8))
        assertTrue(j2.isCancelled)
        // 다른 주체의 취소는 자리를 건드리지 않는다
        val s3 = inflight.reserve(TestPrincipals.FULL, kotlinx.serialization.json.JsonPrimitive(9))!!
        val j3 = kotlinx.coroutines.CompletableDeferred<ToolOutput>()
        s3.attach(j3)
        inflight.cancel(TestPrincipals.OAUTH, kotlinx.serialization.json.JsonPrimitive(9))
        assertTrue(!j3.isCancelled)
        // 끝나면 자리가 비고, 붙이지 못한 자리는 release로 빈다
        j3.complete(ToolOutput.text("x"))
        inflight.reserve(TestPrincipals.FULL, kotlinx.serialization.json.JsonPrimitive(10))!!.release()
        assertEquals(0, inflight.size())
    }

    @Test
    fun `reusing the id of a running call is refused but other connections and later reuse are fine (review L-9)`() = app {
        val first = kotlinx.coroutines.coroutineScope {
            val a = async { client.call(43, "phone_tap", """{"index":12,"does":"none"}""", token = "pt-r") }
            delay(250)
            val dup = client.call(43, "phone_finish", "{}")
            assertEquals(400, dup.status.value)
            assertEquals(-32600, Json.parseToJsonElement(dup.bodyAsText()).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
            // 다른 연결 기기는 같은 id를 써도 된다
            assertEquals(200, client.call(43, "phone_finish", "{}", who = "other").status.value)
            a.await()
        }
        assertTrue(events(first.bodyAsText()).last()["result"] != null, "the first call is untouched")
        assertTrue(!coreCancelled)
        // 끝난 뒤에는 다시 쓸 수 있다
        assertEquals(200, client.call(43, "phone_finish", "{}").status.value)
    }
}
