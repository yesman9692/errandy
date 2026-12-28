package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.screen.ScreenOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 27.3: 승인 전 확인을 건너뛰는 것은 창이 뜰 수 없는 누름뿐이고, 두 번째 읽기는 첫 읽기가 빨랐을 때만 한다. */
class PlainPressTest {
    private fun allowed(e: Env, pkg: String) =
        runSuspend { e.engine.check(ActionRequest("phone_tap", pkg, Risk.LOW_WRITE, "단추", does = Does.NONE)) } == Decision.Allow

    @Test fun saysNoWindowOnlyWhenTheGateAllowsWithoutOne() {
        for (k1 in listOf("outbound", "everything")) for (pkg in listOf("com.coupang.eats", "com.samsung.android.app.routines")) {
            val e = Env()
            e.bl.allow(listOf(pkg), e.proof(), nowMs = e.now)
            e.knobs.setVerified(Knob.K1, k1)
            val said = e.engine.plainPressAsksNothing(pkg)
            assertEquals("$k1 $pkg", allowed(e, pkg), said)
            assertEquals(k1 == "outbound" && pkg == "com.coupang.eats", said)
        }
    }

    @Test fun secondReadOnlyAfterAQuickFirstOne() {
        assertTrue(ScreenOutcome.readAgain(400, Does.NONE))
        assertFalse(ScreenOutcome.readAgain(1001, Does.NONE))
    }

    @Test fun outboundAndUnansweredPressesAlwaysReadTwice() {
        for (does in Does.entries.filter { it != Does.NONE } + null) assertTrue("$does", ScreenOutcome.readAgain(30_000, does))
    }
}
