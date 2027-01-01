package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 판정 표(기획서 5.1) 줄마다 한 번씩: 폰은 Claude가 답한 `does`와 사실(앱 차단·꺼 둔 일·거절 뒤 60초·계획 안/밖·단계)만으로 정한다.
 * 화면 글·단추 이름은 어디에도 들어가지 않는다 - 같은 `does`에 summary만 다르게 줘도 결과가 같다.
 */
class ClaudeJudgeTableTest {
    private val shop = "com.coupang.eats"
    private val talk = "com.kakao.talk"
    private val bank = "com.kbstar.kbbank"
    private val dialer = "com.samsung.android.dialer"
    private val store = "com.android.vending"

    private fun err(r: JSONObject) = r.optString("error")
    /** 거부의 까닭(cause)은 도구 결과에 실리지 않으므로 같은 요청을 관문에 직접 물어 본다. */
    private fun causeOf(e: Env, does: Does, pkg: String, to: String? = null, amount: Long? = null): String? =
        (runSuspend { e.engine.check(io.github.yesman9692.errandy.safety.tools.ActionRequest("phone_tap", pkg, Risk.LOW_WRITE, "단추", does = does, value = krw(amount), recipient = to)) }
            as? io.github.yesman9692.errandy.safety.tools.Decision.Deny)?.cause

    private fun env(k36: String = "errandy", k1: String? = null): Env {
        val e = Env()
        e.bl.allow(listOf(dialer, store, "com.samsung.android.app.routines"), e.proof(), nowMs = e.now)
        e.knobs.setVerified(Knob.K36, k36)
        if (k1 != null) e.knobs.setVerified(Knob.K1, k1)
        return e
    }

    private fun Env.press(does: Does?, pkg: String = shop, amount: Long? = null, to: String? = null, ch: String? = null, summary: String = "단추", tool: String = "phone_tap"): JSONObject {
        add(FakeTool(tool, Tier.FULL, Risk.LOW_WRITE, pkg, summary, value = krw(amount), recipient = to, does = does ?: Does.NONE))
        return send(tool, ch = ch)
    }

    private fun planOf(e: Env, spec: PlanSpec, ch: String = "c1") = e.engine.issuePlan(PlanGrant(spec, ch, e.now))

