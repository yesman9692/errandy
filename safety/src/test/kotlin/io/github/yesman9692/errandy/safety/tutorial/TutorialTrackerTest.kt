package io.github.yesman9692.errandy.safety.tutorial

import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.TutorialApps
import org.junit.Assert.assertEquals
import org.junit.Test

class TutorialTrackerTest {
    private var clock = 100L
    private val t = TutorialTracker({ clock }) { TutorialApps(map = true, calculator = true) }
    private val allow = """{"changes":[{"key":"allow_apps","value":["Gallery"]}]}"""

    @Test fun nothingCountsBeforeTheButton() {
        t.statusAnswered()
        t.commandEnded(InternalCommands.OPEN_APP, "{}", "{}")
        t.arm(1, false, null)
        assertEquals(emptySet<Int>(), t.passed())
    }

    @Test fun onlyTheArmedStepCounts() {
        t.arm(1, false, null)
        t.commandEnded(InternalCommands.OPEN_APP, "{}", "{}")
        assertEquals(emptySet<Int>(), t.passed())
        t.statusAnswered()
        assertEquals(setOf(1), t.passed())
        t.arm(2, false, null)
        t.commandEnded(InternalCommands.OPEN_APP, "{}", null) // 실패
        assertEquals(setOf(1), t.passed())
        t.commandEnded(InternalCommands.OPEN_APP, "{}", """{"ok":true}""")
        assertEquals(setOf(1, 2), t.passed())
    }

    @Test fun thirdNeedsAllowAppsWithFingerprint() {
        t.arm(3, true, null)
        t.commandEnded(InternalCommands.SETTINGS_REQUEST, allow, """{"approval":"none"}""")
        t.commandEnded(InternalCommands.SETTINGS_REQUEST, """{"changes":[{"key":"level","value":"handle"}]}""", """{"approval":"biometric"}""")
        t.commandEnded(InternalCommands.SETTINGS_REQUEST, allow, null)
        assertEquals(emptySet<Int>(), t.passed())
        t.commandEnded(InternalCommands.SETTINGS_REQUEST, allow, """{"approval":"biometric"}""")
        assertEquals(setOf(3), t.passed())
    }

    @Test fun windowWaitsForTheLastCommandAndSeenKeepsCounting() {
        var detached = 0
        t.window = object : TutorialTracker.Window {
            override fun armed() {}
            override fun detach() { detached++ }
            override fun dropped() {}
        }
        t.arm(1, false, "app")
        t.commandStarting()
        assertEquals(1, detached)
        assertEquals(true, t.waiting()?.running)
        clock = 200L
        t.commandFinished()
        assertEquals(false, t.waiting()?.running)
        assertEquals(200L, t.waiting()?.lastCommandMs)
        t.seen()
        assertEquals(null, t.waiting())
        t.statusAnswered()
        assertEquals(setOf(1), t.passed())
    }

    @Test fun cancelKeepsWhatPassedAndArmingAgainStartsOver() {
        t.arm(1, false, null)
        t.statusAnswered()
        t.cancel()
        assertEquals(setOf(1), t.passed())
        t.arm(1, false, null)
        assertEquals(emptySet<Int>(), t.passed())
        t.cancel()
        t.statusAnswered()
        assertEquals(emptySet<Int>(), t.passed())
    }
}
