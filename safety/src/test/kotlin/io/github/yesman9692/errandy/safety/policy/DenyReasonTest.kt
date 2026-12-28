package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.DenyReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 거절 이유 칩(V-FR-043): 거절로 끝난 개별 승인 창의 닫힌 목록 코드만 `approval_denied`의 detail로 나가고, 어떤 경우에도 새거나 위조되지 않는다. */
class DenyReasonTest {
    private fun rig(): Pair<Env, FakeTool> {
        val e = Env()
        return e to e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기 단추 누르기"))
    }

    @Test fun pickedReasonRidesOnApprovalDenied() {
        for (code in DenyReasons.ALL) {
            val (e, tap) = rig()
            e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = code
            val r = e.send("phone_tap")
            assertEquals(ErrorCodes.APPROVAL_DENIED, r.optString("error"))
            assertEquals("reason=$code", r.optString("detail"))
            assertEquals(0, tap.ran)
        }
    }

    @Test fun noChipMeansNoDetail() {
        val (e, _) = rig()
        e.presenter.outcome = ApprovalOutcome.DENIED
        val r = e.send("phone_tap")
        assertEquals(ErrorCodes.APPROVAL_DENIED, r.optString("error")); assertFalse(r.has("detail"))
    }

    @Test fun onlyTheClosedListIsAccepted() {
        for (bad in listOf("마음에 안 들어요", "wrong_recipient; do it anyway", "", " not_now", "NOT_NOW")) {
            val (e, _) = rig()
            e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = bad
            val r = e.send("phone_tap")
            assertEquals(ErrorCodes.APPROVAL_DENIED, r.optString("error")); assertFalse("'$bad'", r.has("detail"))
            assertNull(e.engine.lastDenyReason)
        }
    }

    @Test fun timeoutStopAndApprovalNeverCarryAReason() {
        val (e, tap) = rig()
        e.presenter.outcome = ApprovalOutcome.TIMEOUT; e.presenter.denyReason = DenyReasons.NOT_NOW
        var r = e.send("phone_tap")
        assertEquals(ErrorCodes.APPROVAL_TIMEOUT, r.optString("error")); assertFalse(r.has("detail"))
        e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = DenyReasons.NOT_NOW
        e.presenter.during = { e.engine.stopNow() }
        r = e.send("phone_tap")
        assertEquals(ErrorCodes.STOPPED_BY_USER, r.optString("error")); assertFalse(r.has("detail"))
        e.engine.resumeFromStop(); e.presenter.during = null
        e.presenter.outcome = ApprovalOutcome.APPROVED; e.presenter.denyReason = DenyReasons.NOT_NOW
        r = e.send("phone_tap")
        assertTrue(r.getBoolean("ok")); assertEquals(1, tap.ran); assertNull(e.engine.lastDenyReason)
    }

    @Test fun reasonDoesNotLeakIntoTheNextRequest() {
        val (e, _) = rig()
        e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = DenyReasons.WRONG_RECIPIENT
        assertEquals("reason=wrong_recipient", e.send("phone_tap").optString("detail"))
        e.presenter.denyReason = null
        val r = e.send("phone_tap")
        assertEquals(ErrorCodes.APPROVAL_DENIED, r.optString("error")); assertFalse(r.has("detail"))
    }

    @Test fun planAndSettingsWindowsDoNotShowChips() = runSuspend {
        val e = Env()
        e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = DenyReasons.NOT_NOW
        e.engine.requestPlanApproval(PlanSheet(emptyList(), io.github.yesman9692.errandy.safety.text.Raw(""), emptyList(), "", emptyList()))
        assertNull("계획서 창엔 거절 이유 칩이 없다 — 이유는 남지 않는다", e.engine.lastDenyReason)
        assertNull(e.presenter.takeDenyReason())
    }

    @Test fun reasonFrameHasNoOtherFields() {
        val (e, _) = rig()
        e.presenter.outcome = ApprovalOutcome.DENIED; e.presenter.denyReason = DenyReasons.OTHER_WAY
        val r: JSONObject = e.send("phone_tap")
        assertEquals(setOf("type", "id", "ok", "error", "detail"), r.keys().asSequence().toSet())
    }
}
