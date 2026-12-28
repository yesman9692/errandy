package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.safety.text.Headed
import io.github.yesman9692.errandy.safety.text.TestTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 검수 M-1: 큰 경고의 머리·보충 설명과 단계 요약의 라벨·값은 글 구조로 따로 넘어온다.
 * 화면이 풀린 글을 " — "·": "로 자르지 않으므로, 번역이 구두점을 바꿔도 구조가 이 시험을 통해 지켜진다.
 */
class HeadedWarningStructureTest {
    private val langs = listOf("ko" to TestTexts.ko, "en" to TestTexts.en)
    private fun app(fin: Boolean, susp: Boolean) = AppRef("com.example.bank", "Example Bank", fin, susp)

    @Test fun `금융 앱 허용 경고는 두 언어 모두 머리와 보충 설명이 따로 있다`() {
        for (susp in listOf(false, true)) {
            val fin = !susp
            val w = ChangePlan(listOf(SettingChange.AllowApps(listOf(app(fin, susp))))).bigWarnings.single()
            assertTrue("Headed 구조", w is Headed)
            w as Headed
            for ((lang, t) in langs) {
                assertNotNull("$lang 보충 설명(rest)이 있다", w.rest)
                assertTrue("$lang 머리가 비지 않음", w.head.resolve(t).isNotBlank())
                assertTrue("$lang 보충 설명이 비지 않음", w.rest!!.resolve(t).isNotBlank())
                assertFalse("$lang 머리에 자르는 표시가 없다", w.head.resolve(t).contains(" — "))
            }
        }
    }

    @Test fun `K7 K8 K34 끄기 경고는 머리와 나머지가 두 언어에서 비지 않고 평문은 머리 — 나머지다`() {
        for (k in listOf(Knob.K7, Knob.K8, Knob.K34)) {
            val w = ChangePlan(listOf(SettingChange.KnobSet(k, "on", "off"))).bigWarnings.single() as Headed
            for ((lang, t) in langs) {
                val h = w.head.resolve(t); val r = w.rest!!.resolve(t)
                assertTrue("$lang $k 머리", h.isNotBlank()); assertTrue("$lang $k 나머지", r.isNotBlank())
                assertEquals(h + " — " + r, w.resolve(t))
            }
        }
    }

    @Test fun `금융 앱 보충 설명은 평문에 들어가지 않는다 - 옛 글과 같다`() {
        val w = ChangePlan(listOf(SettingChange.AllowApps(listOf(app(true, false))))).bigWarnings.single() as Headed
        for ((_, t) in langs) assertEquals(w.head.resolve(t), w.resolve(t))
    }

}
