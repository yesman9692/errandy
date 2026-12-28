package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.ApprovalPresenter
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.MoneyOutcome
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.Does
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** 돈 지문 창이 떠 있는 동안 대상 앱이 지문 창에 가려져도(창 목록에서 빠져도) 앱이 창을 닫지 않는다(버전 20). */
class MoneyWatchTest {
    private val shop = "com.coupang.eats"
    @Volatile private var visible = listOf(shop)

    private inner class Scene : SceneFacts {
        override val visiblePackages get() = visible
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? = shop
        override fun isFront(pkg: String?) = true
    }

    /** 단추를 누르고(onConfirm) 지문 창이 [fingerprintMs] 동안 떠 있다가 [end]로 끝난다. 그동안 대상 앱은 [hideDuring]이면 창 목록에서 빠진다. */
    private inner class Presenter(val fingerprintMs: Long, val hideDuring: Boolean, val end: MoneyOutcome, val press: Boolean = true, val pressAtMs: Long = 0, val gapMs: Long = 0) : ApprovalPresenter {
        override suspend fun present(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long) = ApprovalOutcome.APPROVED
        override suspend fun presentMoney(prompt: ApprovalPrompt, onConfirm: () -> Boolean, timeoutMs: Long): MoneyOutcome {
            if (!press) { delay(fingerprintMs); return end }
            delay(pressAtMs)
            if (!onConfirm()) return MoneyOutcome.CHANGED
            delay(gapMs) // 누른 뒤 지문 창이 앱을 가리기 전의 틈
            if (hideDuring) visible = emptyList()
            delay(fingerprintMs)
            visible = listOf(shop)
            return end
        }
        override fun dismiss() {}
    }

    private fun run(p: (Env) -> Presenter): Result<ApprovalResult> {
        val e = Env()
        val engine = PolicyEngine(e.store, e.knobs, e.bl, p(e), e.probe, { e.now }, { null })
        val a = Auth(ScreenAction.TAP, "phone_tap", Scene(), shop, "이체", label = "이체", does = Does.MONEY)
        val latch = CountDownLatch(1)
        var res: Result<ApprovalResult>? = null
        val prompt = DirectArgs.replyApprovalPrompt("은행", "홍길동", "50,000원")
        val body: suspend () -> ApprovalResult = { askMoney(engine, a, prompt) { Scene() } }
        body.startCoroutine(Continuation(EmptyCoroutineContext) { res = it; latch.countDown() })
        assertNotNull(latch.await(15, TimeUnit.SECONDS).takeIf { it })
        return res!!
    }

    @Test fun `target hidden by the fingerprint dialog does not close the window`() {
        visible = listOf(shop)
        val r = run { Presenter(2_500, hideDuring = true, end = MoneyOutcome.APPROVED) }
        assertEquals(ApprovalResult.APPROVED, r.getOrThrow())
    }

    @Test fun `target gone while the window is still asking closes it`() {
        visible = emptyList()
        val r = run { Presenter(5_000, hideDuring = false, end = MoneyOutcome.APPROVED, press = false) }
        assertEquals("target_changed", (r.exceptionOrNull() as? ToolException)?.code)
    }

    @Test fun `any press time and gap overlapping a 1s watch tick still keeps the window`() {
        for (press in listOf(1_800L, 1_950L, 2_000L, 2_050L, 2_400L)) for (gap in listOf(0L, 400L, 900L)) {
            visible = listOf(shop)
            val r = run { Presenter(2_500, hideDuring = true, end = MoneyOutcome.APPROVED, pressAtMs = press, gapMs = gap) }
            assertEquals("press=$press gap=$gap", ApprovalResult.APPROVED, r.getOrThrow())
        }
    }
}
