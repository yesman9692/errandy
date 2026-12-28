package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 모듈에 걸친 글 맞춤(docs/spec-i18n.md T-9·T-12·5.7). 같은 이름이 모듈마다 따로 있는 곳과, 연결 웹 페이지가 폰 화면 이름을 인용하는 곳을 두 언어 모두에서 맞춰 본다.
 * 모듈 경계 때문에 서로의 리소스를 못 읽으므로 :app 시험이 소스의 res를 직접 읽는다.
 */
class CrossModuleI18nTest {
    private val app = File("src/main/res")
    private val safety = File("../safety/src/main/res")
    private val ui = File("../ui/src/main/res")

    private fun bundles(): Map<String, Triple<ResStrings, ResStrings, ResStrings>> {
        fun of(lang: String) = Triple(
            if (lang == "ko") ResStrings.ko(app) else ResStrings.en(app),
            if (lang == "ko") ResStrings.ko(safety) else ResStrings.en(safety),
            if (lang == "ko") ResStrings.ko(ui) else ResStrings.en(ui),
        )
        return mapOf("ko" to of("ko"), "en" to of("en"))
    }

    /** T-9: 맡길 정도 세 단계 이름·한 줄 소개가 :safety(`safety_level_name_N`)와 :ui(`ui_level_N_name`)에서 두 언어 모두 같다. */
    @Test fun levelNamesMatchBetweenSafetyAndUi() {
        for ((lang, b) in bundles()) for (n in 1..3) {
            assertEquals("$lang 단계 $n 이름", b.third.get("ui_level_${n}_name"), b.second.get("safety_level_name_$n"))
            assertEquals("$lang 단계 $n 한 줄 소개", b.third.get("ui_level_${n}_one"), b.second.get("safety_sa_lv_one_$n"))
        }
    }

    /**
     * T-12: 연결 웹 페이지가 인용하는 폰 화면 이름이 실제 창 제목과 같다 — 새 연결 요청(:safety 승인 창 제목), 연결 기기(:ui 화면 제목),
     * 새 기기 연결 받기(:ui 연결 화면의 줄 이름).
     */
    @Test fun pageQuotedPhoneWindowNamesMatchTheRealTitles() {
        for ((lang, b) in bundles()) {
            val (a, s, u) = b
            assertEquals("$lang: 새 연결 요청", s.get("safety_con_title"), a.get("app_auth_phone_request"))
            assertEquals("$lang: 연결 기기", u.get("ui_clients_title"), a.get("app_auth_phone_devices"))
            val accept = a.get("app_auth_phone_accept")
            assertEquals("$lang: 새 기기 연결 받기", u.get("ui_cn_accept"), accept)
        }
    }

    /** 10.6의 2: 페이지가 "누르세요"라고 한 띠 이름이 앱의 띠와 같고, 승인 창이 말하는 브라우저 단추 이름이 페이지의 단추와 같다. */
    @Test fun returnPathNamesMatchBetweenPageAndPhone() {
        for ((lang, b) in bundles()) {
            val (a, s, u) = b
            assertTrue("$lang 띠", a.get("app_auth_later_busy").contains("**" + u.get("ui_consent_waiting") + "**"))
            assertTrue("$lang 단추", s.get("safety_con_digits_help").contains("[" + a.get("app_auth_wait_again") + "]"))
        }
    }

    /** 위 이름들이 두 언어에서 서로 다른 글(번역됨)이다. 같으면 한쪽이 안 번역된 것. */
    @Test fun quotedNamesAreTranslated() {
        val ko = bundles().getValue("ko").first; val en = bundles().getValue("en").first
        for (k in listOf("app_auth_phone_request", "app_auth_phone_accept", "app_auth_phone_devices")) assertFalse(k, ko.get(k) == en.get(k))
    }

    @Test fun localeWatchFiresOnlyWhenTheLanguageListChanges() {
        val w = LocaleWatch("ko-KR")
        assertFalse("화면 방향·글자 크기만 바뀐 설정 변경은 같은 목록", w.changed("ko-KR"))
        assertTrue("앱별 언어를 English로", w.changed("en-US"))
        assertFalse(w.changed("en-US"))
        assertTrue("목록 순서가 바뀐 것도 언어가 바뀐 것", w.changed("ko-KR,en-US"))
    }
}
