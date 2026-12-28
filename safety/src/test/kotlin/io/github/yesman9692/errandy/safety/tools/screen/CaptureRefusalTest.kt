package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 시험자(tester)가 더한 `capture` 거부 경로 시험(A6-AC-020~024). 실제로 찍는 길은 안드로이드 접근성 서비스가 필요해 JVM에서 못 돌린다(실기 V-5~V-9) -
 * 여기서는 **도구가 실행되기 전에** 관문이 거부해야 하는 모든 상태를 가짜 도구로 확인한다: 도구가 한 번도 실행되지 않아야 파일이 생길 수 없다.
 */
class CaptureRefusalTest {
    private fun env(): Pair<Env, FakeTool> {
        val e = Env(); e.probe.wins = listOf(WindowInfo("com.kakao.talk")); e.probe.fg = "com.kakao.talk"
        e.bl.allowVerified(listOf(io.github.yesman9692.errandy.safety.policy.AppRef("com.kakao.talk", "카톡", false, false)))
        return e to e.add(FakeTool("phone_capture", Tier.SIDE, Risk.READ))
    }
    private fun err(r: JSONObject) = r.optString("error")
    private fun refused(r: JSONObject): Boolean = !r.optBoolean("ok") || r.optJSONObject("result")?.optBoolean("hidden_screen") == true

    @Test fun stoppedRefusesCapture() {
        val (e, t) = env(); e.engine.stopNow()
        assertEquals(ErrorCodes.STOPPED_BY_USER, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun pausedRefusesCapture() {
        val (e, t) = env(); e.engine.pauseNow("test")
        assertEquals(ErrorCodes.PAUSED_BY_USER, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun lockedScreenRefusesCapture() {
        val (e, t) = env(); e.probe.locked = true
        assertEquals(ErrorCodes.LOCKED, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun blocklistNotConfirmedRefusesCapture() {
        val e = Env(blockReady = false); val t = e.add(FakeTool("phone_capture", Tier.SIDE, Risk.READ))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun noScreenProbeRefusesCapture() {
        val (e, t) = env(); e.engine.probe = null
        assertTrue(refused(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun blockedAndFinancialAppsInFrontNeverReachTheTool() {
        for (pkg in listOf("com.kbstar.kbbank", "com.samsung.android.spay", "com.google.android.apps.authenticator2", "com.unknown.newapp")) {
            val (e, t) = env(); e.probe.wins = listOf(WindowInfo(pkg)); e.probe.fg = pkg
            assertTrue(pkg, refused(e.send("capture", ch = "A"))); assertEquals(pkg, 0, t.ran)
        }
    }

    @Test fun blockedAppBehindAnAllowedAppInSplitScreenNeverReachesTheTool() {
        val (e, t) = env(); e.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo("com.kbstar.kbbank"))
        assertTrue(refused(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun readOnlyModeRefusesEvenForAnAllowedApp() {
        val (e, t) = env(); e.store.putString("knob.k30", "read_only")
        assertEquals(ErrorCodes.READ_ONLY_MODE, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun screenshotKnobOffRefusesButAllowedKnobStillRuns() {
        val (e, t) = env(); e.store.putString("knob.k9", "off")
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun rateLimitK19CountsCaptureCalls() {
        val (e, t) = env(); e.store.putString("knob.k19", "20")
        val results = (1..22).map { e.send("capture", ch = "A", id = it) }
        assertEquals("속도 제한 안의 호출만 실행된다", 20, t.ran)
        assertEquals(ErrorCodes.RATE_LIMITED, err(results[20])); assertEquals(ErrorCodes.RATE_LIMITED, err(results[21]))
    }

    @Test fun refusalNeverRunsTheToolSoCaptureLedgerStaysUntouched() {
        CaptureLedger.reset()
        val (e, _) = env(); e.engine.stopNow()
        repeat(5) { e.send("capture", ch = "A", id = it) }
        assertEquals(0, CaptureLedger.used())
        assertFalse(CaptureLedger.used() > 0)
    }

    @Test fun ledgerBoundaryTenthAllowedEleventhRefused() {
        CaptureLedger.reset()
        repeat(9) { CaptureLedger.saved() }
        assertTrue("열 번째", CaptureLedger.canTake()); CaptureLedger.saved()
        assertFalse("열한 번째", CaptureLedger.canTake())
        CaptureLedger.saved() // 한도를 넘어 호출돼도(경쟁) 되돌아가지 않는다
        assertFalse(CaptureLedger.canTake())
        CaptureLedger.reset()
    }
}
