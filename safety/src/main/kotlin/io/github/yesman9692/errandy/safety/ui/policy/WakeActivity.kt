package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * 화면을 켜는 보이지 않는 창(spec-claude-judge 22.1). 누를 것도 글도 없다. 비밀번호 입력·밀기 흉내는 하지 않는다:
 * 인증이 필요 없을 때만 시스템에 키가드를 걷어 달라고 청하고, 그사이 잠겨 버리면 시스템이 인증을 요구할 뿐이다.
 */
class WakeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        if (!pending) { finish(); return } // 기다리던 쪽이 이미 그만뒀다
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        handler.postDelayed({ finish() }, MAX_MS)
    }

    override fun onResume() {
        super.onResume()
        if (asked || !intent.getBooleanExtra(EXTRA_DISMISS, false)) return
        val km = getSystemService(KeyguardManager::class.java) ?: return
        if (km.isDeviceLocked || !km.isKeyguardLocked) return
        asked = true
        km.requestDismissKeyguard(this, null)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (current === this) { current = null; pending = false }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_DISMISS = "dismiss"
        private const val MAX_MS = 8_000L
        /** 창을 열어 달라고 했고 아직 닫으라고 하지 않았다. */
        @Volatile var pending = false
        @Volatile private var current: WakeActivity? = null
        val alive: Boolean get() = current != null

        fun closeAll() {
            pending = false
            current?.let { a -> a.runOnUiThread { a.finish() } }
        }
    }
}
