package io.github.yesman9692.errandy.safety.overlay

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import io.github.yesman9692.errandy.safety.text.appString
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.tools.screen.Box

/**
 * 떠 있는 작은 창 (5.9, FR-023): 방금 한 동작 한 줄 + 정지 단추. 접근성 오버레이(권한 추가 없음)로 띄운다.
 * 모든 메서드는 메인 스레드에서만 부른다. 비서가 읽는 화면에는 나오지 않고(접근성 오버레이 창은 읽기에서 뺀다),
 * 이 창 위치를 누르는 좌표 제스처는 [contains]로 거부한다.
 */
internal class AgentOverlay(private val svc: AccessibilityService, private val onStop: () -> Unit, private val onPause: () -> Unit = {}) {
    private val wm = svc.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var label: TextView? = null
    private var stopBtn: Button? = null
    private var pauseBtn: Button? = null
    private var lp: WindowManager.LayoutParams? = null
    /** 왼쪽 로봇 얼굴의 눈(장식). 못 만들면 null — 창과 정지 단추는 그대로 뜬다. */
    private var eyes: ImageView? = null
    private var paused = false
    private var waiting = false
    private var blocked = false
    private var done = false
    private var stopped = false
    /** 지금 상태(일하는 중·생각 중·답 기다림·오류·끝). 승인 기다림·일시정지·정지·차단 앱 튕김이 있으면 그쪽이 우선한다(실기 피드백 9번). */
    private var mood = Mood.WORKING
    private var closing = CloseKind.DONE
    private var dotsBox: LinearLayout? = null
    private var bubbleBox: LinearLayout? = null
    private var dotAnimators: List<ObjectAnimator> = emptyList()
    private var applyTextMax: () -> Unit = {}
    private var dotsPx = 0
    private var dotsOn = false
    private var lastFaceRes = 0

    val isShown: Boolean get() = root != null

    // ---- 잠깐 비키기(17.1). 저장값(dockStore·dockSide·dockYFrac)은 건드리지 않는다 ----
    private val home = DodgeHome()
    private var spot = WindowSpot()
    /** 화면에서 읽은 창의 자리. 붙인 뒤 아직 놓이지 않았으면 null. */
    private fun locOf(box: View): Pair<Int, Int>? = if (!box.isLaidOut) null else IntArray(2).also { box.getLocationOnScreen(it) }.let { it[0] to it[1] }
    /** 자리를 바꾸기 직전에 부른다([WindowSpot]). */
    private fun willMove() { val box = root ?: return; val p = lp ?: return; spot.moving(locOf(box), p.x to p.y) }
    private var touching = false
    private var liftedAt = 0L
    /** 손가락이 창에 닿아 있거나 뗀 지 1초 안: 옮기지도 되돌리지도 않는다. */
    private fun fingerNear() = touching || android.os.SystemClock.uptimeMillis() - liftedAt < 1_000L

    enum class Dodge { CLEAR, MOVED, NOWHERE, FINGER }

    /** 창이 [path]·[blocks]를 가리면 가장 가까운 빈 자리로 옮긴다. [soft]는 자리가 없을 때 먼저 빼는 것(돈 창의 테두리 친 값), [keepOff](키보드)는 옮겨 갈 곳에서만 피한다. */
    fun dodge(path: IntArray?, blocks: List<Box>, soft: List<Box> = emptyList(), keepOff: List<Box> = emptyList()): Dodge {
        val box = root ?: return Dodge.CLEAR
        val params = lp ?: return Dodge.CLEAR
        if (box.visibility != View.VISIBLE) return Dodge.CLEAR
        val dp = svc.resources.displayMetrics.density
        val margin = (OverlayDodge.MARGIN_DP * dp).toInt()
        val loc = locOf(box)
        val at = spot.screen(loc, params.x to params.y)
        val now = Box(at.first, at.second, at.first + box.width, at.second + box.height)
        // 비켰지만 아직 화면에 반영되지 않았으면 MOVED: 누르는 쪽이 실제 자리를 한 번 더 보고 누른다
        if (!OverlayDodge.hits(now, path, blocks + soft, margin)) return if (path != null && at != loc) Dodge.MOVED else Dodge.CLEAR
        if (fingerNear()) return Dodge.FINGER
        if (stopped || paused) return if (OverlayDodge.hits(now, path, blocks, 0)) Dodge.NOWHERE else Dodge.CLEAR
        val area = usableArea()
        val (sw, _) = screenSize()
        val (w, h) = if (docked) box.width to box.height else largestSize()
        fun find(bl: List<Box>): Pair<Int, Int>? {
            if (docked) {
                val same = DockRules.handleLeft(dockSide, sw, w)
                val other = DockRules.handleLeft(if (dockSide == DockSide.LEFT) DockSide.RIGHT else DockSide.LEFT, sw, w)
                return OverlayDodge.choose(area, w, h, at, listOf(same), path, bl, margin)
                    ?: OverlayDodge.choose(area, w, h, at, listOf(other), path, bl, margin)
            }
            val edge = (OverlayDodge.EDGE_DP * dp).toInt()
            return OverlayDodge.choose(area, w, h, at, listOf(at.first, edge, sw - w - edge), path, bl, margin)
        }
        val to = OverlayDodge.clamp(area, w, h, find(blocks + soft + keepOff) ?: (if (soft.isNotEmpty()) find(blocks + keepOff) else null) ?: return Dodge.NOWHERE)
        home.leaving(params.x, params.y)
        val (px, py) = spot.move(loc, params.x to params.y, to)
        params.x = px
        params.y = py
        if (docked) handleGravity(if (to.first + w / 2 < sw / 2) DockSide.LEFT else DockSide.RIGHT)
        return try { wm.updateViewLayout(box, params); Dodge.MOVED } catch (_: Exception) { Dodge.NOWHERE }
    }

