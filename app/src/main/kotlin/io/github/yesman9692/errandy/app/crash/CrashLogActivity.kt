package io.github.yesman9692.errandy.app.crash

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.yesman9692.errandy.app.R
import io.github.yesman9692.errandy.safety.ui.policy.SafetyColors
import io.github.yesman9692.errandy.safety.ui.SystemInsets

/**
 * 오류 기록 보기·복사·지우기(옛 폰비서 메인 화면의 "최근 기록" 몫). 자기 앱 표식을 달지 않으므로 비서에게는
 * 통째로 보호 화면이다. `:crash` 프로세스에서 돌아 본체가 시작하면서 죽어도 열린다.
 * 모양(시안 05의 머리 + 고정폭 글 카드): 안전 화면과 같은 색 토큰·둥근 단추·카드. 드물게 보는 화면이라 부품은 여기서 직접 만든다(`:safety`의 Kit은 모듈 안에서만 쓴다).
 */
class CrashLogActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.app_crash_title)
        val p = SafetyColors.of(this)
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()
        fun text(t: CharSequence, sp: Float, weight: Int, color: Int) = TextView(this).apply {
            text = t; textSize = sp; typeface = Typeface.create(Typeface.DEFAULT, weight, false); setTextColor(color); setLineSpacing(0f, 1.25f)
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22f), dp(8f), dp(22f), dp(24f)) }
        val body = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 11f; setTextIsSelectable(true); setTextColor(p.ink)
            background = GradientDrawable().apply { setColor(p.card); cornerRadius = 16f * d; setStroke(dp(1f), p.line) }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            text = CrashLog.read(this@CrashLogActivity) ?: getString(R.string.app_crash_empty)
        }
        column.addView(text(getString(R.string.app_crash_back), 14f, 600, p.vio).apply { setPadding(0, dp(8f), dp(12f), dp(4f)); setOnClickListener { finish() }; filterTouchesWhenObscured = true })
        column.addView(text(getString(R.string.app_crash_title), 27f, 300, p.ink))
        column.addView(text(getString(R.string.app_crash_hint), 15.5f, 400, p.sub), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        val buttons = LinearLayout(this)
        fun pill(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; stateListAnimator = null; textSize = 16f; typeface = Typeface.create(Typeface.DEFAULT, 600, false); setTextColor(p.ink)
            background = GradientDrawable().apply { setColor(p.card); cornerRadius = 999f * d; setStroke(dp(1f), p.line) }
            filterTouchesWhenObscured = true; setOnClickListener { onClick() }
        }
        buttons.addView(pill(getString(R.string.app_crash_copy)) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_crash_clip_label), body.text))
            Toast.makeText(this, getString(R.string.app_crash_copied), Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(54f), 1f).apply { marginEnd = dp(10f) })
        buttons.addView(pill(getString(R.string.app_crash_clear)) { CrashLog.clear(this); body.text = getString(R.string.app_crash_empty) }, LinearLayout.LayoutParams(0, dp(54f), 1f))
        column.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f) })
        column.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16f) })
        val scroll = ScrollView(this).apply { addView(column); setBackgroundColor(p.bg); isVerticalScrollBarEnabled = false }
        SystemInsets.apply(scroll)
        setContentView(scroll)
    }
}
