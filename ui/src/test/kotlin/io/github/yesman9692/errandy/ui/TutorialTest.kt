package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.TutorialApps
import io.github.yesman9692.errandy.ui.core.Tutorial
import io.github.yesman9692.errandy.ui.core.Tutorial.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialTest {
    @Test fun stepsDependOnAllowedApps() {
        assertEquals(listOf(1, 2, 3), Tutorial.start(TutorialApps(map = true, calculator = true)).steps)
        assertEquals(listOf(1, 3), Tutorial.start(TutorialApps(map = false, calculator = true)).steps)
        assertEquals(listOf(1), Tutorial.start(TutorialApps(map = false, calculator = false)).steps)
    }

    @Test fun passingBeforeTheButtonDoesNotCount() {
        val p = Tutorial.start(TutorialApps(true, true))
        assertEquals(p, p.absorb(setOf(1, 2, 3)))
        val pressed = p.press()
        assertTrue(pressed.unsure)
        assertEquals(mapOf(1 to Mark.DONE), pressed.absorb(setOf(1)).marks)
        assertFalse(pressed.absorb(setOf(1)).unsure)
        assertTrue(pressed.absorb(setOf(2)).unsure)
    }

    @Test fun skipMovesOnAndTheEndHasNoCurrent() {
        var p = Tutorial.start(TutorialApps(map = true, calculator = false))
        assertFalse(p.lastLeft)
        p = p.mark(Mark.SKIPPED)
        assertEquals(2, p.current)
        assertTrue(p.lastLeft)
        p = p.mark(Mark.DONE)
        assertNull(p.current)
    }

    @Test fun progressSurvivesSaving() {
        val p = Tutorial.start(TutorialApps(true, true)).mark(Mark.SKIPPED).press()
        assertEquals(p, Tutorial.decode(p.encode()))
        assertNull(Tutorial.decode(null))
        assertNull(Tutorial.decode("x"))
    }
}
