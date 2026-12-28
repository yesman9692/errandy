package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.auth.AuthService
import io.github.yesman9692.errandy.auth.DeviceRegistry
import io.github.yesman9692.errandy.auth.OAuthDeps
import io.github.yesman9692.errandy.auth.TimedConnectWindow
import io.github.yesman9692.errandy.auth.oauthRoutes
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.PublicUrlProvider
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import io.github.yesman9692.errandy.contracts.testing.FakeTokenConfirmer
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.InMemoryActivityLog
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore
import io.github.yesman9692.errandy.mcp.AccessEntry
import io.github.yesman9692.errandy.mcp.McpHttpServer
import io.github.yesman9692.errandy.mcp.McpOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/** :app이 엮는 것과 같은 꼴(진짜 :mcp + 진짜 :auth + 가짜 안전 코어)을 실제 소켓으로. */
class AssembledServerTest {
    private val clock = FixedClock(1_800_000_000_000)
    private val activity = InMemoryActivityLog()
    private val texts = TestAuthTexts.ko
    private val confirmer = FakeTokenConfirmer(clock)
    private val registry = DeviceRegistry(InMemorySecretStore(), clock, activity, texts, confirmer)
    private val oauth = OAuthDeps(
        registry, FakeConsentPresenter(), TimedConnectWindow(clock), InMemorySecretStore(),
        PublicUrlProvider { null }, clock, activity, texts,
    )
    private val auth = AuthService(oauth)
    private val core = FakeSafetyCore()
    private val log = ArrayList<AccessEntry>()
    private val server = McpHttpServer(core, auth, clock, listOf({ oauthRoutes(oauth) }), McpOptions(accessLog = { log += it }))

