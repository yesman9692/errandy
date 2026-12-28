package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import io.github.yesman9692.errandy.contracts.testing.I18nChecks
import io.github.yesman9692.errandy.contracts.testing.ResStrings
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 연결 웹 페이지 다국어(docs/spec-i18n.md FR-008·FR-013, AC-013·AC-019): 글은 :app 리소스에 있고 :auth 본 코드에는 화면 한글이 없다. */
class AuthI18nTest {
    private val appRes = TestTexts.appRes

    @Test fun noHardcodedKoreanInAuthMain() {
        val found = I18nChecks.hardcodedKorean(File("src/main"))
        assertEquals(emptyList(), found, "하드코딩 한글 — 화면 글은 :app의 app_auth_strings.xml로")
    }

    @Test fun everyAuthTextHasBothLanguagesAndNothingIsLeftOver() {
        val en = ResStrings.en(appRes)
        val ko = ResStrings.ko(appRes)
        val keys = AuthText.entries.map { ResAuthTexts.keyOf(it) }.toSet()
        for (k in keys) {
            assertTrue(en.has(k), "values에 없음: $k")
            assertTrue(ko.has(k), "values-ko에 없음: $k")
        }
        val authKeys = en.stringKeys.filter { it.startsWith("app_auth_") }.toSet()
        assertEquals(emptySet(), authKeys - keys, "AuthText에 없는 리소스")
        val plurals = AuthPlural.entries.map { ResAuthTexts.keyOf(it) }.toSet()
        for (s in listOf(en, ko)) assertEquals(plurals, s.pluralKeys.filter { it.startsWith("app_auth_") }.toSet())
    }

    @Test fun everyTextFormatsWithItsPlaceholders() {
        for (t in listOf(TestTexts.en, TestTexts.ko)) {
            for (k in AuthText.entries) {
                val args = if (k == AuthText.WAIT_LEFT || k == AuthText.LATER_COOLDOWN) arrayOf<Any>(40) else arrayOf<Any>("host.test", 5)
                val v = t.get(k, *args)   // 자리표시가 모자라면 여기서 예외
                assertTrue(v.isNotBlank(), k.name)
            }
        }
    }

    @Test fun phoneScreenNamesAreTheSameInBothPagesAndResources() {
        // T-12: 페이지가 인용하는 폰 화면 이름은 문장에 박지 않고 같은 리소스 값을 끼운다
        for (t in listOf(TestTexts.en, TestTexts.ko)) {
            assertTrue(t.get(AuthText.WAIT_BODY, t.get(AuthText.PHONE_REQUEST)).contains(t.get(AuthText.PHONE_REQUEST)))
            assertTrue(t.get(AuthText.CLOSED_BODY, t.get(AuthText.PHONE_ACCEPT)).contains(t.get(AuthText.PHONE_ACCEPT)))
            assertTrue(t.get(AuthText.FULL_BODY, t.get(AuthText.PHONE_DEVICES), 5).contains(t.get(AuthText.PHONE_DEVICES)))
        }
    }

    @Test fun richEscapesEverythingButBoldMarkers() {
        assertEquals("a <b>bold</b> &lt;i&gt; &amp; &quot;q&quot;", OAuthPages.rich("a **bold** <i> & \"q\""))
    }

    private fun english() = OAuthRig(
        Rig(publicUrl = BASE, consent = FakeConsentPresenter.approveAll().apply { typedCode = CODE }, texts = TestTexts.en),
    )

    @Test fun englishPagesAreEnglishAndKeepTheStructure() = oauthApp(english()) {
        o.rig.window.open()
        val start = client.get(authorizeUrl()).bodyAsText()
        assertTrue("<html lang=\"en\">" in start, start)
        assertTrue("Connect to Errandy" in start)
        assertTrue("<b>claude.ai</b>" in start, start)
        assertTrue("<b>4 digits</b>" in start)
        assertTrue(CODE in start)
        assertTrue("name=\"tx\" value=\"" in start)
        assertFalse(Regex("[\\uAC00-\\uD7A3]").containsMatchIn(start), "영어 페이지에 한글: $start")

        val t = o.shared.flow.begin(
            AuthorizationRequest(clientId, "Claude", redirectUri, "st", CHALLENGE, BASE),
        )!!
        val waiting = OAuthPages.waiting(TestTexts.en, t, 71_000, true)
        assertTrue("Please approve on your phone" in waiting)
        assertTrue("<b>New connection request</b>" in waiting, waiting)
        assertTrue("http-equiv=\"refresh\"" in waiting)
        assertTrue("About 80 seconds left" in waiting)
        assertTrue("<b>Did the approval window disappear?</b>" in waiting)
        assertTrue("Show approval window again" in waiting)
        assertFalse(Regex("[\\uAC00-\\uD7A3]").containsMatchIn(waiting))

        val failed = OAuthPages.failed(TestTexts.en, "https://claude.ai/cb?error=access_denied")
        assertTrue("Couldn&#39;t connect" in failed, failed)
        assertTrue("error=access_denied" in failed)
    }

    @Test fun englishClosedPageQuotesThePhoneButtonName() = oauthApp(english()) {
        val r = client.get(authorizeUrl())
        val body = r.bodyAsText()
        assertTrue("<html lang=\"en\">" in body)
        assertTrue("&quot;Accept a new device&quot;" in body, body)
        assertFalse(Regex("[\\uAC00-\\uD7A3]").containsMatchIn(body))
    }

    @Test fun koreanPageKeepsTheOriginalSentenceAndStructure() = oauthApp {
        o.rig.window.open()
        val body = client.get(authorizeUrl()).bodyAsText()
        assertTrue("<html lang=\"ko\">" in body)
        assertTrue("<p><b>claude.ai</b>(으)로 돌아가는 연결 요청입니다.</p>" in body, body)
        assertTrue("<p>아래 <b>숫자 4자리를 기억</b>한 뒤 단추를 누르면 폰에 승인 창이 뜹니다. 거기에 이 숫자를 입력하세요. 숫자를 잊으면 이 페이지로 돌아와 다시 볼 수 있습니다.</p>" in body, body)
        assertTrue("<button type=\"submit\">폰에 승인 창 띄우기</button>" in body)
    }

    @Test fun waitTimesRoundUpAndMinuteIsSingular() {
        assertEquals(listOf(10, 10, 10, 20, 120), listOf(0L, 1L, 10_000L, 10_001L, 120_000L).map(OAuthPages::tens))
        assertEquals(listOf(1, 1, 2, 3), listOf(0L, 60_000L, 60_001L, 180_000L).map(OAuthPages::minutes))
        assertTrue("in about 1 minute." in OAuthPages.earlier(TestTexts.en, 0))
        assertTrue("in about 3 minutes." in OAuthPages.earlier(TestTexts.en, 119_000))
        assertTrue("약 3분 뒤에" in OAuthPages.earlier(TestTexts.ko, 119_000))
    }

    @Test fun defaultDeviceNameFollowsTheLanguageWhenCreated() {
        val ko = Rig(texts = TestTexts.ko)
        val en = Rig(texts = TestTexts.en)
        assertEquals("이름 없는 기기", ko.issue("  ").let { ko.auth.list().single().displayName })
        assertEquals("Unnamed device", en.issue("  ").let { en.auth.list().single().displayName })
    }

    @Test fun activityEventsAreCodesNotSentences() {
        val rig = Rig()
        val id = rig.issue("PC").clientId
        rig.auth.revoke(id)
        assertEquals(listOf("client_added", "client_revoked"), rig.activity.all().map { it.action })
        assertEquals("auth_failed:7", AuthEvents.authFailed(7))
    }
}
