package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.Scope
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.forms.submitForm
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 24 * 60 * 60_000L

private fun kotlinx.serialization.json.JsonObject.list(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

class OAuthMetadataTest {

    // ── V-AC-031 ──

    @Test fun protectedResourceMetadataNamesTheMcpUrl() = oauthApp {
        for (path in listOf("/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp")) {
            val o = Json.parseToJsonElement(client.get(path).bodyAsText()).jsonObject
            assertEquals("$BASE/mcp", o.str("resource"))
            assertEquals(listOf(BASE), o.list("authorization_servers"))
        }
    }

    @Test fun authorizationServerMetadataHasWhatClaudeNeeds() = oauthApp {
        val o = Json.parseToJsonElement(client.get("/.well-known/oauth-authorization-server").bodyAsText()).jsonObject
        assertEquals(BASE, o.str("issuer"))
        assertEquals("$BASE/oauth/authorize", o.str("authorization_endpoint"))
        assertEquals("$BASE/oauth/token", o.str("token_endpoint"))
        assertEquals("$BASE/oauth/register", o.str("registration_endpoint"))
        assertEquals("$BASE/oauth/revoke", o.str("revocation_endpoint"))
        assertEquals(listOf("S256"), o.list("code_challenge_methods_supported"))
        assertEquals(listOf("none"), o.list("token_endpoint_auth_methods_supported"))
        assertEquals("true", o.str("client_id_metadata_document_supported"))   // CIMD 선택 조건
        assertEquals("true", o.str("authorization_response_iss_parameter_supported"))
        assertEquals(listOf("authorization_code", "refresh_token"), o.list("grant_types_supported"))
        assertTrue("offline_access" in o.list("scopes_supported"))
    }

    /** L-1: 401이 가리키는 주소와 메타데이터는 https 공개 주소에 함께 켜지고 함께 꺼진다. */
    @Test fun headerAndMetadataGoTogether() = oauthApp {
        val header = client.post("/mcp").headers["WWW-Authenticate"]!!
        val url = Regex("resource_metadata=\"([^\"]+)\"").find(header)!!.groupValues[1]
        assertEquals(HttpStatusCode.OK, client.get(url.removePrefix(BASE)).status)

        for (off in listOf(null, "http://192.168.0.5:8765")) {
            o.rig.publicUrl = off
            assertEquals("Bearer", client.post("/mcp").headers["WWW-Authenticate"])
            for (path in listOf(
                "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp",
                "/.well-known/oauth-authorization-server", authorizeUrl(),
            )) {
                assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
            }
            assertEquals(HttpStatusCode.NotFound, client.post("/oauth/token").status)
            assertEquals(HttpStatusCode.NotFound, client.post("/oauth/register").status)
        }
    }
}

class OAuthFlowTest {

    @Test fun claudeAiConnectsEndToEnd() = oauthApp {
        o.rig.window.open()
        val (access, refresh) = connect()
        assertEquals(200, mcp(access))
        val device = o.rig.auth.list().single()
        assertEquals(ClientKind.OAUTH, device.kind)
        assertEquals("claude.ai", device.redirectHost)
        assertEquals("claude.ai · Claude", device.displayName)
        assertEquals(Scope.entries.toSet(), device.scopes)
        assertEquals(401, mcp(refresh))   // 갱신 토큰으로는 /mcp에 못 들어간다
        assertEquals(listOf(o.fetcher.fetched.single()), listOf(OAuthClients.CLAUDE_AI_ID))
        val request = o.rig.consent.requests.single()
        assertEquals("claude.ai", request.redirectHost)
        assertEquals("Claude", request.clientName)
        val stored = o.rig.store.text()
        assertFalse(access in stored)
        assertFalse(refresh in stored)
    }

    @Test fun claudeCodeConnectsOnAnyLoopbackPort() {
        for (redirect in listOf("http://localhost:3118/callback", "http://127.0.0.1:54321/callback", "http://localhost/callback")) {
            oauthApp {
                o.rig.window.open()
                clientId = OAuthClients.CLAUDE_CODE_ID
                redirectUri = redirect
                val (access, _) = connect()
                assertEquals(200, mcp(access))
                assertTrue(o.rig.auth.list().single().displayName.endsWith("Claude Code"))
            }
        }
    }

    @Test fun builtInCopyIsUsedWhenTheDocumentCannotBeFetched() = oauthApp {
        o.rig.window.open()
        o.fetcher.docs.clear()
        assertEquals(200, mcp(connect().first))
        clientId = OAuthClients.CLAUDE_CODE_ID
        redirectUri = "http://localhost:9/callback"
        assertEquals(200, mcp(connect().first))
    }

    @Test fun wrongDocumentIsNotReplacedByTheBuiltInCopy() = oauthApp {
        o.rig.window.open()
        for (bad in listOf(
            "not json", CLAUDE_AI_DOC.replace("mcp-oauth-client-metadata", "other"),
            CLAUDE_AI_DOC.replace("\"none\"", "\"client_secret_post\""),
            CLAUDE_AI_DOC.replace("\"client_name\"", "\"client_secret\":\"x\",\"client_name\""),
        )) {
            o.fetcher.docs[OAuthClients.CLAUDE_AI_ID] = bad
            assertEquals(HttpStatusCode.BadRequest, client.get(authorizeUrl()).status, bad.take(40))
            o.rig.clock.advance(60_000)   // 실패는 1분 기억한다
        }
        assertEquals(4, o.fetcher.fetched.size)
    }

    @Test fun otherHostsAreNeverFetched() = oauthApp {
        o.rig.window.open()
        for (id in listOf(
            "https://evil.test/client.json", "https://claude.ai.evil.test/x", "https://evil.test@claude.ai/x",
            "https://claude.ai@evil.test/x", "https://claude.ai:8443/x", "http://claude.ai/x", "https://claude.ai/",
            "https://claude.ai/../x", "https://127.0.0.1/x", "file:///etc/passwd", "", "d.abc.def",
        )) {
            val r = client.get(authorizeUrl("client_id" to id))
            assertEquals(HttpStatusCode.BadRequest, r.status, id)
            assertNull(r.headers["Location"])
        }
        assertEquals(emptyList<String>(), o.fetcher.fetched)
    }

    // ── V-AC-064·V-FR-024: 창이 닫혀 있으면 아무것도 ──

    @Test fun closedWindowShowsInfoOnly() = oauthApp {
        val r = client.get(authorizeUrl())
        assertEquals(HttpStatusCode.Forbidden, r.status)
        assertTrue("새 기기 연결 받기" in r.bodyAsText())
        assertEquals(emptyList<String>(), o.fetcher.fetched)
        assertEquals(0, o.rig.consent.requests.size)

        o.rig.window.open()
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl()).status)
        o.rig.clock.advance(5 * 60_000L)
        assertEquals(HttpStatusCode.Forbidden, client.get(authorizeUrl()).status)
    }

    @Test fun windowMustStillBeOpenWhenTheButtonIsPressed() = oauthApp {
        o.rig.window.open()
        val body = client.get(authorizeUrl()).bodyAsText()
        assertTrue(CODE in body)
        assertEquals(0, o.rig.consent.requests.size)   // 4자리를 읽기 전에는 창을 띄우지 않음
        val tx = Regex("name=\"tx\" value=\"([^\"]+)\"").find(body)!!.groupValues[1]
        o.rig.window.close()
        assertEquals(HttpStatusCode.Forbidden, start(tx).status)
        assertEquals(0, o.rig.consent.requests.size)
        assertEquals(HttpStatusCode.BadRequest, start("nope").status)
    }

    // ── V-AC-033: 허용 목록 밖 리다이렉트 ──

    @Test fun redirectOutsideTheAllowListNeverRedirects() = oauthApp {
        o.rig.window.open()
        clientId = OAuthClients.CLAUDE_CODE_ID
        for (bad in listOf(
            "https://evil.test/callback", "http://localhost.evil.test/callback", "http://127.0.0.1.evil.test/callback",
            "http://evil.test@localhost/callback", "http://localhost@evil.test/callback", "https://localhost/callback",
            "http://[::1]/callback", "http://localhost/callback#x", "http://localhost:99999/callback",
            "http://localhost/other", "http://localhost/callback?x=1", Redirects.CLAUDE_CALLBACK, "",
        )) {
            val r = client.get(authorizeUrl("redirect_uri" to bad))
            assertEquals(HttpStatusCode.BadRequest, r.status, bad)
            assertNull(r.headers["Location"], bad)
        }
        assertFalse(Redirects.allowed("https://claude.ai/api/mcp/auth_callback/"))
        assertFalse(Redirects.allowed("https://claude.com/api/mcp/auth_callback"))
    }

    // ── V-AC-032: PKCE S256만, 코드는 60초·한 번 ──

    @Test fun onlyS256() = oauthApp {
        o.rig.window.open()
        for (override in listOf(
            "code_challenge_method" to "plain", "code_challenge_method" to null, "code_challenge" to null,
        )) {
            val r = client.get(authorizeUrl(override))
            assertEquals(HttpStatusCode.Found, r.status)
            assertTrue("error=invalid_request" in r.headers["Location"]!!)
            assertTrue("state=st-1" in r.headers["Location"]!!)
        }
        val r = client.get(authorizeUrl("response_type" to "token"))
        assertTrue("error=unsupported_response_type" in r.headers["Location"]!!)
        assertEquals(CHALLENGE, s256(VERIFIER))
    }

    @Test fun resourceIsOptionalButNeverForeign() = oauthApp {
        o.rig.window.open()
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl("resource" to null)).status)
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl("resource" to "$BASE/mcp/")).status)
        val r = client.get(authorizeUrl("resource" to "https://other.test/mcp"))
        assertTrue("error=invalid_target" in r.headers["Location"]!!)
        val (status, body) = token("grant_type" to "refresh_token", "client_id" to "x", "resource" to "https://other.test/mcp")
        assertEquals(400 to "invalid_target", status to body.str("error"))
    }

    @Test fun wrongVerifierClientOrRedirectFailsAndBurnsTheCode() = oauthApp {
        o.rig.window.open()
        for (attempt in listOf<suspend (String) -> Pair<Int, kotlinx.serialization.json.JsonObject>>(
            { exchange(it, verifier = "x".repeat(43)) },
            { exchange(it, verifier = CHALLENGE) },
            { exchange(it, id = OAuthClients.CLAUDE_CODE_ID) },
            { exchange(it, redirect = "http://localhost/callback") },
        )) {
            val code = code()
            val (status, body) = attempt(code)
            assertEquals(400 to "invalid_grant", status to body.str("error"))
            assertEquals(400, exchange(code).first)   // 맞게 다시 보내도 안 됨
        }
        assertTrue(o.rig.auth.list().isEmpty())
    }

    @Test fun codeExpiresSixtySecondsAfterTheBrowserTakesIt() = oauthApp {
        o.rig.window.open()
        val late = code()
        o.rig.clock.advance(60_000)
        assertEquals("invalid_grant", exchange(late).second.str("error"))
        val inTime = code()
        o.rig.clock.advance(59_999)
        assertEquals(200, exchange(inTime).first)
    }

    @Test fun reusedCodeRevokesTheDeviceItMade() = oauthApp {
        o.rig.window.open()
        val code = code()
        val (status, body) = exchange(code)
        assertEquals(200, status)
        val id = o.rig.auth.list().single().id
        assertEquals("invalid_grant", exchange(code).second.str("error"))
        assertTrue(o.rig.auth.list().isEmpty())
        assertEquals(401, mcp(body.str("access_token")))
        assertTrue(ClientEvent.Revoked(id) in o.rig.events)
    }

    @Test fun tokenRequestMayOmitRedirectUriButNotChangeIt() = oauthApp {
        o.rig.window.open()
        val (status, body) = token(
            "grant_type" to "authorization_code", "code" to code(), "code_verifier" to VERIFIER, "client_id" to clientId,
        )
        assertEquals(200, status, body.toString())
        assertEquals("invalid_grant", exchange(code(), redirect = Redirects.CLAUDE_CALLBACK + "/x").second.str("error"))
    }

    @Test fun accessTokenLivesOneHour() = oauthApp {
        o.rig.window.open()
        val (access, refresh) = connect()
        o.rig.clock.advance(60 * 60_000L - 1)
        assertEquals(200, mcp(access))
        o.rig.clock.advance(1)
        assertEquals(401, mcp(access))
        val renewed = refresh(refresh).second.str("access_token")
        assertEquals(200, mcp(renewed))
    }

    @Test fun codeShownIsFourAsciiDigitsInAnyLocale() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab"))
            val flow = AuthorizationFlow(io.github.yesman9692.errandy.contracts.testing.FixedClock())
            repeat(200) { assertTrue(Regex("[0-9]{4}").matches(flow.codeDigits())) }
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    // ── V-AC-035: 갱신 회전·재사용 ──

    @Test fun refreshRotatesAndReuseRevokesEverything() = oauthApp {
        o.rig.window.open()
        val (access1, refresh1) = connect()
        val id = o.rig.auth.list().single().id
        val (status, second) = refresh(refresh1)
        assertEquals(200, status, second.toString())
        val access2 = second.str("access_token")
        val refresh2 = second.str("refresh_token")
        assertNotEquals(access1, access2)
        assertNotEquals(refresh1, refresh2)
        assertEquals("3600", second.str("expires_in"))
        assertEquals(200, mcp(access2))
        assertEquals(200, mcp(access1))   // 직전 접근 토큰은 제 기한까지
        val third = refresh(refresh2).second
        assertEquals(401, mcp(access1))   // 그 앞의 것은 아니다

        o.rig.events.clear()
        val (reused, error) = refresh(refresh1)
        assertEquals(400 to "invalid_grant", reused to error.str("error"))
        assertEquals(listOf<ClientEvent>(ClientEvent.Revoked(id)), o.rig.events.filterIsInstance<ClientEvent.Revoked>())
        assertTrue(o.rig.auth.list().isEmpty())
        assertEquals(401, mcp(third.str("access_token")))
        assertEquals(400, refresh(third.str("refresh_token")).first)
    }

    @Test fun forgedOrForeignRefreshTokenDoesNotRevoke() = oauthApp {
        o.rig.window.open()
        val (access, refresh) = connect()
        val id = o.rig.auth.list().single().id.value
        for (forged in listOf("r.$id.aaaa.bbbb", "r.$id.${"a".repeat(43)}.${"b".repeat(43)}", "r..", "", access, refresh + "x")) {
            assertEquals(400, refresh(forged).first, forged)
        }
        assertEquals(400, refresh(refresh, id = OAuthClients.CLAUDE_CODE_ID).first)
        assertEquals(1, o.rig.auth.list().size)
        assertEquals(200, refresh(refresh).first)
    }

    @Test fun refreshWorksAfterRestartAndDiesAfterThirtyDays() {
        val first = OAuthRig()
        var refresh = ""
        oauthApp(first) {
            o.rig.window.open()
            refresh = connect().second
        }
        val again = OAuthRig(Rig(store = first.rig.store, clock = first.rig.clock, publicUrl = BASE))
        oauthApp(again) {
            o.rig.clock.advance(29 * DAY)
            val (status, body) = refresh(refresh)
            assertEquals(200, status, body.toString())
            o.rig.clock.advance(30 * DAY)
            assertEquals(400, refresh(body.str("refresh_token")).first)
        }
    }

    @Test fun expiredDeviceGivesItsSlotToANewOne() = oauthApp {
        o.rig.window.open()
        connect()
        val old = o.rig.auth.list().single().id
        repeat(4) { o.rig.issue("pc$it") }
        o.rig.clock.advance(31 * DAY)
        o.rig.window.open()
        connect()
        assertEquals(5, o.rig.auth.list().size)
        assertTrue(o.rig.auth.list().none { it.id == old })
        assertTrue(ClientEvent.Revoked(old) in o.rig.events)
    }

    @Test fun failedSaveDuringRotationKeepsTheOldToken() = oauthApp {
        o.rig.window.open()
        val (_, refresh) = connect()
        o.rig.store.failPut = true
        val (status, body) = refresh(refresh)
        assertEquals(503 to "temporarily_unavailable", status to body.str("error"))
        o.rig.store.failPut = false
        assertEquals(200, refresh(refresh).first)
        assertEquals(1, o.rig.auth.list().size)
    }

    @Test fun revocationEndpointDisconnects() = oauthApp {
        o.rig.window.open()
        for (which in 0..1) {
            val (access, refresh) = connect()
            val token = if (which == 0) access else refresh
            val r = client.submitForm("/oauth/revoke", parameters { append("token", token); append("client_id", clientId) })
            assertEquals(HttpStatusCode.OK, r.status)
            assertTrue(o.rig.auth.list().isEmpty())
            assertEquals(401, mcp(access))
        }
        val bearer = String(o.rig.issue().plaintext)
        client.submitForm("/oauth/revoke", parameters { append("token", bearer) })
        client.submitForm("/oauth/revoke", parameters { append("token", "unknown") })
        assertEquals(200, mcp(bearer))   // 사람이 만든 Bearer는 이 길로 안 끊긴다
    }

    // ── V-AC-034: 거절·시간 초과·숫자 틀림 ──

    private suspend fun Flow.assertDenied() {
        val r = approve()
        assertEquals(HttpStatusCode.OK, r.status)
        val body = r.bodyAsText()
        assertTrue("연결하지 못했습니다" in body, body)
        assertTrue("error=access_denied" in body)
        assertNull(r.headers["Location"])
        assertTrue(o.rig.auth.list().isEmpty())
    }

    @Test fun denialTimeoutAndWrongCodeShowTheFailurePage() {
        for (result in listOf(ConsentResult.Denied, ConsentResult.Timeout, ConsentResult.CodeFailed, ConsentResult.Busy)) {
            oauthApp {
                o.rig.window.open()
                o.rig.consent.next = result
                assertDenied()
            }
        }
    }

    @Test fun threeWrongDigitsCannotBeFollowedByTheRightOnes() = oauthApp {
        o.rig.window.open()
        o.rig.consent.typedCode = null
        val answers = ArrayList<Boolean>()
        o.rig.consent.beforeReply = { req -> listOf("0000", "1111", "2222", CODE).forEach { answers += req.verifyCode(it) } }
        assertDenied()   // 창이 "승인"이라고 해도
        assertEquals(listOf(false, false, false, false), answers)
    }

    @Test fun approvalWithoutTheDigitsIsRefused() = oauthApp {
        o.rig.window.open()
        o.rig.consent.typedCode = null
        assertDenied()
    }

    @Test fun ourOwnTimeoutAndPresenterErrorsFreeTheSlot() = oauthApp {
        o.rig.window.open()
        o.shared.flow.consentTimeoutMs = 50
        o.rig.consent.beforeReply = { awaitCancellation() }
        assertDenied()
        o.rig.clock.advance(60_000)
        o.shared.flow.consentTimeoutMs = 120_000
        o.rig.consent.beforeReply = { throw IllegalStateException("창을 못 띄움") }
        assertDenied()
        o.rig.consent.beforeReply = {}
        assertEquals(200, mcp(connect().first))
    }

    // ── V-FR-024: 한 번에 하나, 거절 뒤 60초, 10분에 5번 ──

    @Test fun consentWindowLimits() = oauthApp {
        o.rig.window.open()
        o.rig.consent.next = ConsentResult.Denied
        assertDenied()
        val tx = Regex("name=\"tx\" value=\"([^\"]+)\"").find(client.get(authorizeUrl()).bodyAsText())!!.groupValues[1]
        val cooling = start(tx)
        assertEquals(HttpStatusCode.TooManyRequests, cooling.status)
        assertEquals(1, o.rig.consent.requests.size)
        repeat(4) {
            o.rig.clock.advance(60_000)
            o.rig.window.open()
            assertDenied()
        }
        o.rig.clock.advance(60_000)
        o.rig.window.open()
        val next = Regex("name=\"tx\" value=\"([^\"]+)\"").find(client.get(authorizeUrl()).bodyAsText())!!.groupValues[1]
        assertEquals(HttpStatusCode.TooManyRequests, start(next).status)
        assertEquals(5, o.rig.consent.requests.size)
    }

    @Test fun secondBrowserWaitsWhileOneWindowIsOpen() = oauthApp {
        o.rig.window.open()
        o.rig.consent.beforeReply = { awaitCancellation() }
        o.shared.flow.consentTimeoutMs = 2_000
        val pages = List(2) { client.get(authorizeUrl()).bodyAsText() }
        val (a, b) = pages.map { Regex("name=\"tx\" value=\"([^\"]+)\"").find(it)!!.groupValues[1] }
        assertEquals(HttpStatusCode.SeeOther, start(a).status)
        assertEquals(HttpStatusCode.SeeOther, start(a).status)   // 두 번 눌러도 창은 하나
        assertEquals(HttpStatusCode.TooManyRequests, start(b).status)
        val waiting = client.get("/oauth/authorize/wait?tx=$a").bodyAsText()
        assertTrue("http-equiv=\"refresh\"" in waiting && CODE in waiting)
        assertEquals(1, o.rig.consent.requests.size)
    }

    // ── 10.6의 2: 승인 창 다시 띄우기 ──

    private suspend fun Flow.tx(): String =
        Regex("name=\"tx\" value=\"([^\"]+)\"").find(client.get(authorizeUrl()).bodyAsText())!!.groupValues[1]

    private suspend fun Flow.show(tx: String) = client.submitForm("/oauth/authorize/show", parameters { append("tx", tx) })

    private suspend fun Flow.waitPage(tx: String) = client.get("/oauth/authorize/wait?tx=$tx").bodyAsText()

    /** 승인 창이 뜬 채 기다리는 요청 하나. */
    private suspend fun Flow.asking(): String {
        o.rig.window.open()
        o.rig.consent.beforeReply = { awaitCancellation() }
        o.shared.flow.consentTimeoutMs = 120_000
        return tx().also { assertEquals(HttpStatusCode.SeeOther, start(it).status) }
    }

    @Test fun showBringsBackTheSameRequestAtMostThreeTimes() = oauthApp {
        val mine = asking()
        assertTrue("/oauth/authorize/show" in waitPage(mine))
        val id = o.rig.consent.requests.single().requestId
        val r = show(mine)
        assertEquals(HttpStatusCode.SeeOther, r.status)
        assertEquals("/oauth/authorize/wait?tx=$mine", r.headers["Location"])
        assertTrue("default-src 'none'" in r.headers["Content-Security-Policy"]!!)
        assertEquals(listOf(id), o.rig.consent.reshown.toList())
        o.rig.clock.advance(2_999)
        show(mine)   // 3초 안
        assertEquals(1, o.rig.consent.reshown.size)
        repeat(2) { o.rig.clock.advance(3_000); show(mine) }
        assertEquals(listOf(id, id, id), o.rig.consent.reshown.toList())
        val used = waitPage(mine)
        assertFalse("/oauth/authorize/show" in used)
        assertTrue("폰에서 Errandy를 열어 이어 가세요" in used && CODE in used, used)
        o.rig.clock.advance(3_000)
        assertEquals(HttpStatusCode.SeeOther, show(mine).status)   // 네 번째
        assertEquals(3, o.rig.consent.reshown.size)
        assertEquals(1, o.rig.consent.requests.size)   // 새 요청은 만들지 않았다
        assertTrue("남은 시간 약 110초" !in used && "초</p>" in used)
        assertEquals(ConsentGate.Entry.BUSY, o.shared.consentGate.tryAcquire())
    }

    @Test fun showDoesNotExtendTheTime() = oauthApp {
        val mine = asking()
        assertTrue("남은 시간 약 120초" in waitPage(mine))
        o.rig.clock.advance(45_000)
        show(mine)
        assertTrue("남은 시간 약 80초" in waitPage(mine))
    }

    @Test fun lookingAtTheWindowDoesNotUseUpTheButton() = oauthApp {
        val mine = asking()
        o.rig.consent.reshowReply = false
        repeat(5) { show(mine); o.rig.clock.advance(3_000) }
        assertTrue("/oauth/authorize/show" in waitPage(mine))
        o.rig.consent.reshowReply = true
        repeat(3) { show(mine); o.rig.clock.advance(3_000) }
        assertFalse("/oauth/authorize/show" in waitPage(mine))
    }

    @Test fun showIgnoresOtherUnknownAndFinishedRequests() = oauthApp {
        o.rig.window.open()
        val other = tx()
        val fresh = tx()
        val mine = asking()
        assertEquals(HttpStatusCode.TooManyRequests, start(other).status)
        for (id in listOf(other, fresh)) assertEquals(HttpStatusCode.SeeOther, show(id).status)   // 묻는 중이 아님
        assertEquals(HttpStatusCode.BadRequest, show("nope").status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/oauth/authorize/show?tx=$mine").status)   // 폼이 아님
        assertEquals(HttpStatusCode.BadRequest, client.submitForm("/oauth/authorize/show", parameters { append("tx", mine); append("tx", mine) }).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitForm("/oauth/authorize/show", parameters { append("tx", mine); append("x", "a".repeat(9_000)) }).status)
        assertEquals(0, o.rig.consent.reshown.size)

        o.shared.flow.settle(o.shared.flow.find(mine)!!, ConsentResult.Denied)   // 거절로 끝난 요청
        assertEquals(HttpStatusCode.SeeOther, show(mine).status)
        assertEquals(0, o.rig.consent.reshown.size)
        assertTrue("1분쯤 뒤에" in waitPage(mine))
    }

    /** 창을 띄우는 것은 [새 기기 연결 받기] 5분 동안뿐이다: 닫혔으면 단추도 없고 눌러도 뜨지 않는다. */
    @Test fun showNeedsTheAcceptWindow() = oauthApp {
        val mine = asking()
        o.rig.window.close()
        assertFalse("/oauth/authorize/show" in waitPage(mine))
        show(mine)
        assertEquals(0, o.rig.consent.reshown.size)
    }

    @Test fun busyAndCooldownPagesSayWhereAndHowLong() = oauthApp {
        val mine = asking()
        o.rig.clock.advance(1_000)
        val r = start(tx())
        val busy = r.bodyAsText()
        assertEquals(HttpStatusCode.TooManyRequests, r.status)
        assertTrue("<h1>앞선 연결 요청이 남아 있습니다</h1>" in busy, busy)
        assertTrue("<b>연결 요청이 기다리고 있어요</b>" in busy && "승인 창에서 거절하고" in busy && "약 3분 뒤에" in busy, busy)
        assertFalse("<button" in busy || "<form" in busy || mine in busy, busy)
        assertTrue("http-equiv=\"refresh\"" in waitPage(mine))   // 앞 요청은 그대로

        o.shared.consentGate.release(ConsentResult.Denied)
        o.rig.clock.advance(15_000)
        assertTrue("약 50초 뒤에" in start(tx()).bodyAsText())
    }

    @Test fun viewOnlyConsentGivesViewOnly() = oauthApp {
        o.rig.window.open()
        o.rig.consent.next = ConsentResult.Approved(setOf(Scope.READ))
        connect()
        assertEquals(setOf(Scope.READ), o.rig.auth.list().single().scopes)
    }

    // ── V-AC-037 ──

    @Test fun sixthDeviceIsRefusedBeforeAskingAndAtExchange() = oauthApp {
        o.rig.window.open()
        repeat(4) { o.rig.issue("pc$it") }
        val code = code()
        o.rig.issue("다섯째")
        val (status, body) = exchange(code)
        assertEquals(400 to "invalid_grant", status to body.str("error"))
        val asked = o.rig.consent.requests.size
        assertTrue("가득" in client.get(authorizeUrl()).bodyAsText())
        assertEquals(asked, o.rig.consent.requests.size)
        assertEquals(5, o.rig.auth.list().size)
    }

    // ── 동적 등록(DCR) ──

    @Test fun dynamicRegistrationWorksAndSurvivesARestart() {
        val first = OAuthRig()
        var id = ""
        oauthApp(first) {
            o.rig.window.open()
            val (status, body) = register(
                """{"client_name":"내 도구","redirect_uris":["http://127.0.0.1:7777/cb"],"token_endpoint_auth_method":"client_secret_post"}""",
            )
            assertEquals(201, status)
            id = body!!.str("client_id")
            assertEquals("none", body.str("token_endpoint_auth_method"))
            assertFalse("client_secret" in body)
            clientId = id
            redirectUri = "http://127.0.0.1:8888/cb"
            assertEquals(200, mcp(connect().first))
            assertEquals("127.0.0.1 · 내 도구", o.rig.auth.list().single().displayName)
        }
        assertEquals(emptyList<String>(), first.fetcher.fetched)
        val again = OAuthRig(Rig(store = first.rig.store, clock = first.rig.clock, publicUrl = BASE))
        oauthApp(again) {
            o.rig.window.open()
            clientId = id
            redirectUri = "http://127.0.0.1:1/cb"
            assertEquals(HttpStatusCode.OK, client.get(authorizeUrl()).status)
            assertEquals(HttpStatusCode.BadRequest, client.get(authorizeUrl("client_id" to id.dropLast(2) + "xx")).status)
        }
    }

    @Test fun registrationRejectsForeignRedirects() = oauthApp {
        for (bad in listOf(
            """{"redirect_uris":["https://evil.test/cb"]}""",
            """{"redirect_uris":["http://localhost/cb","https://evil.test/cb"]}""",
            """{"redirect_uris":[]}""", """{}""", """{"redirect_uris":[1]}""",
        )) {
            val (status, body) = register(bad)
            assertEquals(400 to "invalid_redirect_uri", status to body!!.str("error"), bad)
        }
        assertEquals(400, register("[").first)
        assertEquals(400, register("""{"redirect_uris":["http://localhost/cb"],"grant_types":["client_credentials"]}""").first)
        assertEquals(400, register("x".repeat(100_000)).first)
    }

    // ── V-FR-022 ③·V-FR-023 ② ──

    @Test fun thirtyRegistrationsPerHour() = oauthApp {
        val body = """{"redirect_uris":["http://localhost/cb"]}"""
        repeat(30) { assertEquals(201, register(body).first) }
        assertEquals(429, register(body).first)
        o.rig.clock.advance(60 * 60_000L)
        assertEquals(201, register(body).first)
    }

    @Test fun badTokenRequestsAreLimitedPerClientButGoodOnesPass() = oauthApp {
        o.rig.window.open()
        val (_, refresh) = connect()
        repeat(10) { assertEquals(400, refresh("junk").first) }
        assertEquals(429, refresh("junk").first)
        assertEquals(400, refresh("junk", id = "someone-else").first)   // 다른 client_id는 따로
        val (status, body) = refresh(refresh)
        assertEquals(200, status, body.toString())
        o.rig.clock.advance(60_000)
        assertEquals(400, refresh("junk").first)
    }

    @Test fun oauthFailuresShareTheLogAndTheSummary() = oauthApp {
        repeat(3) { refresh("junk") }
        client.post("/mcp")
        o.rig.auth.flushFailureLog()
        assertEquals(
            listOf(Triple(400, "/oauth/token", 3), Triple(401, "/mcp", 1)),
            o.rig.lines.map { Triple(it.status, it.path, it.count) },
        )
        assertEquals(listOf(AuthEvents.authFailed(4)), o.rig.activity.all().map { it.action }.filter { it.startsWith(AuthEvents.AUTH_FAILED_PREFIX) })
    }

    @Test fun pagesCarryNoClientTextAndCannotBeFramed() = oauthApp {
        o.rig.window.open()
        o.fetcher.docs[OAuthClients.CLAUDE_AI_ID] = CLAUDE_AI_DOC.replace("\"Claude\"", "\"<script>x</script>\"")
        val r = client.get(authorizeUrl("state" to "\"><script>y</script>"))
        val body = r.bodyAsText()
        assertFalse("<script" in body, body)
        assertEquals("no-store", r.headers["Cache-Control"])
        assertEquals("DENY", r.headers["X-Frame-Options"])
        assertTrue("frame-ancestors 'none'" in r.headers["Content-Security-Policy"]!!)
        assertEquals("&lt;a b=&quot;&#39;&amp;", OAuthPages.escape("<a b=\"'&"))
    }
}