    // ---------- 1. 앞 관문 ----------
    @Test fun row1_blockedAppIsRefusedWhateverClaudeAnswers() {
        for (does in Does.entries) {
            val e = env()
            e.probe.wins = listOf(WindowInfo(talk), WindowInfo(bank)); e.handledByHand()
            val r = e.press(does, pkg = talk, to = "엄마", amount = 1000)
            assertEquals(does.name, ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(0, e.presenter.shown)
        }
    }

    // ---------- 2. 꺼 둔 일 ----------
    @Test fun row2_moneyWhenK36IsOffIsTurnedOffWithoutWindow() {
        val e = env("off"); planOf(e, PlanSpec(apps = listOf(shop), moneyPkg = shop, moneyMax = krw(100_000), moneyCount = 1))
        val r = e.press(Does.MONEY, amount = 5000, to = "가게", ch = "c1")
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(DenyCauses.TURNED_OFF, causeOf(e, Does.MONEY, shop, "가게", 5000)); assertEquals(0, e.presenter.shown)
    }

    @Test fun row2_installAndCallWhenK35IsOnAreTurnedOff() {
        for (d in listOf(Does.INSTALL, Does.CALL)) {
            val e = env(); e.knobs.change(Knob.K35, "on", null)
            val r = e.press(d, pkg = if (d == Does.CALL) dialer else store, to = "엄마")
            assertEquals(d.name, ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(d.name, DenyCauses.TURNED_OFF, causeOf(e, d, if (d == Does.CALL) dialer else store, "엄마")); assertEquals(0, e.presenter.shown)
        }
        // K35는 돈에는 아무 일도 하지 않는다(돈은 K36)
        val e = env(); e.knobs.change(Knob.K35, "on", null)
        e.press(Does.MONEY, amount = 1, to = "가게"); assertEquals(1, e.presenter.shown)
    }

    // ---------- 3. 거절 뒤 60초 ----------
    @Test fun row3_afterDenialNothingOutboundIsAskedForSixtySeconds() {
        val e = env()
        e.presenter.outcome = ApprovalOutcome.DENIED
        e.press(Does.SEND, pkg = talk, to = "엄마", summary = "하나"); assertEquals(1, e.presenter.shown)
        val r = e.press(Does.POST, pkg = talk, summary = "둘")
        assertEquals(ErrorCodes.PLAN_COOLDOWN, err(r)); assertEquals(1, e.presenter.shown)
        e.now += 61_000
        e.presenter.outcome = ApprovalOutcome.APPROVED
        e.press(Does.POST, pkg = talk, summary = "셋"); assertEquals(2, e.presenter.shown)
    }

    // ---------- 4·5. 돈 ----------
    @Test fun row4_moneyOnLevelTogetherIsHumanOnlyAndKeepsThePlan() {
        val e = env("user"); planOf(e, PlanSpec(apps = listOf(shop), moneyPkg = shop, moneyMax = krw(100_000), moneyCount = 2))
        val r = e.press(Does.MONEY, amount = 5000, to = "가게", ch = "c1")
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(DenyCauses.HUMAN_ONLY, causeOf(e, Does.MONEY, shop, "가게", 5000)); assertEquals(0, e.presenter.shown)
        assertTrue("계획은 살아 있다(넘겨준 뒤에 이어 간다)", e.engine.hasPlan())
    }

    @Test fun row5_moneyOnLevelHandleAlwaysAsksFingerprintEvenInsideThePlan() {
        val e = env("errandy"); planOf(e, PlanSpec(apps = listOf(shop), moneyPkg = shop, moneyMax = krw(100_000), moneyCount = 3))
        for (i in 1..3) { e.press(Does.MONEY, amount = 5000, to = "가게", ch = "c1", summary = "m$i"); assertEquals(i, e.presenter.shown); assertTrue(e.presenter.lastBio) }
    }

    @Test fun row5_moneyWithoutAPlanAlsoAsksFingerprint() {
        val e = env("errandy"); e.press(Does.MONEY, amount = 5000, to = "가게"); assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
    }

    // ---------- 6. 보내기·게시·삭제·설치·전화: 계획 안이면 바로 ----------
    @Test fun row6_sendPostDeleteInsidePlanRunWithoutWindowAndCountDown() {
        val e = env()
        planOf(e, PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 2)), postPkg = talk, postCount = 1, deletePkg = talk, deleteCount = 1))
        for (r in listOf(e.press(Does.SEND, pkg = talk, to = "엄마", ch = "c1", summary = "a"), e.press(Does.SEND, pkg = talk, to = "엄마", ch = "c1", summary = "b"),
            e.press(Does.POST, pkg = talk, ch = "c1"), e.press(Does.DELETE, pkg = talk, ch = "c1"))) assertTrue(r.toString(), r.optBoolean("ok"))
        assertEquals("계획 안은 창이 없다", 0, e.presenter.shown)
        // 횟수를 다 쓰면 다음은 계획 밖
        e.press(Does.SEND, pkg = talk, to = "엄마", ch = "c1", summary = "c"); assertEquals(1, e.presenter.shown)
    }

    @Test fun row6_installAndCallInsidePlanRunWithoutWindow() {
        val e = env()
        planOf(e, PlanSpec(apps = listOf(store, dialer), installPkg = store, installCount = 1, call = listOf(SendLine(dialer, "엄마", 1))))
        assertTrue(e.press(Does.INSTALL, pkg = store, ch = "c1").optBoolean("ok")); assertTrue(e.press(Does.CALL, pkg = dialer, to = "엄마", ch = "c1").optBoolean("ok"))
        assertEquals(0, e.presenter.shown)
    }

    // ---------- 7. 계획 밖·계획 없음 ----------
    @Test fun row7_outsideThePlanOrWithoutOneAsksAWindow() {
        val e = env(); planOf(e, PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 1))))
        e.press(Does.SEND, pkg = talk, to = "아빠", ch = "c1", summary = "x"); assertEquals("다른 사람", 1, e.presenter.shown)
        e.press(Does.POST, pkg = talk, ch = "c1", summary = "y"); assertEquals("계획에 없는 종류", 2, e.presenter.shown)
        val e2 = env(); e2.press(Does.DELETE, pkg = talk); assertEquals("계획 없음", 1, e2.presenter.shown)
    }

    @Test fun bankAppSendIsAnOrdinarySendNotMoney() {
        val e = env(); e.bl.allowFinancial(bank, e.proof(), nowMs = e.now)
        e.press(Does.SEND, pkg = bank, to = "홍길동"); assertEquals(1, e.presenter.shown); assertFalse("보내기는 돈이 아니므로 지문이 아니다", e.presenter.lastBio)
    }

    // ---------- 8. other·자동화 앱·늘 묻는 도구 ----------
    @Test fun row8_otherIsAlwaysAskedEvenInsideAPlan() {
        val e = env(); planOf(e, PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 5)), postPkg = talk, postCount = 5, deletePkg = talk, deleteCount = 5))
        repeat(2) { e.press(Does.OTHER, pkg = talk, ch = "c1", summary = "o$it"); assertTrue("늘 지문", e.presenter.lastBio) }
        assertEquals(2, e.presenter.shown)
    }

    @Test fun row8_automationAppPressesAreAlwaysAskedWhateverTheAnswer() {
        val e = env(); e.press(Does.NONE, pkg = "com.samsung.android.app.routines"); assertEquals(1, e.presenter.shown)
    }

    // ---------- 9·10. none ----------
    @Test fun row10_noneRunsDirectlyInAnyApp() {
        val e = env()
        for (p in listOf(shop, talk, dialer, store)) assertTrue(p, e.press(Does.NONE, pkg = p, summary = p).optBoolean("ok"))
        assertEquals("전화·스토어 앱도 none이면 그냥 누른다", 0, e.presenter.shown)
    }

    @Test fun row9_noneAsksOnlyWhenK1IsEverything() {
        val e = env(k1 = "everything"); e.press(Does.NONE); assertEquals(1, e.presenter.shown)
    }

    @Test fun sameAnswerSameVerdictWhateverTheSummarySays() {
        for (summary in listOf("결제하기", "보내기", "확인", "Send money now", "")) {
            val e = env(); assertTrue(e.press(Does.NONE, summary = summary).optBoolean("ok")); assertEquals(summary, 0, e.presenter.shown)
            val f = env(); f.press(Does.POST, summary = summary); assertEquals(summary, 1, f.presenter.shown); assertFalse(f.presenter.lastBio)
        }
    }
}
