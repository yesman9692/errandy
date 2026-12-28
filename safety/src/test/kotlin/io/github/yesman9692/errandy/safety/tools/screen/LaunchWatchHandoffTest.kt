package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 넘겨주기 중 되튕김 감시(H-FR-008·019, H-AC-004·015, 개정 1 H-1·M-2). 순수 판정만 시험한다.
 * 넘겨주기는 **90초 작업 창만** 끈다. 마지막 조작 뒤 10초 창·잠금 해제 검사 표시는 지우지 않는다(Claude가 방금 띄운 차단 앱은 넘겨주기 중에도 튕긴다).
 */
class LaunchWatchHandoffTest {
    private var handoff = false
    private var guard = false

    @Before fun setUp() {
        handoff = false; guard = false
        LaunchWatch.handoffActive = { handoff }
        LaunchWatch.sessionActive = { guard }
        LaunchWatch.consumeUnlockCheck()
        LaunchWatch.arm(0L); LaunchWatch.disarm(); LaunchWatch.arm(0L)
        LaunchWatch.onHumanDone(claudeWaiting = true, now = -1_000_000L) // 이전 시험의 조용한 틈·재무장 보류를 지운다
    }
    @After fun tearDown() { LaunchWatch.handoffActive = { false }; LaunchWatch.sessionActive = { false }; LaunchWatch.consumeUnlockCheck(); LaunchWatch.disarm() }

    private fun action(now: Long, blocked: Boolean = true) =
        LaunchWatch.decide(now, LaunchWatch.armed(now), LaunchWatch.unlockCheckPending(now), keyguardLocked = false, lastBounceAt = 0L, streak = 0, appWindowBlocked = blocked)

    @Test fun armedIsFalseForTheWorkWindowButTenSecondWindowFromBeforeStartStillRuns() {
        guard = true            // 작업 중 표시가 켜져 있어도
        LaunchWatch.arm(1_000L) // 마지막 조작 = 1초 시각 -> 10초 창은 11초까지
        assertTrue("넘겨주기 전에는 감시가 켜져 있다", LaunchWatch.armed(2_000L))
        handoff = true
        // 시작 직후 10초 창은 그대로 남아 Claude가 방금 띄운 차단 앱을 튕긴다(H-1)
        assertTrue(LaunchWatch.armed(5_000L))
        assertEquals("조작 뒤 3초에 start, 5초 시점 차단 앱 창 = BOUNCE", LaunchWatch.Action.BOUNCE, action(5_000L))
        // 10초 창이 끝난 뒤(11초~) 15분 동안은 감시가 꺼져 있다 - 90초 작업 창은 상태 기준으로 꺼진다
        var t = 11_000L
        while (t < 11_000L + 15 * 60_000L) {
            assertFalse("t=$t", LaunchWatch.armed(t))
            assertEquals("t=$t: 사람이 연 차단 앱은 튕기지 않는다", LaunchWatch.Action.NONE, action(t))
            LaunchWatch.arm(t) // 어떤 길로 arm이 불려도 넘겨주기 중에는 창이 새로 열리지 않는다
            t += 5_000L
        }
    }

    @Test fun startDoesNotClearTheTenSecondWindowOrTheUnlockMark() {
        LaunchWatch.arm(1_000L); LaunchWatch.markUnlockCheck(1_000L)
        handoff = true; // start는 조작이 아니라 아무것도 지우지 않는다
        assertTrue(LaunchWatch.armed(3_000L))
        assertTrue(LaunchWatch.unlockCheckPending(3_000L))
        assertFalse("10초 창이 끝나면 꺼진다(스스로 끝남)", LaunchWatch.armed(11_001L))
    }

    @Test fun humanOpenedBlockedAppAfterTheWindowIsNotBounced() {
        LaunchWatch.arm(1_000L); guard = true
        handoff = true
        assertEquals("조작 뒤 11초 이후 사람이 연 앱은 안 튕긴다", LaunchWatch.Action.NONE, action(12_000L))
    }