    /** 원래 자리로. 손가락이 닿아 있으면 다음 기회에(false). */
    fun goHome(): Boolean {
        val box = root ?: return true; val params = lp ?: return true
        if (!home.away) return true
        if (fingerNear()) return false
        val (x, y) = home.takeBack() ?: return true
        willMove()
        params.x = x; params.y = y
        if (docked) handleGravity(dockSide)
        try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
        return true
    }

    /** Errandy의 돈 창이 나중에 떠서 위를 덮었다: 뗐다 붙여 [일시정지]·[정지]가 눌리게 올린다. */
    fun raise() {
        raiseWaits = 0
        blinkHandler.removeCallbacks(raiseLater)
        raiseNow()
    }

    private var raiseWaits = 0
    private val raiseLater = Runnable { raiseNow() }

    private fun raiseNow() {
        val box = root ?: return; val params = lp ?: return
        // 손가락이 닿은 채로 떼었다 붙이면 누르던 [정지]가 취소된다. 뗌 신호가 오지 않을 때를 위해 약 5초까지만 미룬다
        if (fingerNear() && raiseWaits++ < RAISE_MAX_WAITS) { blinkHandler.postDelayed(raiseLater, RAISE_RETRY_MS); return }
        touching = false
        willMove()
        // 다시 붙이지 못하면 상태를 비운다: 창은 없는데 떠 있다고 남으면 다음 명령이 [정지] 없이 돈다
        try { wm.removeViewImmediate(box); wm.addView(box, params) } catch (_: Exception) { hide() }
    }

    private fun handleGravity(side: DockSide) {
        val bar = handleBar ?: return
        (bar.layoutParams as? FrameLayout.LayoutParams)?.gravity = (if (side == DockSide.LEFT) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
        bar.requestLayout()
    }

    /** 상태 막대와 내비게이션 막대를 뺀 화면. */
    fun usableArea(): Box {
        val (sw, sh) = screenSize()
        val i = try { wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()) } catch (_: Exception) { null }
        return Box(i?.left ?: 0, i?.top ?: 0, sw - (i?.right ?: 0), sh - (i?.bottom ?: 0))
    }

    /** 글이 가장 길 때(글 칸 최대 폭, 두 줄)의 창 크기. 글이 바뀌어 커져도 다시 겹치지 않게 이 크기로 자리를 고른다. */
    fun largestSize(): Pair<Int, Int> {
        val box = root ?: return 0 to 0
        val tv = label ?: return box.width to box.height
        val grownW = (tv.maxWidth - tv.width).coerceAtLeast(0)
        val two = tv.lineHeight * 2 + tv.paddingTop + tv.paddingBottom
        return (box.width + grownW) to maxOf(box.height, two)
    }

    // ---- 치우기·꺼내기(alpha.6 19번, docs/spec-alpha6.md 3.6) ----
    private var dockStore: OverlayDockStore? = null
    private var docked = false
    private var dockSide = DockSide.LEFT
    private var dockYFrac = DockRules.DEFAULT_Y_FRAC
    private var handleBox: FrameLayout? = null
    private var handleBar: View? = null
    private var boxBackground: android.graphics.drawable.Drawable? = null
    private var palWarn = 0
    private var palSub = 0
    private var needsAttention = false
    private var blinkStartMs = 0L
    private var blinkMode = 0 // 0 없음, 1 주의(주황 세 번), 2 시작(두 번)
    private val blinkHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val blinkTick = object : Runnable {
        override fun run() {
            val elapsed = android.os.SystemClock.uptimeMillis() - blinkStartMs
            when (blinkMode) {
                1 -> { paintHandle(DockRules.alertVisible(elapsed)); if (elapsed < DockRules.ALERT_BLINKS * 2 * DockRules.BLINK_INTERVAL_MS) blinkHandler.postDelayed(this, DockRules.BLINK_INTERVAL_MS / 2) }
                2 -> { paintHandle(DockRules.startBlinkVisible(elapsed), alert = false); if (elapsed < DockRules.START_BLINKS * 2 * DockRules.BLINK_INTERVAL_MS) blinkHandler.postDelayed(this, DockRules.BLINK_INTERVAL_MS / 2) else blinkMode = if (needsAttention) 1 else 0 }
            }
        }
    }

