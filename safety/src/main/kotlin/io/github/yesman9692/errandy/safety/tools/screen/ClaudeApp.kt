package io.github.yesman9692.errandy.safety.tools.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.yesman9692.errandy.safety.R

/** Claude 앱 식별과 복귀 (K21, 5.9). 앱 식별자는 실기에서 확인 필요(C7) — 후보를 여러 개 둔다. */
object ClaudeApp {
    val CANDIDATES = listOf("com.anthropic.claude")

    fun isClaude(pkg: String?): Boolean = pkg != null && pkg in CANDIDATES

    fun installedPackage(ctx: Context): String? = CANDIDATES.firstOrNull {
        try { ctx.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
    }

    /** @return null이면 성공, 아니면 실패 사유 */
    fun returnToFront(ctx: Context): String? {
        val pkg = installedPackage(ctx) ?: return "claude_app_not_found"
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return "claude_app_not_found"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        return try {
            ctx.startActivity(launch)
            null
        } catch (e: Exception) {
            notifyReturn(ctx, launch)
            "start_blocked_notified"
        }
    }

    /** 앞으로 불러오기가 막히면 "Claude로 돌아가기" 알림으로 대신한다(5.9 대안). */
    private fun notifyReturn(ctx: Context, launch: Intent) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel("safety.return", io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.a_return_channel), NotificationManager.IMPORTANCE_HIGH),
            )
            val pi = PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = android.app.Notification.Builder(ctx, "agent_return")
                .setSmallIcon(android.R.drawable.ic_menu_revert)
                .setContentTitle(io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.a_return_title))
                .setContentText(io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.a_return_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(7101, n)
        } catch (_: Exception) {
        }
    }
}
