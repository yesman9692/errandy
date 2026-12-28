package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class DirectFlowTest {
    private class Gate(
        var decision: Decision,
        var answer: ApprovalResult = ApprovalResult.APPROVED,
        var throwOnCheck: Boolean = false,
    ) : PolicyGate {
        var approvals = mutableListOf<Pair<String, Boolean>>()
        override suspend fun check(req: ActionRequest): Decision {
            if (throwOnCheck) throw IllegalStateException("boom")
            return decision
        }
        override suspend fun requestApproval(prompt: ApprovalPrompt, biometric: Boolean): ApprovalResult {
            approvals += prompt.plainText(TestTexts.ko) to biometric // 구조로 받은 승인 창을 한국어 평문으로 풀어 옛 단언을 그대로 쓴다
            return answer
        }
        override fun isBlockedPackage(pkg: String?) = false
        override fun cancelApprovals() {}
    }

    private val req = ActionRequest("phone_x", null, Risk.LOW_WRITE, "요약")
    private var ran = 0

    /** 코루틴 라이브러리 없이 suspend 함수를 끝까지 돌린다(가짜 관문은 실제로 멈추지 않는다). */
    private fun <T> runSuspend(block: suspend () -> T): T {
        var out: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { out = it })
        return out!!.getOrThrow()
    }

    private fun flow(g: Gate, force: Boolean = false, prompt: String? = null, body: suspend () -> ToolResult = { ran++; ToolResult(true) }) =
        runSuspend { DirectFlow.guarded(g, req, force, prompt?.let { ApprovalPrompt.ofPlain(it) }, body) }

    @Test fun allowRunsWithoutApproval() {
        val g = Gate(Decision.Allow)
        assertTrue(flow(g).ok); assertEquals(1, ran); assertTrue(g.approvals.isEmpty())
    }

    @Test fun denyNeverRuns() {
        val r = flow(Gate(Decision.Deny("locked")))
        assertFalse(r.ok); assertEquals("locked", r.error); assertEquals(0, ran)
    }

    @Test fun deniedApprovalNeverRuns() {
        val g = Gate(Decision.NeedApproval(ApprovalPrompt.ofPlain("묻기"), true), answer = ApprovalResult.DENIED)
        val r = flow(g)
        assertEquals("approval_denied", r.error); assertEquals(0, ran)
        assertEquals(listOf("묻기" to true), g.approvals)
    }

    @Test fun timedOutApprovalIsDistinctFromDenied() {
        val g = Gate(Decision.NeedApproval(ApprovalPrompt.ofPlain("묻기"), false), answer = ApprovalResult.TIMEOUT)
        val r = flow(g)
        assertEquals("approval_timeout", r.error); assertEquals(0, ran)
    }

    @Test fun approvedRuns() {
        val g = Gate(Decision.NeedApproval(ApprovalPrompt.ofPlain("묻기"), false), answer = ApprovalResult.APPROVED)
        assertTrue(flow(g).ok); assertEquals(1, ran)
    }

    @Test fun forcedApprovalEvenWhenGateSaysAllow() {
        val g = Gate(Decision.Allow, answer = ApprovalResult.DENIED)
        val r = flow(g, force = true, prompt = "폰이 만든 문구")
        assertEquals("approval_denied", r.error); assertEquals(0, ran)
        assertEquals("폰이 만든 문구", g.approvals.single().first)
    }

    @Test fun phonePromptOverridesGatePrompt() {
        val g = Gate(Decision.NeedApproval(ApprovalPrompt.ofPlain("PC 문구"), false))
        flow(g, prompt = "폰 문구")
        assertEquals("폰 문구", g.approvals.single().first)
    }

    @Test fun gateFailureFailsClosed() {
        val r = flow(Gate(Decision.Allow, throwOnCheck = true))
        assertEquals("policy_error", r.error); assertEquals(0, ran)
    }

    @Test fun typedErrorsAreMapped() {
        val g = Gate(Decision.Allow)
        assertEquals("permission_missing: READ_CALENDAR", flow(g) { throw DirectToolException("permission_missing", "READ_CALENDAR") }.error)
        assertTrue(flow(g) { throw SecurityException("no") }.error!!.startsWith("permission_missing"))
        assertTrue(flow(g) { throw RuntimeException("x") }.error!!.startsWith("tool_failed"))
        assertNull(flow(g).error)
    }
}
