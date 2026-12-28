package io.github.yesman9692.errandy.safety.access

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import io.github.yesman9692.errandy.safety.policy.WakeDevice
import io.github.yesman9692.errandy.safety.ui.policy.WakeActivity

/** [WakeDevice]의 안드로이드 쪽. 창은 접근성 서비스에서 연다(뒤에서 창을 열 수 있다). */
class ScreenWaker(private val app: Context) : WakeDevice {
    private var lock: PowerManager.WakeLock? = null
    private val keyguard get() = app.getSystemService(KeyguardManager::class.java)!!
    private val power get() = app.getSystemService(PowerManager::class.java)!!

    override fun available(): Boolean = AgentAccessibilityService.instance != null
    override fun needsAuth(): Boolean = keyguard.isDeviceLocked
    override fun isInteractive(): Boolean = power.isInteractive
    override fun isOpen(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    override fun launch(dismiss: Boolean) {
        val service = AgentAccessibilityService.instance ?: return
        WakeActivity.pending = true
        service.startActivity(Intent(service, WakeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(WakeActivity.EXTRA_DISMISS, dismiss))
    }

    override fun close() = WakeActivity.closeAll()
    override fun gone(): Boolean = !WakeActivity.alive

    @Suppress("DEPRECATION") // 화면을 켜 두는 잠금: 켜 둘 우리 창이 없어(대상 앱이 앞) 창 표시(KEEP_SCREEN_ON)를 쓸 수 없다
    @Synchronized override fun hold() {
        val l = lock ?: power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "errandy:screen").apply { setReferenceCounted(false) }.also { lock = it }
        l.acquire(HOLD_MS)
    }

    @Synchronized override fun drop() { lock?.let { if (it.isHeld) it.release() } }

    private companion object { const val HOLD_MS = 5 * 60_000L }
}
