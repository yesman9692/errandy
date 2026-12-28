package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Ktor 위에서 :auth만. `/mcp`는 `McpHttpServer.gate`가 인증을 쓰는 모양을 그대로 흉내 낸 시험용 경로다
 * (진짜 :mcp와의 종단 시험은 M6, V-AC-080).
 */
class KtorTest {

    private fun app(rig: Rig, test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            routing {
                oauthRoutes(rig.deps)
                post("/mcp") {
                    when (val a = rig.auth.authenticate(call.request.header("Authorization"), call.request.origin.remoteAddress)) {
                        is AuthResult.Ok -> call.respondText(a.principal.clientId.value)
                        is AuthResult.Denied -> {
                            a.wwwAuthenticate?.let { call.response.header("WWW-Authenticate", it) }
                            call.respondText("", status = HttpStatusCode.fromValue(a.httpStatus))
                        }
                    }
                }
            }
        }
        test()
    }

    // ── V-FR-003 ──

    @Test fun unauthenticatedGets401EvenFromTheSamePhone() = app(Rig()) {
        val r = client.post("/mcp")
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertEquals("Bearer", r.headers["WWW-Authenticate"])
    }

    @Test fun httpsPublicUrlAddsResourceMetadata() = app(Rig(publicUrl = "https://phone.example.test/")) {
        assertEquals(
            "Bearer resource_metadata=\"https://phone.example.test/.well-known/oauth-protected-resource\"",
            client.post("/mcp").headers["WWW-Authenticate"],
        )
    }

    @Test fun nonHttpsOrOddPublicUrlIsNotAdvertised() {
        for (url in listOf("http://192.168.0.10:8765", "https://a.test/\"x", "https://a.test/\r\nX: 1", "https://u@a.test", "https://", "junk")) {
            app(Rig(publicUrl = url)) { assertEquals("Bearer", client.post("/mcp").headers["WWW-Authenticate"], url) }
        }
    }

    @Test fun issuedTokenWorksAndStopsAfterRevoke() {
        val rig = Rig()
        val issued = rig.issue()
        val token = String(issued.plaintext)
        app(rig) {
            val ok = client.post("/mcp") { header("Authorization", "Bearer $token") }
            assertEquals(HttpStatusCode.OK, ok.status)
            assertEquals(issued.clientId.value, ok.bodyAsText())
            rig.auth.revoke(issued.clientId)
            assertEquals(HttpStatusCode.Unauthorized, client.post("/mcp") { header("Authorization", "Bearer $token") }.status)
        }
    }

    // ── V-AC-038: 전달 머리말은 판단에 쓰지 않는다 ──

    @Test fun forwardedHeadersChangeNothing() {
        val rig = Rig()
        val token = String(rig.issue().plaintext)
        app(rig) {
            val statuses = (1..33).map { n ->
                client.post("/mcp") {
                    header("Authorization", "Bearer nope")
                    header("X-Forwarded-For", "203.0.113.$n")
                    header("CF-Connecting-IP", "198.51.100.$n")
                    header("Forwarded", "for=192.0.2.$n")
                }.status.value
            }
            assertEquals(List(30) { 401 } + List(3) { 429 }, statuses)
            assertEquals(HttpStatusCode.OK, client.post("/mcp") {
                header("Authorization", "Bearer $token")
                header("X-Forwarded-For", "203.0.113.1")
            }.status)
        }
    }
}
