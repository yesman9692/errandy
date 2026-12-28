package io.github.yesman9692.errandy.safety.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.yesman9692.errandy.safety.R

/**
 * 넘겨주기 알림(H-FR-016, D7): 작은 창 카드와 같은 내용을 알림으로도 띄운다(진동은 21절, 단추 [다 했어요]·[그만할래요]). 접근성 서비스가 꺼져 작은 창이 없어도 알림 단추로 끝낼 수 있다.
 * 잠금 화면에서는 단추를 누를 때 잠금 해제를 요구한다(API 31+ `setAuthenticationRequired`, 그 아래 판은 잠금 화면에서 단추를 숨긴다 — [Notification.VISIBILITY_PRIVATE]).
 * 알림 단추는 **내보내지 않는**(exported=false) 수신기 + 바꿀 수 없는 PendingIntent로만 폰 상태를 바꾼다(S4). 글은 폰의 고정 문구(+격리한 남긴 말)다 — 화면 글·앱 이름 없음.
 */
internal object HandoffNotice {
    const val CHANNEL = "safety.handoff.v2"
    /** 진동이 켜져 있던 옛 채널(채널의 진동은 만든 뒤에 바꿀 수 없어 새로 만든다). */
    private const val OLD_CHANNEL = "safety.handoff"
    const val ID = 7500
    const val ACTION_DONE = "io.github.yesman9692.errandy.safety.HANDOFF_DONE"
    const val ACTION_CANCEL = "io.github.yesman9692.errandy.safety.HANDOFF_CANCEL"

    fun show(ctx: Context, m: HandoffCardModel) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // 진동은 채널이 아니라 [io.github.yesman9692.errandy.safety.alert.Attention]이 한다(두 번 울리지 않게, 21절)
        nm.deleteNotificationChannel(OLD_CHANNEL)
        val ch = NotificationChannel(CHANNEL, io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.h_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(false); setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
        val done = action(ctx, ACTION_DONE, 1, m.btnDone)
        val cancel = action(ctx, ACTION_CANCEL, 2, m.btnCancel)
        // 묻기(alpha.6 A6-FR-012): 고정 제목·본문, 단추는 [그만할래요]만. 질문·선택지 글은 알림에 싣지 않는다(잠금 화면·알림 기록에 남지 않게)
        val text = if (m.asking) (m.noticeText ?: "") else m.reason + " · " + m.todo
        val b = Notification.Builder(ctx, io.github.yesman9692.errandy.safety.alert.AlertChannel.pick(ctx, nm, CHANNEL))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(if (m.asking) m.noticeTitle else m.title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(if (m.asking) text else listOfNotNull(text, m.note?.let { "${m.noteLabel}: $it" }, m.footer).joinToString("\n")))
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (!m.asking) b.addAction(done)
        b.addAction(cancel)
        try { nm.notify(ID, b.build()) } catch (_: SecurityException) { /* 알림 권한 없음: 작은 창 카드만 */ }
    }

    fun cancel(ctx: Context) { ctx.getSystemService(NotificationManager::class.java)?.cancel(ID) }

    private fun action(ctx: Context, what: String, code: Int, label: String): Notification.Action {
        val i = Intent(what).setPackage(ctx.packageName).setClass(ctx, HandoffActionReceiver::class.java)
        val pi = PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Action.Builder(null, label, pi)
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setAuthenticationRequired(true) // 잠긴 폰에서 남이 누르지 못하게(S10)
        return b.build()
    }
}

/** 알림 단추 수신기(내보내지 않음). 동작은 [HandoffUi]가 한다. */
class HandoffActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        when (intent.action) {
            HandoffNotice.ACTION_DONE -> HandoffUi.pressDone(c.applicationContext)
            HandoffNotice.ACTION_CANCEL -> HandoffUi.pressCancel()
        }
    }
}
