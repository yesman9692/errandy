package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 승인 직후 도구가 이어서 실행되는 방식 확인.
 * (1) 버튼을 누른 메인 스레드가 아니라 별도 스레드에서 이어진다 - 제스처·스크린샷이 메인 스레드 콜백을 기다리다 막히지 않게.
 * (2) 승인 창이 사라진 뒤에 이어진다 - 창이 남아 있으면 승인 직후 화면 재확인이 "보호 화면"으로 오판한다.
 */
class ApprovalBridgeTest {
    private fun begin(): Triple<ApprovalBridge.Request, CountDownLatch, Array<Thread?>> {
        val latch = CountDownLatch(1)
        val on = arrayOfNulls<Thread>(1)
        val got = arrayOfNulls<ApprovalOutcome>(1)
        ApprovalBridge.begin(io.github.yesman9692.errandy.safety.policy.ApprovalPrompt.ofPlain("요청"), false, 600_000L, Continuation(EmptyCoroutineContext) { r ->
            on[0] = Thread.currentThread(); got[0] = r.getOrNull(); latch.countDown()
        })
        return Triple(ApprovalBridge.current!!, latch, on)
    }

    @Test fun approvedResumesOffTheCallerThreadAfterTheWindowIsGone() {
        ApprovalBridge.activityShowing = true
        val (req, latch, on) = begin()
        val caller = Thread.currentThread()
        val t0 = System.currentTimeMillis()
        Thread { Thread.sleep(300); ApprovalBridge.activityShowing = false }.start()
        ApprovalBridge.complete(req, ApprovalOutcome.APPROVED)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertNotSame(caller, on[0])
        assertTrue("창이 사라지기 전에 이어지면 안 됨", System.currentTimeMillis() - t0 >= 300)
    }

    @Test fun deniedDoesNotWaitAndStillResumesOffTheCallerThread() {
        ApprovalBridge.activityShowing = true
        val (req, latch, on) = begin()
        val t0 = System.currentTimeMillis()
        ApprovalBridge.complete(req, ApprovalOutcome.DENIED)
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertNotSame(Thread.currentThread(), on[0])
        assertTrue(System.currentTimeMillis() - t0 < 1500)
        ApprovalBridge.activityShowing = false
    }

    @Test fun anAnswerIsAppliedOnlyOnce() {
        ApprovalBridge.activityShowing = false
        val (req, latch, _) = begin()
        ApprovalBridge.complete(req, ApprovalOutcome.DENIED)
        ApprovalBridge.complete(req, ApprovalOutcome.APPROVED) // 늦은 두 번째 답은 무시
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals(null, ApprovalBridge.current)
    }

    // ---------- 0.2.8 버그 G + 0.2.9 L-22: 결과가 정해지면 그 요청의 승인 창이 스스로 닫힌다(요청별 등록) ----------
    @Test fun resultsClosingTheWindow() {
        for (o in listOf(ApprovalOutcome.TIMEOUT, ApprovalOutcome.DENIED, ApprovalOutcome.APPROVED)) {
            ApprovalBridge.activityShowing = false
            var closed = 0
            val (req, latch, _) = begin()
            ApprovalBridge.registerFinisher(req) { closed++ }
            ApprovalBridge.complete(req, o)
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            assertEquals("$o 때 창을 닫는다", 1, closed)
            ApprovalBridge.complete(req, o) // 늦은 중복 답은 다시 닫지 않는다
            assertEquals(1, closed)
        }
    }

    @Test fun cancelApprovalsClosesTheWindowToo() {
        ApprovalBridge.activityShowing = false
        var closed = 0
        val (req, latch, _) = begin()
        ApprovalBridge.registerFinisher(req) { closed++ }
        ApprovalBridge.completeCurrent(ApprovalOutcome.DENIED) // PolicyEngine.cancelApprovals() -> presenter.dismiss()가 부르는 경로
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals(1, closed)
        assertEquals(null, ApprovalBridge.current)
    }

    @Test fun aFailingFinisherDoesNotBlockTheAnswer() {
        ApprovalBridge.activityShowing = false
        val (req, latch, _) = begin()
        ApprovalBridge.registerFinisher(req) { throw IllegalStateException("window gone") }
        ApprovalBridge.complete(req, ApprovalOutcome.TIMEOUT)
        assertTrue(latch.await(2, TimeUnit.SECONDS))
    }

    @Test fun finishersAreKeyedByRequestSoAnOldWindowCannotTouchTheNewOne() {
        ApprovalBridge.activityShowing = false
        var oldClosed = 0; var newClosed = 0
        val (old, oldLatch, _) = begin()
        ApprovalBridge.registerFinisher(old) { oldClosed++ }
        ApprovalBridge.complete(old, ApprovalOutcome.TIMEOUT) // 옛 요청 끝 -> 옛 창만 닫힌다
        assertTrue(oldLatch.await(2, TimeUnit.SECONDS))
        val (fresh, freshLatch, _) = begin()
        assertTrue("요청 번호는 서로 다르다", old.id != fresh.id)
        ApprovalBridge.registerFinisher(fresh) { newClosed++ }
        // 옛 창이 늦게 사라지며(onDestroy) 자기 것만 지운다 -> 새 요청의 등록은 그대로
        ApprovalBridge.unregisterFinisher(old)
        // 옛 창에서 늦게 누른 단추: 이미 끝난 옛 요청에만 닿고 현재 요청은 그대로 대기 중
        ApprovalBridge.complete(old, ApprovalOutcome.DENIED)
        assertEquals(fresh, ApprovalBridge.current)
        assertEquals(0, newClosed)
        ApprovalBridge.complete(fresh, ApprovalOutcome.DENIED)
        assertTrue(freshLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, newClosed); assertEquals(1, oldClosed)
    }
}
