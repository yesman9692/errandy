package io.github.yesman9692.errandy.safety.text

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * tester 보강(FR-005·AC-006, 5.6 조건 1~3): 탐지 자료 전용 파일이 **폰 언어·앱 언어·`Locale.getDefault()`·문자열 리소스를 읽지 않는다**는 것을 소스 수준에서 막는다.
 * 기존 `detectionTablesStayInCodeNotInResources`는 리소스 xml에 코틀린 상수 이름이 없는지만 보므로(xml에는 원래 상수 이름이 없다) 이 시험이 실제 경계를 지킨다.
 * 로캘 없는 `String.format`·Java `toLowerCase()`는 기본 로캘을 읽으므로 같이 막는다(Kotlin `lowercase()`는 ROOT라 허용).
 */
class DetectionFilesDoNotReadAppLanguageTest {
    private val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
    private val detection = listOf(
        "policy/BlockedApps.kt", "tools/screen/AppMatch.kt",
        "tools/screen/SystemProtection.kt", "notify/NotificationRedactor.kt", "tools/screen/WidgetRules.kt",
        "tools/screen/EdgeOverlay.kt", "policy/ToolNames.kt",
    )

    private val forbidden = mapOf(
        "문자열 리소스" to Regex("""\bR\.(string|plurals)\b|\bSafetyTexts\b|\bResSafetyTexts\b|(?<!store\.)\bgetString\(|\bgetQuantityString\("""),
        "기본 로캘" to Regex("""Locale\.getDefault|Locale\.setDefault|resources\.configuration|\.locales\b|LocaleList"""),
        "로캘 없는 대소문자·서식" to Regex("""\.toLowerCase\(\)|\.toUpperCase\(\)|\.capitalize\(|\.decapitalize\(|String\.format\(|[")]\.format\("""),
    )

    @Test fun `AC-006 탐지 전용 파일은 앱 언어와 문자열 리소스와 기본 로캘을 읽지 않는다`() {
        val problems = ArrayList<String>()
        for (rel in detection) {
            val f = File(src, rel)
            assertTrue("$rel 가 있어야 한다", f.isFile)
            val code = io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(f.readText())
            for ((what, re) in forbidden) re.findAll(code).forEach { problems += "$rel: $what — '${it.value}'" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** 5.6 조건 3: 자기 접근성 서비스 이름은 보호 낱말로 쓰이므로 번역하지 않는다(한국어 폰·영어 폰 어디서도 같은 값). */
    @Test fun `AC-006 접근성 서비스 이름은 번역되지 않는 고정 값이다`() {
        val res = File("src/main/res")
        val base = ResStrings.parse(File(res, "values")); val ko = ResStrings.parse(File(res, "values-ko"))
        assertTrue("a_a11y_label" in base.untranslatable); assertFalse("a_a11y_label" in ko.strings)
        assertEquals(ResStrings.en(res).get("a_a11y_label"), ResStrings.ko(res).get("a_a11y_label"))
    }

    /** 5.6 조건 3: 설치된 앱 이름을 비교할 때는 폰 언어가 아니라 한국어·영어 두 이름을 모두 읽는다. */
    @Test fun `AC-006 앱 실행기는 한국어와 영어 두 이름을 함께 읽는다`() {
        val code = File(src, "tools/screen/AppLauncher.kt").readText()
        assertTrue(code.contains("Locale.KOREAN") && code.contains("Locale.ENGLISH"))
    }

    /** 탐지 낱말의 두 언어 목록이 그대로 남아 있다: 영어 폰에서 한국어 앱 단추, 한국어 폰에서 영어 앱 단추를 알아본다. */
}
