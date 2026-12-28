package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.FingerprintRisk.ALL
import io.github.yesman9692.errandy.safety.policy.FingerprintRisk.BOTH
import io.github.yesman9692.errandy.safety.policy.FingerprintRisk.MONEY
import io.github.yesman9692.errandy.safety.policy.FingerprintRisk.PLAN
import io.github.yesman9692.errandy.safety.policy.FingerprintRisk.START
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.ui.policy.LevelActivity
import io.github.yesman9692.errandy.safety.ui.policy.LevelDraft
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기획서 13.4~13.6 (버전 21-B2): 설정을 바꿀 때의 경고·요청·화면 값. */
class FingerprintWarningTest {
    private fun knobs(vararg v: Pair<Knob, String>): KnobSettings = KnobSettings(InMemoryStore()).also { k ->
        k.setVerified(Knob.K30, "full"); v.forEach { k.setVerified(it.first, it.second) }
    }
    private fun draft(k: KnobSettings) = LevelDraft(LevelPresets.levelOf(k.get(Knob.K30), k.get(Knob.K36)), Knob.values().associateWith { k.get(it) })
    private fun risks(k: KnobSettings, edit: LevelDraft.() -> Unit) = draft(k).apply(edit).plan().fingerprintRisks

    @Test fun eachWarningFollowsTheStateAfterSaving() {
        assertEquals(listOf(MONEY), risks(knobs()) { set(Knob.K36, "errandy_in_plan") })
        assertEquals(listOf(START), risks(knobs()) { set(Knob.K37, "off") })
        assertEquals(listOf(START, PLAN), risks(knobs()) { set(Knob.K37, "off"); set(Knob.K38, "off") })
        assertEquals(listOf(PLAN), risks(knobs(Knob.K37 to "off")) { set(Knob.K38, "off") })
        assertEquals(listOf(BOTH), risks(knobs()) { set(Knob.K36, "errandy_in_plan"); set(Knob.K37, "off") })
        assertEquals(listOf(ALL), risks(knobs()) { set(Knob.K36, "errandy_in_plan"); set(Knob.K37, "off"); set(Knob.K38, "off") })
        // 이미 반대쪽이 꺼져 있어도 저장 뒤 모습으로
        assertEquals(listOf(BOTH), risks(knobs(Knob.K37 to "off")) { set(Knob.K36, "errandy_in_plan") })
        assertEquals(listOf(ALL), risks(knobs(Knob.K36 to "errandy_in_plan", Knob.K37 to "off")) { set(Knob.K38, "off") })
        // 지문을 줄이지 않는 넓히기에는 없다
        assertEquals(emptyList<FingerprintRisk>(), risks(knobs()) { set(Knob.K36, "errandy") })
        assertEquals(emptyList<FingerprintRisk>(), risks(knobs(Knob.K37 to "off")) { set(Knob.K31, "on") })
    }

    @Test fun raisingTheLevelWithFingerprintsAlreadyOffWarnsAgain() {
        val view = knobs(Knob.K36 to "errandy_in_plan", Knob.K37 to "off", Knob.K38 to "off")
        view.setVerified(Knob.K30, "read_only")
        val end = ChangePlan(listOf(SettingChange.KnobSet(Knob.K30, "read_only", "full"))).rebased(1) { view.get(it) }
        assertEquals(listOf(ALL), end.fingerprintRisks)
        assertTrue(end.needsBiometric)
        assertEquals(listOf(START), risks(knobs(Knob.K37 to "off")) { pick(3) })
    }

    @Test fun turningOnNeedsNoFingerprintAndStartOnBringsReplanOn() {
        val s = InMemoryStore(); val k = KnobSettings(s)
        k.setVerified(Knob.K37, "off"); k.setVerified(Knob.K38, "off")
        val d = draft(k).apply { set(Knob.K37, "on") }
        assertEquals("on", d.value(Knob.K38))
        assertFalse(d.plan().needsBiometric)
        SettingsApplier(k, BlockListStore(s)).apply(listOf(SettingChange.KnobSet(Knob.K37, "off", "on")))
        assertEquals("on", k.get(Knob.K37)); assertEquals("on", k.get(Knob.K38))
    }

    @Test fun choosingHandOverAgainKeepsTheNewValueButSwitchingDropsIt() {
        val k = knobs(Knob.K36 to "errandy_in_plan")
        assertFalse(draft(k).apply { pick(3) }.dirty)
        assertEquals("user", draft(k).apply { pick(2) }.value(Knob.K36))
        assertEquals("errandy", draft(k).apply { pick(2); pick(3) }.let { it.value(Knob.K36).takeIf { v -> v != "errandy_in_plan" } ?: "errandy" })
        assertTrue(SettingsRules.levelChange(3, 3, { k.get(it) }).knobs.isEmpty())
    }

