package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 실기 보완 2: 결과에 승인 방식 낱말(approval = individual | plan)이 붙는다. 승인이 없으면 키가 없다. 낱말 밖의 값(받는 사람·글)은 싣지 않는다. */
class ApprovalFieldTest {
    private val talk = "com.kakao.talk"
    private fun result(r: JSONObject) = r.getJSONObject("result")

    @Test fun individualApprovalIsMarked() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND, recipient = "예시 방"))
        val r = e.send("phone_tap")
        assertEquals("individual", result(r).getString("approval"))
        assertFalse("받는 사람은 결과에 없다", r.toString().contains("예시 방"))
    }

    @Test fun secondActionAsksAgainAndIsMarkedIndividual() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기"))
        assertEquals("individual", result(e.send("phone_tap")).getString("approval"))
        assertEquals("individual", result(e.send("phone_tap")).getString("approval"))
        assertEquals(2, e.presenter.shown)
    }

    @Test fun planCoveredIsMarkedPlan() {
        val eats = "com.coupang.eats"
        val e = Env()
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), deletePkg = eats, deleteCount = 1, send = emptyList()), "ch1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "삭제 단추", kind = OutKind.DELETE))
        val r = e.send("phone_tap", ch = "ch1")
        assertEquals("plan", result(r).getString("approval"))
        assertTrue(result(r).has("plan_used"))
    }

    @Test fun noApprovalMeansNoKey() {
        val e = Env()
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, talk, "스크롤"))
        val r = e.send("phone_scroll")
        assertTrue(r.getBoolean("ok")); assertFalse(result(r).has("approval"))
    }

    @Test fun deniedApprovalHasNoKey() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND))
        e.presenter.outcome = ApprovalOutcome.DENIED
        val r = e.send("phone_tap")
        assertFalse(r.getBoolean("ok")); assertFalse(r.toString().contains("approval\":"))
    }

    @Test fun dispatcherReportsErrorCodesIncludingPreflightRejectsButNotBusyOrPending() {
        val e = Env()
        val codes = ArrayList<String>()
        val d = io.github.yesman9692.errandy.safety.tools.Dispatcher(e.engine, { e.tools[it] ?: e.tools["phone_" + io.github.yesman9692.errandy.safety.policy.ToolNames.canonical(it)] }, onBlocked = { codes += it })
        fun send(cmd: String, id: Int) = runSuspend { d.handle(JSONObject().put("id", id).put("cmd", cmd).put("args", JSONObject())) }
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND))
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, talk, "스크롤"))
        send("phone_scroll", 1); assertTrue("정상 결과는 알리지 않는다", codes.isEmpty())
        e.presenter.outcome = ApprovalOutcome.DENIED
        send("phone_tap", 2); assertEquals(listOf("approval_denied"), codes)
        e.engine.stopNow()
        send("phone_scroll", 3); assertEquals("사전 거절(정지)도 코드가 간다", "stopped_by_user", codes.last())
        e.engine.resumeFromStop()
        e.engine.knobs.change(io.github.yesman9692.errandy.safety.policy.Knob.K30, "read_only", null)
        val before = codes.size
        send("phone_tap", 4); assertTrue("읽기 전용 사전 거절도 코드가 간다: $codes", codes.size == before + 1)
    }

    @Test fun stateDoesNotLeakIntoNextCommand() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND))
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, talk, "스크롤"))
        assertEquals("individual", result(e.send("phone_tap")).getString("approval"))
        assertFalse(result(e.send("phone_scroll", id = 2)).has("approval"))
    }
}
