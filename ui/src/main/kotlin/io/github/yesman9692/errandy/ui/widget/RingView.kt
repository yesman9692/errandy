package io.github.yesman9692.errandy.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Mood
import kotlin.math.min

/** 홈 가운데 고리: 대기 = 그라데이션 고리가 천천히 돎, 쉬는 중 = 보라 고리, 정지 = 장밋빛 고리. */
class RingView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var angle = 0f
    private var mood = Mood.SLEEP
    private val vio = context.getColor(R.color.ui_vio)
    private val acc = context.getColor(R.color.ui_acc)
    private val line = context.getColor(R.color.ui_line)
    private val warn = context.getColor(R.color.ui_warn)
    private val box = RectF()
    private var sweep: SweepGradient? = null
    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        duration = 14_000
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setMood(m: Mood) {
        mood = m
        anim.duration = if (m == Mood.WAIT) 2_400 else 14_000
        run()
        invalidate()
    }

    private fun run() {
        val spin = isAttachedToWindow && ValueAnimator.areAnimatorsEnabled() && (mood == Mood.IDLE || mood == Mood.WAIT)
        if (spin && !anim.isStarted) anim.start()
        if (!spin) anim.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        run()
    }

    /** 화면에 안 보이면 멈추고, 다시 보이면 이어 간다. */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            if (anim.isPaused) anim.resume()
        } else if (anim.isStarted) {
            anim.pause()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(cx, cy) - 14 * resources.displayMetrics.density
        box.set(cx - r, cy - r, cx + r, cy + r)
        sweep = SweepGradient(cx, cy, intArrayOf(vio, acc, vio), floatArrayOf(0f, 0.5f, 1f))
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val r = box.width() / 2

        paint.shader = null
        paint.color = line
        paint.strokeWidth = 2 * d
        canvas.drawCircle(cx, cy, r, paint)
        canvas.drawCircle(cx, cy, r + 10 * d, paint.apply { strokeWidth = 1 * d })

        paint.strokeWidth = 5 * d
        when (mood) {
            Mood.STOP -> { paint.color = warn; canvas.drawCircle(cx, cy, r, paint) }
            Mood.SLEEP -> { paint.color = vio; paint.alpha = 120; canvas.drawCircle(cx, cy, r, paint); paint.alpha = 255 }
            else -> {
                paint.shader = sweep
                paint.color = -0x1000000 // 셰이더 위의 투명도는 1
                canvas.save()
                canvas.rotate(angle - 90f, cx, cy)
                // 빛 번짐: 같은 호를 굵고 흐리게 한 번 더
                paint.strokeWidth = 14 * d; paint.alpha = 50
                canvas.drawArc(box, 0f, 300f, false, paint)
                paint.strokeWidth = 5 * d; paint.alpha = 255
                canvas.drawArc(box, 0f, 300f, false, paint)
                canvas.restore()
                paint.shader = null
            }
        }
    }
}
