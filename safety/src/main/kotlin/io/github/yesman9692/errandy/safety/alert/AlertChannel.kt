package io.github.yesman9692.errandy.safety.alert

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts

/**
 * 손이 필요한 창의 알림이 실릴 통로(spec-claude-judge 21절). 진동 모드에서는 소리 있는 알림도 시스템이 진동으로 바꿔 내어 앱의 진동([Attention])을 끊으므로,
 * 그때만 소리·진동이 없는 통로를 쓴다(중요도는 같아 위에 뜨고 전체 화면 인텐트도 그대로). 소리·무음 모드는 원래 통로 그대로다.
 */
object AlertChannel {
    private const val SUFFIX = ".vib"

    /**
     * 조용한 통로를 쓸까. 벨소리 모드를 못 읽었으면 원래 통로. 사용자가 원래 통로를 낮췄거나 껐으면([baseImportance]) 그 뜻을 따라 원래 통로.
     */
    fun quiet(ringerMode: Int?, baseImportance: Int?): Boolean =
        ringerMode == AudioManager.RINGER_MODE_VIBRATE && (baseImportance == null || baseImportance >= NotificationManager.IMPORTANCE_HIGH)

    /** [base] 통로를 이미 만든 뒤에 부른다. 지금 알림을 실을 통로 id를 돌려준다. */
    fun pick(ctx: Context, nm: NotificationManager, base: String): String {
        val mode = try { ctx.getSystemService(AudioManager::class.java)?.ringerMode } catch (_: Exception) { null }
        val existing = nm.getNotificationChannel(base)
        if (!quiet(mode, existing?.importance) || existing == null) return base
        val id = base + SUFFIX
        nm.createNotificationChannel(NotificationChannel(id, name(ctx, existing.name.toString()), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); setShowBadge(existing.canShowBadge())
        })
        return id
    }

    /** 언어가 바뀌면 이미 만든 조용한 통로의 이름도 바꾼다. */
    fun rename(ctx: Context, nm: NotificationManager, base: String, baseName: String) {
        val existing = nm.getNotificationChannel(base + SUFFIX) ?: return
        nm.createNotificationChannel(NotificationChannel(base + SUFFIX, name(ctx, baseName), existing.importance))
    }

    private fun name(ctx: Context, baseName: String): String = ResSafetyTexts(ctx).get(R.string.safety_notif_channel_vibrate, baseName)
}
