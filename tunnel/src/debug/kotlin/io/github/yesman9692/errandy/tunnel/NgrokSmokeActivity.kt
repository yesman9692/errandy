package io.github.yesman9692.errandy.tunnel

import android.app.Activity
import android.os.Bundle
import android.util.Log

/**
 * 개발판 전용 연기 시험(NG-AC-8): 일부러 틀린 **표시용 가짜 토큰**으로 진짜 ngrok에 붙어, 라이브러리가 이 기기에서 뜨고(libgojni 불러오기·리플렉션)
 * 인증 거절 번호를 빨리 돌려주는지 본다. 계정이 필요 없고 누구의 터널에도 닿지 않는다. 사용자의 토큰은 읽지도 쓰지도 않는다.
 * 결과(번호와 걸린 시간만)는 logcat 태그 ErrandyNgrokSmoke에 한 줄로 남긴다.
 * 쓰는 법: `adb -s emulator-5554 shell am start -n <앱 패키지>/io.github.yesman9692.errandy.tunnel.NgrokSmokeActivity`
 */
class NgrokSmokeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            val engine = GomobileNgrokEngine()
            if (!engine.available()) { Log.i(TAG, "result=library_missing"); finish(); return@Thread }
            val started = System.nanoTime()
            val raw = engine.run(18080, "TESTTOKEN_not_a_real_secret_0001".toByteArray(), object : NgrokEvents {
                override fun onReady(url: String) {}
                override fun onState(state: String) {}
                override fun onTraffic(requests: Long, bytesIn: Long, bytesOut: Long) {}
            })
            val ms = (System.nanoTime() - started) / 1_000_000
            Log.i(TAG, "result=$raw reason=${NgrokErrors.reasonFor(raw)} elapsed_ms=$ms failure=${engine.lastFailure}")
            finish()
        }.start()
    }

    private companion object { const val TAG = "ErrandyNgrokSmoke" }
}
