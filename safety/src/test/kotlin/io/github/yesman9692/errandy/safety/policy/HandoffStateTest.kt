package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.HandoffReasons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 넘겨주기 상태(순수 코드·가짜 시계): 시작·끝·15분·쿨다운·한 번 전달·소유자. H-FR-001·004~006·010·020~022 */
class HandoffStateTest {
    private var now = 1_000_000L
    private val s = HandoffState { now }
    private val A = "clientA"
    private val B = "clientB"
    private val ended = ArrayList<HandoffState.Ended>()
    private var started = 0

    init { s.onStarted = { started++ }; s.onEnded = { ended += it } }

    private fun start(owner: String = A, reason: String = HandoffReasons.BLOCKED_APP, ask: String? = null) = s.start(owner, "기기 $owner", reason, ask)

    @Test fun startMakesWaitingStateWithFifteenMinutes() {
        val o = start() as HandoffState.StartOutcome.Started
        assertEquals(900L, o.leftS)
        assertEquals(1, started)
        assertTrue(s.isActive)
        now += 30_000
        assertEquals(870L, (s.view(A) as HandoffState.View.Waiting).leftS)
    }

    @Test fun onlyOneAtATime() {
        start()
        assertTrue(start(owner = B) is HandoffState.StartOutcome.Pending)
        assertTrue(start() is HandoffState.StartOutcome.Pending)
        assertEquals("두 번째 start는 알림을 만들지 않는다", 1, started)
    }

    @Test fun doneGivesResultOnceToOwnerOnly() {
        start(); now += 142_000
        assertTrue(s.done())
        assertFalse(s.isActive)
        assertEquals(HandoffClose.DONE, ended.single().close); assertEquals(142L, ended.single().tookS)
        assertTrue("남의 기기에는 결과가 안 보인다", s.view(B) is HandoffState.View.None)
        assertNull("남의 기기는 가져가지 못한다", s.consume(B))
        val f = s.consume(A)!!
        assertEquals(HandoffClose.DONE, f.close); assertEquals("user", f.by); assertEquals(142L, f.tookS)
        assertNull("한 번만", s.consume(A))
    }

    @Test fun doneIsFalseWhenNothingIsActive() {
        assertFalse(s.done()); assertFalse(s.cancel()); assertTrue(ended.isEmpty())
    }

    @Test fun cancelDeliversErrorAndStartsSixtySecondCooldown() {
        start(); now += 5_000
        assertTrue(s.cancel())
        assertEquals(HandoffClose.CANCELLED, s.consume(A)!!.close)
        now += 59_999
        assertTrue("60초 안", start() is HandoffState.StartOutcome.Cooldown)
        now += 1
        assertTrue("60초 뒤", start() is HandoffState.StartOutcome.Started)
    }

    @Test fun doneDoesNotCauseCooldown() {
        start(); s.done(); s.consume(A)
        assertTrue(start() is HandoffState.StartOutcome.Started)
    }

    @Test fun fifteenMinuteBoundary() {
        start()
        now += HandoffState.TIMEOUT_MS - 1_000 // 14분 59초
        assertTrue(s.isActive); assertEquals(1L, (s.view(A) as HandoffState.View.Waiting).leftS)
        now += 1_000 // 15분
        assertFalse(s.isActive)
        val f = s.consume(A)!!
        assertEquals(HandoffClose.TIMEOUT, f.close); assertEquals(900L, f.tookS)
        assertEquals(HandoffClose.TIMEOUT, ended.single().close)
    }

    @Test fun timeoutHasNoCooldown() {
        start(); now += HandoffState.TIMEOUT_MS; s.expireIfDue(); s.consume(A)
        assertTrue(start() is HandoffState.StartOutcome.Started)
    }

    @Test fun failureAndDoneAreTakenSeparately() {
        start(); s.cancel()
        assertNull("취소는 done이 아니다", s.takeDone(A))
        assertNull("남의 기기에는 안 실린다", s.takeFailure(B))
        assertEquals(HandoffClose.CANCELLED, s.takeFailure(A)!!.close)
        assertNull(s.takeFailure(A))
        now += HandoffState.COOLDOWN_MS; start(); s.done()
        assertNull("done은 실패 쪽이 아니다", s.takeFailure(A))
        assertNotNull(s.takeDone(A)); assertNull(s.takeDone(A))
    }

