package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.auth.AuthPlural
import io.github.yesman9692.errandy.auth.AuthText
import io.github.yesman9692.errandy.auth.AuthTexts
import io.github.yesman9692.errandy.contracts.testing.I18nChecks
import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 시험용 연결 페이지 글: `:app`의 리소스 xml을 직접 읽는다(키 = `app_auth_<AuthText 이름 소문자>`). 언어는 시험이 고른다. */
class TestAuthTexts(private val strings: ResStrings) : AuthTexts {
    override fun get(key: AuthText, vararg args: Any): String = strings.get(keyOf(key), *args)
    override fun plural(key: AuthPlural, count: Int): String = strings.plural(keyOf(key), count)
    override fun languageTag(): String = strings.get("app_language_tag")

    companion object {
        fun keyOf(key: AuthPlural) = "app_auth_" + key.name.lowercase()
        fun keyOf(key: AuthText) = "app_auth_" + key.name.lowercase()
        val ko: AuthTexts by lazy { TestAuthTexts(ResStrings.ko(File("src/main/res"))) }
        val en: AuthTexts by lazy { TestAuthTexts(ResStrings.en(File("src/main/res"))) }
    }
}

/** `:app` 다국어(docs/spec-i18n.md FR-001·003·FR-013, AC-013·AC-014): 두 언어 맞춤, 하드코딩 한글 없음, 앱별 언어 목록. */
class AppI18nTest {
    private val res = File("src/main/res")

    @Test fun bothLanguagesHaveTheSameKeysAndPlaceholders() {
        assertEquals(emptyList<String>(), I18nChecks.resourceProblems(res))
    }

    @Test fun noHardcodedKoreanInAppMain() {
        assertEquals(emptyList<String>(), I18nChecks.hardcodedKorean(File("src/main")))
    }

    @Test fun appNameIsABrandNotTranslated() {
        val base = ResStrings.parse(File(res, "values"))
        val ko = ResStrings.parse(File(res, "values-ko"))
        assertTrue("app_name" in base.untranslatable)
        assertFalse("app_name" in ko.strings)
        assertEquals("Errandy", ResStrings.ko(res).get("app_name"))
        assertEquals("Errandy", ResStrings.en(res).get("app_name"))
    }

    /** 연결 페이지 글: 열거형의 모든 이름이 리소스 번호에 이어지고(`when` 철저함) 이름 규칙대로이며 두 언어에 있다. */
    @Test fun everyAuthTextMapsToItsOwnResource() {
        val names = ResStrings.idNames(R.string::class.java)
        val ids = HashSet<Int>()
        val en = ResStrings.en(res)
        val ko = ResStrings.ko(res)
        for (k in AuthText.entries) {
            val id = AppAuthTexts.idOf(k)
            assertTrue("번호 중복: $k", ids.add(id))
            assertEquals(TestAuthTexts.keyOf(k), names[id])
            assertTrue(en.has(TestAuthTexts.keyOf(k)))
            assertTrue(ko.has(TestAuthTexts.keyOf(k)))
        }
        val authKeys = en.stringKeys.filter { it.startsWith("app_auth_") }.toSet()
        assertEquals(AuthText.entries.map { TestAuthTexts.keyOf(it) }.toSet(), authKeys)
        val plurals = ResStrings.idNames(R.plurals::class.java)
        for (k in AuthPlural.entries) assertEquals(TestAuthTexts.keyOf(k), plurals[AppAuthTexts.idOf(k)])
        assertEquals(AuthPlural.entries.map { TestAuthTexts.keyOf(it) }.toSet(), en.pluralKeys.filter { it.startsWith("app_auth_") }.toSet())
    }

    @Test fun languageTagFollowsTheChosenResources() {
        assertEquals("en", TestAuthTexts.en.languageTag())
        assertEquals("ko", TestAuthTexts.ko.languageTag())
    }

    /** FR-003: 시스템 설정의 앱별 언어 목록에 English·한국어가 나오게 한다. */
    @Test fun perAppLanguageListHasEnglishAndKorean() {
        val cfg = File(res, "xml/locales_config.xml").readText()
        val names = Regex("android:name=\"([A-Za-z-]+)\"").findAll(cfg).map { it.groupValues[1] }.toList()
        assertEquals(listOf("en", "ko"), names)
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("android:localeConfig=\"@xml/locales_config\""))
    }

    @Test fun libraryLocalesAreLimitedToEnglishAndKorean() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(Regex("localeFilters\\s*\\+=\\s*listOf\\(\"en\",\\s*\"ko\"\\)").containsMatchIn(gradle))
    }

    @Test fun serverNotificationHasEnglishAndKoreanTitles() {
        val en = ResStrings.en(res)
        val ko = ResStrings.ko(res)
        assertEquals("Errandy server is on", en.get("app_server_title_up"))
        assertEquals("Errandy 서버 켜짐", ko.get("app_server_title_up"))
        assertEquals("Emergency stop", en.get("app_server_action_stop"))
        assertEquals("긴급 정지", ko.get("app_server_action_stop"))
    }
}
