package io.github.yesman9692.errandy.safety.tutorial

/** 돌아오는 작은 창을 언제 띄우고 감추나(spec-first-use 2.6). 순수 코틀린. */
object TutorialTipRules {
    const val WINDOW_MS = 10 * 60_000L
    const val SHOWN_LIMIT_MS = 2 * 60_000L
    const val QUIET_MS = 5_000L

    enum class Verdict { SHOW, WAIT, DROP }

    data class State(
        val sinceArmMs: Long,
        /** 그 줄의 ✓ 조건이 맞았다. */
        val passed: Boolean,
        val shownMs: Long,
        val stopped: Boolean,
        val locked: Boolean,
        val running: Boolean,
        /** 어떤 명령이든 마지막으로 끝난 뒤. */
        val sinceCommandMs: Long,
        val workActive: Boolean,
        val smallWindow: Boolean,
        val frontIsOpened: Boolean,
        val paused: Boolean,
        val handoff: Boolean,
    )

    fun decide(s: State): Verdict = when {
        s.sinceArmMs > WINDOW_MS || s.shownMs >= SHOWN_LIMIT_MS || s.stopped || s.locked -> Verdict.DROP
        !s.passed || s.running || s.sinceCommandMs < QUIET_MS || s.workActive || s.smallWindow -> Verdict.WAIT
        !s.frontIsOpened || s.paused || s.handoff -> Verdict.WAIT
        else -> Verdict.SHOW
    }
}
