package io.github.yesman9692.errandy.safety.ui.policy

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.tools.screen.Box
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.MoneyAsk
import io.github.yesman9692.errandy.safety.policy.MoneyOutcome
import io.github.yesman9692.errandy.safety.policy.ScreenBox
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyAppLocale

/**
 * 돈 승인 창(시안 27 안 A, spec-pay-match 6절). 뒤를 어둡게 하지 않는 **접근성 오버레이** — 액티비티와 달리 뒤의 대상 앱 창이 접근성 창 목록에 남아
 * 규칙 쪽이 창이 떠 있는 동안에도 대상 앱을 읽을 수 있다. 창이 상태·내비게이션 막대 사이를 모두 덮어 뒤 앱은 눌리지 않는다.
 * 대조에서 받은 네모를 피해 카드(아래→위) → 얇은 띠 순서로 놓고, 자리가 없으면 맨 아래에 놓고 테두리는 그리지 않는다(넘기지 않는다). 뜬 뒤에는 움직이지 않는다.
 * 지문 창은 오버레이 아래에 깔리므로, 누르면 투명한 [ApprovalActivity]에서 지문을 받고 이 창은 내린다.
 * 지문 창이 덮을 때까지는 이 창이 보이지 않는 채 남아 손 누름을 먹는다([FingerCover]).
 */
internal class PayWindow(service: AccessibilityService, private val req: ApprovalBridge.Request, private val ask: MoneyAsk, private val onConfirm: () -> Boolean) {
    // 서비스의 설정(글씨 크기·밝기)에 앱 언어를 얹는다
    private val ctx: Context = ContextThemeWrapper(service, android.R.style.Theme_DeviceDefault_Light_NoActionBar).apply {
        applyOverrideConfiguration(Configuration().apply { setLocales(SafetyAppLocale.localized(service).resources.configuration.locales) })
    }
    private val app = service.applicationContext
    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val card = PayCard.from(ask, ResSafetyTexts(ctx))
    private val night = PayStyle.night(service)
    private var attached = false
    private var shownAt = 0L
    private val chime = PayChime(app)

    private val cover = FingerCover(object : FingerCover.Screen {
        override fun cover() = hide()
        override fun drop() = detach()
        override fun later(ms: Long, r: Runnable) { main.postDelayed(r, ms) }
        override fun cancel(r: Runnable) { main.removeCallbacks(r) }
    })

