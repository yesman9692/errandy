package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class SettleTest {
    @Test fun `stops as soon as ready and never goes past the limit`() {
        var n = 0
        assertEquals(0, Settle.until(0, { true }, { ++n }))
        assertEquals(2, Settle.until(0, { it == 2 }, { ++n }))
        n = 0
        assertEquals(Settle.TRIES, Settle.until(0, { false }, { ++n }))
        assertEquals(1500L, Settle.TRIES * Settle.STEP_MS)
    }
}