    private fun screenSize(): Pair<Int, Int> = try { wm.currentWindowMetrics.bounds.let { it.width() to it.height() } } catch (_: Exception) { svc.resources.displayMetrics.let { it.widthPixels to it.heightPixels } }

    /** 손잡이 막대 색: 평소 반투명 보조색, 주의 상태(막힘·일시정지·정지됨)면 주황. [on]이 거짓이면 깜빡임의 꺼진 순간(거의 투명). */
    private fun paintHandle(on: Boolean, alert: Boolean = needsAttention) {
        val bar = handleBar ?: return
        val base = if (alert) palWarn else palSub
        val a = if (!on) 40 else if (alert) 255 else 150
        (bar.background as? GradientDrawable)?.setColor(Color.argb(a, Color.red(base), Color.green(base), Color.blue(base)))
    }

    /** 주의 상태가 바뀌었다: 손잡이일 때만 보인다. 켜질 때 주황으로 세 번 깜빡이고 끝날 때까지 주황, 저절로 나오지는 않는다(D-7, A6-FR-086). */
    private fun updateAlert(attention: Boolean) {
        if (attention == needsAttention) return
        needsAttention = attention
        if (!docked) return
        blinkHandler.removeCallbacks(blinkTick)
        blinkMode = if (attention) 1 else 0
        blinkStartMs = android.os.SystemClock.uptimeMillis()
        if (attention) blinkTick.run() else paintHandle(true, alert = false)
    }

