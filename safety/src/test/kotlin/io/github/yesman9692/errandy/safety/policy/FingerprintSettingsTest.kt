package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.core.DeviceChecks
import io.github.yesman9692.errandy.safety.core.SafetyStatusReaderImpl
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기획서 13.2~13.3 (버전 21): 처음 계획 안이면 바로, 시작할 때 지문, 계획을 바꿀 때 지문. */
class FingerprintSettingsTest {
    private val eats = "com.coupang.eats"
    private val shop = "맛있는 집"
    private var presses = 0

    private fun env(k36: String = "errandy_in_plan", k37: String = "on", k38: String = "on"): Env {
        val e = Env()
        e.knobs.setVerified(Knob.K36, k36); e.knobs.setVerified(Knob.K37, k37); e.knobs.setVerified(Knob.K38, k38)
        e.add(PlanTool(e.engine, { if (it == "쿠팡이츠") AppRes.Found(eats, "쿠팡이츠") else AppRes.NotFound }) { e.now })
        return e
    }

    private fun line(max: Long = 20_000, count: Int = 2, to: String? = shop) =
        JSONObject().put("app", "쿠팡이츠").put("max", max).put("currency", "KRW").put("count", count).apply { to?.let { put("to", it) } }

    private fun Env.plan(key: String = "pay", line: JSONObject = line(), ch: String = "c1"): JSONObject =
        send("phone_plan", JSONObject().put("title", "t").put("steps", JSONArray(listOf("s"))).put("apps", JSONArray(listOf("쿠팡이츠"))).put(key, line), ch = ch)

