package io.github.yesman9692.errandy.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.ui.R

/** 디자인 B안 토큰으로 뷰를 만드는 작은 도구. 누름 처리는 붙이지 않는다(부르는 쪽 몫 — 홈은 한 곳에서만). */
class Kit(val c: Context) {
    fun dp(v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun color(id: Int): Int = c.getColor(id)

    val bg get() = color(R.color.ui_bg)
    val card get() = color(R.color.ui_card)
    val line get() = color(R.color.ui_line)
    val ink get() = color(R.color.ui_ink)
    val sub get() = color(R.color.ui_sub)
    val acc get() = color(R.color.ui_acc)
    val accInk get() = color(R.color.ui_acc_ink)
    val vio get() = color(R.color.ui_vio)
    val warn get() = color(R.color.ui_warn)

    fun weight(w: Int): Typeface = Typeface.create(Typeface.SANS_SERIF, w, false)

    fun text(s: CharSequence, size: Float, color: Int = ink, w: Int = 400, center: Boolean = false): TextView = KeepWordsTextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = weight(w)
        setLineSpacing(0f, 1.25f)
        if (center) gravity = Gravity.CENTER_HORIZONTAL
    }

    fun title(s: CharSequence, center: Boolean = false) = text(s, 27f, ink, 300, center).apply { letterSpacing = -0.015f }
    fun body(s: CharSequence, center: Boolean = false) = text(s, 15.5f, sub, 400, center)
    fun small(s: CharSequence, center: Boolean = false) = text(s, 13f, sub, 400, center)
    fun heading(s: CharSequence) = text(s, 16.5f, ink, 600)

