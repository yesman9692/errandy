package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.parameters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val TX = Regex("name=\"tx\" value=\"([^\"]+)\"")

/** 문을 열 때까지 붙들고 있는 가져오기(여러 스레드에서 부른다). */
private class HeldFetcher : MetadataFetcher {
    val fetched = CopyOnWriteArrayList<String>()
    val gate = CountDownLatch(1)
    override fun fetch(url: String): ByteArray? {
        fetched += url
        gate.await(10, TimeUnit.SECONDS)
        return if (url == OAuthClients.CLAUDE_AI_ID) CLAUDE_AI_DOC.toByteArray() else null
    }
}

/** 인가 요청 폭주(검수 M-1)와 남은 LOW 지적. */
class OAuthFloodTest {

    private suspend fun Flow.tx(): String = TX.find(client.get(authorizeUrl()).bodyAsText())!!.groupValues[1]

    private suspend fun Flow.flood(times: Int): List<HttpStatusCode> = List(times) { client.get(authorizeUrl()).status }

    @Test fun aFloodIsTurnedAwayAndTheEarlierRequestStillConnects() = oauthApp {
        o.rig.window.open()
        val mine = tx()
        val statuses = flood(100)
        assertEquals(AuthorizationFlow.MAX_PENDING - 1, statuses.count { it == HttpStatusCode.OK })
        assertEquals(100 - (AuthorizationFlow.MAX_PENDING - 1), statuses.count { it == HttpStatusCode.TooManyRequests })
        assertTrue("잠시 뒤에" in client.get(authorizeUrl()).bodyAsText())

        val done = waitFor(start(mine).headers["Location"]!!)
        assertEquals(HttpStatusCode.Found, done.status)
        assertEquals(200, exchange(Url(done.headers["Location"]!!).parameters["code"]!!).first)
    }

    @Test fun askingAndApprovedRequestsSurviveAFlood() = oauthApp {
        o.rig.window.open()
        val release = CompletableDeferred<Unit>()
        o.rig.consent.beforeReply = { release.await() }
        val mine = tx()
        assertEquals(HttpStatusCode.SeeOther, start(mine).status)
        flood(40)
        assertNotNull(o.shared.flow.find(mine))
        // 승인 창이 떠 있으면 오래 지나도 지우지 않는다
        o.rig.clock.advance(AuthorizationFlow.PENDING_MS + 1)
        assertNotNull(o.shared.flow.find(mine))
        release.complete(Unit)
        withTimeout(5_000) { while (o.shared.flow.find(mine)?.approved == null) delay(10) }

        o.rig.window.open()
        flood(40)   // 승인받고 아직 안 가져간 요청
        assertEquals(HttpStatusCode.Found, client.get("/oauth/authorize/wait?tx=$mine").status)
    }

