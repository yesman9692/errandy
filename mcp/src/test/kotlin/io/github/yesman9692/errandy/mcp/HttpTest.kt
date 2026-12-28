package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.testing.FakeAuthenticator
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStatelessStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** HTTP 껍데기: V-AC-015(Host·Origin)·V-AC-016(401)·C-15(판 내려오기)·V-FR-014(주체는 인증 층만). */
class HttpTest {
    private val core = FakeSafetyCore()
    private val auth = FakeAuthenticator(mapOf("full" to TestPrincipals.FULL, "ro" to TestPrincipals.READ_ONLY))
    private val cfg = ServerConfig("127.0.0.1", 8765, "https://phone.example.test", setOf("https://claude.ai"))
    private val fakeRoute: Route.() -> Unit = { get("/.well-known/oauth-protected-resource") { call.respondText("{}") } }
    private val server = McpHttpServer(core, auth, FixedClock(), listOf(fakeRoute))

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { server.install(this, cfg) }
        block()
    }

    private suspend fun HttpClient.mcp(body: String, token: String? = "full", host: String = "127.0.0.1:8765",
                                       extra: Map<String, String> = emptyMap(), ctype: ContentType = ContentType.Application.Json): HttpResponse =
        post("/mcp") {
            header(HttpHeaders.Host, host)
            contentType(ctype)
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
            extra.forEach { (k, v) -> header(k, v) }
            setBody(body)
        }

    private fun json(r: String) = Json.parseToJsonElement(r).jsonObject
    private val listBody = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""

    @Test
    fun `host check on every path (V-AC-015)`() = app {
        assertEquals(200, client.mcp(listBody, host = "127.0.0.1:8765").status.value)
        assertEquals(200, client.mcp(listBody, host = "localhost:8765").status.value)      // 루프백 묶음
        assertEquals(200, client.mcp(listBody, host = "127.0.0.1:18765").status.value)     // 포트 잇기 — 포트는 보지 않음
        assertEquals(200, client.mcp(listBody, host = "phone.example.test").status.value)  // 공개 주소(터널)
        assertEquals(200, client.mcp(listBody, host = "PHONE.example.test.").status.value)
        for (bad in listOf("evil.example", "phone.example.test.evil.example", "192.168.0.5:8765", "127.0.0.1.nip.io")) {
            val r = client.mcp(listBody, host = bad)
            assertEquals(403, r.status.value, bad)
            assertEquals("""{"error":"forbidden_host"}""", r.bodyAsText())
        }
        // :auth 경로에도 같은 검사(인증은 없음)
        assertEquals(200, client.get("/.well-known/oauth-protected-resource") { header(HttpHeaders.Host, "phone.example.test") }.status.value)
        assertEquals(403, client.get("/.well-known/oauth-protected-resource") { header(HttpHeaders.Host, "evil.example") }.status.value)
        assertEquals(403, client.get("/nothing") { header(HttpHeaders.Host, "evil.example") }.status.value)
    }

    @Test
    fun `host guard rules`() {
        val wifi = HostGuard(ServerConfig("192.168.0.5", 8765, null, emptySet()))
        assertTrue(wifi.allowed("192.168.0.5:8765"))
        assertTrue(!wifi.allowed("localhost:8765"))
        assertTrue(!wifi.allowed(null))
        val any = HostGuard(ServerConfig("0.0.0.0", 8765, null, emptySet()))
        assertTrue(any.allowed("10.0.0.7:8765") && any.allowed("[fe80::1]:8765") && any.allowed("localhost"))
        assertTrue(!any.allowed("attacker.example"))
        val v6 = HostGuard(ServerConfig("::1", 8765, null, emptySet()))
        assertTrue(v6.allowed("[::1]:8765") && v6.allowed("localhost:8765"))
    }

    @Test
    fun `origin check on mcp only (V-AC-015)`() = app {
        assertEquals(200, client.mcp(listBody, extra = mapOf("Origin" to "https://claude.ai")).status.value)
        assertEquals(200, client.mcp(listBody, extra = mapOf("Origin" to "https://CLAUDE.ai:443")).status.value)
        for (bad in listOf("https://evil.example", "null", "http://claude.ai", "https://claude.ai.evil.example", "https://claude.ai:8443")) {
            val r = client.mcp(listBody, extra = mapOf("Origin" to bad))
            assertEquals(403, r.status.value, bad)
            assertEquals("""{"error":"forbidden_origin"}""", r.bodyAsText())
        }
        assertTrue(core.calls.isEmpty())
    }

    @Test
    fun `unauthenticated is 401 with WWW-Authenticate from the auth layer (V-AC-016)`() = app {
        for (t in listOf(null, "wrong")) {
            val r = client.mcp(listBody, token = t)
            assertEquals(401, r.status.value)
            assertEquals(auth.wwwAuthenticate, r.headers[HttpHeaders.WWWAuthenticate])
        }
        auth.forced = AuthResult.Denied(429, null)
        assertEquals(429, client.mcp(listBody).status.value)
        auth.forced = null
        // Host 거부가 인증보다 먼저: 거부된 Host는 인증 층에 닿지 않는다
        val before = auth.seen.size
        client.mcp(listBody, host = "evil.example")
        assertEquals(before, auth.seen.size)
    }

    @Test
    fun `GET and DELETE on mcp check origin and auth before 405`() = app {
        assertEquals(401, client.get("/mcp") { header(HttpHeaders.Host, "127.0.0.1") }.status.value)
        assertEquals(401, client.delete("/mcp") { header(HttpHeaders.Host, "127.0.0.1") }.status.value)
        assertEquals(403, client.get("/mcp") { header(HttpHeaders.Host, "127.0.0.1"); header(HttpHeaders.Origin, "https://evil.example"); header(HttpHeaders.Authorization, "Bearer full") }.status.value)
        val ok = client.get("/mcp") { header(HttpHeaders.Host, "127.0.0.1"); header(HttpHeaders.Authorization, "Bearer full") }
        assertEquals(405, ok.status.value)
        assertEquals("POST", ok.headers[HttpHeaders.Allow])
        assertEquals(405, client.delete("/mcp") { header(HttpHeaders.Host, "127.0.0.1"); header(HttpHeaders.Authorization, "Bearer full") }.status.value)
    }

    @Test
    fun `status carries server and channel info supplied by the app`() {
        val s = McpHttpServer(core, auth, FixedClock(), emptyList(), McpOptions(statusExtra = {
            """{"channel":"ngrok","usage_warn":true,"client":"spoof","pending_tickets":["x"]}"""
        }))
        testApplication {
            application { s.install(this, cfg) }
            val t = json(client.mcp("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_status"}}""").bodyAsText())["result"]!!
                .jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertTrue(t.contains(""""channel":"ngrok"""") && t.contains(""""usage_warn":true"""))
            assertTrue(t.contains(""""client":"시험 PC"""") && !t.contains("spoof") && !t.contains("pending_tickets"))
        }
        // 객체가 아닌 글은 무시
        val s2 = McpHttpServer(core, auth, FixedClock(), emptyList(), McpOptions(statusExtra = { "not json" }))
        testApplication {
            application { s2.install(this, cfg) }
            assertTrue(client.mcp("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_status"}}""").bodyAsText().contains("시험 PC"))
        }
    }

    @Test
    fun `JSON-RPC shape checks (review L-2)`() = app {
        for (bad in listOf("{}", """{"id":1,"method":"ping"}""", """{"jsonrpc":"1.0","id":1,"method":"ping"}""",
            """{"jsonrpc":"2.0","id":null,"method":"ping"}""", """{"jsonrpc":"2.0","id":true,"method":"ping"}""",
            """{"jsonrpc":"2.0","id":1,"method":5}""", """{"jsonrpc":"2.0","id":{"a":1},"method":"ping"}""")) {
            val r = client.mcp(bad)
            assertEquals(400, r.status.value, bad)
            assertEquals(-32600, json(r.bodyAsText())["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt(), bad)
        }
        // 클라이언트의 응답은 202
        assertEquals(202, client.mcp("""{"jsonrpc":"2.0","id":3,"result":{}}""").status.value)
        assertEquals(202, client.mcp("""{"jsonrpc":"2.0","id":3,"error":{"code":1,"message":"x"}}""").status.value)
        assertEquals(200, client.mcp("""{"jsonrpc":"2.0","id":"s","method":"ping"}""").status.value)
    }

    @Test
    fun `transport basics`() = app {
        assertEquals(405, client.get("/mcp") { header(HttpHeaders.Host, "127.0.0.1"); header(HttpHeaders.Authorization, "Bearer full") }.status.value)
        assertEquals(415, client.mcp(listBody, ctype = ContentType.Text.Plain).status.value)
        val parse = client.mcp("{not json")
        assertEquals(400, parse.status.value)
        assertEquals(-32700, json(parse.bodyAsText())["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(400, client.mcp("[$listBody]").status.value)
        assertEquals(202, client.mcp("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").status.value)
        assertEquals(202, client.mcp("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":3}}""").status.value)
        val ping = json(client.mcp("""{"jsonrpc":"2.0","id":"p","method":"ping"}""").bodyAsText())
        assertEquals(JsonObject(emptyMap()), ping["result"])
        val big = client.mcp("""{"jsonrpc":"2.0","id":1,"method":"ping","params":{"x":"${"a".repeat(600_000)}"}}""")
        assertEquals(413, big.status.value)
    }

    @Test
    fun `initialize negotiates and carries instructions`() = app {
        fun init(v: String) = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"$v","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        for ((asked, got) in listOf("2025-06-18" to "2025-06-18", "2025-11-25" to "2025-11-25", "2026-07-28" to "2025-11-25", "1999-01-01" to "2025-11-25")) {
            val r = json(client.mcp(init(asked)).bodyAsText())["result"]!!.jsonObject
            assertEquals(got, r["protocolVersion"]!!.jsonPrimitive.content, asked)
            assertEquals(Texts.INSTRUCTIONS, r["instructions"]!!.jsonPrimitive.content)
            assertEquals("errandy", r["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        }
    }

    /**
     * C-15: 모르는 판 머리말·server/discover에 SDK 0.16.0과 똑같이 답한다 — 그 꼴이 Claude Code를 아는 판으로 내려오게 했다(M0).
     * 같은 요청을 SDK 서버에도 보내 상태 코드와 JSON 본문을 비교한다.
     */
    @Test
    fun `protocol version step-down matches SDK 0_16_0 (C-15)`() {
        val probes = listOf(
            Triple("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", "2026-07-28", "hdr-list"),
            Triple("""{"jsonrpc":"2.0","id":2,"method":"server/discover","params":{}}""", "2026-07-28", "hdr-discover"),
            Triple("""{"jsonrpc":"2.0","id":3,"method":"server/discover","params":{}}""", null, "discover"),
            Triple("""{"jsonrpc":"2.0","id":4,"method":"initialize","params":{"protocolVersion":"2026-07-28","capabilities":{},"clientInfo":{"name":"x","version":"1"}}}""", null, "init"),
            Triple("""{"jsonrpc":"2.0","id":5,"method":"server/discover","params":{}}""", "2025-11-25", "known-discover"),
            Triple("""{"jsonrpc":"2.0","id":6,"method":"initialize","params":{"protocolVersion":"2026-07-28","capabilities":{},"clientInfo":{"name":"x","version":"1"}}}""", "2026-07-28", "hdr-init"),
            Triple("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", "2026-07-28", "hdr-notification"),
            Triple("""{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"phone_finish","arguments":{}}}""", "2026-07-28", "hdr-call"),
        )
        val sdk = mutableMapOf<String, Pair<Int, JsonObject>>()
        testApplication {
            application {
                mcpStatelessStreamableHttp(path = "/mcp", enableDnsRebindingProtection = false) {
                    Server(Implementation("probe", "0"), ServerOptions(ServerCapabilities(tools = ServerCapabilities.Tools(false))))
                }
            }
            for ((body, ver, label) in probes) {
                val r = client.mcp(body, extra = if (ver != null) mapOf("Mcp-Protocol-Version" to ver) else emptyMap())
                val t = r.bodyAsText()
                println("SDK $label -> ${r.status.value} $t")
                sdk[label] = r.status.value to (if (t.isBlank()) JsonObject(emptyMap()) else json(t))
            }
        }
        app {
            for ((body, ver, label) in probes) {
                val r = client.mcp(body, extra = if (ver != null) mapOf("Mcp-Protocol-Version" to ver) else emptyMap())
                val t = r.bodyAsText()
                val ours = if (t.isBlank()) JsonObject(emptyMap()) else json(t)
                val (st, theirs) = sdk.getValue(label)
                assertEquals(st, r.status.value, label)
                if (label == "init") {
                    assertEquals(theirs["result"]!!.jsonObject["protocolVersion"], ours["result"]!!.jsonObject["protocolVersion"], label)
                } else {
                    assertEquals(theirs, ours, label)
                }
            }
        }
        assertEquals(Protocol.SUPPORTED, io.modelcontextprotocol.kotlin.sdk.types.SUPPORTED_PROTOCOL_VERSIONS)
        assertEquals(Protocol.LATEST, io.modelcontextprotocol.kotlin.sdk.types.LATEST_PROTOCOL_VERSION)
    }

    @Test
    fun `tools list follows the connection's scopes`() = app {
        fun names(b: String) = json(b)["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(17, names(client.mcp(listBody, token = "full").bodyAsText()).size)
        assertEquals(11, names(client.mcp(listBody, token = "ro").bodyAsText()).size)
    }

    @Test
    fun `principal comes only from the auth layer (V-FR-014)`() = app {
        val r = client.mcp("""{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"phone_finish","arguments":{},"_meta":{"principal":"client-oauth"}}}""",
            token = "ro", extra = mapOf("X-Client-Id" to "client-full"))
        assertEquals(200, r.status.value)
        val call = core.calls.single()
        assertEquals(ClientId("client-read"), call.principal.clientId)
        assertEquals(InternalCommands.FINISH, call.command)
        assertEquals("{}", call.argsJson)
    }

    @Test
    fun `tools call round trip with golden result`() = app {
        core.replyGolden("tap", "marker_ambiguous_selector")
        val r = json(client.mcp("""{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"phone_tap","arguments":{"text":"예시 단추","does":"none"}}}""").bodyAsText())
        val res = r["result"]!!.jsonObject
        assertEquals("true", res["isError"]!!.jsonPrimitive.content)
        assertTrue(res["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content.startsWith("ambiguous_selector:"))
        assertEquals("""{"text":"예시 단추","does":"none"}""", core.calls.single().argsJson)
        // 모르는 도구는 JSON-RPC 오류
        val u = json(client.mcp("""{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"phone_pair_start"}}""").bodyAsText())
        assertEquals(-32602, u["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        // 다른 메서드는 SDK와 같은 문장
        val m = json(client.mcp("""{"jsonrpc":"2.0","id":11,"method":"resources/list"}""").bodyAsText())
        assertEquals("Server does not support resources/list", m["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun `status answers even while the core is stopped and adds the connection`() = app {
        core.replyGolden("tap", "err_bad_args_no_index")
        core.statusJson = """{"stopped":true,"paused":false}"""
        val r = json(client.mcp("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_status"}}""", token = "ro").bodyAsText())
        val t = r["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(t.contains(""""stopped":true"""))
        assertTrue(t.contains(""""client":"보기만 기기""""))
        assertTrue(t.contains(""""scopes":["read"]"""))
        assertTrue(core.calls.isEmpty(), "status does not go through SafetyCore.call")
    }

    @Test
    fun `access log has client, tool and outcome only (V-FR-023)`() {
        val log = mutableListOf<AccessEntry>()
        val s = McpHttpServer(core, auth, FixedClock(1234), emptyList(), McpOptions(accessLog = { log += it }))
        testApplication {
            application { s.install(this, cfg) }
            client.mcp("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_tap","arguments":{"index":1,"risk":"low"}}}""")
            client.mcp("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_finish"}}""")
        }
        assertEquals(listOf(AccessEntry(1234, "client-full", "phone_tap", "bad_args"), AccessEntry(1234, "client-full", "phone_finish", "ok")), log)
    }

    @Suppress("unused")
    private fun Application.unused() = Unit

    /** V-FR-023 ②: Host·Origin 거절은 한 건씩이 아니라 (분, 상태, 경로)별 한 줄 — 분이 바뀔 때 넘긴다. 401은 :auth 몫이라 세지 않는다. */
    @Test
    fun `host and origin rejections are logged once per minute with a count`() {
        val clock = FixedClock(1_765_000_020_000L)   // 분 시작 1_765_000_020_000 - 20_000
        val minute = RejectCounter.minuteOf(clock.now)
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        val s = McpHttpServer(core, auth, clock, listOf(fakeRoute), McpOptions(rejectLog = { m, st, path, n -> lines += "$m $st $path $n" }))
        testApplication {
            application { s.install(this, cfg) }
            repeat(5) { client.mcp(listBody, host = "evil.example") }
            repeat(3) { client.mcp(listBody, extra = mapOf("Origin" to "https://evil.example")) }
            repeat(2) { client.get("/oauth/authorize") { header(HttpHeaders.Host, "evil.example") } }
            client.get("/x/<script>?a=1") { header(HttpHeaders.Host, "evil.example") }
            client.mcp(listBody, token = "wrong")                  // 401 — 세지 않음
            client.mcp(listBody)                                   // 통과 — 세지 않음
            assertTrue(lines.isEmpty(), "nothing is written while the minute lasts")
            clock.advance(60_000)
            client.mcp(listBody, host = "evil.example")            // 새 분의 첫 거절이 지난 분을 넘긴다
        }
        assertEquals(
            setOf("${minute} 403 /mcp 8", "${minute} 403 /oauth/authorize 2", "${minute} 403 other 1"),
            lines.toSet(),
        )
        assertEquals(3, lines.size)
    }

    @Test
    fun `reject counter ticks, flushes on stop, caps keys and narrows paths`() {
        val clock = FixedClock(0)
        val lines = mutableListOf<String>()
        val c = RejectCounter(clock, { m, st, p, n -> lines += "$m $st $p $n" }, maxKeys = 2)
        c.record(403, "/mcp"); c.record(403, "/.well-known/oauth-protected-resource"); c.record(403, "/oauth/token"); c.record(400, "/mcp")
        c.tick()
        assertTrue(lines.isEmpty())
        clock.advance(60_000)
        c.tick()
        assertEquals(listOf("${0L} 403 /mcp 1", "${0L} 403 /.well-known/oauth-protected-resource 1",
            "${0L} 403 other 1", "${0L} 400 other 1"), lines)
        lines.clear()
        c.record(403, "/mcp")
        c.flushAll()
        assertEquals(listOf("${60_000L} 403 /mcp 1"), lines)
        assertEquals("other", RejectCounter.normalizePath("/oauth/Token"))
        assertEquals("other", RejectCounter.normalizePath("/.well-known/" + "a".repeat(41)))
        assertEquals("/oauth/authorize", RejectCounter.normalizePath("/oauth/authorize/extra"))
        assertEquals(40_000L, FixedClock(20_000).let { RejectCounter(it, { _, _, _, _ -> }).msToNextMinute() })
    }
}
