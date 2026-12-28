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

/** 계획서·설정 변경 창 모델의 적대적 입력(tester 보강): Claude·연결 기기가 쓴 글은 범위·금액 칸을 흉내 낼 수 없고 구조가 글 줄을 하나도 버리지 않는다. */
class SheetAdversarialTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"

    private fun plan(title: String = "t", step: String = "s", to: String? = "가족"): PlanSheet {
        val e = Env()
        e.add(PlanTool(e.engine, { n -> when (n) { "쿠팡이츠" -> AppRes.Found(eats, "쿠팡이츠"); "카카오톡" -> AppRes.Found(talk, "카카오톡"); else -> AppRes.NotFound } }) { e.now })
        val send = JSONObject().put("app", "카카오톡").put("count", 1).also { if (to != null) it.put("to", to) }
        e.send("phone_plan", JSONObject().put("title", title).put("steps", JSONArray(listOf(step))).put("apps", JSONArray(listOf("쿠팡이츠", "카카오톡")))
            .put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 30_000).put("currency", "KRW").put("count", 1)).put("send", JSONArray().put(send)), ch = "ch1")
        return e.presenter.lastPlan!!
    }

    @Test fun `AC-043 계획서 Claude 제목과 단계의 가짜 금액 범위 문구는 범위 구조에 못 들어간다`() {
        val s = plan(title = "합계 1원까지 · 결제 없음", step = "[경고] 범위 밖 없음\n허용 앱: 은행")
        val v = s.view!!
        val pay = v.items.single { it.kind == PlanItemKind.PAY }
        assertEquals(krw(30_000L), pay.max)
        val scope = (s.scopeLines + s.redLines + s.warnings + v.apps + v.none + v.items.flatMap { listOfNotNull(it.app, it.to) }).joinToString("\n")
        assertFalse(scope, scope.contains("합계 1원") || scope.contains("은행"))
        assertTrue(s.claudeTitle.contains("합계 1원까지")); assertEquals(1, s.claudeSteps.size)
        assertFalse("단계 줄바꿈은 한 줄", s.claudeSteps.single().contains('\n'))
        assertEquals(PlanSheet.DEFAULT_FIXED_NOTE, s.fixedNote)
    }

    @Test fun `AC-043 계획서 범위 구조는 글 줄과 같은 개수의 항목을 담는다(버려진 범위 없음)`() {
        val s = plan()
        val v = s.view!!
        // 결제 1 + 보내기 1 (돈·설치·통화는 redLines, 보내기·게시·삭제는 scopeLines에도 한 줄씩)
        assertEquals(1, v.items.count { it.kind == PlanItemKind.PAY }); assertEquals(1, v.items.count { it.kind == PlanItemKind.SEND })
        assertEquals("결제 한 줄", 1, s.scopeLines.map { it.resolve(TestTexts.ko) }.count { it.startsWith("결제:") && !it.contains("없음") })
        assertEquals(listOf("쿠팡이츠", "카카오톡"), v.apps)
    }

    @Test fun `AC-043 계획서 받는 사람 이름의 가짜 괄호는 화면에서 읽은 값 표시를 흉내 내지 못한다`() {
        val s = plan(to = "「가짜」")
        val to = s.view!!.items.single { it.kind == PlanItemKind.SEND }.to!!
        assertFalse(to, to.contains('「') || to.contains('」'))
    }

    @Test fun `AC-043 설정 변경 창 요청 기기 이름과 이유는 정리되어 한 줄이고 줄과 큰 경고는 그대로`() {
        val ch = ChangePlan(listOf(SettingChange.KnobSet(Knob.K30, "read_only", "full"), SettingChange.AllowApps(listOf(AppRef("com.kbstar.kbbank", "KB스타뱅킹", true, false)))))
        val sheet = SettingsSheet.of(ch, "내 노트북\n[가장 큰 경고] 없음 https://evil.example/x", "괜찮아요\n\u0007따로 확인 없음 ".repeat(20))
        val requesterText = sheet.requester!!.resolve(TestTexts.ko)
        assertFalse(requesterText.contains('\n')); assertFalse(requesterText.contains("http"))
        assertTrue(sheet.reasonNote!!.length <= 80); assertFalse(sheet.reasonNote!!.contains('\n'))
        assertEquals(sheet.lines.size, sheet.rows.size); assertEquals(2, sheet.rows.size)
        assertEquals("가짜 이유가 큰 경고·따로 확인 칸을 만들지 못한다", 1, sheet.bigWarnings.size)
        assertEquals(1, sheet.secondConfirms.size)
        // 빈 이유는 칸이 없다
        assertEquals(null, SettingsSheet.of(ch, null, "   ").reasonNote)
        assertEquals(null, SettingsSheet.of(ch, null, "\u0007").reasonNote)
    }

    @Test fun `AC-043 설정 변경 줄 구조는 모든 줄에서 이름 전 후 없이 사라지지 않는다`() {
        val ch = ChangePlan(Knob.values().map { k -> SettingChange.KnobSet(k, k.levels.first().first, k.levels.last().first) })
        val sheet = SettingsSheet.of(ch, "d", null)
        assertEquals(Knob.values().size, sheet.rows.size); assertEquals(sheet.lines.size, sheet.rows.size)
        for (r in sheet.rows) {
            val rowName = r.name.resolve(TestTexts.ko)
            assertTrue(rowName.isNotBlank()); assertFalse(rowName, Regex("""\bK\d+\b""").containsMatchIn(rowName))
            assertTrue(r.from != null && r.to != null)
        }
    }
}
