package io.github.yesman9692.errandy.safety

/** 느림 확인(debug 전용): 요소 나무를 훑는 단계별 걸린 시간. 단계 이름과 숫자만 남기고 화면 글은 남기지 않는다. */
object StepDiag {
    fun mark(what: String) { android.util.Log.d("StepDiag", what) }
    inline fun <T> time(step: String, block: () -> T): T {
        val t = android.os.SystemClock.elapsedRealtime()
        try { return block() } finally { android.util.Log.d("StepDiag", "$step ms=${android.os.SystemClock.elapsedRealtime() - t}") }
    }
}
