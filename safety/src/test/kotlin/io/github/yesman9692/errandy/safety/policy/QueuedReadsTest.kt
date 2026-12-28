package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** 읽기끼리는 차례로, 화면을 바꾸는 명령은 지금처럼 busy. */
class QueuedReadsTest {
    /** [first]가 도는 동안 다른 스레드에서 [second]를 부른다. */
    private fun overlap(first: String, second: String): Pair<Boolean, String> {
        val e = Env()
        val later = AtomicReference<String>()
        var other: Thread? = null
        var finishedWhileFirstRan = false
        e.add(FakeTool(second, Tier.DIRECT, Risk.LOW_WRITE))
        e.add(FakeTool(first, Tier.DIRECT, Risk.LOW_WRITE) {
            other = thread { val r = e.send(second, id = 9); later.set(if (r.getBoolean("ok")) "ok" else r.optString("error")) }
            other!!.join(300)
            finishedWhileFirstRan = !other!!.isAlive
        })
        assertTrue(e.send(first).getBoolean("ok"))
        other!!.join(2_000)
        return finishedWhileFirstRan to later.get()
    }

    @Test fun `a read waits for the running read and then answers`() {
        val (early, result) = overlap("phone_read_screen", "phone_screenshot")
        assertEquals("앞의 읽기가 끝나기 전에는 돌지 않는다", false, early)
        assertEquals("ok", result)
    }

    @Test fun `two reads that renumber the elements stay busy`() {
        assertEquals(true to ErrorCodes.BUSY, overlap("phone_read_screen", "phone_wait"))
        assertEquals(true to ErrorCodes.BUSY, overlap("phone_wait", "phone_read_screen"))
    }

    @Test fun `an operating command does not wait`() {
        assertEquals(true to ErrorCodes.BUSY, overlap("phone_read_screen", "phone_tap"))
        assertEquals(true to ErrorCodes.BUSY, overlap("phone_tap", "phone_read_screen"))
    }
}
