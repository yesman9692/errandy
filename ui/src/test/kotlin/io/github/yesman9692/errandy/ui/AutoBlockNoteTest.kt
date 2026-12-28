package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.AutoBlockNote
import io.github.yesman9692.errandy.ui.core.Onboarding.Ending
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoBlockNoteTest {
    @Test fun samsungOnlyAndNotWhileSetupIsLeft() {
        for (ending in Ending.values()) {
            assertEquals(ending.name, ending != Ending.SETUP_LEFT, AutoBlockNote.shows(ending, "samsung"))
            assertEquals(ending.name, ending != Ending.SETUP_LEFT, AutoBlockNote.shows(ending, "SAMSUNG"))
            assertEquals(ending.name, false, AutoBlockNote.shows(ending, "Google"))
        }
    }
}
