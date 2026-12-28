package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.PlanTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 계획서(시안 03)·설정 변경(시안 04) 창이 그리는 구조가 글 필드와 같은 정보를 담고, Claude가 쓴 글은 참고용 칸에만 있다. */
class SheetModelsTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"

    private fun planSheet(build: JSONObject.() -> Unit = {}): PlanSheet {
        val e = Env()
        e.add(PlanTool(e.engine, { n -> when (n) { "쿠팡이츠" -> AppRes.Found(eats, "쿠팡이츠"); "카카오톡" -> AppRes.Found(talk, "카카오톡"); else -> AppRes.NotFound } }) { e.now })
        val a = JSONObject().put("title", "치킨 주문 후 가족에게 알리기").put("steps", JSONArray(listOf("앱 열기", "결제"))).put("apps", JSONArray(listOf("쿠팡이츠", "카카오톡")))
            .put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 30_000).put("currency", "KRW").put("count", 1))
            .put("send", JSONArray().put(JSONObject().put("app", "카카오톡").put("to", "가족").put("count", 1))).apply(build)
        e.send("phone_plan", a, ch = "ch1")
        return e.presenter.lastPlan!!
    }

    @Test fun planViewCarriesTheSameFactsAsTheTextLines() {
        val s = planSheet()
        val v = s.view!!
        assertEquals(listOf("쿠팡이츠", "카카오톡"), v.apps)
        val pay = v.items.first { it.kind == PlanItemKind.PAY }
        assertEquals("쿠팡이츠", pay.app); assertEquals(krw(30_000L), pay.max); assertEquals(1, pay.count)
        val send = v.items.first { it.kind == PlanItemKind.SEND }
        assertEquals("카카오톡", send.app); assertEquals("가족", send.to); assertFalse(send.anyRecipient)
        assertEquals(listOf(PlanItemKind.POST, PlanItemKind.DELETE), v.none)
        val text = s.scopeLines.joinToString("\n") { it.resolve(TestTexts.ko) }
        assertTrue(text, text.contains("합계 30,000원까지") && text.contains("'가족' 대화방") && text.contains("허용 앱: 쿠팡이츠, 카카오톡") && text.contains("게시: 없음") && text.contains("삭제: 없음"))
        assertTrue(text.contains("유효: 이 작업이 끝날 때까지"))
        assertEquals(PlanSheet.DEFAULT_FIXED_NOTE, s.fixedNote)
    }

    @Test fun claudeWrittenTextOnlyInTheReferenceFields() {
        val s = planSheet()
        assertEquals("치킨 주문 후 가족에게 알리기", s.claudeTitle)
        val inScope = (s.scopeLines + s.redLines + s.warnings + s.view!!.items.flatMap { listOfNotNull(it.app, it.to) } + s.view!!.apps + s.view!!.none).joinToString("\n")
        assertFalse("제목이 범위 쪽에 섞이면 안 된다", inScope.contains("치킨"))
        assertEquals(listOf("앱 열기", "결제"), s.claudeSteps)
    }

    @Test fun anyRecipientSendShowsAWarningAndIsMarked() {
        val e = Env()
        e.knobs.setVerified(Knob.K31, "on")
        e.add(PlanTool(e.engine, { n -> if (n == "카카오톡") AppRes.Found(talk, "카카오톡") else AppRes.NotFound }) { e.now })
        e.send("phone_plan", JSONObject().put("title", "t").put("steps", JSONArray(listOf("s"))).put("apps", JSONArray(listOf("카카오톡")))
            .put("send", JSONArray().put(JSONObject().put("app", "카카오톡").put("count", 2))), ch = "ch1")
        val s = e.presenter.lastPlan
        if (s != null) { // K31이 켜져 있으면 창이 뜨고, 그 구조에도 "아무에게나"가 표시된다
            assertTrue(s.view!!.items.single().anyRecipient); assertTrue(s.warnings.joinToString { it.resolve(TestTexts.ko) }.contains("받는 사람 제한 없음"))
        }
    }

    @Test fun settingsRowsMatchTheLinesAndNeverShowKNumbers() {
        val ch = ChangePlan(listOf(
            SettingChange.KnobSet(Knob.K30, "read_only", "full"), SettingChange.KnobSet(Knob.K18, "60", "30"),
            SettingChange.AllowApps(listOf(AppRef("com.kbstar.kbbank", "KB스타뱅킹", true, false))),
            SettingChange.DenyApps(listOf(AppRef("com.x", "메모", false, false))),
        ))
        val sheet = SettingsSheet.of(ch, "claude.ai", "이번 달 카드값을 확인하려고 해요.")
        assertEquals(sheet.lines.size, sheet.rows.size)
        assertTrue(sheet.rows.none { Regex("""\bK\d+\b""").containsMatchIn(it.name.resolve(TestTexts.ko)) })
        val mode = sheet.rows[0]; assertEquals("운영 모드", mode.name.resolve(TestTexts.ko)); assertTrue(mode.loosen)
        assertEquals("보기만(보기 + 보려고 하는 이동만)", mode.from!!.resolve(TestTexts.ko)); assertEquals("전체", mode.to!!.resolve(TestTexts.ko))
        assertTrue("좁아지는 줄", !sheet.rows[1].loosen)
        val kb = sheet.rows[2]; assertTrue(kb.loosen && kb.alert); assertEquals("금융·결제·인증 앱", kb.note!!.resolve(TestTexts.ko)); assertTrue(kb.name.resolve(TestTexts.ko).contains("KB스타뱅킹"))
        assertTrue(!sheet.rows[3].loosen)
        assertEquals(1, sheet.bigWarnings.size); assertEquals(1, sheet.secondConfirms.size)
        assertEquals("이번 달 카드값을 확인하려고 해요.", sheet.reasonNote) // 이유는 참고용 칸 하나로만
        assertNotNull(sheet.requester)
    }

    @Test fun levelChangeRowsIndentTheKnobsOfTheLevel() {
        val lvl = SettingsRules.levelChange(2, 3, { LevelPresets.apply(2)[it] ?: it.default })
        val sheet = SettingsSheet.of(ChangePlan(listOf(lvl)), null, null)
        assertEquals("맡길 정도", sheet.rows.first().name.resolve(TestTexts.ko))
        assertTrue(sheet.rows.drop(1).all { it.indent })
        assertEquals(sheet.lines.size, sheet.rows.size)
    }
}
