package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FingerCoverTest {
    private class Fake(var canCover: Boolean = true) : FingerCover.Screen {
        val log = mutableListOf<String>()
        var pending: Runnable? = null
        override fun cover(): Boolean { log += "cover"; return canCover }
        override fun drop() { log += "drop" }
        override fun later(ms: Long, r: Runnable) { assertEquals(FingerCover.MAX_MS, ms); pending = r }
        override fun cancel(r: Runnable) { if (pending === r) pending = null }
        fun expire() { val r = pending; pending = null; r?.run() }
    }

    private fun start(f: Fake, asked: Boolean) = FingerCover(f).also { it.start({ asked }, { f.log += "restore" }) }

    @Test fun `지문 창이 덮으면 그때 푼다`() {
        val f = Fake(); val c = start(f, true)
        assertEquals(listOf("cover"), f.log)
        c.shown(); c.shown(); f.expire()
        assertEquals(listOf("cover", "drop"), f.log)
        assertNull(f.pending)
    }

    @Test fun `승인 창이 안 뜨면 시간이 지나 돈 창으로 돌아간다`() {
        val f = Fake(); start(f, false); f.expire()
        assertEquals(listOf("cover", "restore"), f.log)
    }

    @Test fun `덮인 신호가 없어도 시간이 지나면 푼다`() {
        val f = Fake(); start(f, true); f.expire()
        assertEquals(listOf("cover", "drop"), f.log)
    }

    @Test fun `끝난 요청이나 실패 뒤에는 남는 예약이 없다`() {
        val f = Fake(); start(f, false).stop(); f.expire()
        assertEquals(listOf("cover"), f.log)
        assertNull(f.pending)
    }

    @Test fun `덮지 못하면 바로 내린다`() {
        val f = Fake(canCover = false); start(f, false)
        assertEquals(listOf("cover", "drop"), f.log)
        assertNull(f.pending)
    }
}