    @Test fun nothingIsDeliveredWhileActive() {
        start()
        assertNull(s.consume(A)); assertNull(s.takeDone(A)); assertNull(s.takeFailure(A))
    }

    @Test fun undeliveredResultIsDiscardedAfterThirtyMinutes() {
        start(); s.done()
        now += HandoffState.DISCARD_MS - 1
        assertTrue(s.view(A) is HandoffState.View.Result)
        now += 2
        assertTrue(s.view(A) is HandoffState.View.None); assertNull(s.consume(A))
    }

    @Test fun newStartDiscardsOldResult() {
        start(); s.done()
        start()
        s.done()
        assertEquals("새 결과만", 2L, s.consume(A)!!.id)
        assertNull(s.consume(A))
    }

    @Test fun waitingIsVisibleToEveryoneResultOnlyToOwner() {
        start()
        assertTrue(s.view(B) is HandoffState.View.Waiting)
        s.done()
        assertTrue(s.view(A) is HandoffState.View.Result); assertTrue(s.view(B) is HandoffState.View.None)
    }

    @Test fun stopFinishDisconnectAndServerStopLeaveNoResult() {
        for (end in listOf<(HandoffState) -> Unit>({ it.onStopped() }, { it.onFinished(A) }, { it.onClientRevoked(A) }, { it.onServerStopped() })) {
            val x = HandoffState { now }; x.start(A, null, HandoffReasons.AUTH, null)
            end(x)
            assertFalse(x.isActive); assertNull(x.consume(A)); assertTrue(x.view(A) is HandoffState.View.None)
        }
    }

    @Test fun otherClientsFinishOrDisconnectDoNotTouchIt() {
        start()
        s.onFinished(B); s.onClientRevoked(B)
        assertTrue("다른 기기의 finish·끊김은 넘겨주기를 그대로 둔다", s.isActive)
        s.onFinished(A)
        assertFalse(s.isActive)
        assertEquals(HandoffClose.FINISHED, ended.last().close)
    }

    @Test fun finishAlsoDropsAnUndeliveredResult() {
        start(); s.done(); s.onFinished(A)
        assertNull(s.consume(A))
    }

    @Test fun unlockEndsOnlyLockedReasonByUnlock() {
        start(reason = HandoffReasons.AUTH); s.onUnlocked()
        assertTrue("locked가 아니면 그대로", s.isActive)
        s.cancel(); now += 61_000; s.consume(A)
        start(reason = HandoffReasons.LOCKED); s.onUnlocked()
        assertFalse(s.isActive)
        val f = s.consume(A)!!
        assertEquals(HandoffClose.DONE, f.close); assertEquals("unlock", f.by)
    }

    @Test fun waiterTrackingForTheNoClaudeWaitingRule() {
        start()
        assertFalse(s.hasRecentWaiter())
        s.waiterEnter(); assertTrue(s.hasRecentWaiter())
        now += 600_000; assertTrue("기다리는 중이면 얼마가 지나도 있다", s.hasRecentWaiter())
        s.waiterLeave(); assertTrue("방금 떠났다", s.hasRecentWaiter())
        now += HandoffState.RECENT_WAITER_MS; assertTrue(s.hasRecentWaiter())
        now += 1; assertFalse("60초가 넘었다", s.hasRecentWaiter())
    }

    @Test fun changeSignalFiresOnEndAndOnStart() {
        val before = s.changeSignal()
        start()
        assertTrue(before.isCompleted)
        val mid = s.changeSignal(); assertFalse(mid.isCompleted)
        s.done()
        assertTrue(mid.isCompleted)
    }

    @Test fun askIsKeptOnlyInTheActiveRecordForTheCard() {
        start(ask = "받는 사람 확인 후 눌러 주세요")
        assertEquals("받는 사람 확인 후 눌러 주세요", s.current()!!.ask)
        s.done()
        val f = s.consume(A)!!
        assertFalse("결과 객체에는 글이 없다", f.toString().contains("받는 사람"))
    }
}
