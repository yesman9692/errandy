package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.PlanSchema
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.HandoffTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 계획은 값으로 견준다(기획서 5.3): Claude가 누르며 적은 `to`·`amount`와 계획의 줄을 맞춰 보고, 화면 글은 쓰지 않는다.
 * 그리고 계획에 `minutes`·결제 한도 같은 옛 칸이 없다는 것, 돈만 든 계획이 단계 2에서도 받아진다는 것.
 */
class PlanByClaudeValueTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"
    private val store = "com.android.vending"
    private val dialer = "com.samsung.android.dialer"

    private fun resolver(n: String): AppRes = when (n) {
        "쿠팡이츠" -> AppRes.Found(eats, "쿠팡이츠"); "카카오톡" -> AppRes.Found(talk, "카카오톡")
        "스토어" -> AppRes.Found(store, "스토어"); "전화" -> AppRes.Found(dialer, "전화"); else -> AppRes.NotFound
    }

    private fun toolEnv(k36: String = "errandy"): Env {
        val e = Env(); e.knobs.setVerified(Knob.K36, k36)
        e.bl.allow(listOf(store, dialer), e.proof(), nowMs = e.now)
        e.add(PlanTool(e.engine, ::resolver) { e.now })
        return e
    }

    private fun base(apps: List<String>) = JSONObject().put("title", "t").put("steps", JSONArray(listOf("s"))).put("apps", JSONArray(apps))

    private fun Env.press(does: Does, pkg: String, to: String? = null, amount: Long? = null, ch: String = "c1", n: Int = 0): JSONObject {
        add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, pkg, "단추$n", value = krw(amount), recipient = to, does = does))
        return send("phone_tap", ch = ch)
    }

    // ---------- 받는 사람 이름 ----------
    @Test fun sameNamePassesDifferentNameAsksAndCountRunsOut() {
        val e = Env(); e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 2))), "c1", e.now))
        assertTrue(e.press(Does.SEND, talk, "엄마", n = 1).optBoolean("ok")); assertEquals(0, e.presenter.shown)
        e.press(Does.SEND, talk, "아빠", n = 2); assertEquals("다른 이름은 창", 1, e.presenter.shown)
        e.press(Does.SEND, talk, "엄마", n = 3); assertEquals("둘째는 계획 안", 1, e.presenter.shown)
        e.press(Does.SEND, talk, "엄마", n = 4); assertEquals("횟수를 다 쓰면 창", 2, e.presenter.shown)
    }

    // ---------- 금액이 계획 한도를 넘음: 돈 창의 까닭으로 보인다 ----------
    @Test fun amountOverThePlannedLimitShowsAsAReasonOnTheMoneyWindow() {
        val e = Env(); e.knobs.setVerified(Knob.K36, "errandy")
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), moneyPkg = eats, moneyMax = krw(10_000), moneyCount = 5, moneyTo = "가게"), "c1", e.now))
        e.press(Does.MONEY, eats, "다른 곳", 4_000)
        assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
        assertEquals(PlanMismatch.OTHER_PAYEE, e.presenter.lastStruct!!.money?.mismatch)
        e.press(Does.MONEY, eats, "가게", 4_000, n = 1)
        assertNull("계획 안이어도 지문창은 뜬다(5.1 5번): ${e.presenter.lastStruct!!.money}", e.presenter.lastStruct!!.money?.mismatch); assertEquals(2, e.presenter.shown)
        e.press(Does.MONEY, eats, "가게", 15_000, n = 2)
        assertEquals(PlanMismatch.OVER_LIMIT, e.presenter.lastStruct!!.money?.mismatch); assertEquals(3, e.presenter.shown)
    }

    // ---------- H-1: 돈 지문 뒤의 그 결과에만 money_note, 다음 명령부터는 없음 ----------
    @Test fun moneyNoteRidesOnlyOnTheResultOfTheFingerprintedPress() {
        val e = Env(); e.knobs.setVerified(Knob.K36, "errandy")
        val first = e.press(Does.MONEY, eats, "가게", 4_000)
        assertTrue(first.toString(), first.getJSONObject("result").has("money_note"))
        e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, eats, "읽기", does = Does.NONE))
        val next = e.send("phone_read_screen", ch = "c1")
        assertTrue(next.toString(), next.optBoolean("ok", true))
        assertFalse(next.toString(), next.toString().contains("money_note"))
        val again = e.press(Does.NONE, eats, n = 1)
        assertFalse(again.toString(), again.toString().contains("money_note"))
    }

    // ---------- Claude가 금액을 적었지만 셀 수 없는 꼴("US$5.00"): "화면에 금액이 없다"가 아니라 "셀 수 없다"가 보인다 ----------
    @Test fun writtenButUncountableAmountShowsTheCannotCountReasonNotTheNoAmountOne() {
        val e = Env(); e.knobs.setVerified(Knob.K36, "errandy")
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), moneyPkg = eats, moneyMax = krw(10_000), moneyCount = 5, moneyTo = "가게"), "c1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, eats, "단추", value = null, recipient = "가게", does = Does.MONEY,
            moneyClaim = io.github.yesman9692.errandy.safety.tools.MoneyClaim("US$5.00", "가게", amountFound = true, toFound = true)))
        e.send("phone_tap", ch = "c1")
        val ask = e.presenter.lastStruct!!.money!!
        assertEquals(PlanMismatch.UNCOUNTABLE, ask.mismatch); assertEquals("US$5.00", ask.amount)
        val card = io.github.yesman9692.errandy.safety.ui.policy.PayCard.from(ask, io.github.yesman9692.errandy.safety.text.TestTexts.ko)
        assertEquals("US$5.00", card.rows.first { it.money }.value)
        assertTrue(card.whys.joinToString(), card.whys.single().contains("견줄 수 없어요"))
        assertTrue(card.allText().none { it.contains("화면에 금액이 없") })
    }

    // ---------- 단계 2(함께하기): 돈만 든 계획 ----------
    @Test fun moneyOnlyPlanIsAcceptedOnLevelTogetherAndSurvivesHumanOnlyAndHandoff() {
        val e = toolEnv("user")
        e.add(HandoffTool(e.engine))
        val r = e.send("phone_plan", base(listOf("쿠팡이츠")).put("money", JSONObject().put("app", "쿠팡이츠").put("max", 30_000).put("currency", "KRW").put("count", 1).put("to", "가게")), ch = "c1")
        assertTrue(r.toString(), r.getJSONObject("result").getBoolean("granted"))
        val shownAfterPlan = e.presenter.shown
        val d = e.press(Does.MONEY, eats, "가게", 5_000)
        assertEquals(ErrorCodes.DENIED_BY_POLICY, d.optString("error")); assertEquals(shownAfterPlan, e.presenter.shown)
        assertTrue("human_only 뒤에도 계획이 산다", e.engine.hasPlan())
        e.send("phone_handoff", JSONObject().put("action", "start").put("reason", "final_step").put("wait_s", 1), ch = "c1")
        e.engine.handoff.done()
        assertTrue("[다 했어요] 뒤에도 계획이 산다", e.engine.hasPlan())
    }

    @Test fun planOverTenMillionWonIsAccepted() {
        val e = toolEnv()
        val r = e.send("phone_plan", base(listOf("쿠팡이츠")).put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 20_000_000L).put("currency", "KRW").put("count", 1)), ch = "c1")
        assertTrue(r.toString(), r.getJSONObject("result").getBoolean("granted"))
    }

    @Test fun installAndCallInPlainAppsAreAcceptedInAPlan() {
        val e = toolEnv()
        val a = base(listOf("스토어", "전화")).put("install", JSONObject().put("store_app", "스토어").put("count", 1))
            .put("call", JSONArray().put(JSONObject().put("to", "엄마").put("count", 1)))
        val r = e.send("phone_plan", a, ch = "c1")
        assertTrue(r.toString(), r.getJSONObject("result").getBoolean("granted"))
        assertTrue(e.press(Does.INSTALL, store, n = 1).optBoolean("ok")); assertTrue(e.press(Does.CALL, dialer, "엄마", n = 2).optBoolean("ok"))
        assertEquals("계획 안", 1, e.presenter.shown) // 계획서 창 하나뿐
    }

    // ---------- 없앤 칸·빈 계획·보기만 ----------
    @Test fun minutesIsNoLongerAKey() {
        val a = base(listOf("쿠팡이츠")).put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 1000).put("currency", "KRW")).put("minutes", 20)
        val p = PlanSchema.parse(a) as PlanSchema.Parsed.Rejected
        assertEquals("minutes", p.key)
    }

    @Test fun emptyPlanTellsClaudeToStartWithoutOne() {
        val e = toolEnv()
        val r = e.send("phone_plan", base(listOf("쿠팡이츠")), ch = "c1").getJSONObject("result")
        assertEquals("scope", r.getString("key")); assertEquals("empty", r.getString("reason"))
        assertEquals("Nothing to approve here: start without a plan.", r.getString("message")); assertEquals(0, e.presenter.shown)
    }

    @Test fun readOnlyModeBlocksPlanEntirelyEvenIfPcCalls() {
        val e = toolEnv(); e.knobs.setVerified(Knob.K30, "read_only")
        val r = e.send("phone_plan", base(listOf("쿠팡이츠")).put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 1000).put("currency", "KRW")), ch = "c1")
        assertEquals(ErrorCodes.PLAN_DISABLED, r.optString("error")); assertEquals(0, e.presenter.shown); assertFalse(e.engine.hasPlan())
    }

    // ---------- 옮겨 온 시험: 기록·저장값 ----------
    @Test fun planUsedSurvivesFiveThousandClickLines() {
        val planFile = File.createTempFile("plan_audit", ".log"); val clickFile = File.createTempFile("click_audit", ".log")
        planFile.delete(); clickFile.delete()
        val plan = PlanAuditLog(planFile, keep = 2000, maxAgeMs = 30L * 24 * 3600 * 1000); val click = PlanAuditLog(clickFile)
        plan.record("PLAN_USED kind=PAY app=x krw=22900"); plan.record("EXEMPT_30S kind=SEND app=x")
        repeat(5000) { click.record("CLICK app=x kind=- rule=일반 name=n$it") }
        assertTrue(plan.recent(100).any { it.contains("PLAN_USED") } && plan.recent(100).any { it.contains("EXEMPT_30S") })
        assertTrue(click.recent(5000).size <= 1300 && click.recent(5).last().contains("n4999"))
        planFile.delete(); clickFile.delete()
    }

    @Test fun planLogDropsLinesOlderThanThirtyDays() {
        val f = File.createTempFile("plan_audit2", ".log"); f.delete()
        var now = 1_000_000_000_000L
        val log = PlanAuditLog(f, { now }, keep = 2000, maxAgeMs = 30L * 24 * 3600 * 1000)
        log.record("PLAN_USED old")
        now += 31L * 24 * 3600 * 1000
        log.record("PLAN_USED new"); repeat(100) { log.record("PLAN_ENDED x") }
        assertTrue(log.recent(500).none { it.contains("old") } && log.recent(500).any { it.contains("new") })
        f.delete()
    }

    @Test fun storedPlanLifeIsRemovedAtStartup() {
        val s = InMemoryStore(); s.putString("knob.k27", "15")
        SafetyBootstrap.migrate(s)
        assertEquals(null, s.getString("knob.k27"))
    }
}
