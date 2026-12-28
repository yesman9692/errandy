package io.github.yesman9692.errandy.safety.policy

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 22.1 W2~W5·W8: 인증이 필요하면 손대지 않고, 한 작업에 한 번 깨우며, 걷고 들어간 경우에만 켜 둔다. */
class WakeControlTest {
    private class Phone : WakeDevice {
        var service = true
        var auth: Boolean? = false
        var on = false
        var keyguard = true
        var opens = true
        val launched = ArrayList<Boolean>()
        var held = false
        var window = false
        override fun available() = service
        override fun needsAuth() = auth ?: throw SecurityException()
        override fun isInteractive() = on
        override fun isOpen() = on && !keyguard
        override fun launch(dismiss: Boolean) { launched += dismiss; window = true; if (opens) { on = true; if (dismiss && auth == false) keyguard = false } }
        override fun close() { window = false }
        override fun gone() = !window
        override fun hold() { held = true }
        override fun drop() { held = false }
    }

    private var now = 0L
    private val phone = Phone()
    private var mode = true
    private val wake = WakeControl(phone, { mode }, { now }, waitMs = 3, stepMs = 1, settleMs = 0)
    private fun lock() { phone.on = false; phone.keyguard = true }
    private fun work() = runBlocking { wake.wakeToWork() }
    private fun ask() = runBlocking { wake.wakeToAsk() }

    @Test fun opensWithoutAuthAndKeepsTheScreenOn() {
        assertTrue(work())
        assertEquals(listOf(true), phone.launched)
        assertTrue(phone.held); assertFalse(phone.window)
    }

    @Test fun neverAsksToDismissWhenAuthIsNeededOrUnreadable() {
        for (a in listOf(true, null)) { phone.auth = a; assertFalse(work()) }
        assertTrue(phone.launched.isEmpty())
    }

    @Test fun otherModesAndNoServiceDoNothing() {
        mode = false; assertFalse(work()); assertFalse(ask())
        mode = true; phone.service = false; assertFalse(work()); assertFalse(ask())
        assertTrue(phone.launched.isEmpty())
    }

    @Test fun onceATaskUntilFinishOrTenQuietMinutes() {
        wake.onCommand(false)
        phone.opens = false
        assertFalse(work()) // 실패도 센다
        phone.opens = true
        now += WakeOnce.IDLE_MS - 1; wake.onCommand(false)
        assertFalse(work())
        now += WakeOnce.IDLE_MS; wake.onCommand(false)
        assertTrue(work())
        lock(); assertFalse(work())
        wake.onCommand(true)
        assertTrue(work())
    }

    @Test fun finishAndReleaseLetTheScreenGo() {
        assertTrue(work()); wake.onCommand(true); assertFalse(phone.held)
        lock(); assertTrue(work()); wake.release(); assertFalse(phone.held)
        wake.onCommand(false); assertFalse("놓은 뒤의 명령은 다시 걸지 않는다", phone.held)
    }

    @Test fun askingTurnsTheScreenOnOnlyAndReportsAnAlreadyOpenPhone() {
        phone.auth = true
        assertFalse(ask())
        assertEquals(listOf(false), phone.launched)
        assertTrue(phone.on); assertTrue(phone.keyguard); assertFalse(phone.held)
        wake.onCommand(true); phone.auth = false; phone.on = false; phone.keyguard = false
        assertTrue("잠기기 전이었으면 열린 상태", ask())
        assertFalse(phone.held)
    }
}
