package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue

const val BASE = "https://phone.test"
const val CODE = "4821"
const val VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"   // RFC 7636 부록 B
const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"

/** claude.ai가 실제로 내는 문서의 꼴(2026-12-18 확인). */
const val CLAUDE_AI_DOC = """{"client_id":"https://claude.ai/oauth/mcp-oauth-client-metadata","client_name":"Claude",
 "client_uri":"https://claude.ai","redirect_uris":["https://claude.ai/api/mcp/auth_callback"],
 "grant_types":["authorization_code","refresh_token","urn:ietf:params:oauth:grant-type:jwt-bearer"],
 "response_types":["code"],"token_endpoint_auth_method":"none"}"""
const val CLAUDE_CODE_DOC = """{"client_id":"https://claude.ai/oauth/claude-code-client-metadata","client_name":"Claude Code",
 "client_uri":"https://claude.ai","redirect_uris":["http://localhost/callback","http://127.0.0.1/callback"],
 "grant_types":["authorization_code","refresh_token"],"response_types":["code"],"application_type":"native",
 "token_endpoint_auth_method":"none"}"""

/** 문서를 밖에서 가져오지 않는 가짜. */
class FakeFetcher : MetadataFetcher {
    val docs = HashMap<String, String>().apply {
        put(OAuthClients.CLAUDE_AI_ID, CLAUDE_AI_DOC)
        put(OAuthClients.CLAUDE_CODE_ID, CLAUDE_CODE_DOC)
    }
    val fetched = ArrayList<String>()
    override fun fetch(url: String): ByteArray? {
        fetched += url
        return docs[url]?.toByteArray()
    }
}

/** https 공개 주소가 있고 사람이 4자리를 맞게 넣는 한 벌. */
class OAuthRig(
    val rig: Rig = Rig(publicUrl = BASE, consent = FakeConsentPresenter.approveAll().apply { typedCode = CODE }),
) {
    val fetcher = FakeFetcher()
    internal val shared get() = rig.deps.shared

    init {
        shared.clients.fetcher = fetcher
        shared.flow.codeDigits = { CODE }
    }
}

class Flow(val client: HttpClient, val o: OAuthRig) {
    var clientId = OAuthClients.CLAUDE_AI_ID
    var redirectUri = Redirects.CLAUDE_CALLBACK

    fun authorizeUrl(vararg override: Pair<String, String?>): String {
        val params = linkedMapOf<String, String?>(
            "response_type" to "code", "client_id" to clientId, "redirect_uri" to redirectUri, "state" to "st-1",
            "code_challenge" to CHALLENGE, "code_challenge_method" to "S256", "resource" to "$BASE/mcp",
            "scope" to "phone offline_access",
        )
        override.forEach { (k, v) -> params[k] = v }
        return "/oauth/authorize?" + params.entries.filter { it.value != null }
            .joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
    }

    suspend fun start(tx: String): HttpResponse =
        client.submitForm("/oauth/authorize/start", parameters { append("tx", tx) })

    /** 인가 페이지 → 단추 → 승인까지 기다림. 마지막 `/wait` 응답. */
    suspend fun approve(vararg override: Pair<String, String?>): HttpResponse {
        val page = client.get(authorizeUrl(*override))
        val body = page.bodyAsText()
        assertEquals(HttpStatusCode.OK, page.status, body)
        val tx = Regex("name=\"tx\" value=\"([^\"]+)\"").find(body)?.groupValues?.get(1) ?: error("단추가 없음: $body")
        val started = start(tx)
        assertEquals(HttpStatusCode.SeeOther, started.status, started.bodyAsText())
        return waitFor(started.headers["Location"]!!)
    }

    suspend fun waitFor(path: String): HttpResponse {
        repeat(200) {
            val r = client.get(path)
            if (r.status != HttpStatusCode.OK || "http-equiv=\"refresh\"" !in r.bodyAsText()) return r
            delay(10)
        }
        error("승인 결과가 오지 않음")
    }

    suspend fun code(): String {
        val r = approve()
        assertEquals(HttpStatusCode.Found, r.status, r.bodyAsText())
        val location = r.headers["Location"]!!
        assertTrue(location.startsWith(redirectUri), location)
        val q = Url(location).parameters
        assertEquals("st-1", q["state"])
        assertEquals(BASE, q["iss"])
        return q["code"]!!
    }

    suspend fun token(vararg params: Pair<String, String>): Pair<Int, JsonObject> {
        val r = client.submitForm("/oauth/token", parameters { params.forEach { append(it.first, it.second) } })
        return r.status.value to Json.parseToJsonElement(r.bodyAsText()).jsonObject
    }

    suspend fun exchange(code: String, verifier: String = VERIFIER, id: String = clientId, redirect: String = redirectUri) = token(
        "grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier, "client_id" to id,
        "redirect_uri" to redirect, "resource" to "$BASE/mcp",
    )

    suspend fun refresh(token: String, id: String = clientId) =
        token("grant_type" to "refresh_token", "refresh_token" to token, "client_id" to id)

    /** 연결까지 한 번에: (접근, 갱신). */
    suspend fun connect(): Pair<String, String> {
        val (status, body) = exchange(code())
        assertEquals(200, status, body.toString())
        return body.str("access_token") to body.str("refresh_token")
    }

    suspend fun mcp(token: String): Int = client.post("/mcp") { header("Authorization", "Bearer $token") }.status.value

    suspend fun register(json: String): Pair<Int, JsonObject?> {
        val r = client.post("/oauth/register") {
            contentType(ContentType.Application.Json)
            setBody(json)
        }
        return r.status.value to runCatching { Json.parseToJsonElement(r.bodyAsText()).jsonObject }.getOrNull()
    }
}

fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

fun s256(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(Tokens.sha256(verifier.toByteArray()))

/** `oauthRoutes` + `McpHttpServer.gate`를 흉내 낸 `/mcp`. */
fun oauthApp(o: OAuthRig = OAuthRig(), test: suspend Flow.() -> Unit) = testApplication {
    application {
        routing {
            oauthRoutes(o.rig.deps)
            post("/mcp") {
                when (val a = o.rig.auth.authenticate(call.request.header("Authorization"), call.request.origin.remoteAddress)) {
                    is AuthResult.Ok -> call.respondText(a.principal.clientId.value)
                    is AuthResult.Denied -> {
                        a.wwwAuthenticate?.let { call.response.header("WWW-Authenticate", it) }
                        call.respondText("", status = HttpStatusCode.fromValue(a.httpStatus))
                    }
                }
            }
        }
    }
    Flow(createClient { followRedirects = false }, o).test()
}
