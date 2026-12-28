package io.github.yesman9692.errandy.safety.tools

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.HandoffActions
import io.github.yesman9692.errandy.contracts.HandoffAsk
import io.github.yesman9692.errandy.contracts.HandoffChoices
import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.safety.policy.HandoffClose
import io.github.yesman9692.errandy.safety.policy.HandoffState
import io.github.yesman9692.errandy.safety.policy.HandoffWhy
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import org.json.JSONObject

/**
 * 내부 명령 `handoff`(공개 도구 `phone_handoff`, docs/spec-handoff.md 5.3): 사람만 풀 수 있는 곳에서 조작권을 사람에게 넘기고 풀리면 이어받는다.
 * 화면을 읽지도 건드리지도 않는 직행 등급이고 정책 검사([PolicyEngine.check])를 부르지 않는다 — 속도 제한(K19)에 세지 않고 승인 창도 없다(H-FR-028).
 * 이 도구는 **기다리지 않는다**: 상태를 만들거나 읽고 곧 돌려준다. 최대 `wait_s`초 기다리는 일은 [io.github.yesman9692.errandy.safety.core.SafetyCoreImpl]이 실행 잠금 밖에서 한다(H-FR-002).
 */
class HandoffTool(private val engine: PolicyEngine) : PhoneTool, FixedErrorDetail {
    override val name = "phone_handoff"
    override val tier = Tier.DIRECT

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        val action = args.optString("action", HandoffActions.START)
        val allowed = if (action == HandoffActions.START) setOf("action", "reason", "ask", "choices", "wait_s") else setOf("action", "wait_s")
        args.keys().asSequence().firstOrNull { it !in allowed }?.let { return bad("$it: not used with action=$action") }
        waitSOf(args)?.let { if (it < 0) return bad("wait_s: must be ${HandoffActions.WAIT_S_MIN}-${HandoffActions.WAIT_S_MAX}") }
        return when (action) {
            HandoffActions.START -> start(args)
            HandoffActions.WAIT -> render(engine, engine.commandChannel)
            else -> bad("action: must be one of ${HandoffActions.ALL.joinToString("|")}")
        }
    }

    private fun start(args: JSONObject): ToolResult {
        val reason = args.optString("reason", "")
        if (reason.isEmpty()) return bad("reason: required for start")
        if (reason !in HandoffReasons.ALL) return bad("reason: must be one of ${HandoffReasons.ALL.joinToString("|")}")
        var ask: String? = null
        var choices: List<String> = emptyList()
        val hasChoices = args.has("choices") && !args.isNull("choices")
        if (reason == HandoffReasons.CONFIRM) {
            // 묻기(alpha.6): 질문 필수, 선택지는 2~4개(없으면 폰 고정 [맞아요]/[아니에요]). :mcp가 이미 같은 검사를 했지만 폰이 최종 판정한다
            val rawAsk = if (args.has("ask") && !args.isNull("ask")) (args.opt("ask") as? String ?: return bad("ask: must be a string")) else null
            val rawChoices: List<String>? = if (!hasChoices) null else {
                val arr = args.opt("choices") as? org.json.JSONArray ?: return bad("choices: must be an array")
                List(arr.length()) { i -> arr.opt(i) as? String ?: return bad("choices: must be strings") }
            }
            when (val c = HandoffChoices.check(rawAsk, rawChoices)) {
                is HandoffChoices.Result.Ok -> { ask = c.ask; choices = c.choices }
                is HandoffChoices.Result.Rejected -> return bad(c.why)
            }
        } else {
            if (hasChoices) return bad("choices: only for reason=confirm")
            if (args.has("ask") && !args.isNull("ask")) {
                val raw = args.opt("ask") as? String ?: return bad("ask: must be a string")
                when (val c = HandoffAsk.check(raw)) {
                    is HandoffAsk.Result.Ok -> ask = c.text
                    is HandoffAsk.Result.Rejected -> return bad("ask: ${c.why}")
                }
            }
        }
        val refused = engine.handoffRefusal(engine.commandChannel)
        val why = HandoffWhy.of(reason, refused)
        // SA-FR-124: 폰이 까닭을 모르는 other는 Claude가 까닭을 적어야 한다
        if (why == HandoffWhy.OTHER && ask == null) return bad("ask: required for reason=other - write why you are handing over (max ${HandoffAsk.MAX_CHARS})")
        return when (val o = engine.handoff.start(engine.commandChannel, engine.commandClientName, reason, ask, choices, why)) {
            is HandoffState.StartOutcome.Started -> waiting(o.leftS)
            HandoffState.StartOutcome.Pending -> ToolResult(false, error = ErrorCodes.HANDOFF_PENDING)
            HandoffState.StartOutcome.Cooldown -> ToolResult(false, error = ErrorCodes.HANDOFF_COOLDOWN)
        }
    }

    private fun bad(message: String) = ToolResult(false, JSONObject().put("message", message), ErrorCodes.BAD_ARGS)

    companion object {
        /** `wait_s` 값: 없으면 null, 틀리면 -1, 맞으면 그 값. */
        fun waitSOf(args: JSONObject): Int? {
            if (!args.has("wait_s") || args.isNull("wait_s")) return null
            val v = args.opt("wait_s")
            val n = when (v) { is Int -> v.toLong(); is Long -> v; else -> return -1 }
            return if (n in HandoffActions.WAIT_S_MIN.toLong()..HandoffActions.WAIT_S_MAX.toLong()) n.toInt() else -1
        }

        const val NOTE = "The user says they finished this step. Read the screen to check. Signs that it is done: a receipt or an order number. A step label such as 'Complete' alone is not enough. If it is done, don't tap OK/Confirm there: that would be handed back to the user. Go back or open the next app if work remains; otherwise wrap up. If it isn't done, continue yourself and hand over only the final pay or send button."
        fun waiting(leftS: Long): ToolResult = ToolResult(true, JSONObject().put("handoff", "waiting").put("left_s", leftS))

        /**
         * [owner]에게 지금 보이는 결과를 낸다(한 번 전달: 끝난 결과는 여기서 지운다). `wait`와 SafetyCoreImpl의 기다림 끝이 함께 쓴다.
         *  - 진행 중: 소유 기기면 waiting, 아니면 handoff_pending(남의 결과는 못 받는다)
         *  - 끝난 결과가 이 기기 것이면: done → 정상 결과, 그만·시간 초과 → 그 오류 / 없으면 {"handoff":"none"}
         */
        fun render(engine: PolicyEngine, owner: String): ToolResult {
            val cur = engine.handoff.current()
            if (cur != null) return if (cur.owner == owner) waiting(engine.handoff.leftS(cur)) else ToolResult(false, error = ErrorCodes.HANDOFF_PENDING)
            val f = engine.handoff.consume(owner) ?: return ToolResult(true, JSONObject().put("handoff", "none"))
            return when (f.close) {
                HandoffClose.DONE -> ToolResult(true, JSONObject().put("handoff", "done").put("by", f.by).put("took_s", f.tookS)
                    .also { if (f.screenHome) it.put("screen", "home") }
                    .also { o -> f.answer?.let { o.put("answer", it) }; if (f.index >= 0) o.put("index", f.index) }
                    .also { if (f.id == engine.handoffNoteId) it.put("handoff_note", NOTE) })
                HandoffClose.CANCELLED -> ToolResult(false, error = ErrorCodes.HANDOFF_CANCELLED)
                else -> ToolResult(false, error = ErrorCodes.HANDOFF_TIMEOUT)
            }
        }
    }
}
