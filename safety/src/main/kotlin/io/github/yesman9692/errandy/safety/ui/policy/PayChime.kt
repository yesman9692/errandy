package io.github.yesman9692.errandy.safety.ui.policy

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager

/**
 * 돈 승인 창이 처음 뜰 때 폰의 기본 알림음 한 번. 알림 배너는 띄우지 않는다(금액·받는 분을 덮는다).
 * 소리 실패는 삼킨다: 창·지문·제한 시간과 아무 상관이 없어야 한다.
 */
internal class PayChime(private val context: Context) {
    private var ringing: Ringtone? = null

    fun play() {
        try {
            val audio = context.getSystemService(AudioManager::class.java) ?: return
            val notifications = context.getSystemService(NotificationManager::class.java) ?: return
            if (!audible(audio.ringerMode, notifications.currentInterruptionFilter)) return
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val tone = RingtoneManager.getRingtone(context, uri) ?: return
            tone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            tone.isLooping = false
            ringing = tone
            tone.play()
        } catch (_: Exception) {}
    }

    fun stop() {
        try { ringing?.stop() } catch (_: Exception) {}
        ringing = null
    }

    companion object {
        /** 무음·진동 모드와 방해 금지(또는 알 수 없음)에서는 울리지 않는다. */
        fun audible(ringerMode: Int, interruptionFilter: Int): Boolean =
            ringerMode == AudioManager.RINGER_MODE_NORMAL && interruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    }
}
