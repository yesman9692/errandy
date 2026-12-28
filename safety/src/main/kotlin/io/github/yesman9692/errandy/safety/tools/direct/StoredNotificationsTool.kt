package io.github.yesman9692.errandy.safety.tools.direct

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.notify.NotificationStore
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.FixedErrorDetail
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject

/**
 * `notifications`(V-FR-019): 폰 메모리 알림 보관함 조회. 인자 `since`(epoch 밀리초 — 받은 시각 기준), `app`(앱 이름·패키지 일부), `limit`(1~200, 기본 50).
 * 결과 꼴은 기준 예시 `golden/notifications`(옛 bridge 보관함 꼴 + `received_at`). 보관함엔 허용 앱 알림만, 인증번호는 가린 채로 들어 있다.
 */
class StoredNotificationsTool(
    private val store: () -> NotificationStore?,
    /** 지금의 인증번호 가림(K7) — 꺼낼 때 다시 적용한다. */
    private val settings: () -> io.github.yesman9692.errandy.safety.notify.NotifySettings = { io.github.yesman9692.errandy.safety.notify.NotifySettings() },
    /** K6 "고른 앱만": 고르지 않은 앱의 보관된 알림은 내보내지 않는다. */
    private val picked: (String) -> Boolean = { true },
) : PhoneTool, FixedErrorDetail {
    override val name = "phone_notifications"
    override val tier = Tier.DIRECT

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        args.keys().asSequence().firstOrNull { it !in setOf("since", "app", "limit") }?.let { return bad("Unknown argument: ${it.take(40)}") }
        val since: Long? = if (!args.has("since") || args.isNull("since")) null else when (val v = args.get("since")) {
            is Int -> v.toLong(); is Long -> v; else -> return bad("since must be epoch milliseconds")
        }
        val app = if (!args.has("app") || args.isNull("app")) null else (args.get("app") as? String ?: return bad("app must be a string")).take(60)
        val limit: Int? = if (!args.has("limit") || args.isNull("limit")) null else when (val v = args.get("limit")) {
            is Int -> if (v in 1..NotificationStore.MAX_LIMIT) v else return bad("limit must be 1..${NotificationStore.MAX_LIMIT}")
            else -> return bad("limit must be an integer")
        }
        when (val d = policy.check(ActionRequest(name, null, Risk.READ, "stored notifications"))) { is Decision.Deny -> return ToolResult(false, error = d.reason); else -> {} }
        val s = store() ?: return ToolResult(true, JSONObject().put("notifications", org.json.JSONArray()).put("count", 0))
        val k7 = settings()
        // 검수 M-1: 넣을 때만이 아니라 꺼낼 때도 거른다 — 그 사이 허용 목록에서 빠졌거나 금융 차단에 걸린 앱의 알림은 버리고, 가림이 켜져 있으면 다시 가린다
        val list = s.query(since, app, limit) { ev ->
            if (policy.isBlockedPackage(ev.optString("package")) || !picked(ev.optString("package"))) null
            else if (!k7.redactOtp) ev
            else ev.also { o -> for (k in listOf("title", "text", "sub_text", "conversation")) (o.opt(k) as? String)?.let { v ->
                io.github.yesman9692.errandy.safety.notify.NotificationRedactor.redact(v, k7.strictSixDigit)?.let { r -> o.put(k, r) } } }
        }
        return ToolResult(true, JSONObject().put("notifications", list).put("count", list.length()))
    }

    private fun bad(why: String) = ToolResult(false, JSONObject().put("message", why), ErrorCodes.BAD_ARGS)
}
