package io.github.yesman9692.errandy.ui.platform

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 서버·통로를 켜고 끄는 일은 화면보다 오래 산다(화면이 닫혀도 취소하지 않는다 — 취소하면 터널이 닫힘, P4).
 * 결과는 메인 스레드로 돌려준다.
 */
object Background {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    fun <T> run(work: suspend () -> T, done: (Result<T>) -> Unit) {
        scope.launch {
            val r = runCatching { work() }
            main.post { done(r) }
        }
    }
}
