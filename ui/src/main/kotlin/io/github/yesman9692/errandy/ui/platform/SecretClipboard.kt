package io.github.yesman9692.errandy.ui.platform

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.Settings
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.ClipKeeper
import io.github.yesman9692.errandy.ui.core.ClipMark
import io.github.yesman9692.errandy.ui.core.ClipPort
import io.github.yesman9692.errandy.ui.core.ClipRule
import io.github.yesman9692.errandy.ui.core.ClipStore

/**
 * 토큰·명령 복사(M-3). 약 60초 뒤 클립보드를 비운다. 타이머는 화면이 아니라 프로세스에 둔다
 * — 붙여넣으려면 화면을 떠나야 하므로 떠나는 순간에는 지우지 않는다.
 * 마감 시각과 이름표는 SharedPreferences에 적어, 프로세스가 죽거나 얼어도 다음에 앱이 뜰 때·화면이 뜰 때
 * [clearIfDue]가 마저 지운다(M-1). 판정 순서는 [ClipKeeper].
 */
object SecretClipboard {
    private const val PREFS = "ui_clip"
    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    fun copy(context: Context, chars: CharArray) {
        val c = context.applicationContext
        // 이름표는 복사하는 순간의 앱 언어 글로 정해 prefs에 적어 둔다 — 나중에 언어가 바뀌어도 같은 값과 비교한다
        val label = c.getString(R.string.ui_clip_label)
        keeper(c).remember(label)
        val clip = ClipData.newPlainText(label, String(chars))
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        c.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        arm(c, ClipRule.CLEAR_AFTER_MS)
    }

    /** 앱 시작 직후([focused] = false)·화면이 초점을 얻었을 때(true). */
    fun clearIfDue(context: Context, focused: Boolean) {
        val c = context.applicationContext
        try {
            keeper(c).clearIfDue(focused)?.let { arm(c, it) }
        } catch (_: Exception) {
        }
    }

    /** 지금 지운다(우리가 복사한 것이 남아 있을 때만). */
    fun clear(context: Context) {
        pending?.let(main::removeCallbacks)
        pending = null
        try {
            keeper(context.applicationContext).expire()
        } catch (_: Exception) {
        }
    }

    private fun arm(app: Context, delayMs: Long) {
        pending?.let(main::removeCallbacks)
        val expire = Runnable { clear(app) }
        pending = expire
        main.postDelayed(expire, delayMs)
    }

    private fun keeper(app: Context): ClipKeeper {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = object : ClipStore {
            override fun load(): ClipMark? {
                val label = prefs.getString("label", null) ?: return null
                return ClipMark(prefs.getLong("deadline", 0L), label, prefs.getInt("boot", -1))
            }
            // commit: 복사 직후 프로세스가 죽어도 남아야 한다(값 두 개)
            override fun save(mark: ClipMark) {
                prefs.edit().putString("label", mark.label).putLong("deadline", mark.deadline).putInt("boot", mark.boot).commit()
            }
            override fun forget() {
                prefs.edit().clear().apply()
            }
        }
        val port = object : ClipPort {
            private val cm = app.getSystemService(ClipboardManager::class.java)
            override fun label(): String? = cm.primaryClipDescription?.label?.toString()
            override fun clear() = cm.clearPrimaryClip()
        }
        return ClipKeeper(store, port, SystemClock::elapsedRealtime) {
            Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
        }
    }
}
