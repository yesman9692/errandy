package io.github.yesman9692.errandy.safety.tutorial

import io.github.yesman9692.errandy.safety.tutorial.TutorialTipRules.State
import io.github.yesman9692.errandy.safety.tutorial.TutorialTipRules.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class TutorialTipRulesTest {
    private val ready = State(
        sinceArmMs = 30_000, passed = true, shownMs = 0, stopped = false, locked = false, running = false,
        sinceCommandMs = 5_000, workActive = false, smallWindow = false, frontIsOpened = true, paused = false, handoff = false,
    )

    private fun check(expected: Verdict, state: State) = assertEquals(state.toString(), expected, TutorialTipRules.decide(state))

    @Test fun showsOnlyWhenEverythingIsQuiet() {
        check(Verdict.SHOW, ready)
        listOf(
            ready.copy(passed = false), ready.copy(running = true), ready.copy(sinceCommandMs = 4_999), ready.copy(workActive = true),
            ready.copy(smallWindow = true), ready.copy(frontIsOpened = false), ready.copy(paused = true), ready.copy(handoff = true),
        ).forEach { check(Verdict.WAIT, it) }
    }

    @Test fun neverAgainAfterTimeStopOrLock() {
        listOf(
            ready.copy(sinceArmMs = 600_001), ready.copy(shownMs = 120_000), ready.copy(stopped = true), ready.copy(locked = true),
        ).forEach { check(Verdict.DROP, it) }
        check(Verdict.DROP, ready.copy(stopped = true, passed = false))
    }
}
