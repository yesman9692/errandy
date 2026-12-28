package io.github.yesman9692.errandy.safety.overlay

import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.contracts.SafetyComponents
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.access.AccessibilityScreenProbe
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.text.SafetyAppLocale
import io.github.yesman9692.errandy.safety.tutorial.TutorialTipRules
import io.github.yesman9692.errandy.safety.tutorial.TutorialTipRules.Verdict
import io.github.yesman9692.errandy.safety.tutorial.TutorialTracker
import io.github.yesman9692.errandy.safety.ui.policy.SafetyColors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 튜토리얼에서 Claude를 쓰다가 돌아오는 작은 창 "○번 됐어요 · [다음 해 보기] · ×"(spec-first-use 2.6).
 * 저절로 화면을 옮기지 않는다. 작은 창([AgentOverlay])과 함께 떠 있는 때가 없고, 명령이 오면 일을 시작하기 전에 뗀다.
 * 단추는 Errandy의 튜토리얼 화면을 여는 것뿐이다. 승인·설정과 이어지지 않고 Claude에게 가는 결과에 싣지 않는다.
 */
object TutorialTip {
    private const val TICK_MS = 500L
    private const val DETACH_WAIT_MS = 500L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var tracker: TutorialTracker? = null
    @Volatile private var root: LinearLayout? = null
    private var shownSince = 0L
    private var shownBefore = 0L

