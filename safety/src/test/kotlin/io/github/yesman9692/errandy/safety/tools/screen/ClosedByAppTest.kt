package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.ApprovalPresenter
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.MoneyOutcome
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/** 버전 20: 앱이 돈 창을 닫은 것(취소 아님)은 까닭 있는 결과로, 진짜 요청 취소만 취소로 올라간다. 관문이 낸 원래 코드가 그대로 나간다. */
class ClosedByAppTest {
    private val shop = "com.coupang.eats"
    private class Fake : SceneFacts {
        override val visiblePackages = listOf("com.coupang.eats"); override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? = "com.coupang.eats"
        override fun isFront(pkg: String?) = true
    }
    private class NoNotice : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    private fun press(e: Env): ToolException? {
        val a = Auth(ScreenAction.TAP, "phone_tap", Fake(), shop, "결제하기", label = "결제하기", does = Does.MONEY, amount = "50,000원", to = "홍길동")
        a.names = listOf("결제하기"); a.pressStillSame = { true }
        return runCatching { runSuspend { authorizeWith(e.engine, a, NoNotice(), {}, TestTexts.ko) { Fake() } } }.exceptionOrNull() as? ToolException
    }

    @Test fun `a window the phone closed is reported as not pressed with a reason, not as a refusal`() {
        for (end in listOf(MoneyOutcome.CANCELLED, MoneyOutcome.CHANGED)) {
            val e = Env(); e.presenter.moneyEnds = end
            val ex = press(e)
            assertNotNull(ex); assertEquals("target_changed", ex!!.code)
            assertTrue(ex.message.orEmpty().startsWith("Not pressed:"))
            assertTrue("앱이 닫았다는 표시", e.engine.closedByApp)
        }
    }

    @Test fun `the original deny code reaches Claude instead of denied_by_policy`() {
        val e = Env(); e.knobs.change(Knob.K30, "read_only", null)
        val ex = press(e)
        assertEquals("read_only_mode", ex?.code)
    }

    private class OneShot(val e: Env) : PhoneTool {
        override val name = "phone_tap"; override val tier = Tier.SIDE
        override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
            val prompt = DirectArgs.replyApprovalPrompt("은행", "홍길동", "50,000원")
            policy.requestMoneyApproval(prompt) { true }
            return ToolResult(false, error = if (policy.approvalClosedByApp()) "target_changed" else "approval_denied")
        }
    }

    @Test fun `Dispatcher returns a result when the app closed the window`() {
        val e = Env(); e.presenter.moneyEnds = MoneyOutcome.CANCELLED
        e.tools["phone_tap"] = OneShot(e)
        val r = e.send("phone_tap")
        assertEquals("target_changed", r.optString("error"))
    }

    @Test fun `Dispatcher still raises a cancellation when the request itself is cancelled`() {
        val e0 = Env()
        val hang = CompletableDeferred<Unit>()
        val presenter = object : ApprovalPresenter {
            override suspend fun present(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long) = ApprovalOutcome.APPROVED
            override suspend fun presentMoney(prompt: ApprovalPrompt, onConfirm: () -> Boolean, timeoutMs: Long): MoneyOutcome { hang.await(); return MoneyOutcome.APPROVED }
            override fun dismiss() {}
        }
        val engine = PolicyEngine(e0.store, e0.knobs, e0.bl, presenter, e0.probe, { e0.now }, { null })
        val tool = OneShot(e0)
        val disp = Dispatcher(engine, { tool }, { })
        var thrown: Throwable? = null
        runBlocking {
            val job = async(start = CoroutineStart.UNDISPATCHED) {
                try { disp.handle(JSONObject().put("id", 1).put("cmd", "phone_tap").put("args", JSONObject())) } catch (c: CancellationException) { thrown = c; throw c }
            }
            kotlinx.coroutines.delay(300); job.cancel()
            try { job.await() } catch (_: CancellationException) {}
        }
        assertNotNull("진짜 취소는 취소로 올라간다", thrown)
        assertTrue("앱이 닫은 것으로 세지 않는다", !engine.closedByApp)
    }
}
