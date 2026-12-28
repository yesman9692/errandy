package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.Onboarding.Ending
import io.github.yesman9692.errandy.ui.core.UnknownSourcesNote
import org.junit.Assert.assertEquals
import org.junit.Test

class UnknownSourcesNoteTest {
    @Test fun everyEndingButSetupLeft() {
        for (ending in Ending.values()) assertEquals(ending.name, ending != Ending.SETUP_LEFT, UnknownSourcesNote.shows(ending))
    }
}
