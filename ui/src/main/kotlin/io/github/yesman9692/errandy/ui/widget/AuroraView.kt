package io.github.yesman9692.errandy.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.yesman9692.errandy.ui.R
import kotlin.math.PI
import kotlin.math.sin

/** 첫 화면의 오로라(보라·호박 빛 덩어리 셋)와 별빛. 흐림 효과 대신 방사형 그라데이션 가장자리를 쓴다. */
class AuroraView(context: Context) : View(context) {
    private val vio = context.getColor(R.color.ui_vio)
    private val acc = context.getColor(R.color.ui_acc)
    private val ink = context.getColor(R.color.ui_ink)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    /** 원점 기준으로 한 번만 만든 빛 덩어리(자리는 캔버스를 옮겨서). */
    private var blobs: List<Pair<RadialGradient, Float>> = emptyList()
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 32_000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ValueAnimator.areAnimatorsEnabled()) anim.start()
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

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    private fun gradient(r: Float, color: Int, alpha: Int): Pair<RadialGradient, Float> {
        val c = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        val mid = Color.argb(alpha / 3, Color.red(color), Color.green(color), Color.blue(color))
        val end = Color.argb(0, Color.red(color), Color.green(color), Color.blue(color))
        return RadialGradient(0f, 0f, r, intArrayOf(c, mid, end), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) to r
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        blobs = listOf(gradient(w * 0.85f, vio, 120), gradient(w * 0.70f, mix(vio, acc), 90), gradient(w * 0.90f, acc, 84))
    }

    private fun blob(canvas: Canvas, x: Float, y: Float, index: Int) {
        val (shader, r) = blobs.getOrNull(index) ?: return
        paint.shader = shader
        canvas.save()
        canvas.translate(x, y)
        canvas.drawCircle(0f, 0f, r, paint)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val a = (t * 2 * PI).toFloat()
        paint.color = Color.BLACK // 셰이더 위의 투명도는 1
        blob(canvas, w * (0.18f + 0.10f * sin(a)), h * (0.20f + 0.05f * sin(a * 2)), 0)
        blob(canvas, w * (0.85f - 0.12f * sin(a + 1.4f)), h * (0.42f + 0.07f * sin(a + 0.6f)), 1)
        blob(canvas, w * (0.45f + 0.18f * sin(a + 3.1f)), h * (0.88f + 0.04f * sin(a * 2 + 1f)), 2)
        paint.shader = null
        val d = resources.displayMetrics.density
        for (i in 0 until 26) {
            val tw = 0.5f + 0.5f * sin(a * (6 + i % 5) + i * 1.7f)
            paint.color = Color.argb((30 + 120 * tw).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
            canvas.drawCircle(w * ((i * 37 % 100) / 100f), h * ((i * 53 % 90) / 100f), d * (0.6f + (i % 3) * 0.45f), paint)
        }
    }

    private fun mix(a: Int, b: Int) = Color.rgb((Color.red(a) + Color.red(b)) / 2, (Color.green(a) + Color.green(b)) / 2, (Color.blue(a) + Color.blue(b)) / 2)
}
