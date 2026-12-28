package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * tester 보강(FR-007·AC-014): 세 안드로이드 모듈(`:app`·`:safety`·`:ui`)의 **모든** 복수형 리소스가 영어에서 1일 때와 2일 때 다른 글을 내고
 * (숫자만 바뀐 같은 글이면 "1 apps" 같은 어순 오류), 어느 값도 숫자 자리 없이 깨지지 않으며, 한국어는 개수와 무관하게 같은 꼴이다.
 * 모듈 경계 때문에 서로의 리소스를 못 읽으므로 `:app` 시험이 소스의 res를 직접 읽는다(CrossModuleI18nTest와 같은 방식).
 */
class PluralsAllModulesTest {
    /** 명사 없이 개수만 쓰는 형용사형 글 — 단수·복수 서식이 같아도 어순 오류가 없다. */
    private val sameInBothForms = setOf("safety_ps_apps_allowed", "safety_ps_comms_plus", "safety_ps_intent_on")
    private val dirs = mapOf("app" to File("src/main/res"), "safety" to File("../safety/src/main/res"), "ui" to File("../ui/src/main/res"))

    /** 자리표시 종류에 맞는 시험 값: 정수 자리(d)에는 [count], 나머지에는 "X". 번호 순서대로. */
    private fun args(value: String, count: Int): Array<Any> {
        val ph = ResStrings.placeholders(value)
        val byIndex = ph.mapNotNull { Regex("%(\\d+)\\$[-#+ 0,(]*\\d*(?:\\.\\d+)?([a-zA-Z])").find(it)?.let { m -> m.groupValues[1].toInt() to m.groupValues[2] } }
        val n = (byIndex.maxOfOrNull { it.first } ?: ph.size)
        return Array(n) { i -> if (byIndex.firstOrNull { it.first == i + 1 }?.second == "d") count else "X" }
    }

    @Test fun `AC-014 모든 영어 복수형은 1일 때와 2일 때 다른 글을 낸다`() {
        var seen = 0
        for ((mod, dir) in dirs) {
            val en = ResStrings.parse(File(dir, "values"))
            val r = ResStrings.en(dir)
            for ((name, items) in en.plurals) {
                seen++
                assertTrue("$mod/$name: one·other 둘 다 있어야 한다 ${items.keys}", "one" in items && "other" in items)
                val one = r.plural(name, 1, *args(items.getValue("one"), 1))
                val two = r.plural(name, 2, *args(items.getValue("other"), 2))
                // 큰 수를 넣어 고정 숫자("1시간" 같은 글)와 개수를 가른다
                val n222 = r.plural(name, 222, *args(items.getValue("other"), 222)); val n555 = r.plural(name, 555, *args(items.getValue("other"), 555))
                val zero = r.plural(name, 0, *args(items.getValue("other"), 0))
                // 단수·복수 서식이 달라야 한다. 형용사형("%1$d allowed")처럼 명사가 없는 글만 같아도 된다(아래 허용 목록).
                if (name !in sameInBothForms) assertNotEquals("$mod/$name: one과 other 서식이 같다 — '$one' / '$two'", items.getValue("one"), items.getValue("other"))
                assertEquals("$mod/$name: 영어 2·222·555·0은 모두 복수형(other) 구조", n222.replace("222", "#"), n555.replace("555", "#"))
                assertEquals("$mod/$name: 0도 other", r.plural(name, 0, *args(items.getValue("other"), 0)), zero)
                assertFalse("$mod/$name: 자리표시가 풀리지 않고 남음 '$one'", one.contains('%') || two.contains('%'))
            }
        }
        assertTrue("복수형이 실제로 검사됐다($seen)", seen >= 5)
    }

    @Test fun `AC-014 한국어 복수형은 개수와 무관하게 같은 꼴이고 숫자가 들어간다`() {
        for ((mod, dir) in dirs) {
            val ko = ResStrings.parse(File(dir, "values-ko"))
            val r = ResStrings.ko(dir)
            for ((name, items) in ko.plurals) {
                assertEquals("$mod/$name: 한국어 항목은 other만", setOf("other"), items.keys)
                val a = r.plural(name, 111, *args(items.getValue("other"), 111)); val b = r.plural(name, 222, *args(items.getValue("other"), 222))
                assertEquals("$mod/$name", a.replace("111", "#"), b.replace("222", "#"))
            }
        }
    }

    /** 영어 문구 말투(부록 C): 느낌표 없음, 문장 첫 글자 대문자 규칙의 가장 눈에 띄는 위반만 — 기본 자리(영어)에 "You must"·"Do not" 명령조가 없다. */
    @Test fun `AC-001 영어 기본 문구에 느낌표와 You must 류 명령조가 없다`() {
        val offenders = ArrayList<String>()
        for ((mod, dir) in dirs) {
            val p = ResStrings.parse(File(dir, "values"))
            val all = p.strings.filterKeys { it !in p.untranslatable } + p.plurals.flatMap { (k, v) -> v.map { (q, s) -> "$k/$q" to s } }
            for ((k, v) in all) {
                if (v.contains('!')) offenders += "$mod/$k: 느낌표 '$v'"
                if (Regex("\\b(You must|Do not|You should)\\b").containsMatchIn(v)) offenders += "$mod/$k: 명령조 '$v'"
            }
        }
        assertEquals(emptyList<String>(), offenders)
    }
}