    private fun post(port: Int, token: String?, body: String): Pair<Int, String> {
        val c = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "application/json, text/event-stream")
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return code to text
    }

    private val status = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_status","arguments":{}}}"""

    /** 터널 주소가 바뀌면 같은 포트에서 서버를 내렸다 다시 올린다 — 진짜 CIO 서버가 그 포트를 바로 다시 잡는지(M-2). */
    @Test fun theSamePortCanBeReusedRightAfterStop() = runBlocking {
        val issued = auth.issue("PC", setOf(Scope.READ), confirmer.mint("PC", setOf(Scope.READ)))
        val token = String(issued.plaintext)
        val port = java.net.ServerSocket(0).use { it.localPort }
        try {
            repeat(5) { round ->
                server.start(ServerConfig("127.0.0.1", port, "https://round-$round.example.test", emptySet()))
                assertEquals("round $round", ServerState.Running("127.0.0.1", port), server.state())
                assertEquals(200, post(port, token, status).first)      // 연결을 만든 뒤 내린다
                server.stop()
            }
        } finally {
            server.stop()
        }
    }

    /** M-1: 승인을 기다리는 호출이 있을 때 그 기기를 끊으면 호출이 취소된다(승인 창이 닫히고 실행되지 않음). */
    @Test fun revokingADeviceCancelsItsCallWaitingForApproval() = runBlocking {
        wireRevocation(auth, server, core)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val cancelled = kotlinx.coroutines.CompletableDeferred<Unit>()
        core.beforeReply = {
            try { entered.complete(Unit); kotlinx.coroutines.awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        server.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        try {
            val port = (server.state() as ServerState.Running).port
            val issued = auth.issue("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE), confirmer.mint("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE)))
            val token = String(issued.plaintext)
            val body = """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"phone_tap","arguments":{"text":"ok","does":"none"}}}"""
            val caller = java.util.concurrent.CompletableFuture.supplyAsync { post(port, token, body) }

            kotlinx.coroutines.withTimeout(5_000) { entered.await() }
            auth.revoke(issued.clientId)

            kotlinx.coroutines.withTimeout(2_000) { cancelled.await() }
            caller.get(5, java.util.concurrent.TimeUnit.SECONDS)          // 기다리던 요청도 돌아온다
            assertEquals(1, core.revokedClients.size)
        } finally {
            core.beforeReply = {}
            server.stop()
        }
    }

    @Test fun issuedTokenWorksUntilRevoked() = runBlocking {
        val revoked = ArrayList<String>()
        auth.addListener { if (it is ClientEvent.Revoked) { revoked += it.id.value; core.onClientRevoked(it.id) } }
        server.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        try {
            val port = (server.state() as ServerState.Running).port
            val issued = auth.issue("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE), confirmer.mint("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE)))
            val token = String(issued.plaintext)

            assertEquals(401, post(port, null, status).first)
            assertEquals(401, post(port, token + "x", status).first)
            val (code, body) = post(port, token, status)
            assertEquals(200, code)
            assertTrue(body, body.contains("connection"))
            assertEquals("phone_status", log.single().tool)

            auth.revoke(issued.clientId)
            assertEquals(listOf(issued.clientId.value), revoked)
            assertEquals(401, post(port, token, status).first)
        } finally {
            server.stop()
        }
    }

    /**
     * 넘겨주기 통합(H-FR-003·007·010·027): 진짜 :mcp + :auth + 가짜 안전 코어로 start → wait×3 → (사람이 누름) → done.
     * 진행 알림을 못 받는 평범한 클라이언트(JSON 한 번 응답)에서도 표 번호(pending) 없이 끝나고, 넘겨주기 중의 phone_tap은 handoff_pending이며,
     * waiting 응답은 접근 기록에 쓰지 않는다(done 한 줄만).
     */
    @Test fun handoffRoundTripEndsWithoutTicketAndLogsOnlyTheEnd() = runBlocking {
        val replies = java.util.ArrayDeque(listOf(
            io.github.yesman9692.errandy.contracts.CoreResult.Ok("""{"handoff":"waiting","left_s":900}"""),
            io.github.yesman9692.errandy.contracts.CoreResult.Ok("""{"handoff":"waiting","left_s":875}"""),
            io.github.yesman9692.errandy.contracts.CoreResult.Ok("""{"handoff":"waiting","left_s":850}"""),
            io.github.yesman9692.errandy.contracts.CoreResult.Ok("""{"handoff":"done","by":"user","took_s":31}"""),
        ))
        core.script(io.github.yesman9692.errandy.contracts.InternalCommands.HANDOFF) { replies.poll() }
        core.script(io.github.yesman9692.errandy.contracts.InternalCommands.TAP) { io.github.yesman9692.errandy.contracts.CoreResult.Err(io.github.yesman9692.errandy.contracts.ErrorCodes.HANDOFF_PENDING) }
        server.start(ServerConfig("127.0.0.1", 0, null, emptySet()))
        try {
            val port = (server.state() as ServerState.Running).port
            val token = String(auth.issue("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE), confirmer.mint("PC", setOf(Scope.READ, Scope.ACT, Scope.DIRECT_WRITE))).plaintext)
            fun call(id: Int, name: String, args: String) = post(port, token, """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$name","arguments":$args}}""")
            val bodies = ArrayList<String>()
            bodies += call(1, "phone_handoff", """{"reason":"blocked_app","ask":"받는 사람 확인 후 눌러 주세요"}""").also { assertEquals(200, it.first) }.second
            repeat(2) { bodies += call(2 + it, "phone_handoff", """{"action":"wait"}""").second }
            val tap = call(9, "phone_tap", """{"index":1,"does":"none"}""").second
            assertTrue(tap, tap.contains("handoff_pending") && tap.contains("phone_handoff action=wait"))
            bodies += call(5, "phone_handoff", """{"action":"wait"}""").second
            assertTrue(bodies[3], bodies[3].contains("done") && bodies[3].contains("took_s"))
            for (b in bodies) assertTrue("표 번호 없이: $b", !b.contains("ticket") && !b.contains("pending\":true"))
            assertTrue("ask 글이 코어까지 가지만 응답·기록에는 없다", bodies.none { it.contains("받는 사람") })
            val handoffLog = log.filter { it.tool == "phone_handoff" }
            assertEquals("waiting 3번은 기록하지 않고 끝 한 줄만", listOf("ok"), handoffLog.map { it.outcome })
            assertEquals("handoff_pending", log.single { it.tool == "phone_tap" }.outcome)
        } finally {
            server.stop()
        }
    }
}