    /** 안전 코어가 만들 때 한 번. */
    internal fun install(t: TutorialTracker) {
        tracker = t
        t.window = object : TutorialTracker.Window {
            override fun armed() { main.post { hideNow(); shownBefore = 0L; main.removeCallbacks(tick); main.postDelayed(tick, TICK_MS) } }
            override fun detach() { this@TutorialTip.detach() }
            override fun dropped() { main.post { main.removeCallbacks(tick); hideNow() } }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val t = tracker ?: return
            val arm = t.waiting() ?: return hideNow()
            val svc = AgentAccessibilityService.instance ?: return hideNow()
            val engine = PolicyRuntime.engineOrNull ?: return hideNow()
            val now = SystemClock.elapsedRealtime()
            val verdict = TutorialTipRules.decide(
                TutorialTipRules.State(
                    sinceArmMs = now - arm.atMs, passed = arm.passed,
                    shownMs = shownBefore + if (root != null) now - shownSince else 0L,
                    stopped = engine.isStopped(), locked = svc.isLockedOrOff(), running = arm.running, sinceCommandMs = now - arm.lastCommandMs,
                    workActive = WorkSession.active, smallWindow = WorkSession.windowShown(),
                    // 앞 앱은 띄울 수 있는 다른 조건이 맞을 때만 읽는다
                    frontIsOpened = arm.passed && !WorkSession.active && arm.openedPkg != null &&
                        try { AccessibilityScreenProbe.foregroundPackage() == arm.openedPkg } catch (_: Exception) { false },
                    paused = engine.isPaused(), handoff = engine.handoff.isRunning,
                ),
            )
            when (verdict) {
                Verdict.SHOW -> if (root == null) show(svc, arm.step, arm.last)
                Verdict.WAIT -> hideNow()
                Verdict.DROP -> { t.seen(); return }
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    private fun show(svc: AgentAccessibilityService, step: Int, last: Boolean) {
        val ctx = SafetyAppLocale.localized(svc)
        val pal = SafetyColors.of(svc)
        val dp = svc.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun shape(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius * dp }
        fun tv(s: CharSequence, sp: Float, color: Int) = TextView(svc).apply {
            text = s; textSize = sp; setTextColor(color); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        }
        val face = ImageView(svc).apply {
            setBackgroundResource(R.drawable.safety_face_head)
            setImageResource(R.drawable.safety_face_eyes_idle)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        val words = tv(ctx.getString(R.string.safety_tut_tip, step), 14f, pal.ink).apply { gravity = Gravity.CENTER_VERTICAL }
        val next = tv(ctx.getString(if (last) R.string.safety_tut_end else R.string.safety_tut_next), 13f, pal.accInk).apply {
            background = shape(pal.vio, 24)
            setPadding(px(14), 0, px(14), 0)
            minHeight = px(48)
            setOnClickListener { open() }
        }
        val close = tv("×", 20f, pal.sub).apply {
            minWidth = px(48)
            minHeight = px(48)
            contentDescription = ctx.getString(R.string.safety_tut_close)
            setOnClickListener { tracker?.seen() }
        }
        val width = svc.resources.displayMetrics.widthPixels - px(16)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        words.measure(free, free)
        next.measure(free, free)
        // 한 줄에 안 들어가면 단추를 아랫줄로 내린다. 글은 줄이거나 자르지 않는다
        val twoLines = px(8) + px(30) + px(10) + words.measuredWidth + px(8) + next.measuredWidth + px(48) + px(4) > width

        var downX = 0f
        val box = object : LinearLayout(svc) {
            // 옆으로 밀어 닫기: 단추 위에서 시작해도 가로로 크게 움직이면 가로챈다
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.action == MotionEvent.ACTION_DOWN) downX = e.rawX
                return e.action == MotionEvent.ACTION_MOVE && Math.abs(e.rawX - downX) > 24 * dp
            }

            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.action == MotionEvent.ACTION_DOWN) downX = e.rawX
                if (e.action == MotionEvent.ACTION_UP && Math.abs(e.rawX - downX) > 80 * dp) tracker?.seen()
                return true
            }
        }
        val line = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(face, LinearLayout.LayoutParams(px(30), px(21)))
            addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(10) })
            if (!twoLines) addView(next, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8) })
            addView(close, LinearLayout.LayoutParams(-2, -2))
        }
        box.orientation = LinearLayout.VERTICAL
        box.background = shape(pal.card, 18).apply { setStroke(px(1), pal.line) }
        box.setPadding(px(12), px(1), px(4), px(1))
        box.addView(line, LinearLayout.LayoutParams(-1, -2))
        if (twoLines) box.addView(next, LinearLayout.LayoutParams(-1, -2).apply { marginEnd = px(8); bottomMargin = px(8) })
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = px(4) }
        try {
            svc.getSystemService(WindowManager::class.java).addView(box, params)
            root = box
            shownSince = SystemClock.elapsedRealtime()
        } catch (_: Exception) {
            root = null
        }
    }

    private fun open() {
        val svc = AgentAccessibilityService.instance ?: return
        tracker?.seen()
        val intent = Intent().setClassName(svc.packageName, SafetyComponents.TUTORIAL_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try { svc.startActivity(intent) } catch (_: Exception) {}
    }

    /** 메인 스레드에서만. */
    private fun hideNow() {
        val view = root ?: return
        shownBefore += SystemClock.elapsedRealtime() - shownSince
        try {
            view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view)
            root = null
        } catch (_: Exception) {
            if (!view.isAttachedToWindow) root = null
        }
    }

    /** 명령을 시작하기 전에 뗀다. 최대 0.5초 기다린다. 못 떼었으면 창이 남고 누름은 [contains]가 막는다. */
    fun detach() {
        if (root == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) return hideNow()
        val latch = CountDownLatch(1)
        main.post { hideNow(); latch.countDown() }
        latch.await(DETACH_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** 정지했거나 시간이 다 돼 작업이 끝났다, 화면이 잠겼다: 이 줄의 창은 다시 띄우지 않는다(✓는 남는다). */
    fun drop() { tracker?.seen() }

    /** 접근성 서비스가 끊겼다. 메인 스레드. */
    internal fun serviceGone() {
        hideNow()
        root = null
    }

    /** 창의 네모. 안 떠 있으면 null. 메인 스레드. */
    internal fun screenRect(): IntArray? {
        val view = root ?: return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return intArrayOf(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    internal fun contains(x: Int, y: Int): Boolean = screenRect()?.let { x >= it[0] && x < it[2] && y >= it[1] && y < it[3] } ?: false

    internal fun isShown(): Boolean = root != null

    /** 화면 사진 동안 숨긴다(이중 막기). 메인 스레드. */
    internal fun setCaptureHidden(hidden: Boolean) { root?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }
}
