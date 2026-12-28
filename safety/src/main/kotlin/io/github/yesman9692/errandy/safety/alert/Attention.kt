package io.github.yesman9692.errandy.safety.alert

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * [BuzzCycle]의 안드로이드 쪽. 벨소리 모드가 무음이거나 방해 금지가 켜져 있으면 울리지 않는다. 진동 용도는 알림이고 알람 경로는 쓰지 않는다.
 * 부가 기능이다: 실패해도, 진동 장치가 없어도 창·승인·제한 시간에는 아무 영향이 없다. [init] 전에는 아무것도 하지 않는다.
 */
object Attention {
    /** "징-징-징". 처음 값은 기다림, 그 뒤 울림·쉼이 번갈아 온다. */
    private val PATTERN = longArrayOf(0, 150, 120, 150, 120, 150)

    @Volatile private var cycle: BuzzCycle? = null

    @Synchronized fun init(context: Context) {
        if (cycle != null) return
        try {
            val app = context.applicationContext
            val main = Handler(Looper.getMainLooper())
            cycle = BuzzCycle({ ms, r -> main.postDelayed(r, ms) }, { main.removeCallbacks(it) }, { allowed(app) }, { vibrate(app) }, { vibrator(app)?.cancel() })
        } catch (_: Throwable) {}
    }

    fun start(key: String) { try { cycle?.start(key) } catch (_: Throwable) {} }
    fun stop(key: String) { try { cycle?.stop(key) } catch (_: Throwable) {} }
    fun touched() { try { cycle?.touched() } catch (_: Throwable) {} }

    private fun allowed(c: Context): Boolean =
        c.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_SILENT &&
            c.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL

    private fun vibrator(c: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") (c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    private fun vibrate(c: Context) {
        val v = vibrator(c)?.takeIf { it.hasVibrator() } ?: return
        val effect = VibrationEffect.createWaveform(PATTERN, -1)
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        else @Suppress("DEPRECATION") v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
    }
}
