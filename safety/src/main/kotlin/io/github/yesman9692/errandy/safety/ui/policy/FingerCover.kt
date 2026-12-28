package io.github.yesman9692.errandy.safety.ui.policy

/**
 * 돈 창의 [지문으로 …]을 누른 뒤 지문 창이 화면을 덮을 때까지 손 누름이 뒤 앱에 닿지 않게 덮어 두는 상태.
 * 어느 길로 끝나도 [MAX_MS] 안에 반드시 푼다. 메인 스레드에서만 부른다.
 */
internal class FingerCover(private val screen: Screen) {
    interface Screen {
        /** 그림 없이 누름만 먹게 한다. 못 하면 false. */
        fun cover(): Boolean
        fun drop()
        fun later(ms: Long, r: Runnable)
        fun cancel(r: Runnable)
    }

    private var timer: Runnable? = null

    /** [asked]: 승인 창이 지문을 달라고 했나. 아니면 시간이 다 됐을 때 [notShown]으로 돈 창을 다시 띄운다. */
    fun start(asked: () -> Boolean, notShown: () -> Unit) {
        stop()
        if (!screen.cover()) { screen.drop(); return }
        val r = Runnable { timer = null; if (asked()) screen.drop() else notShown() }
        timer = r
        screen.later(MAX_MS, r)
    }

    /** 지문 창이 덮었다. */
    fun shown() { if (timer == null) return; stop(); screen.drop() }

    /** 덮기를 끝낸다(창은 부른 쪽이 내리거나 되돌린다). */
    fun stop() { timer?.let(screen::cancel); timer = null }

    companion object { const val MAX_MS = 3_000L }
}