    /** 작은 창을 [side] 가장자리의 얇은 손잡이로 바꾼다(같은 창의 다른 모양). 쪽·높이·숨김을 기억한다. */
    private fun dockTo(side: DockSide, yFrac: Float, startBlink: Boolean = false) {
        val box = root ?: return; val params = lp ?: return; val hb = handleBox ?: return
        val dp = svc.resources.displayMetrics.density
        val (sw, sh) = screenSize()
        home.forget()
        docked = true; dockSide = side; dockYFrac = yFrac
        for (i in 0 until box.childCount) { val c = box.getChildAt(i); c.visibility = if (c === hb) View.VISIBLE else View.GONE }
        box.background = null
        (handleBar?.layoutParams as? FrameLayout.LayoutParams)?.gravity = (if (side == DockSide.LEFT) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
        willMove()
        params.x = DockRules.handleLeft(side, sw, DockRules.handleWidthPx(dp))
        params.y = DockRules.topFor(yFrac, sh, DockRules.handleHeightPx(dp))
        // 시스템 뒤로 가기 손짓이 손잡이 위에서 먹지 않게(A6-FR-090), 접근성 사용자용 이름·동작
        try { hb.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, DockRules.handleWidthPx(dp), DockRules.handleHeightPx(dp))) } catch (_: Exception) {}
        box.contentDescription = svc.appString(R.string.a_overlay_handle_desc)
        box.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
        dockStore?.save(DockState(side, yFrac, hidden = true))
        blinkHandler.removeCallbacks(blinkTick)
        blinkStartMs = android.os.SystemClock.uptimeMillis()
        blinkMode = if (startBlink) 2 else if (needsAttention) 1 else 0
        if (blinkMode != 0) blinkTick.run() else paintHandle(true)
    }

    /** 손잡이를 눌렀거나 안쪽으로 끌었다: 같은 높이, 그쪽 가장자리 [DockRules.INSET_DP] 안쪽에 작은 창이 다시 나온다. */
    private fun undock() {
        val box = root ?: return; val params = lp ?: return; val hb = handleBox ?: return
        val dp = svc.resources.displayMetrics.density
        val (sw, _) = screenSize()
        docked = false
        home.forget()
        blinkHandler.removeCallbacks(blinkTick); blinkMode = 0
        for (i in 0 until box.childCount) { val c = box.getChildAt(i); c.visibility = if (c === hb) View.GONE else View.VISIBLE }
        box.background = boxBackground
        box.contentDescription = null
        box.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        try { hb.systemGestureExclusionRects = emptyList() } catch (_: Exception) {}
        applyHiddenChildren()
        box.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        willMove()
        params.x = DockRules.restoredLeft(dockSide, box.measuredWidth, sw, dp)
        try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
        dockStore?.save(DockState(dockSide, dockYFrac, hidden = false))
    }

    /** 끝남·정지에서 감춘 단추는 꺼내도 그대로 감춘다. */
    private fun applyHiddenChildren() {
        if (done || stopped) { stopBtn?.visibility = View.GONE; pauseBtn?.visibility = View.GONE }
    }

    /** 비켜 있는 채 화면을 돌렸다: 비키기를 지우고 저장된 쪽과 높이로 놓는다. */
    private fun restoreSaved() {
        home.forget()
        if (docked) { dockTo(dockSide, dockYFrac); return }
        val box = root ?: return; val params = lp ?: return
        val dp = svc.resources.displayMetrics.density
        val (sw, sh) = screenSize()
        willMove()
        params.x = DockRules.restoredLeft(dockSide, box.width, sw, dp)
        params.y = DockRules.topFor(dockYFrac, sh, box.height)
        try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
    }

    /** 화면을 돌리거나 접었다: 손잡이면 같은 쪽·같은 높이 비율로 다시 놓는다(A6-FR-082). */
    private fun relayoutDock() {
        if (docked) dockTo(dockSide, dockYFrac)
    }

    fun show(text: String) {
        if (root != null) { setText(text); return }
        val dp = svc.resources.displayMetrics.density
        // 떠 있는 창은 어떤 앱 위에도 보여야 해서 늘 어두운 토큰(디자인 정본 B안 — 역할: 카드·글자·경고·보조 강조)
        val pal = io.github.yesman9692.errandy.safety.ui.policy.SafetyColors.DARK
        val tv = TextView(svc).apply {
            this.text = text
            setTextColor(pal.ink)
            textSize = 12f
            maxLines = 2
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }
        // 생각 중 점 세 개(디자인 시안 overlay.html의 .dots — mDot 1.2s, 지연 .2/.4s). 평소엔 숨김
        val dotSize = (4 * dp).toInt().coerceAtLeast(3)
        val dots = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((8 * dp).toInt(), 0, 0, 0)
            repeat(3) {
                addView(View(svc).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.ink) }
                }, LinearLayout.LayoutParams(dotSize, dotSize).apply { marginEnd = (3 * dp).toInt() })
            }
        }
        dotsPx = (8 * dp).toInt() + 3 * (dotSize + (3 * dp).toInt())
        // 말풍선: 꼬리(왼쪽, 얼굴 쪽)가 있는 둥근 상자
        val tailPx = (6 * dp).toInt()
        val bubble = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = BubbleDrawable(
                fill = Color.argb(255, (Color.red(pal.card) * 3 + Color.red(pal.ink)) / 4, (Color.green(pal.card) * 3 + Color.green(pal.ink)) / 4, (Color.blue(pal.card) * 3 + Color.blue(pal.ink)) / 4),
                stroke = pal.line, strokePx = (1 * dp).coerceAtLeast(1f), radiusPx = 12 * dp, tailWidthPx = tailPx.toFloat(), tailHeightPx = 8 * dp,
            )
            setPadding(tailPx, 0, (2 * dp).toInt(), 0)
            addView(dots, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        // 로봇 얼굴 약 30×21dp(디자인 정본 13차): 창 높이(단추 34dp) 안에 들어간다
        val face = try {
            ImageView(svc).apply {
                setBackgroundResource(R.drawable.safety_face_head)
                setImageResource(R.drawable.safety_face_eyes_wait)
                scaleType = ImageView.ScaleType.FIT_XY
            }
        } catch (_: Exception) { null }
        if (face != null) tv.setPadding((6 * dp).toInt(), tv.paddingTop, tv.paddingRight, tv.paddingBottom)
        val btn = Button(svc).apply {
            this.text = svc.appString(R.string.a_overlay_stop)
            textSize = 12f
            minWidth = 0; minimumWidth = 0
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            setTextColor(pal.warn) // 정지 = 경고 색
            setOnClickListener { onStop() }
        }
        val pause = Button(svc).apply {
            this.text = svc.appString(R.string.a_overlay_pause)
            textSize = 12f
            minWidth = 0; minimumWidth = 0
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            setTextColor(pal.vio) // 일시정지 = 보조 강조
            setOnClickListener { onPause() }
        }
        val startXPx = (12 * dp).toInt()
        val faceW = (30 * dp).toInt()
        val faceGap = (10 * dp).toInt()
        // 검수 M-1: 글 칸 = min(200dp, 화면폭 − x − 얼굴 − 단추 폭). 단추 폭은 실제로 재므로 큰 글꼴도 반영된다("일시정지"가 "재개"보다 길다)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        pause.measure(unspecified, unspecified); btn.measure(unspecified, unspecified)
        val buttonsW = pause.measuredWidth + btn.measuredWidth
        // 글 칸 = 화면에서 남는 폭 − 말풍선 꼬리·여백 − (점이 보이면 점 폭). 상한 200dp는 그대로.
        var screenNow = svc.resources.displayMetrics.widthPixels
        fun textMax(screenPx: Int) = OverlayWidth.textMaxPx(
            screenPx = screenPx, xPx = startXPx, facePx = (if (face != null) faceW + faceGap else 0) + tailPx + (2 * dp).toInt() + (if (dots.visibility == View.VISIBLE) dotsPx else 0),
            buttonsPx = buttonsW, capPx = (200 * dp).toInt(),
        )
        applyTextMax = { tv.maxWidth = textMax(screenNow) }
        applyTextMax()
        val box = object : LinearLayout(svc) {
            /** 단추는 끌기 처리기를 거치지 않는다: 창 전체에서 손가락이 닿고 떨어지는 것을 적는다. */
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> touching = true
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { touching = false; liftedAt = android.os.SystemClock.uptimeMillis() }
                }
                return super.dispatchTouchEvent(ev)
            }
            // 창이 떠 있는 동안 돌리거나 접은 화면이 바뀌면 다시 계산한다(가로에서 만든 창이 세로에서 넘치지 않게)
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
                super.onConfigurationChanged(newConfig)
                val widthDp = newConfig?.screenWidthDp ?: return
                if (widthDp > 0) { screenNow = (widthDp * dp).toInt(); applyTextMax(); post { if (home.away) restoreSaved() else relayoutDock() } }
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(230, Color.red(pal.card), Color.green(pal.card), Color.blue(pal.card)))
                setStroke((1 * dp).toInt().coerceAtLeast(1), pal.line)
                cornerRadius = 18 * dp
            }
            if (face != null) addView(face, LinearLayout.LayoutParams(faceW, (21 * dp).toInt()).apply { marginStart = faceGap })
            // 좁은 화면에서는 글 칸이 줄어든다(weight) — 단추(특히 정지)는 눌리지 않는다
            addView(bubble, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(pause, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * dp).toInt()))
            addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * dp).toInt()))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        // 손잡이(숨긴 모양): 가장자리의 얇은 막대(보이는 폭 12dp) + 안쪽으로 넓힌 누르는 영역(48dp). 평소엔 감춰 두고 같은 창에서 모양만 바꾼다
        palWarn = pal.warn; palSub = pal.sub
        val handleBarView = View(svc).apply {
            background = GradientDrawable().apply { setColor(Color.argb(150, Color.red(pal.sub), Color.green(pal.sub), Color.blue(pal.sub))); cornerRadius = 6 * dp }
        }
        val handleView = FrameLayout(svc).apply {
            visibility = View.GONE
            addView(handleBarView, FrameLayout.LayoutParams((DockRules.HANDLE_W_DP * dp).toInt(), DockRules.handleHeightPx(dp)).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        }
        box.addView(handleView, LinearLayout.LayoutParams(DockRules.handleWidthPx(dp), DockRules.handleHeightPx(dp)))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, // 화면 가장자리 밖으로 반쯤 끌 수 있게
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startXPx
            y = (90 * dp).toInt()
        }
        // 글자·얼굴 쪽을 끌어서 옮길 수 있다. 놓을 때 창 가로의 절반 이상이 화면 왼쪽·오른쪽 밖이면 그쪽 가장자리 손잡이로 바뀐다(A6-FR-080)
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (params.x != startX || params.y != startY) home.forget()
                    val (sw, sh) = screenSize()
                    val side = DockRules.dockSideOnDrop(params.x, box.width, sw)
                    val yFrac = DockRules.yFracOf(params.y, sh)
                    if (side != null) dockTo(side, yFrac)
                    else {
                        // 숨기지 않고 놓았다: 쪽(화면 가운데 기준)과 높이를 기억한다
                        val center = params.x + box.width / 2
                        dockSide = if (center < sw / 2) DockSide.LEFT else DockSide.RIGHT; dockYFrac = yFrac
                        dockStore?.save(DockState(dockSide, yFrac, hidden = false))
                    }
                }
            }
            true
        }
        // 손잡이: 누르면 나오고, 안쪽으로 24dp 넘게 끌어도 나온다. 위아래로 끌면 높이만 바뀐다. 정지 손짓은 두지 않는다(정지는 나온 작은 창의 [정지], A6-FR-084)
        var hDownX = 0f; var hDownY = 0f; var hStartY = 0; var hMoved = false
        handleView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { hDownX = e.rawX; hDownY = e.rawY; hStartY = params.y; hMoved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - hDownX) > 8 * dp || Math.abs(e.rawY - hDownY) > 8 * dp) hMoved = true
                    if (hMoved && Math.abs(e.rawY - hDownY) > Math.abs(e.rawX - hDownX)) {
                        val (_, sh) = screenSize()
                        params.y = DockRules.topFor(DockRules.yFracOf(hStartY + (e.rawY - hDownY).toInt(), sh), sh, DockRules.handleHeightPx(dp))
                        try { wm.updateViewLayout(box, params) } catch (_: Exception) {}
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!hMoved || DockRules.pulledOut(dockSide, e.rawX - hDownX, dp)) undock()
                    else { home.forget(); val (_, sh) = screenSize(); dockYFrac = DockRules.yFracOf(params.y, sh); dockStore?.save(DockState(dockSide, dockYFrac, hidden = true)) }
                }
            }
            true
        }
        // 접근성 사용자용 동작(A6-FR-090): 작은 창에 "작은 창 치우기", 손잡이에 "작은 창 꺼내기"
        val dockActionId = 0x6A06
        box.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(dockActionId,
                    svc.appString(if (docked) R.string.a_overlay_undock_action else R.string.a_overlay_dock_action)))
            }
            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                if (action == dockActionId) { if (docked) undock() else { val (sw, sh) = screenSize(); dockTo(if (params.x + box.width / 2 < sw / 2) DockSide.LEFT else DockSide.RIGHT, DockRules.yFracOf(params.y, sh)) }; return true }
                return super.performAccessibilityAction(host, action, args)
            }
        }
        tv.setOnTouchListener(drag)
        bubble.setOnTouchListener(drag)
        face?.setOnTouchListener(drag)
        try {
            boxBackground = box.background
            val store = OverlayDockStore(SharedPrefsDockPrefs(svc)); dockStore = store
            val saved = store.load()
            val (swNow, shNow) = screenSize()
            params.y = DockRules.topFor(saved.yFrac, shNow, DockRules.handleHeightPx(dp))
            if (saved.side == DockSide.RIGHT && !saved.hidden) params.x = (swNow - (200 * dp).toInt()).coerceAtLeast(startXPx) // 너비를 잰 뒤 아래에서 다시 놓는다
            wm.addView(box, params)
            root = box; label = tv; stopBtn = btn; pauseBtn = pause; lp = params; eyes = face; dotsBox = dots; bubbleBox = bubble; handleBox = handleView; handleBar = handleBarView
            paused = false; waiting = false; blocked = false; done = false; stopped = false; mood = Mood.WORKING; dotsOn = false; lastFaceRes = R.drawable.safety_face_eyes_wait
            docked = false; needsAttention = false; dockSide = saved.side; dockYFrac = saved.yFrac
            if (saved.hidden) dockTo(saved.side, saved.yFrac, startBlink = true) // 숨긴 채 작업이 시작되면 손잡이가 바로 나타나 두 번 깜빡인다(A6-FR-083)
            else if (saved.side == DockSide.RIGHT) box.post { val (w, _) = screenSize(); willMove(); params.x = DockRules.restoredLeft(DockSide.RIGHT, box.width, w, dp); try { wm.updateViewLayout(box, params) } catch (_: Exception) {} }
        } catch (e: Exception) {
            root = null // 창을 못 띄우면 조작 자체는 계속하지 않는다 — 호출자가 isShown으로 확인
        }
    }

    fun setText(text: String) { label?.text = text }

    /**
     * 지금 상태(실기 피드백 9번)를 표정·점·말풍선 글로 보인다. 승인 기다림·일시정지·정지·차단 앱 튕김·끝남 표시가 떠 있으면 그것을 건드리지 않는다(상태만 기억해 두었다가 풀리면 반영).
     * [text]는 [OverlayTexts.compose]가 만든 폰의 고정 문구다.
     */
    fun setMood(newMood: Mood, text: String) {
        mood = newMood
        val overridden = stopped || paused || blocked || done || waiting
        if (!overridden && newMood != Mood.DONE) { if (label?.text?.toString() != text) label?.text = text }
        updateDots(!overridden && newMood == Mood.THINKING)
        applyFace()
    }

    /** 생각 중 점 세 개: 켜면 보이고 위아래로 출렁인다. 시스템 "애니메이션 끄기"(배율 0)이면 움직이지 않고 점만 보인다. */
    private fun updateDots(on: Boolean) {
        val d = dotsBox ?: return
        if (on == dotsOn) return // 바뀔 때만 - 애니메이션 설정 조회는 켤 때 한 번(L-4)
        dotsOn = on
        val animate = on && animationsOn()
        dotAnimators.forEach { it.cancel() }; dotAnimators = emptyList()
        d.visibility = if (on) View.VISIBLE else View.GONE
        applyTextMax()
        for (i in 0 until d.childCount) { d.getChildAt(i).translationY = 0f; d.getChildAt(i).alpha = 1f }
        if (!animate) return
        val dp = svc.resources.displayMetrics.density
        val list = ArrayList<ObjectAnimator>()
        for (i in 0 until d.childCount) {
            val v = d.getChildAt(i)
            list += ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, 0f, -3 * dp, 0f).apply { duration = 1200; startDelay = 200L * i; repeatCount = ObjectAnimator.INFINITE; start() }
            list += ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.4f, 1f).apply { duration = 1200; startDelay = 200L * i; repeatCount = ObjectAnimator.INFINITE; start() }
        }
        dotAnimators = list
    }

    private fun animationsOn(): Boolean = try {
        android.provider.Settings.Global.getFloat(svc.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    } catch (_: Exception) { true }

    /** 앱 언어가 바뀌었다(FR-006): 떠 있는 작은 창의 정지·일시정지 단추 글을 새 언어로 바꾼다. */
    fun relabel() {
        stopBtn?.text = svc.appString(R.string.a_overlay_stop)
        pauseBtn?.text = svc.appString(if (paused) R.string.a_overlay_resume else R.string.a_overlay_pause)
    }

    /** 일시정지 단추 문구를 "일시정지"/"재개"로 바꾼다 */
    fun setPaused(paused: Boolean) {
        this.paused = paused
        pauseBtn?.text = svc.appString(if (paused) R.string.a_overlay_resume else R.string.a_overlay_pause)
        applyFace()
    }

    fun showStopped(text: String) {
        stopped = true
        label?.text = text
        hideButtons()
        applyFace()
    }

    /** 작업 끝: 웃는 눈 + 한 줄. 창은 호출자가 잠시 뒤 닫는다. */
    fun showDone(text: String) = showClosing(CloseKind.DONE, text)

    /** 닫는 표시: 끝남 = 웃는 눈 / 시간 초과 = 졸린 눈(웃는 눈 금지) + 안내 글. 창은 호출자가 잠시 뒤 닫는다. */
    fun showClosing(kind: CloseKind, text: String) {
        done = true
        closing = kind
        label?.text = text
        hideButtons()
        applyFace()
    }

    /** 차단 앱에서 튕겨 나옴: 놀란 눈 + 한 줄(단추는 그대로). */
    fun showBlocked(text: String) {
        blocked = true
        label?.text = text
        applyFace()
    }

    /** 놀란 눈 풀기(검수 L-2). 튕김 글이 아직 그대로면 [fallback]으로 바꾼다 — 그사이 온 다른 글은 두어야 한다. */
    fun clearBlocked(blockedText: String, fallback: String) {
        if (!blocked) return
        blocked = false
        if (label?.text?.toString() == blockedText) label?.text = fallback
        applyFace()
    }

    /** 승인 창이 떠 있는 동안 기본 눈. */
    fun setWaiting(on: Boolean) {
        waiting = on
        applyFace()
    }

    /** 다음 조작 명령: 끝남·정지·튕김 표시를 걷고 단추를 되살린다. 걷은 것이 있으면 글을 [text]로. */
    fun resume(text: String) {
        if (!blocked && !done && !stopped) return
        blocked = false; done = false; stopped = false; closing = CloseKind.DONE
        label?.text = text
        if (!docked) { stopBtn?.visibility = View.VISIBLE; pauseBtn?.visibility = View.VISIBLE } // 손잡이일 때는 작은 창 단추가 드러나지 않게(꺼낼 때 다시 맞춘다)
        applyFace()
    }

    private fun hideButtons() {
        stopBtn?.visibility = View.GONE
        pauseBtn?.visibility = View.GONE
    }

    private fun applyFace() {
        updateAlert(DockRules.needsAttention(blocked, paused, stopped, error = mood == Mood.ERROR)) // 막힘(④)은 차단 앱 튕김과 "마지막 도구가 오류"(Mood.ERROR) 둘 다
        updateDots(!(stopped || paused || blocked || done || waiting) && mood == Mood.THINKING)
        val face = OverlayFace.pick(stopped = stopped, paused = paused, blocked = blocked, done = done, waiting = waiting, mood = mood)
        val res = when (if (face == OverlayFace.DONE) OverlayFace.forClose(closing) else face) {
            OverlayFace.WORKING -> R.drawable.safety_face_eyes_wait
            OverlayFace.THINKING -> R.drawable.safety_face_eyes_think
            OverlayFace.SLEEPY -> R.drawable.safety_face_eyes_sleep
            OverlayFace.ERROR -> R.drawable.safety_face_eyes_warn
            OverlayFace.WAITING -> R.drawable.safety_face_eyes_idle
            OverlayFace.PAUSED -> R.drawable.safety_face_eyes_sleep
            OverlayFace.DONE -> R.drawable.safety_face_eyes_done
            OverlayFace.BLOCKED -> R.drawable.safety_face_eyes_warn
            OverlayFace.STOPPED -> R.drawable.safety_face_eyes_stop
            OverlayFace.HANDOFF -> R.drawable.safety_face_eyes_idle // 사람 차례는 카드가 따로 맡는다(이 작은 창은 그동안 숨는다)
        }
        if (res == lastFaceRes) return // 같은 눈이면 다시 그리지 않는다(L-4)
        lastFaceRes = res
        try { eyes?.setImageResource(res) } catch (_: Exception) {}
    }

    private var captureHidden = false
    private var handoffHidden = false

    fun setCaptureHidden(hidden: Boolean) {
        captureHidden = hidden
        applyVisibility()
    }

    /** 사람 차례(⑥) 동안은 카드가 작은 창을 대신한다 — 작은 창은 숨겨 두었다가 끝나면 되살린다. */
    fun setHandoffHidden(hidden: Boolean) {
        handoffHidden = hidden
        applyVisibility()
    }

    private fun applyVisibility() { root?.visibility = if (captureHidden || handoffHidden) View.INVISIBLE else View.VISIBLE }

    fun hide() {
        val r = root ?: return
        blinkHandler.removeCallbacks(blinkTick); blinkMode = 0
        blinkHandler.removeCallbacks(raiseLater)
        try { wm.removeView(r) } catch (_: Exception) {}
        dotAnimators.forEach { it.cancel() }; dotAnimators = emptyList()
        docked = false; handleBox = null; handleBar = null; needsAttention = false
        home.forget(); touching = false; spot = WindowSpot()
        root = null; label = null; stopBtn = null; pauseBtn = null; lp = null; eyes = null; dotsBox = null; bubbleBox = null; dotsOn = false; lastFaceRes = 0
    }

    /** 화면 좌표가 이 창 위인가 (여유 [OVERLAY_MARGIN_PX]px). 0.2.15: 12px에서 줄였다 - 창 바로 아래(10px)에서 시작하는 긴 밀기가 "떠 있는 창 위"로 거부됐다. */
    fun contains(x: Int, y: Int): Boolean {
        val r = root ?: return false
        val loc = IntArray(2)
        r.getLocationOnScreen(loc)
        val m = OVERLAY_MARGIN_PX
        return x >= loc[0] - m && x <= loc[0] + r.width + m && y >= loc[1] - m && y <= loc[1] + r.height + m
    }

    /** 이 창의 화면 사각형(여유 포함): [left, top, right, bottom]. 안 떠 있으면 null. 메인 스레드에서 부를 것. */
    fun screenRect(): IntArray? {
        val r = root ?: return null
        val loc = IntArray(2)
        r.getLocationOnScreen(loc)
        val m = OVERLAY_MARGIN_PX
        return intArrayOf(loc[0] - m, loc[1] - m, loc[0] + r.width + m, loc[1] + r.height + m)
    }

    companion object {
        const val OVERLAY_MARGIN_PX = 3
        private const val RAISE_RETRY_MS = 200L
        private const val RAISE_MAX_WAITS = 25
    }
}

