package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.PlanTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * tester 보강(AC-009 · M2a 단언 강도 점검): 기존 `SheetAdversarialTest`는 구조화 뒤 계획서·설정 변경 창의 글 줄을 **한국어로만** 풀어 단언한다.
 * 같은 적대 입력(Claude·연결 기기가 쓴 줄바꿈·가짜 범위 문구)을 영어로 풀어도 줄 수·범위 칸·큰 경고가 같고 한국어 글이 새지 않음을 확인한다.
 */
class SheetEnglishAdversarialTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en
    private val hangul = Regex("[\\uAC00-\\uD7A3]")

    private fun plan(title: String, step: String): PlanSheet {
        val e = Env()
        e.add(PlanTool(e.engine, { n -> when (n) { "Coupang Eats" -> AppRes.Found("com.coupang.eats", "Coupang Eats"); "KakaoTalk" -> AppRes.Found("com.kakao.talk", "KakaoTalk"); else -> AppRes.NotFound } }) { e.now })
        val send = JSONObject().put("app", "KakaoTalk").put("count", 1).put("to", "Mom")
        e.send("phone_plan", JSONObject().put("title", title).put("steps", JSONArray(listOf(step))).put("apps", JSONArray(listOf("Coupang Eats", "KakaoTalk")))
            .put("pay", JSONObject().put("app", "Coupang Eats").put("max", 30_000).put("currency", "KRW").put("count", 1)).put("send", JSONArray().put(send)), ch = "ch1")
        return e.presenter.lastPlan!!
    }

    @Test fun `AC-009 계획서 영어 범위 줄은 가짜 금액 문구에 속지 않고 줄 수가 한국어와 같다`() {
        val s = plan("Total 1 won only · no payments", "[Warning] nothing out of scope\nAllowed apps: bank")
        val koLines = s.scopeLines.map { it.resolve(ko) }; val enLines = s.scopeLines.map { it.resolve(en) }
        assertEquals(koLines.size, enLines.size)
        assertEquals("영어 결제 한 줄", 1, enLines.count { it.startsWith("Payment") && !it.contains("none", ignoreCase = true) })
        val v = s.view!!
        assertEquals(krw(30_000L), v.items.single { it.kind == PlanItemKind.PAY }.max)
        assertEquals(1, s.claudeSteps.size); assertFalse(s.claudeSteps.single().contains('\n'))
        // 영어로 푼 안내 글에 한글이 새지 않는다(Claude가 쓴 글·앱 이름·사용자 자료는 영어 값이라 한글 없음)
        for (l in enLines + s.redLines.map { it.resolve(en) } + s.warnings.map { it.resolve(en) }) assertFalse("영어 줄에 한글: $l", hangul.containsMatchIn(l))
    }

    @Test fun `AC-009 설정 변경 창은 영어에서도 요청 기기 이름이 한 줄이고 가짜 이유가 큰 경고를 만들지 못한다`() {
        val ch = ChangePlan(listOf(SettingChange.KnobSet(Knob.K30, "read_only", "full"), SettingChange.AllowApps(listOf(AppRef("com.kbstar.kbbank", "KB Bank", true, false)))))
        val sheet = SettingsSheet.of(ch, "My laptop\n[Biggest warning] none https://evil.example/x", "Fine\n\u0007No second confirm ".repeat(20))
        val requester = sheet.requester!!.resolve(en)
        assertFalse(requester.contains('\n')); assertFalse(requester.contains("http"))
        assertEquals(sheet.lines.size, sheet.rows.size); assertEquals(2, sheet.rows.size)
        assertEquals(1, sheet.bigWarnings.size); assertEquals(1, sheet.secondConfirms.size)
        assertEquals(sheet.bigWarnings.size, SettingsSheet.of(ch, "x", null).bigWarnings.size) // 이유 글이 있든 없든 같다
    }

    @Test fun `AC-009 모든 설정 줄 이름은 두 언어에서 비지 않고 내부 코드를 드러내지 않으며 한국어 판과 줄 수가 같다`() {
        val ch = ChangePlan(Knob.values().map { k -> SettingChange.KnobSet(k, k.levels.first().first, k.levels.last().first) })
        val sheet = SettingsSheet.of(ch, "d", null)
        assertEquals(Knob.values().size, sheet.rows.size)
        for (r in sheet.rows) {
            val k = r.name.resolve(ko); val e = r.name.resolve(en)
            assertTrue(k.isNotBlank() && e.isNotBlank())
            assertFalse(e, Regex("""\bK\d+\b""").containsMatchIn(e)); assertFalse("영어 이름에 한글: $e", hangul.containsMatchIn(e))
            assertFalse("한국어 이름과 영어 이름이 같다(번역 누락): $k", k == e)
            assertTrue(r.from != null && r.to != null)
            assertFalse("영어 '전'·'후' 값에 한글: ${r.from?.resolve(en)} → ${r.to?.resolve(en)}", hangul.containsMatchIn(r.from!!.resolve(en)) || hangul.containsMatchIn(r.to!!.resolve(en)))
        }
    }
}
