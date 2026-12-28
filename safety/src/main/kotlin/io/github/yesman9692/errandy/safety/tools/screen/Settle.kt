package io.github.yesman9692.errandy.safety.tools.screen

/** 잠깐 뒤면 달라지는 것을 정해진 횟수만 다시 본다. 순수 함수 - 시험이 된다. */
internal object Settle {
    const val STEP_MS = 250L
    /** [STEP_MS]씩 합쳐 1.5초. */
    const val TRIES = 6

    fun <T> until(first: T, ready: (T) -> Boolean, again: () -> T): T {
        var cur = first
        var left = TRIES
        while (!ready(cur) && left-- > 0) cur = again()
        return cur
    }
}
