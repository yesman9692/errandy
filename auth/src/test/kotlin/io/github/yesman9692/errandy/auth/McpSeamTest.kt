package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.mcp.McpHttpServer
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 진짜 `:mcp`에 `oauthRoutes`를 끼워(:app이 할 그대로) 처음 401부터 `tools/list`까지(V-AC-080의 :auth 몫). */
class McpSeamTest {

    @Test fun claudeCodeFlowFrom401ToToolsList() = testApplication {
        val o = OAuthRig()
        val server = McpHttpServer(FakeSafetyCore(), o.rig.auth, o.rig.clock, listOf({ oauthRoutes(o.rig.deps) }))
        application { server.install(this, ServerConfig("127.0.0.1", 0, BASE, emptySet())) }
        // 통로를 거친 요청처럼 Host = 공개 주소(:mcp가 모든 경로에서 본다)
        val client = createClient {
            followRedirects = false
            defaultRequest { header("Host", "phone.test") }
        }
        val flow = Flow(client, o)

        suspend fun rpc(token: String?, method: String): HttpResponse = flow.client.post("/mcp") {
            if (token != null) header("Authorization", "Bearer $token")
            header("Accept", "application/json, text/event-stream")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"$method","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""")
        }

        // ① 401 → 머리말이 가리키는 메타데이터
        val denied = rpc(null, "initialize")
        assertEquals(HttpStatusCode.Unauthorized, denied.status)
        val metadata = Regex("resource_metadata=\"$BASE([^\"]+)\"").find(denied.headers["WWW-Authenticate"]!!)!!.groupValues[1]
        assertTrue("\"resource\":\"$BASE/mcp\"" in flow.client.get(metadata).bodyAsText())
        assertEquals(HttpStatusCode.OK, flow.client.get("/.well-known/oauth-authorization-server").status)

        // ② Claude Code의 CIMD 문서 + 임의 포트 루프백 콜백으로 인가
        o.rig.auth.open()
        flow.clientId = OAuthClients.CLAUDE_CODE_ID
        flow.redirectUri = "http://localhost:3118/callback"
        val (access, refresh) = flow.connect()

        // ③ 그 토큰으로 MCP
        assertEquals(HttpStatusCode.OK, rpc(access, "initialize").status)
        assertTrue("phone_status" in rpc(access, "tools/list").bodyAsText())

        // ④ 갱신하고, 끊으면 다시 401
        val renewed = flow.refresh(refresh).second.str("access_token")
        assertEquals(HttpStatusCode.OK, rpc(renewed, "tools/list").status)
        o.rig.auth.revokeAll()
        assertEquals(HttpStatusCode.Unauthorized, rpc(renewed, "tools/list").status)
    }
}
