package io.github.yesman9692.errandy.safety

/** release에서는 재지 않는다. */
object StepDiag {
    @Suppress("UNUSED_PARAMETER")
    fun mark(what: String) {}
    inline fun <T> time(step: String, block: () -> T): T = block()
}