/** 꼬리(왼쪽, 얼굴 쪽을 가리킴)가 있는 둥근 말풍선 배경. 글 칸 왼쪽 [tailWidthPx]는 꼬리 자리다(안쪽 여백으로 비워 둔다). */
private class BubbleDrawable(
    private val fill: Int, private val stroke: Int, private val strokePx: Float, private val radiusPx: Float,
    private val tailWidthPx: Float, private val tailHeightPx: Float,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        val body = RectF(b.left + tailWidthPx, b.top + strokePx, b.right - strokePx, b.bottom - strokePx)
        val cy = (b.top + b.bottom) / 2f
        val tail = Path().apply {
            moveTo(body.left + 1f, cy - tailHeightPx / 2); lineTo(b.left + strokePx, cy); lineTo(body.left + 1f, cy + tailHeightPx / 2); close()
        }
        paint.style = Paint.Style.FILL; paint.color = fill
        canvas.drawRoundRect(body, radiusPx, radiusPx, paint); canvas.drawPath(tail, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = strokePx; paint.color = stroke
        canvas.drawRoundRect(body, radiusPx, radiusPx, paint)
        // 꼬리 바깥 선(몸통과 만나는 쪽은 그리지 않는다)
        val edge = Path().apply { moveTo(body.left + 1f, cy - tailHeightPx / 2); lineTo(b.left + strokePx, cy); lineTo(body.left + 1f, cy + tailHeightPx / 2) }
        canvas.drawPath(edge, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