    /** 보라→호박 그라데이션 글자(워드마크·이름). */
    fun gradientText(t: TextView): TextView = t.apply {
        addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val w = paint.measureText(text.toString()).coerceAtMost((r - l).toFloat())
            val start = if (gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL) (v.width - w) / 2f else 0f
            paint.shader = LinearGradient(start, 0f, start + w, 0f, vio, acc, Shader.TileMode.CLAMP)
            invalidate()
        }
    }

    fun shape(fill: Int, radius: Int, stroke: Int? = null, strokeDp: Int = 1): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(strokeDp), stroke)
    }

    private fun ripple(base: GradientDrawable): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(color(R.color.ui_vglow)), base, null)

    fun column(vararg children: View, gap: Int = 0): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        children.forEach { add(it, top = if (childCount == 0) 0 else gap) }
    }

    fun row(vararg children: View, gap: Int = 8): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        children.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(gap) })
        }
    }

    fun card(vararg children: View, highlight: Int? = null, gap: Int = 6): LinearLayout = column(*children, gap = gap).apply {
        background = shape(card, 22, highlight ?: line, if (highlight != null) 2 else 1)
        setPadding(dp(18), dp(16), dp(18), dp(16))
    }

    /** 누를 수 있게 보이는 줄(제목 + 설명). */
    fun tile(title: CharSequence, subtitle: CharSequence? = null, highlight: Boolean = false): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = ripple(shape(card, 20, if (highlight) acc else line, if (highlight) 2 else 1))
        setPadding(dp(18), dp(14), dp(18), dp(14))
        minimumHeight = dp(52)
        gravity = Gravity.CENTER_VERTICAL
        addView(text(title, 15.5f, ink, 500))
        if (subtitle != null) addView(small(subtitle))
        isFocusable = true
    }

    enum class Style { PRIMARY, OUTLINE, DANGER, LINK }

    /** 둥근 단추(글 뷰). */
    fun pill(label: CharSequence, style: Style = Style.PRIMARY, enabled: Boolean = true): TextView = KeepWordsTextView(c).apply {
        text = label
        textSize = if (style == Style.LINK) 14f else 16f
        typeface = weight(600)
        gravity = Gravity.CENTER
        minHeight = dp(if (style == Style.LINK) 44 else 54)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isFocusable = true
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.42f
        when (style) {
            Style.PRIMARY -> {
                setTextColor(accInk)
                val g = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(vio, acc)).apply { cornerRadius = dp(40).toFloat() }
                background = ripple(g)
            }
            Style.OUTLINE -> { setTextColor(ink); background = ripple(shape(card, 40, line)) }
            Style.DANGER -> { setTextColor(warn); background = ripple(shape(card, 40, warn, 2)) }
            Style.LINK -> { setTextColor(vio); background = ripple(shape(0, 40)) }
        }
    }

    fun banner(text: CharSequence, danger: Boolean = false): TextView = small(text).apply {
        setTextColor(ink)
        background = shape(card, 16, if (danger) warn else vio)
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    fun space(h: Int): View = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    fun match(v: View, top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    fun centered(v: View, w: Int, h: Int): FrameLayout = FrameLayout(c).apply {
        addView(v, FrameLayout.LayoutParams(dp(w), dp(h), Gravity.CENTER))
    }

    fun LinearLayout.add(v: View, top: Int = 0, width: Int = ViewGroup.LayoutParams.MATCH_PARENT): View {
        val old = v.layoutParams as? LinearLayout.LayoutParams
        val height = old?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
        addView(v, LinearLayout.LayoutParams(width, height).apply { topMargin = dp(top) })
        return v
    }

    /**
     * 아래에서 조금 올라오며 나타남(시안 `bIn .9s`, 항목 간격 110ms, 첫 항목 260ms 뒤). 애니메이션이 꺼진 기기에서는 바로 보인다.
     */
    fun rise(views: List<View>, startDelay: Long = 260, step: Long = 110, duration: Long = 900, interpolator: android.animation.TimeInterpolator = BEZIER) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        views.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = dp(14).toFloat()
            v.animate().alpha(if (v.isEnabled) 1f else 0.42f).translationY(0f)
                .setStartDelay(startDelay + i * step).setDuration(duration).setInterpolator(interpolator).start()
        }
    }

    /**
     * 환영 화면의 느린 등장(시안): 줄마다 페이드 1.4초 · 올라오기 1.6초(cubic-bezier(.2,.8,.2,1)) · Android 12+는 블러 8→0.
     * [delays]는 줄마다 시작 시각(ms). 화면을 누르면([next]) 기다리던 줄 중 가장 이른 하나만 바로 시작한다.
     */
    inner class Reveal(private val views: List<View>, private val delays: List<Long>, private val onShown: (View) -> Unit = {}) {
        private val started = BooleanArray(views.size)
        private val timers = ArrayList<Runnable>()
        private val animators = ArrayList<ValueAnimator>()

        init {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                views.indices.forEach { started[it] = true }
            } else {
                views.forEach { it.alpha = 0f; it.translationY = dp(16).toFloat() }
                views.forEachIndexed { i, v ->
                    val r = Runnable { start(i) }
                    timers.add(r)
                    v.postDelayed(r, delays[i])
                }
            }
        }

        /** 아직 안 뜬 줄이 남아 있으면 하나만 바로 띄운다. 다 떴으면 false. */
        fun next(): Boolean {
            val i = started.indices.filter { !started[it] }.minByOrNull { delays[it] } ?: return false
            views[i].removeCallbacks(timers[i])
            start(i)
            return true
        }

        /** 기다리던 줄의 시작과 돌고 있는 애니메이션을 모두 멈춘다(화면을 갈아엎거나 닫을 때). */
        fun cancel() {
            views.forEachIndexed { i, v -> v.removeCallbacks(timers.getOrNull(i)); v.animate().cancel() }
            animators.toList().forEach { it.cancel() }
            animators.clear()
        }

        private fun start(i: Int) {
            if (started[i]) return
            started[i] = true
            val v = views[i]
            onShown(v)
            val alpha = if (v.isEnabled) 1f else 0.42f
            v.animate().alpha(alpha).setDuration(1400).setInterpolator(BEZIER).start()
            ValueAnimator.ofFloat(dp(16).toFloat(), 0f).apply {
                duration = 1600; interpolator = BEZIER
                addUpdateListener { v.translationY = it.animatedValue as Float }
            }.also { animators += it }.start()
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                ValueAnimator.ofFloat(dp(8).toFloat(), 0f).apply {
                    duration = 1400; interpolator = BEZIER
                    addUpdateListener {
                        val r = it.animatedValue as Float
                        v.setRenderEffect(if (r < 0.5f) null else android.graphics.RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) { v.setRenderEffect(null) }
                    })
                }.also { animators += it }.start()
            }
        }
    }

    fun reveal(views: List<View>, delays: List<Long>, onShown: (View) -> Unit = {}) = Reveal(views, delays, onShown)

    companion object {
        val EASE = PathInterpolator(0.16f, 1f, 0.3f, 1f)
        /** 시안의 cubic-bezier(.2,.8,.2,1). */
        val BEZIER = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
        /** 환영 화면 줄이 뜨는 시각(ms) — 시안 0.7/2.4/4.3/5.9/6.9초. */
        val HELLO_DELAYS = listOf(700L, 2400L, 4300L, 5900L, 6900L)

        /** 줄이 [n]개일 때의 시작 시각. 시안 박자보다 줄이 많으면 마지막 값에 1초씩 더해 채운다(크래시 방지). */
        fun helloDelays(n: Int): List<Long> = List(n) { i -> if (i < HELLO_DELAYS.size) HELLO_DELAYS[i] else HELLO_DELAYS.last() + 1000L * (i - HELLO_DELAYS.size + 1) }
    }
}
