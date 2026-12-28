package io.github.yesman9692.errandy.safety.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.HandoffState
import io.github.yesman9692.errandy.safety.ui.policy.SafetyColors

/**
 * 사람 차례(⑥) 카드(docs/spec-handoff.md 5.2): 작은 창이 "○○ 때문에 막혔어요 · ○○ 해 주세요" 카드로 바뀐다. 접근성 오버레이라 비서의 화면 읽기에 나오지 않는다.
 * 펼친 모양(제목·이유·할 일·(남긴 말)·남은 분·꼬리말·[다 했어요][그만할래요][정지]) → 10초 뒤(또는 몸통을 누르면) 접힌 모양(얼굴 + "사람 차례 · ○분" + [다 했어요][정지]).
 * 일시정지 단추는 없다. 생체 그림·"승인" 낱말도 없다(승인 창과 다른 모양, 4절 기타). 글은 전부 [HandoffStrings](자원)에서 온다. 메인 스레드에서만 부른다.
 */
internal class HandoffCardOverlay(
    private val svc: AccessibilityService,
    private val onDone: () -> Unit, private val onCancel: () -> Unit, private val onStop: () -> Unit,
    /** 묻기 카드의 선택(alpha.6): [HandoffState.ANSWER_YES]·[HandoffState.ANSWER_NO]·0..3. 사람 손만 이 길로 들어온다 - Claude의 어떤 도구도 닿지 않는다. */
    private val onAnswer: (Int) -> Unit = {}, private val onSelf: () -> Unit = {},
) {
    private val wm = svc.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var body: LinearLayout? = null      // 펼쳤을 때만 보이는 몸통
    private var collapsedLine: TextView? = null // 접혔을 때만 보이는 한 줄
    private var leftView: TextView? = null
    private var buttons: LinearLayout? = null
    private var doneBtn: Button? = null
    private var expanded = true
    private var ending = false
    private var model: HandoffCardModel? = null
    private var hiddenByCapture = false
    private val autoCollapse = Runnable { setExpanded(false) }

    val isShown: Boolean get() = root != null

    fun show(m: HandoffCardModel) {
        if (root != null) return
        model = m
        val dp = svc.resources.displayMetrics.density
        val pal = SafetyColors.DARK // 어떤 앱 위에도 보여야 해서 늘 어두운 토큰(작은 창과 같음)
        fun tv(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(svc).apply {
            this.text = text; textSize = sp; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val face = try {
            ImageView(svc).apply {
                setBackgroundResource(R.drawable.safety_face_head)
                setImageResource(R.drawable.safety_face_eyes_idle) // 사용자를 보는 새 눈은 디자인 세션 몫 — 없으면 기다림 눈
                scaleType = ImageView.ScaleType.FIT_XY
            }
        } catch (_: Exception) { null }
        val title = tv(m.title, 15f, pal.ink, bold = true)
        val head = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            if (face != null) addView(face, LinearLayout.LayoutParams((30 * dp).toInt(), (21 * dp).toInt()).apply { marginEnd = (8 * dp).toInt() })
            addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val collapsed = tv(m.collapsed, 13f, pal.ink).apply { visibility = View.GONE; setPadding(0, 0, (8 * dp).toInt(), 0) }
        val reason = tv(m.reason, 13f, pal.ink)
        val todo = tv(m.todo, 13f, pal.ink)
        val left = tv(m.left, 12f, pal.sub)
        val footer = tv(m.footer, 11f, pal.sub)
        val noteBox = if (m.note != null) LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply { setColor(Color.argb(60, 255, 255, 255)); cornerRadius = 8 * dp }
            addView(tv(m.noteLabel.orEmpty(), 11f, pal.sub))
            addView(tv(m.note, 13f, pal.ink)) // Claude가 쓴 글은 여기 한 칸뿐 — 꼬리표 + 「」 + 60자 이하(폰이 검사)
        } else null
        val gap = (6 * dp).toInt()
        // 묻기 카드의 답 단추(테두리, A6-FR-005): Claude가 준 답은 꼬리표 아래, 없으면 폰 고정 [맞아요]/[아니에요]가 꼬리표 없이 나온다. 아래 줄의 채운 단추와 모양이 다르다
        fun outlined(text: String, click: () -> Unit) = Button(svc).apply {
            this.text = text; textSize = 13f; minWidth = 0; minimumWidth = 0; isAllCaps = false
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0); setTextColor(pal.ink)
            background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke((1.5f * dp).toInt().coerceAtLeast(1), pal.acc); cornerRadius = 12 * dp }
            setOnClickListener { if (!ending) click() }
        }
        val answerBox = if (m.asking) LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            if (m.choices.isEmpty()) {
                addView(LinearLayout(svc).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(outlined(m.btnYes) { onAnswer(HandoffState.ANSWER_YES) }, LinearLayout.LayoutParams(0, (38 * dp).toInt(), 1f).apply { marginEnd = (4 * dp).toInt() })
                    addView(outlined(m.btnNo) { onAnswer(HandoffState.ANSWER_NO) }, LinearLayout.LayoutParams(0, (38 * dp).toInt(), 1f))
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                m.choicesLabel?.let { addView(tv(it, 11f, pal.sub)) }
                m.choices.forEachIndexed { i, c -> addView(outlined(c) { onAnswer(i) }, LinearLayout.LayoutParams(-1, (38 * dp).toInt()).apply { topMargin = (4 * dp).toInt() }) }
            }
        } else null
        val bodyBox = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            addView(reason, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(todo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (2 * dp).toInt() })
            if (noteBox != null) addView(noteBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            if (answerBox != null) addView(answerBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(left, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (2 * dp).toInt() })
        }
        fun btn(text: String, color: Int, click: () -> Unit) = Button(svc).apply {
            this.text = text; textSize = 12f; minWidth = 0; minimumWidth = 0
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0); setTextColor(color)
            // 시스템 기본 회색 바탕에서는 4.5:1이 안 나온다: 바탕을 앱의 흰 카드색으로, 글자는 밝은 화면 색으로(모양은 그대로)
            backgroundTintList = android.content.res.ColorStateList.valueOf(SafetyColors.LIGHT.card)
            setOnClickListener { if (!ending) click() }
        }
        val done = if (m.asking) btn(m.btnSelf, SafetyColors.LIGHT.acc, onSelf) else btn(m.btnDone, SafetyColors.LIGHT.acc, onDone) // 묻기 카드의 첫 단추는 [직접 할게요]
        val cancel = btn(m.btnCancel, SafetyColors.LIGHT.ink, onCancel)
        val stop = btn(m.btnStop, SafetyColors.LIGHT.warn, onStop) // 정지 단추는 늘 있다
        val btnRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(done, LinearLayout.LayoutParams(-2, (34 * dp).toInt()))
            addView(cancel, LinearLayout.LayoutParams(-2, (34 * dp).toInt()))
            addView(stop, LinearLayout.LayoutParams(-2, (34 * dp).toInt()))
        }
        val box = object : LinearLayout(svc) {
            override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { io.github.yesman9692.errandy.safety.alert.Attention.touched(); return super.dispatchTouchEvent(e) }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(240, Color.red(pal.card), Color.green(pal.card), Color.blue(pal.card)))
                setStroke((1 * dp).toInt().coerceAtLeast(1), pal.line); cornerRadius = 18 * dp
            }
            addView(head, LinearLayout.LayoutParams(-1, -2))
            addView(collapsed, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 0 })
            addView(bodyBox, LinearLayout.LayoutParams(-1, -2))
            addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val widthPx = minOf((260 * dp).toInt(), svc.resources.displayMetrics.widthPixels - (24 * dp).toInt())
        val lp = WindowManager.LayoutParams(
            widthPx, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = (12 * dp).toInt(); y = (90 * dp).toInt() }
        // 끌어서 옮길 수 있다. 짧게 누르면(움직임 없이) 펼침/접힘을 바꾼다(몸통 누르기, H-FR-015)
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - downX) > 8 * dp || Math.abs(e.rawY - downY) > 8 * dp) moved = true
                    if (moved) { lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); try { wm.updateViewLayout(box, lp) } catch (_: Exception) {} }
                }
                MotionEvent.ACTION_UP -> if (!moved && !ending) setExpanded(!expanded)
            }
            true
        }
        box.setOnTouchListener(drag); bodyBox.setOnTouchListener(drag); head.setOnTouchListener(drag); collapsed.setOnTouchListener(drag)
        try {
            wm.addView(box, lp)
            root = box; params = lp; body = bodyBox; collapsedLine = collapsed; leftView = left; buttons = btnRow; doneBtn = done
            expanded = true; ending = false
            titleView = title
            asking = m.asking; autoCollapses = m.autoCollapse
            if (autoCollapses) handler.postDelayed(autoCollapse, HandoffCards.AUTO_COLLAPSE_MS) // 묻기 카드는 저절로 접히지 않는다(A6-FR-006)
        } catch (e: Exception) { root = null }
    }

    private var titleView: TextView? = null
    private var asking = false
    private var autoCollapses = true

    private fun setExpanded(on: Boolean) {
        val r = root ?: return
        expanded = on
        handler.removeCallbacks(autoCollapse)
        body?.visibility = if (on) View.VISIBLE else View.GONE
        titleView?.visibility = if (on) View.VISIBLE else View.GONE
        collapsedLine?.visibility = if (on) View.GONE else View.VISIBLE
        buttons?.let { row ->
            // 접힌 모양은 [다 했어요]와 [정지]만 보인다(개정 1 M-3: 정지 단추는 늘 있다). [그만할래요]만 숨겨 은행 앱 단추를 덜 가린다.
            // 묻기 카드는 접히면 얼굴 + "Claude가 물어봐요 · 눌러서 답하기" + [정지]만 보인다(A6-FR-006)
            val from = if (asking) 0 else 1
            for (i in from until row.childCount) row.getChildAt(i).visibility = if (on || i == row.childCount - 1) View.VISIBLE else View.GONE
        }
        if (on && autoCollapses) handler.postDelayed(autoCollapse, HandoffCards.AUTO_COLLAPSE_MS)
        try { wm.updateViewLayout(r, params) } catch (_: Exception) {}
    }

    /** 남은 분을 1초 시계가 갱신한다. */
    fun updateLeft(m: HandoffCardModel) {
        if (ending) return
        leftView?.text = m.left
        collapsedLine?.text = m.collapsed
    }

    /** 끝 문구("이어서 할게요"·"그만할게요"·…)로 바꾸고 단추를 감춘다. 창은 호출자가 잠시 뒤 닫는다. */
    fun showEnding(text: String) {
        ending = true
        handler.removeCallbacks(autoCollapse)
        body?.visibility = View.GONE
        buttons?.visibility = View.GONE
        titleView?.visibility = View.VISIBLE
        titleView?.text = text
        collapsedLine?.visibility = View.GONE
        try { wm.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    fun setCaptureHidden(hidden: Boolean) { hiddenByCapture = hidden; root?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }

    fun hide() {
        handler.removeCallbacks(autoCollapse)
        val r = root ?: return
        try { wm.removeView(r) } catch (_: Exception) {}
        root = null; params = null; body = null; collapsedLine = null; leftView = null; buttons = null; doneBtn = null; titleView = null
    }

    /** 화면 좌표가 이 카드 위인가(여유 3px) — 작은 창과 같은 규칙. */
    fun contains(x: Int, y: Int): Boolean {
        val r = root ?: return false
        val loc = IntArray(2); r.getLocationOnScreen(loc)
        val m = AgentOverlay.OVERLAY_MARGIN_PX
        return x >= loc[0] - m && x <= loc[0] + r.width + m && y >= loc[1] - m && y <= loc[1] + r.height + m
    }

    fun screenRect(): IntArray? {
        val r = root ?: return null
        val loc = IntArray(2); r.getLocationOnScreen(loc)
        val m = AgentOverlay.OVERLAY_MARGIN_PX
        return intArrayOf(loc[0] - m, loc[1] - m, loc[0] + r.width + m, loc[1] + r.height + m)
    }
}
