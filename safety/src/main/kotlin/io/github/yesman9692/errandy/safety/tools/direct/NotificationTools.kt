package io.github.yesman9692.errandy.safety.tools.direct

import android.app.PendingIntent
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectFlow
import io.github.yesman9692.errandy.safety.direct.DirectLogEntry
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.notify.NotifyHub
import io.github.yesman9692.errandy.safety.notify.ReplyTarget
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.SendText
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * 폰에 지금 떠 있는 알림 목록(읽기). 완전 차단 앱·자기 앱·진행 중 알림은 빠지고 인증번호는 가려진다.
 * PC 쪽 보관분 조회(`phone_notifications`)와 별개로, 폰이 직접 답하는 도구다.
 */
class ActiveNotificationsTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_active_notifications"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.READ }, DirectArgs::parseActiveList,
        summarize = { env.texts.get(R.string.safety_sum_notifs_list) },
    ) { q ->
        val list = NotifyHub.listActive(q.limit, q.packageName, q.sinceMillis)
            ?: throw DirectToolException("permission_missing", "notification access (listener not connected)")
        ok {
            put("notice", EXTERNAL_NOTICE)
            put("notifications", JSONArray().also { a -> list.forEach { a.put(it.toJson()) } })
        }
    }
}

/**
 * 답장의 실제 흐름. 안드로이드 쪽(대상 찾기·기록)은 인자로 받아 시험이 같은 경로를 탄다.
 * 차단 앱이든 없는 알림이든 같은 notification_gone 으로 답한다 - 차단 앱 알림이 있었다는 사실이 PC에 새지 않게(L-13).
 */
internal suspend fun replyFlow(
    args: JSONObject, policy: PolicyGate, lookup: (String) -> ReplyTarget?,
    record: (DirectLogEntry) -> Unit, texts: SafetyTexts,
): ToolResult {
    val r = try {
        DirectArgs.parseReply(args)
    } catch (e: DirectToolException) {
        return DirectFlow.fail(e.toErrorString())
    }
    val target = lookup(r.id) ?: return DirectFlow.fail("notification_gone")
    if (policy.isBlockedPackage(target.packageName)) return DirectFlow.fail("notification_gone")
    val summary = texts.get(R.string.safety_sum_reply, DirectArgs.display(target.conversation, 20))
    val result = DirectFlow.guarded(
        policy,
        ActionRequest(
            "phone_reply_notification", target.packageName, Risk.HIGH, summary,
            recipient = target.conversation, appLabel = target.appLabel, preview = r.text.replace(Regex("\r\n|\r|\n|\u2028|\u2029|\u0085"), "⏎"), sendText = SendText.Read(r.text),
        ),
    ) {
        try {
            target.send(r.text)
        } catch (e: PendingIntent.CanceledException) {
            throw DirectToolException("notification_gone")
        }
        ToolResult(true, JSONObject().put("sent", true))
    }
    record(DirectLogEntry(System.currentTimeMillis(), "phone_reply_notification", summary, result.ok, notify = true))
    return result
}

/**
 * 알림 답장(RemoteInput). 시작 승인의 `send` 줄(앱·대화방·글)에 맞으면 그대로 보내고, 아니면 중간 창이다(SA-FR-24).
 * 창의 앱·대화방은 폰이 저장해 둔 값이고, 보낼 글은 보내는 글 그대로다. PC 가 보낸 설명은 쓰지 않는다.
 */
class ReplyNotificationTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_reply_notification"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult =
        replyFlow(args, policy, NotifyHub::replyTarget, env.log::record, env.texts)
}
