package io.github.yesman9692.errandy.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Mood
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 로봇 얼굴(벡터 두 겹: 머리 + 눈). 대기 = 가끔 깜빡, 쉬는 중 = 감은 눈, 정지 = 일자 눈, 여는 중 = 위를 보는 눈.
 * 로봇은 홈에만 둔다(디자인 13차 — 첫 설정 화면과 승인 창에는 없음).
 *
 * 떠다님·깜빡임은 **그림만** 다시 그린다. 뷰를 옮기면(translation·scale) 접근성 이벤트가 쉬지 않고 나와
 * 비서가 홈을 읽을 때 화면이 계속 바뀌는 것으로 보인다(에뮬레이터에서 확인).
 */
class RobotFaceView(context: Context) : View(context) {
    private val head: Drawable = context.getDrawable(R.drawable.ui_robot_head)!!
    private var eyes: Drawable = context.getDrawable(R.drawable.ui_eyes_idle)!!
    private var mood = Mood.IDLE
    private var phase = 0f

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CYCLE_MS
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setMood(m: Mood) {
        if (m == mood) return
        mood = m
        eyes = context.getDrawable(
            when (m) {
                Mood.IDLE -> R.drawable.ui_eyes_idle
                Mood.SLEEP -> R.drawable.ui_eyes_sleep
                Mood.STOP -> R.drawable.ui_eyes_stop
                Mood.WAIT -> R.drawable.ui_eyes_wait
            },
        )!!
        invalidate()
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

    override fun onDraw(canvas: Canvas) {
        val lift = 3f * resources.displayMetrics.density
        val inner = height - 2 * lift.toInt()
        // 한 바퀴(CYCLE_MS)에 두 번 오르내림
        val dy = lift + lift * sin(phase * 4 * PI).toFloat()
        canvas.save()
        canvas.translate(0f, dy)
        head.setBounds(0, 0, width, inner)
        head.draw(canvas)
        if (mood == Mood.IDLE) {
            // 한 바퀴에 한 번 깜빡(220ms)
            val t = abs(phase - 0.5f) * CYCLE_MS
            val open = if (t < BLINK_MS / 2) 0.1f + 0.9f * (t / (BLINK_MS / 2f)) else 1f
            canvas.scale(1f, open, width / 2f, inner * (38f / 78f)) // 눈 가운데(벡터 격자 y=58-20)
        }
        eyes.setBounds(0, 0, width, inner)
        eyes.draw(canvas)
        canvas.restore()
    }

    private companion object {
        const val CYCLE_MS = 5200L
        const val BLINK_MS = 220L
    }
}
