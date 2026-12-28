package io.github.yesman9692.errandy.safety

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import io.github.yesman9692.errandy.safety.direct.AndroidDirectLog
import io.github.yesman9692.errandy.safety.overlay.HandoffNotice
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.policy.PlanUseNotifier
import io.github.yesman9692.errandy.safety.policy.PolicyNotifier
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts

/**
 * 앱 언어가 바뀌었을 때(docs/spec-i18n.md 5.7) :app이 부르는 :safety의 고리 하나. 이 모듈이 만든 알림 채널 이름을 새 언어로 바꾸고(같은 id로 다시 만들면 이름만 바뀐다 —
 * 이미 있는 채널만, 중요도는 그대로) 떠 있는 작은 창의 고정 글을 다시 그린다. 이미 뜬 알림·승인 창은 옛 언어 그대로 둔다(수용).
 */
object SafetyLocale {
    /** 이 모듈의 알림 채널 id → 새 이름의 글 번호. 시험이 id 목록을 확인한다. */
    internal val CHANNELS: List<Pair<String, Int>> = listOf(
        PolicyNotifier.CHANNEL to R.string.safety_notif_channel_approval,
        PlanUseNotifier.CHANNEL to R.string.safety_notif_channel_plan_used,
        AndroidDirectLog.CHANNEL to R.string.direct_log_channel_name,
        HandoffNotice.CHANNEL to R.string.h_channel_name,
        "safety.return" to R.string.a_return_channel,
    )

    fun onLocaleChanged(ctx: Context) {
        val app = ctx.applicationContext
        try {
            val nm = app.getSystemService(NotificationManager::class.java)
            val t = ResSafetyTexts(app)
            if (nm != null) for ((id, name) in CHANNELS) {
                val existing = nm.getNotificationChannel(id) ?: continue
                nm.createNotificationChannel(NotificationChannel(id, t.get(name), existing.importance))
                io.github.yesman9692.errandy.safety.alert.AlertChannel.rename(app, nm, id, t.get(name))
            }
        } catch (_: Exception) { /* 이름이 한 번 옛 언어로 남을 뿐이다 — 안전에는 영향 없음 */ }
        try { WorkSession.onLocaleChanged() } catch (_: Throwable) {}
    }
}
