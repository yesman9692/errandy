package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.ToolResult
import java.util.concurrent.CancellationException

/**
 * 직행 도구 공통 흐름: 정책 관문 판정 → (필요하면) 폰 승인 → 실행. 관문이 거부하면 실행 코드는 호출되지 않는다.
 * - forceApproval: 관문이 Allow 라도 승인을 받는다(알림 답장 = 항상 승인).
 * - approvalPrompt: 폰이 읽은 내용으로 직접 만든 승인 문구. 없으면 관문이 준 문구를 쓴다.
 * 관문이 예외를 내면 닫힌 쪽(거부)으로 처리한다.
 */
object DirectFlow {
    suspend fun guarded(
        policy: PolicyGate,
        req: ActionRequest,
        forceApproval: Boolean = false,
        approvalPrompt: ApprovalPrompt? = null,
        block: suspend () -> ToolResult,
    ): ToolResult {
        val decision = try {
            policy.check(req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail("policy_error")
        }
        val approval: Pair<ApprovalPrompt, Boolean>? = when (decision) {
            is Decision.Deny -> return fail(decision.reason)
            is Decision.NeedApproval -> (approvalPrompt ?: decision.prompt) to decision.biometric
            is Decision.Allow -> if (forceApproval) (approvalPrompt ?: ApprovalPrompt(title = Raw(req.summary), summary = Raw(""))) to false else null
        }
        if (approval != null) {
            val answer = try {
                policy.requestApproval(approval.first, approval.second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ApprovalResult.DENIED
            }
            when (answer) {
                ApprovalResult.APPROVED -> Unit
                ApprovalResult.TIMEOUT -> return fail("approval_timeout")
                ApprovalResult.DENIED -> return fail("approval_denied")
            }
        }
        return try {
            policy.notePressing()
            block().also { if (it.ok) policy.notePressed() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DirectToolException) {
            fail(e.toErrorString())
        } catch (e: SecurityException) {
            fail("permission_missing: ${(e.message ?: "").take(80)}")
        } catch (e: Exception) {
            fail("tool_failed: ${e.javaClass.simpleName}")
        }
    }

    fun fail(error: String) = ToolResult(false, null, error)
}