    @Test fun afterDoneNinetySecondWindowOpensAgainAfterTheQuietGapAndBouncesAsBefore() {
        handoff = true
        handoff = false; guard = true // [다 했어요] 시각이 마지막 명령 -> 90초 작업 중 표시
        LaunchWatch.onHumanDone(claudeWaiting = true, now = 20_000L)
        assertFalse("홈 전환이 끝날 틈(3초) 동안은 튕기지 않는다", LaunchWatch.armed(21_000L))
        assertEquals(LaunchWatch.Action.NONE, action(22_999L))
        assertTrue(LaunchWatch.armed(23_000L))
        assertEquals(LaunchWatch.Action.BOUNCE, action(23_000L))
        guard = false // 90초가 지나면 사람이 연 차단 앱은 그대로 둔다
        assertEquals(LaunchWatch.Action.NONE, action(23_000L))
    }

    @Test fun afterDoneWithNoWaitingClaudeTheGuardStaysOffUntilTheNextCommandArms() {
        guard = true
        LaunchWatch.onHumanDone(claudeWaiting = false, now = 20_000L)
        assertFalse("기다리는 Claude가 없으면 3초 뒤에도 사람이 쓰던 앱을 튕기지 않는다", LaunchWatch.armed(30_000L))
        assertEquals(LaunchWatch.Action.NONE, action(30_000L))
        LaunchWatch.arm(40_000L) // 다음 조작 명령이 감시를 다시 켠다
        assertTrue(LaunchWatch.armed(41_000L))
        assertTrue("10초 창이 끝나도 90초 작업 창이 이어진다", LaunchWatch.armed(60_000L))
    }

    /** M-10: 모든 종료 출구에서, 사람이 쓰던 차단 앱이 끝 문구 동안(3초, 시간 초과는 더 길다) 튕기지 않는다. 작업 중 표시(guard)는 켜진 채다. */
    @Test fun noExitBouncesTheAppThePersonWasUsingWhileTheEndingTextShows() {
        val exits = listOf(
            "done(기다리는 Claude 있음)" to io.github.yesman9692.errandy.safety.overlay.HandoffDoneRules.claudeWaitingAfter(io.github.yesman9692.errandy.safety.policy.HandoffClose.DONE, io.github.yesman9692.errandy.safety.overlay.DoneStep.NONE),
            "done(기다리는 Claude 없음)" to io.github.yesman9692.errandy.safety.overlay.HandoffDoneRules.claudeWaitingAfter(io.github.yesman9692.errandy.safety.policy.HandoffClose.DONE, io.github.yesman9692.errandy.safety.overlay.DoneStep.BRING_CLAUDE),
        ) + io.github.yesman9692.errandy.safety.policy.HandoffClose.values().filter { it != io.github.yesman9692.errandy.safety.policy.HandoffClose.DONE }.map {
            it.name to io.github.yesman9692.errandy.safety.overlay.HandoffDoneRules.claudeWaitingAfter(it, io.github.yesman9692.errandy.safety.overlay.DoneStep.NONE)
        } // 그만두기·시간 초과·finish·끊김·서버 종료·정지(잠금 해제 끝은 done과 같은 값)
        for ((name, waiting) in exits) {
            guard = true; handoff = false
            LaunchWatch.onHumanDone(claudeWaiting = waiting, now = 100_000L)
            for (t in listOf(100_000L, 101_000L, 102_999L)) assertEquals("$name t=$t: 끝 문구 동안 튕기지 않는다", LaunchWatch.Action.NONE, action(t))
            if (!waiting) assertEquals("$name: 다음 조작 명령 전에는 계속 조용하다", LaunchWatch.Action.NONE, action(160_000L))
            LaunchWatch.arm(170_000L)
            assertEquals("$name: 다음 조작 뒤에는 되튕긴다", LaunchWatch.Action.BOUNCE, action(171_000L))
            LaunchWatch.onHumanDone(claudeWaiting = true, now = -1_000_000L); LaunchWatch.disarm()
        }
    }

    @Test fun stopClearsTheQuietState() {
        guard = true
        LaunchWatch.onHumanDone(claudeWaiting = false, now = 20_000L)
        LaunchWatch.disarm(); LaunchWatch.arm(50_000L)
        assertTrue(LaunchWatch.armed(55_000L))
    }
}