    private fun Env.pay(amount: Long? = 10_000, to: String? = shop, ch: String = "c1"): JSONObject {
        add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, eats, "단추${presses++}", value = krw(amount), recipient = to, does = Does.MONEY))
        return send("phone_tap", ch = ch)
    }

    private fun Env.windows() = presenter.shown

    // ---------- 13.2 처음 계획 안이면 바로 ----------
    @Test fun matchingPressGoesWithoutAWindowAndUsesTheCountAndAmount() {
        val e = env(); assertTrue(e.plan().optBoolean("ok")); assertEquals(1, e.windows())
        val r = e.pay(amount = 8_000, to = "맛있는집") // normRecipient: 공백 무시
        assertTrue(r.toString(), r.optBoolean("ok")); assertEquals(1, e.windows())
        assertEquals("plan", r.getJSONObject("result").getString("approval"))
        assertEquals(1, e.engine.livePlan()!!.remainingJson(e.now).getJSONObject("pay").getInt("left"))
        assertEquals(12_000, e.engine.livePlan()!!.remainingJson(e.now).getJSONObject("pay").getLong("amount_left"))
        e.pay(amount = 12_000); assertEquals("남은 금액과 같으면 통과", 1, e.windows())
        e.pay(amount = 0); assertEquals("횟수를 다 쓰면 지문 창", 2, e.windows()); assertTrue(e.presenter.lastBio)
    }

    @Test fun afterAnUnreadAmountTheNextPaymentAsksTheFingerprint() {
        val e = env(); e.plan(line = line(max = 30_000, count = 2))
        e.pay(amount = null); assertEquals("금액을 못 읽으면 지문 창", 2, e.windows())
        e.pay(amount = 25_000); assertEquals("남은 금액을 알 수 없으니 지문 창", 3, e.windows()); assertTrue(e.presenter.lastBio)
    }

    @Test fun restoreNarrowsOnlyTheInPlanValue() {
        for ((before, after) in listOf("errandy_in_plan" to "errandy", "errandy" to "errandy", "user" to "user", "off" to "off")) {
            val e = env(before, "off", "off")
            val device = object : DeviceChecks { override fun accessibilityOn() = true; override fun notificationAccessOn() = true; override fun screenLockSet() = true }
            SafetyStatusReaderImpl(e.engine, LevelStore(e.knobs), device).restoreFingerprints()
            assertEquals(before, after, e.knobs.get(Knob.K36))
            assertEquals("on", e.knobs.get(Knob.K37)); assertEquals("on", e.knobs.get(Knob.K38))
        }
    }

    @Test fun anythingThatDoesNotMatchAsksTheFingerprint() {
        fun asks(label: String, planTo: String? = shop, amount: Long? = 10_000, to: String? = shop, ch: String = "c1", count: Int = 2) {
            val e = env(); e.plan(line = line(count = count, to = planTo)); assertEquals(1, e.windows())
            val r = e.pay(amount, to, ch)
            assertEquals(label, 2, e.windows()); assertTrue(label, e.presenter.lastBio)
            assertTrue("$label: 거부가 아니라 창", r.optBoolean("ok"))
        }
        asks("다른 연결 기기", ch = "c2")
        asks("금액 초과", amount = 20_001)
        asks("금액 못 읽음", amount = null)
        asks("누를 때 받는 분 없음", to = null)
        asks("계획에 받는 분 없음", planTo = null)
        asks("둘 다 없음", planTo = null, to = null)
        asks("다른 이름", to = "맛있는 집 2호점")
        asks("비슷한 이름", to = "$shop 님")

        val none = env(); none.pay(); assertEquals("계획 없음", 1, none.windows())
    }

    @Test fun moneyLineAndSwappedLineCompareThatLinesPayee() {
        val e = env(); e.plan("money", line(count = 1, to = "김철수"))
        e.pay(to = "김철수") // 결제 앱의 누름 → 송금 줄로 바꿔 보고 그 줄의 to와 견준다
        assertEquals(1, e.windows())
        val f = env(); f.plan("money", line(count = 1, to = "김철수")); f.pay(to = "김*수"); assertEquals(2, f.windows())
    }

    @Test fun payeeDiffersIsShownAsTheReasonForPayToo() {
        for (k36 in listOf("errandy", "errandy_in_plan")) {
            val e = env(k36); e.plan(); e.pay(to = "다른 집")
            val ask = e.presenter.lastStruct!!.money!!
            assertEquals(k36, PlanMismatch.OTHER_PAYEE, ask.mismatch); assertEquals(shop, ask.plannedTo)
        }
    }

    @Test fun payToIsCheckedLikeMoneyTo() {
        val e = env()
        for (bad in listOf("", "가\n나", "a‮b")) {
            val r = e.plan(line = line(to = bad)).getJSONObject("result")
            assertEquals(bad, "pay.to", r.getString("key"))
        }
        assertEquals(0, e.windows())
    }

    @Test fun otherThreeValuesBehaveAsBefore() {
        val errandy = env("errandy"); errandy.plan(); errandy.pay(); assertEquals("지문 뒤 Errandy는 계획 안이어도 창", 2, errandy.windows())
        val user = env("user"); user.plan(); val u = user.pay()
        assertEquals(1, user.windows()); assertEquals(ErrorCodes.DENIED_BY_POLICY, u.optString("error"))
        val off = env("off"); assertEquals("pay", off.plan().getJSONObject("result").getString("key"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, off.pay().optString("error")); assertEquals(0, off.windows())
    }

    @Test fun startWindowSaysWhoTapsTheLastButton() {
        for ((k36, tap) in listOf("errandy" to MoneyTap.RANDY, "errandy_in_plan" to MoneyTap.IN_PLAN, "user" to MoneyTap.USER)) {
            val e = env(k36); e.plan()
            assertEquals(tap, e.presenter.lastPlan!!.view!!.moneyTap)
            assertEquals(shop, e.presenter.lastPlan!!.view!!.items.first().to)
            assertFalse(e.presenter.lastPlan!!.askingAgain)
        }
    }

    // ---------- 13.3·13.4 값 ----------
    @Test fun defaultsAndCorruptValuesAreTheCarefulOnes() {
        val store = InMemoryStore(); val k = KnobSettings(store)
        assertEquals("on", k.get(Knob.K37)); assertEquals("on", k.get(Knob.K38)); assertEquals("user", k.get(Knob.K36))
        for (old in listOf("off", "user", "errandy")) { store.putString("knob.k36", old); assertEquals("옛 저장값 유지", old, k.get(Knob.K36)) }
        store.putString("knob.k36", "x"); store.putString("knob.k37", "x"); store.putString("knob.k38", "x")
        assertEquals("off", k.get(Knob.K36)); assertEquals("on", k.get(Knob.K37)); assertEquals("on", k.get(Knob.K38))
        assertEquals(3, LevelPresets.levelOf("full", "errandy_in_plan"))
        assertEquals(1, LevelPresets.levelOf("read_only", "errandy_in_plan"))
    }

    // ---------- 13.3 시작할 때 지문 끔 ----------
    @Test fun startFingerprintOffStartsWithoutAWindowAndLeavesARecord() {
        val e = env(k37 = "off")
        val audits = ArrayList<String>(); e.engine.planAudit = { audits += it }
        val frame = e.plan()
        assertTrue(frame.getJSONObject("result").getBoolean("granted")); assertEquals(0, e.windows())
        assertTrue(audits.toString(), audits.any { it.startsWith("PLAN_ISSUED") && it.endsWith("bio=off") })
        val logged = frame.getJSONArray(Dispatcher.NO_WINDOW_PLAN).getJSONObject(0)
        assertEquals("pay", logged.getString("kind")); assertEquals(2, logged.getInt("count")); assertEquals(20_000, logged.getLong("amount"))
        assertFalse("받는 분은 남기지 않는다", frame.getJSONArray(Dispatcher.NO_WINDOW_PLAN).toString().contains(shop))
        assertTrue(e.pay().optBoolean("ok")); assertEquals("지문 0번", 0, e.windows())
    }

    @Test fun startWithFingerprintLeavesNoNoWindowRecord() {
        val e = env(); assertFalse(e.plan().has(Dispatcher.NO_WINDOW_PLAN)); assertEquals(1, e.windows())
    }

    @Test fun startFingerprintOffStillRefusesWhereTheWindowWouldHave() {
        val locked = env(k37 = "off"); locked.probe.locked = true
        assertEquals(ErrorCodes.LOCKED, locked.plan().optString("error")); assertNull(locked.engine.livePlan())

        val view = env(k37 = "off"); view.knobs.setVerified(Knob.K30, "read_only")
        assertFalse(view.plan().optBoolean("ok")); assertNull(view.engine.livePlan())

        val cooling = env(k37 = "off"); cooling.engine.notePlanDenied()
        assertEquals(ErrorCodes.PLAN_COOLDOWN, cooling.plan().optString("error")); assertNull(cooling.engine.livePlan())

        val busy = env(k37 = "off", k38 = "off")
        var got: NoWindowIssue? = null
        busy.presenter.during = { got = busy.engine.issuePlanWithoutWindow(PlanGrant(PlanSpec(listOf(eats)), "c1", busy.now), busy.engine.generation("c1")) }
        busy.pay()
        assertEquals(NoWindowIssue.REFUSED, got); assertNull(busy.engine.livePlan())

        val stale = env(k37 = "off")
        val born = stale.engine.generation("c1"); stale.engine.endPlan(PlanEnd.FINISH)
        assertEquals(NoWindowIssue.REFUSED, stale.engine.issuePlanWithoutWindow(PlanGrant(PlanSpec(listOf(eats)), "c1", stale.now), born))
    }

    @Test fun togetherLevelStillHasTheUserTapMoneyWithStartFingerprintOff() {
        val e = env("user", k37 = "off"); e.plan(); assertEquals(0, e.windows())
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.pay().optString("error"))
    }

    // ---------- 13.3 계획을 바꿀 때 지문 ----------
    /** [before]가 일어난 [after] 뒤의 새 계획이 창을 띄우나. */
    private fun asksAgain(after: Long = 61_000, k38: String = "on", ch: String = "c1", before: Env.() -> Unit): Boolean {
        val e = env(k37 = "off", k38 = k38)
        e.before(); e.now += after
        e.presenter.outcome = ApprovalOutcome.APPROVED; e.presenter.during = null
        val n = e.windows()
        val p = e.plan(ch = ch); assertTrue(p.toString(), p.optBoolean("ok"))
        val asked = e.windows() > n
        if (asked) assertTrue(e.presenter.lastPlan!!.askingAgain)
        return asked
    }

    @Test fun aSecondPlanWithinAnHourAsks() {
        assertTrue("계획 시작", asksAgain { plan() })
        assertTrue("phone_finish 뒤", asksAgain { plan(); engine.onCommandArrived(true, "c1") })
        assertTrue("다른 연결", asksAgain(ch = "c2") { plan() })
        assertTrue("화면 꺼짐", asksAgain { plan(); engine.onScreenOffOrLocked() })
        assertTrue("계획 없는 돈 창 거절", asksAgain { presenter.outcome = ApprovalOutcome.DENIED; pay() })
        assertTrue("돈 창 시간 초과", asksAgain { presenter.outcome = ApprovalOutcome.TIMEOUT; pay() })
        assertTrue("창이 스스로 닫힘", asksAgain { presenter.outcome = ApprovalOutcome.CANCELLED; pay() })
        assertTrue("중간 창 거절", asksAgain {
            presenter.outcome = ApprovalOutcome.DENIED
            add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, eats, "지움", does = Does.DELETE)); send("phone_tap", ch = "c1")
        })
    }

    @Test fun approvedMoneyWindowAloneDoesNotStamp() {
        assertFalse("승인으로 끝난 창은 기준이 아니다", asksAgain { pay() })
    }

    @Test fun theHourBoundary() {
        assertTrue(asksAgain(after = 59 * 60_000L + 59_000) { plan() })
        assertFalse(asksAgain(after = 60 * 60_000L) { plan() })
        val back = env(k37 = "off"); back.plan(); back.now -= 3_600_000
        assertEquals("시계가 뒤로", PlanStart.ASK_AGAIN, back.engine.planStartAsk())
        assertFalse("K38 끔", asksAgain(k38 = "off") { plan() })
    }

    @Test fun noWindowAfterAWindowlessPlanWhenK38IsOffButAStartedOneStillStamps() {
        val e = env(k37 = "off", k38 = "off"); e.plan(); e.plan(); assertEquals(0, e.windows())
        e.knobs.setVerified(Knob.K38, "on"); e.plan(); assertEquals("설정과 무관하게 늘 찍는다", 1, e.windows())
    }

    @Test fun denyingTheRepeatWindowCoolsDown() {
        val e = env(k37 = "off"); e.plan(); e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals(ErrorCodes.APPROVAL_DENIED, e.plan().optString("error")); assertNull(e.engine.livePlan())
        assertEquals(ErrorCodes.PLAN_COOLDOWN, e.plan().optString("error"))
    }

    @Test fun turningTheStartFingerprintOffClearsTheMark() {
        val e = env(); e.plan(); assertEquals(1, e.windows())
        e.knobs.setVerified(Knob.K37, "off")
        e.plan(); assertEquals("방금 껐으면 첫 계획은 창 없이", 1, e.windows())
        e.plan(); assertEquals(2, e.windows())
        e.knobs.setVerified(Knob.K37, "off"); e.plan(); assertEquals("끔 → 끔은 지우지 않는다", 3, e.windows())
    }

    @Test fun startFingerprintOnAlwaysAsksWithoutTheExtraLine() {
        val e = env(k38 = "off"); e.plan(); e.now += 2 * 3_600_000L; e.plan(); assertEquals(2, e.windows()); assertFalse(e.presenter.lastPlan!!.askingAgain)
    }
}