    @Test fun warningTextsConfirmsAndFooterInBothLanguages() {
        val plan = draft(knobs()).apply { set(Knob.K36, "errandy_in_plan"); set(Knob.K37, "off"); set(Knob.K38, "off") }.plan()
        val sheet = SettingsSheet.of(plan, null, null)
        assertEquals(1, sheet.bigWarnings.size); assertEquals(1, sheet.secondConfirms.size)
        val ko = sheet.bigWarnings.single().resolve(TestTexts.ko)
        assertTrue(ko, ko.contains("계획도 Claude가 혼자 바꿀 수 있어요")); assertFalse(ko, ko.contains("**"))
        val en = sheet.bigWarnings.single().resolve(TestTexts.en)
        assertTrue(en, en.contains("Claude can also change the plan by itself")); assertFalse(en, en.contains("**"))
        assertTrue(sheet.footer!!.resolve(TestTexts.ko).startsWith("꺼져 있는 동안"))
        for (r in FingerprintRisk.values()) for (t in listOf(TestTexts.ko, TestTexts.en)) for (id in listOf(r.head, r.body, r.footer, r.confirm)) assertTrue(t.get(id).isNotBlank())
        // 계획 > 시작 > 돈
        assertEquals(PLAN.footer, (draft(knobs()).apply { set(Knob.K37, "off"); set(Knob.K38, "off") }.plan().riskFooter as io.github.yesman9692.errandy.safety.text.TextRef).id)
        assertNull(draft(knobs()).apply { set(Knob.K36, "errandy") }.plan().riskFooter)
    }

    private fun parse(k: KnobSettings, vararg c: Pair<String, String>): PlanParse = SettingsRules.parseRequest(
        JSONObject().put("changes", JSONArray(c.map { JSONObject().put("key", it.first).put("value", it.second) })),
        LevelPresets.levelOf(k.get(Knob.K30), k.get(Knob.K36)), { k.get(it) }, { null }) { true }

    @Test fun requestsFollowTheSameRules() {
        val on = parse(knobs(), "K38" to "off") as PlanParse.Err
        assertEquals(ErrorCodes.INVALID_ARGS, on.code); assertEquals("K38 only applies when K37 is off", on.detail)
        assertEquals(ErrorCodes.INVALID_ARGS, (parse(knobs(Knob.K37 to "off"), "K37" to "on", "K38" to "off") as PlanParse.Err).code)
        val both = (parse(knobs(), "K37" to "off", "K38" to "off") as PlanParse.Ok).plan
        assertTrue(both.needsBiometric); assertEquals(listOf(START, PLAN), both.fingerprintRisks)
        val tap = (parse(knobs(), "K36" to "errandy_in_plan") as PlanParse.Ok).plan
        assertEquals(listOf(MONEY), tap.fingerprintRisks)
        assertFalse((parse(knobs(Knob.K37 to "off"), "K37" to "on") as PlanParse.Ok).plan.needsBiometric)
        val withLevel = (parse(knobs(), "level" to "handle", "K37" to "off") as PlanParse.Ok).plan
        assertEquals(listOf(START), withLevel.fingerprintRisks)
    }

    /** L-13: "부탁하신 적이 없으면 거절" 줄은 지문을 줄이는 Claude 요청 창에만. */
    @Test fun notAskedHintOnlyOnRequestedFingerprintWarnings() {
        val off = draft(knobs()).apply { set(Knob.K37, "off") }.plan()
        val asked = SettingsSheet.of(off, "claude.ai", null)
        assertEquals("부탁하신 적이 없으면 거절해 주세요.", asked.askedHint!!.resolve(TestTexts.ko))
        assertTrue(asked.textLines().contains(asked.askedHint))
        assertTrue(asked.askedHint!!.resolve(TestTexts.en).contains("decline"))
        assertNull("직접 바꿀 때", SettingsSheet.of(off, null, null).askedHint)
        assertNull("지문과 무관한 요청", SettingsSheet.of(draft(knobs()).apply { set(Knob.K31, "on") }.plan(), "claude.ai", null).askedHint)
    }

    /** L-15: 한글 사이에만 줄바꿈 금지 자리를 둔다 — 띄어쓰기·영어·숫자에는 없다. */
    @Test fun koreanWordsAreNotSplitButSpacesStillBreak() {
        assertEquals(listOf(1, 4), io.github.yesman9692.errandy.safety.ui.policy.KeepWords.joinPoints("있어 금액"))
        assertEquals(emptyList<Int>(), io.github.yesman9692.errandy.safety.ui.policy.KeepWords.joinPoints("Money can leave 30,000 K36"))
    }

    @Test fun alwaysKeptRowsShrinkWhenTheyCanBeTurnedOff() {
        assertEquals(5, LevelActivity.keptRows("on", "on").size)
        assertEquals(5, LevelActivity.keptRows("off", "on").size)
        assertEquals(3, LevelActivity.keptRows("off", "off").size)
    }
}
