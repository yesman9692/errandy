package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import kotlin.test.Test
import kotlin.test.assertEquals

/** V-FR-024·V-AC-064 — `/oauth/authorize`에 잇는 부분은 ②. */
class ConnectWindowTest {

    @Test fun closedByDefaultAndClosesByItselfAfterFiveMinutes() {
        val rig = Rig()
        assertEquals(0, rig.auth.remainingMs())
        rig.auth.open()
        assertEquals(300_000, rig.auth.remainingMs())
        assertEquals(300_000, rig.deps.window.remainingMs())   // 경로가 보는 것과 같은 창
        rig.clock.advance(299_999)
        assertEquals(1, rig.auth.remainingMs())
        rig.clock.advance(1)
        assertEquals(0, rig.auth.remainingMs())
        rig.clock.advance(-10_000)
        assertEquals(0, rig.auth.remainingMs())   // 한 번 닫히면 닫힌 채
    }

    @Test fun neverLongerThanFiveMinutesAndCanBeClosed() {
        val rig = Rig()
        rig.auth.open(60 * 60_000L)
        assertEquals(300_000, rig.auth.remainingMs())
        rig.auth.close()
        assertEquals(0, rig.auth.remainingMs())
        rig.auth.open(-5)
        assertEquals(0, rig.auth.remainingMs())
    }

    @Test fun clockGoingBackClosesTheWindow() {
        val rig = Rig()
        rig.auth.open()
        rig.clock.advance(-1)
        assertEquals(0, rig.auth.remainingMs())
    }

    private val approved = ConsentResult.Approved(setOf(Scope.READ))

    @Test fun oneConsentWindowAtATime() {
        val gate = ConsentGate(FixedClock())
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
        assertEquals(ConsentGate.Entry.BUSY, gate.tryAcquire())
        gate.release(approved)
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
    }

    @Test fun sixtySecondsAfterARejection() {
        for (result in listOf(ConsentResult.Denied, ConsentResult.Timeout, ConsentResult.CodeFailed)) {
            val clock = FixedClock()
            val gate = ConsentGate(clock)
            gate.tryAcquire()
            gate.release(result)
            clock.advance(59_999)
            assertEquals(ConsentGate.Entry.COOLDOWN, gate.tryAcquire())
            clock.advance(1)
            assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
        }
    }

    /** 페이지에 적을 시간을 읽어도 판정은 달라지지 않는다. */
    @Test fun leftTimesAreReadOnly() {
        val clock = FixedClock()
        val gate = ConsentGate(clock)
        assertEquals(null, gate.busyForMs())
        assertEquals(0, gate.cooldownLeftMs())
        gate.tryAcquire()
        clock.advance(30_000)
        assertEquals(30_000, gate.busyForMs())
        assertEquals(ConsentGate.Entry.BUSY, gate.tryAcquire())
        assertEquals(30_000, gate.busyForMs())
        gate.release(ConsentResult.Timeout)
        assertEquals(null, gate.busyForMs())
        clock.advance(59_999)
        assertEquals(1, gate.cooldownLeftMs())
        assertEquals(ConsentGate.Entry.COOLDOWN, gate.tryAcquire())
        clock.advance(1)
        assertEquals(0, gate.cooldownLeftMs())
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
    }

    @Test fun fivePerTenMinutes() {
        val clock = FixedClock()
        val gate = ConsentGate(clock)
        repeat(5) {
            assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
            gate.release(approved)
            clock.advance(1_000)
        }
        assertEquals(ConsentGate.Entry.LIMITED, gate.tryAcquire())
        clock.advance(10 * 60_000L - 5_000)
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
    }

    @Test fun windowThatNeverAppearedIsNotCounted() {
        val gate = ConsentGate(FixedClock())
        repeat(20) {
            assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
            gate.release(ConsentResult.Busy)
        }
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
        gate.release(null)   // 예외·취소도 자리를 비운다
        assertEquals(ConsentGate.Entry.OK, gate.tryAcquire())
    }
}