    private val root = object : FrameLayout(ctx) {
        override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { io.github.yesman9692.errandy.safety.alert.Attention.touched(); return super.dispatchTouchEvent(e) }
        /** 뒤로 가기는 거절. */
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) ApprovalBridge.complete(req, ApprovalOutcome.DENIED)
            return true
        }
        /** 화면이 돌아가면 네모가 맞지 않는다 — 지문을 받지 않는다. */
        override fun onConfigurationChanged(c: Configuration) {
            super.onConfigurationChanged(c)
            if (c.orientation != orientation) cancelOnRotate()
        }
    }
    private val orientation = service.resources.configuration.orientation
    private val res = service.resources
    /** 화면이 꺼지면 거절(잠금 화면 위에 값이 남지 않게). */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { ApprovalBridge.complete(req, ApprovalOutcome.DENIED) }
    }

    fun show() {
        if (req.done.get()) return
        req.closeOverlay = { main.post { chime.stop(); cover.stop(); detach(); try { app.unregisterReceiver(screenOff) } catch (_: Exception) {} } }
        app.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        if (!attach()) { ApprovalBridge.complete(req, ApprovalOutcome.CANCELLED); return }
        chime.play() // 처음 뜰 때 한 번만(지문에서 돌아와 다시 붙을 때는 울리지 않는다)
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (root.width == 0) return true
                root.viewTreeObserver.removeOnPreDrawListener(this)
                root.post { place() }
                return true
            }
        })
    }

    private fun params(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun visible(on: Boolean) { for (i in 0 until root.childCount) root.getChildAt(i).visibility = if (on) View.VISIBLE else View.INVISIBLE }

    /** 그림만 감추고 창은 남긴다. 포커스는 내놓아야 밑의 승인 창이 지문을 달라고 할 수 있다. */
    private fun hide(): Boolean {
        if (!attached) return false
        visible(false)
        return try { wm.updateViewLayout(root, params(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)); true } catch (e: Exception) { false }
    }

    private fun attach(): Boolean {
        visible(true)
        if (attached) return try { wm.updateViewLayout(root, params(WindowManager.LayoutParams.FLAG_SECURE)); true } catch (e: Exception) { false }
        val lp = params(WindowManager.LayoutParams.FLAG_SECURE)
        return try { wm.addView(root, lp); attached = true; true } catch (e: Exception) { false }
    }

    private var payCard: View? = null
    private fun reportCard() {
        val v = payCard ?: return
        val at = IntArray(2); v.getLocationOnScreen(at)
        val values = ask.amountBoxes + ask.toBoxes + listOfNotNull(ask.buttonBox)
        WorkSession.avoid(this, Box(at[0], at[1], at[0] + v.width, at[1] + v.height), values.map { Box(it.left, it.top, it.right, it.bottom) })
    }

    private fun detach() {
        WorkSession.avoid(this, null)
        if (!attached) return
        attached = false
        try { wm.removeViewImmediate(root) } catch (_: Exception) {}
    }

    /** 화면이 돌아가면 네모가 맞지 않는다 - 지문을 받지 않고 접는다. */
    private fun cancelOnRotate() {
        req.moneyOutcome = MoneyOutcome.CANCELLED
        ApprovalBridge.complete(req, ApprovalOutcome.DENIED)
    }

    private fun place() {
        if (req.done.get() || !attached) return
        val d = ctx.resources.displayMetrics.density
        fun px(v: Float) = (v * d + 0.5f).toInt()
        val at = IntArray(2)
        root.getLocationOnScreen(at)
        val safe = PayPlacement.Span(at[1] + px(PayStyle.SCREEN_MARGIN), at[1] + root.height - px(PayStyle.SCREEN_MARGIN))
        fun measure(p: PayParts, side: Float): Int {
            p.view.measure(View.MeasureSpec.makeMeasureSpec(root.width - 2 * px(side), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            return p.view.measuredHeight
        }
        val (sec, f) = left()
        val full = PayViews.card(ctx, card).also { it.tick(sec, f) }
        val thin = PayViews.strip(ctx, card).also { it.tick(sec, f) }
        fun span(b: ScreenBox) = PayPlacement.Span(b.top, b.bottom)
        val mustShow = ask.amountBoxes.map(::span) + listOfNotNull(ask.buttonBox?.let(::span))
        val spot = PayPlacement.choose(safe, measure(full, PayStyle.CARD_SIDE), measure(thin, PayStyle.STRIP_SIDE), mustShow, ask.toBoxes.map(::span), px(PayStyle.GAP))
                val isCard = spot.shape == PayPlacement.Shape.CARD
        val p = if (isCard) full else thin
        val side = px(if (isCard) PayStyle.CARD_SIDE else PayStyle.STRIP_SIDE)
        if (spot.boxes) root.addView(HitBorders(ctx, ask.amountBoxes + ask.toBoxes, ask.buttonBox, night), FrameLayout.LayoutParams(-1, -1))
        root.addView(p.view, FrameLayout.LayoutParams(-1, -2).apply { leftMargin = side; rightMargin = side; topMargin = spot.top - at[1] })
        shownAt = SystemClock.uptimeMillis()
        // 17.1: 돈 창은 화면 전체를 덮는 같은 종류의 창이다 - 작은 창을 위로 올려 [정지]가 눌리게 하고, 카드와 테두리 친 값을 피한다
        payCard = p.view
        WorkSession.raiseOverlay()
        p.view.post { reportCard() }
        bind(p)
        tickLoop(p)
    }

    /** 창이 (다시) 뜨고 0.5초 동안은 두 단추 모두 받지 않는다(SA-FR-33). */
    private fun armed() = ApprovalArming.armed(shownAt, SystemClock.uptimeMillis())

    private fun bind(p: PayParts) {
        p.stop.setOnClickListener { if (armed()) ApprovalBridge.complete(req, ApprovalOutcome.DENIED) }
        p.confirm.setOnClickListener {
            if (!armed() || !attached || req.done.get()) return@setOnClickListener
            // 누른 순간의 값 확인: 이미 달라졌으면 지문을 받지 않는다(4절)
            val same = try { onConfirm() } catch (e: Exception) { false }
            if (!same) { req.moneyOutcome = MoneyOutcome.CHANGED; ApprovalBridge.complete(req, ApprovalOutcome.DENIED); return@setOnClickListener }
            val bio = ApprovalBridge.MoneyBio(card.bioTitle, card.bioSubtitle, card.bioDescription, { main.post { cover.shown() } }) { main.post { backFromFingerprint(p) } }
            req.bio = bio
            val i = Intent(app, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            cover.start(asked = { bio.asked }, notShown = { req.bio = null; ApprovalBridge.closeActivity(req); backFromFingerprint(p) })
            try { app.startActivity(i) } catch (e: Exception) { req.bio = null; backFromFingerprint(p) }
        }
    }

    /** 지문을 안 찍고 돌아오면 같은 자리에 다시 띄운다. */
    private fun backFromFingerprint(p: PayParts) {
        cover.stop()
        if (req.done.get()) return
        if (res.configuration.orientation != orientation) { cancelOnRotate(); return }
        p.line.text = ctx.getString(R.string.safety_pay_auth_failed)
        shownAt = SystemClock.uptimeMillis()
        if (!attach()) { ApprovalBridge.complete(req, ApprovalOutcome.CANCELLED); return }
        // 새로 붙은 돈 창이 작은 창을 덮는다 - 다시 위로 올린다. 카드 자리는 창이 놓인 뒤에 알린다
        WorkSession.raiseOverlay()
        p.view.post { reportCard() }
    }

    private fun left(): Pair<Long, Float> {
        val total = (req.deadlineMs - req.startedMs).coerceAtLeast(1L)
        val leftMs = (req.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
        return leftMs / 1000 to leftMs.toFloat() / total
    }

    private fun tickLoop(p: PayParts) {
        main.post(object : Runnable {
            override fun run() {
                if (req.done.get()) return
                val (sec, f) = left()
                p.tick(sec, f)
                main.postDelayed(this, 1000)
            }
        })
    }
}