    @Test fun slotsFreeUpWhenUnstartedRequestsExpire() = oauthApp {
        o.rig.window.open()
        flood(AuthorizationFlow.MAX_PENDING)
        assertEquals(HttpStatusCode.TooManyRequests, client.get(authorizeUrl()).status)
        o.rig.clock.advance(AuthorizationFlow.UNSTARTED_MS)
        o.rig.window.open()
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl()).status)
    }

    @Test fun aFailedRequestGivesUpItsSlot() = oauthApp {
        o.rig.window.open()
        val mine = tx()
        flood(AuthorizationFlow.MAX_PENDING - 1)
        assertEquals(HttpStatusCode.TooManyRequests, client.get(authorizeUrl()).status)
        o.rig.consent.next = ConsentResult.Denied
        waitFor(start(mine).headers["Location"]!!)
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl()).status)
        assertNull(o.shared.flow.find(mine))
        assertEquals(HttpStatusCode.TooManyRequests, client.get(authorizeUrl()).status)
    }

    // ── 문서 가져오기 ──

    @Test fun rotatingAddressesStayWithinTheBudget() = oauthApp {
        o.rig.window.open()
        val pages = List(20) { client.get(authorizeUrl("client_id" to "https://claude.ai/junk$it")) }
        assertEquals(OAuthClients.OTHER_PER_MINUTE, o.fetcher.fetched.size)
        assertEquals(OAuthClients.OTHER_PER_MINUTE, pages.count { it.status == HttpStatusCode.BadRequest })
        assertEquals(HttpStatusCode.TooManyRequests, pages.last().status)
        assertTrue("잠시 뒤에" in pages.last().bodyAsText())
        assertEquals(HttpStatusCode.OK, client.get(authorizeUrl()).status)   // Anthropic 문서는 그대로
        o.rig.clock.advance(60_000)
        assertEquals(HttpStatusCode.BadRequest, client.get(authorizeUrl("client_id" to "https://claude.ai/later")).status)
    }

    private fun clients(clock: FixedClock, fetcher: MetadataFetcher) =
        OAuthClients(clock, Signer(Rig(clock = clock).deps)) { "Unnamed" }.also { it.fetcher = fetcher }

    @Test fun oneFetchPerAddressAndACapOnOthers() = runBlocking<Unit>(Dispatchers.Default) {
        val held = HeldFetcher()
        val clients = clients(FixedClock(1_000_000), held)
        val same = List(20) { async { clients.resolve(OAuthClients.CLAUDE_AI_ID) } }
        val others = List(OAuthClients.MAX_OTHER_FETCHES) { i -> async { clients.resolve("https://claude.ai/x$i") } }
        withTimeout(5_000) { while (held.fetched.size < 1 + OAuthClients.MAX_OTHER_FETCHES) delay(10) }
        // 주소를 바꿔 가며 보내도 더 나가지 않는다
        repeat(20) { assertFailsWith<ClientLookupBusy> { clients.resolve("https://claude.ai/y$it") } }
        // 두 Anthropic 문서는 자리와 상관없다
        val code = async { clients.resolve(OAuthClients.CLAUDE_CODE_ID) }
        held.gate.countDown()
        assertEquals(List(20) { "Claude" }, same.awaitAll().map { it!!.name })
        assertEquals("Claude Code", code.await()!!.name)
        others.awaitAll().forEach { assertNull(it) }
        assertEquals(1, held.fetched.count { it == OAuthClients.CLAUDE_AI_ID })
        assertEquals(2 + OAuthClients.MAX_OTHER_FETCHES, held.fetched.size)
    }

    @Test fun failuresAreRememberedForAMinute() = runBlocking<Unit> {
        val clock = FixedClock(1_000_000)
        val fetcher = FakeFetcher().apply { docs.clear() }
        val clients = clients(clock, fetcher)
        repeat(10) {
            assertNull(clients.resolve("https://claude.ai/nothing"))
            assertEquals("Claude", clients.resolve(OAuthClients.CLAUDE_AI_ID)!!.name)   // 내장 사본
        }
        assertEquals(2, fetcher.fetched.size)
        clock.advance(60_000)
        assertNull(clients.resolve("https://claude.ai/nothing"))
        assertEquals(3, fetcher.fetched.size)
    }

    @Test fun junkAddressesDoNotPushOutAFetchedDocument() = runBlocking<Unit> {
        val fetcher = FakeFetcher()
        val clients = clients(FixedClock(1_000_000), fetcher)
        clients.resolve(OAuthClients.CLAUDE_AI_ID)
        repeat(200) { runCatching { clients.resolve("https://claude.ai/junk$it") } }
        val before = fetcher.fetched.size
        clients.resolve(OAuthClients.CLAUDE_AI_ID)
        assertEquals(before, fetcher.fetched.size)
    }

    @Test fun aStuckFetchGivesUpAtTheDeadline() = runBlocking<Unit> {
        val held = HeldFetcher()
        val clients = clients(FixedClock(1_000_000), held).also { it.fetchDeadlineMs = 100 }
        try {
            assertEquals("Claude", withTimeout(3_000) { clients.resolve(OAuthClients.CLAUDE_AI_ID) }!!.name)
            assertNull(withTimeout(3_000) { clients.resolve("https://claude.ai/slow") })
        } finally {
            held.gate.countDown()
        }
    }

    // ── LOW ──

    @Test fun consentRequestIdIsNotTheBrowserSecret() = oauthApp {
        o.rig.window.open()
        val mine = tx()
        waitFor(start(mine).headers["Location"]!!)
        assertNotEquals(mine, o.rig.consent.requests.single().requestId)
    }

    @Test fun repeatedParametersAreInvalidRequest() = oauthApp {
        o.rig.window.open()
        val (access, refresh) = connect()
        suspend fun form(path: String, text: String) = client.post(path) {
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(text)
        }
        val id = OAuthClients.CLAUDE_AI_ID
        for (text in listOf(
            "grant_type=refresh_token&grant_type=refresh_token&refresh_token=$refresh&client_id=$id",
            "grant_type=refresh_token&refresh_token=$refresh&refresh_token=$refresh&client_id=$id",
            "grant_type=refresh_token&refresh_token=$refresh&client_id=$id&client_id=$id",
            "grant_type=authorization_code&code=a&code=b&client_id=$id",
        )) {
            val r = form("/oauth/token", text)
            assertEquals(HttpStatusCode.BadRequest, r.status, text)
            assertTrue("invalid_request" in r.bodyAsText(), text)
        }
        val revoked = form("/oauth/revoke", "token=$access&token=$access")
        assertEquals(HttpStatusCode.BadRequest, revoked.status)
        assertTrue("invalid_request" in revoked.bodyAsText())
        // 거절한 요청은 아무것도 바꾸지 않았다
        assertEquals(200, mcp(access))
        assertEquals(200, refresh(refresh).first)
        assertEquals(200, client.submitForm("/oauth/revoke", parameters { append("token", "unknown") }).status.value)
    }

    @Test fun unknownAppPageSuggestsDynamicRegistration() = oauthApp {
        o.rig.window.open()
        assertTrue("동적 등록(DCR)" in client.get(authorizeUrl("client_id" to "nobody")).bodyAsText())
    }
}
