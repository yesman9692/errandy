package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** 첫 차이에서 멈춰도 "바뀌었나"의 답은 끝까지 모은 것과 같다. */
class SigEarlyStopTest {
    private fun sig(t: String) = NodeSig(t, 0, 0, 1, 1)

    private fun stopped(before: List<NodeSig>, full: List<NodeSig>): List<NodeSig> {
        val out = ArrayList<NodeSig>()
        for (n in full) { out += n; if (ScrollMotion.differsAt(before, out)) break }
        return out
    }

    @Test fun `same answer as a full walk for every small screen`() {
        val screens = listOf("", "a", "b", "ab", "ba", "abc", "abd", "aab").map { s -> s.map { sig(it.toString()) } }
        for (before in screens) for (after in screens) {
            assertEquals("$before -> $after", ScrollMotion.moved(before, after), ScrollMotion.moved(before, stopped(before, after)))
            assertEquals(after.isEmpty(), stopped(before, after).isEmpty())
        }
    }
}
