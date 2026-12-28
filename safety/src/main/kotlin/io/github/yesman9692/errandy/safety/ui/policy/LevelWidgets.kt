package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 눈금 막대(시안 23). 손을 뗄 때만 값이 정해진다 — 세로로 밀다가 스친 손가락은 값을 바꾸지 않는다. 접근성으로는 읽지 않고,
 * 아래 [NotchLabels]의 이름(라디오)으로 고른다.
 * [pos]는 0..n-1(눈금 사이 가능), [ghost]는 단계의 원래 자리(빈 동그라미), [dashed]는 "사용자 지정"의 점선 손잡이.
 */
internal class NotchBar(
    ctx: Context, private val kit: Kit, private val n: Int, private val pos: Float, private val ghost: Float? = null,
    private val dashed: Boolean = false, private val gradient: Boolean = false, private val onPick: ((Int) -> Unit)? = null,
) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad = kit.dp(12f).toFloat()
    private var drag: Float? = null
    private var downX = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    init { filterTouchesWhenObscured = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), kit.dp(34f))

    private fun x(i: Float) = pad + (width - 2 * pad) * i / (n - 1)
    private fun index(px: Float) = ((px - pad) / (width - 2 * pad) * (n - 1)).roundToInt().coerceIn(0, n - 1)

    override fun onDraw(c: Canvas) {
        val y = height / 2f; val v = drag ?: pos; val h = kit.dp(4f).toFloat()
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = kit.p.line
        c.drawRoundRect(pad, y - h / 2, width - pad, y + h / 2, h, h, paint)
        if (gradient) paint.shader = LinearGradient(pad, 0f, width - pad, 0f, kit.p.vio, kit.p.acc, Shader.TileMode.CLAMP) else paint.color = kit.p.acc
        if (dashed) paint.alpha = 110
        c.drawRoundRect(pad, y - h / 2, x(v), y + h / 2, h, h, paint)
        paint.shader = null; paint.alpha = 255
        for (i in 0 until n) { paint.color = if (i <= v) kit.p.card else kit.p.sub; c.drawCircle(x(i.toFloat()), y, kit.dp(2f).toFloat(), paint) }
        ghost?.let {
            paint.color = kit.p.card; c.drawCircle(x(it), y, kit.dp(6f).toFloat(), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = kit.dp(1.5f).toFloat(); paint.color = kit.p.vio; c.drawCircle(x(it), y, kit.dp(6f).toFloat(), paint)
        }
        paint.style = Paint.Style.FILL; paint.color = kit.p.card; c.drawCircle(x(v), y, kit.dp(11f).toFloat(), paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = kit.dp(2.5f).toFloat(); paint.color = kit.p.acc
        if (dashed) paint.pathEffect = DashPathEffect(floatArrayOf(kit.dp(4f).toFloat(), kit.dp(3f).toFloat()), 0f)
        c.drawCircle(x(v), y, kit.dp(11f).toFloat(), paint)
        paint.pathEffect = null
        if (!dashed) { paint.style = Paint.Style.FILL; paint.color = kit.p.acc; c.drawCircle(x(v), y, kit.dp(5f).toFloat(), paint) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onPick == null || !isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = e.x
            MotionEvent.ACTION_MOVE -> if (drag != null || abs(e.x - downX) > slop) { parent.requestDisallowInterceptTouchEvent(true); drag = index(e.x).toFloat(); invalidate() }
            MotionEvent.ACTION_UP -> { val i = index(e.x); drag = null; performClick(); onPick.invoke(i) }
            MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}

/** 눈금 이름 줄: 첫 이름은 왼쪽 끝, 마지막은 오른쪽 끝, 가운데 것은 눈금 자리에 가운데 맞춤. [NotchBar]와 같은 좌우 여백을 쓴다. */
internal class NotchLabels(ctx: Context, private val padPx: Int) : ViewGroup(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val each = if (childCount > 0) width / childCount else width
        var tall = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(each, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            tall = maxOf(tall, c.measuredHeight)
        }
        setMeasuredDimension(width, tall)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l; val n = childCount
        for (i in 0 until n) {
            val c = getChildAt(i)
            val center = padPx + (width - 2 * padPx) * i / maxOf(1, n - 1)
            val left = when (i) { 0 -> 0; n - 1 -> width - c.measuredWidth; else -> (center - c.measuredWidth / 2).coerceIn(0, width - c.measuredWidth) }
            c.layout(left, 0, left + c.measuredWidth, c.measuredHeight)
        }
    }
}

/** 토글 모양(그림만 — 누르기와 접근성은 줄이 맡는다). */
internal class SwitchDot(ctx: Context, private val kit: Kit, private val on: Boolean, private val color: Int, private val locked: Boolean = false) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(kit.dp(46f), kit.dp(28f))
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        paint.color = if (on) color else kit.p.line
        if (locked) paint.alpha = 100
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.color = kit.p.card
        c.drawCircle(if (on) width - r else r, r, r - kit.dp(3f), paint)
    }
}
