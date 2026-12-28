package io.github.yesman9692.errandy.safety.alert

import org.junit.Assert.assertEquals
import org.junit.Test

class BuzzCycleTest {
    private var now = 0L
    private val queue = ArrayList<Pair<Long, Runnable>>()
    private val rang = ArrayList<Long>()
    private var allowed: () -> Boolean = { true }
    private val cycle = BuzzCycle({ ms, r -> queue.add(now + ms to r) }, { r -> queue.removeAll { it.second === r } }, { allowed() }, { rang.add(now) }, {})

    private fun runUntil(t: Long) {
        while (true) {
            val next = queue.filter { it.first <= t }.minByOrNull { it.first } ?: break
            queue.remove(next); now = next.first; next.second.run()
        }
        now = t
    }

    @Test fun threeTimesTwentySecondsApart() {
        cycle.start("a"); runUntil(200_000)
        assertEquals(listOf(500L, 20_500L, 40_500L), rang)
    }

    @Test fun stopsOnAnswerAndOnTouch() {
        cycle.start("a"); runUntil(1_000); cycle.stop("a"); runUntil(100_000)
        cycle.start("b"); runUntil(101_000); cycle.touched(); runUntil(200_000)
        assertEquals(listOf(500L, 100_500L), rang)
    }

    @Test fun windowsInARowShareOneCycle() {
        cycle.start("a"); cycle.start("b"); runUntil(1_000)
        assertEquals("겹치지 않는다", listOf(500L), rang)
        cycle.stop("a"); runUntil(21_000)
        assertEquals("남은 창이 있으면 이어 간다", listOf(500L, 20_500L), rang)
        cycle.stop("b"); runUntil(100_000)
        assertEquals(2, rang.size)
    }

    @Test fun askedRightBeforeEveryBuzzAndUnreadableMeansSilent() {
        cycle.start("a"); runUntil(1_000)
        allowed = { false }; runUntil(21_000)
        allowed = { error("unreadable") }; runUntil(100_000)
        assertEquals(listOf(500L), rang)
    }
}
