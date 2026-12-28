package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.ConsentRequest
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.Scope

/**
 * 연결 승인 창 하나의 판정(V-FR-008·009·024, 순수 — JVM 시험 대상). 창(안드로이드)은 사람 입력을 여기로 넘기기만 한다.
 *  - 한 번에 하나: 이미 열린 창이 있으면 새 요청은 [ConsentResult.Busy](창 없음).
 *  - 사람이 브라우저에 뜬 4자리를 입력 → [ConsentRequest.verifyCode](:auth가 판정). 3번 틀리면 [ConsentResult.CodeFailed].
 *  - 숫자가 맞은 뒤 생체인증을 통과해야 승인. 거절은 [ConsentResult.Denied], 120초가 지나면 [ConsentResult.Timeout].
 *  - 사람이 "보기만 허용"을 고르면 권한이 좁아진다. 요청보다 넓어지지는 않는다.
 * 연결 승인 창은 도구 호출을 막는 "승인 중 잠금"을 걸지 않는다(보호 화면이라 그동안 화면 도구는 어차피 거부된다).
 */
class ConsentFlow(val req: ConsentRequest, private val clock: () -> Long, val timeoutMs: Long = TIMEOUT_MS) {
    private val startedAt = clock()
    var wrongCodes = 0; private set
    var codeOk = false; private set
    @Volatile var result: ConsentResult? = null; private set

    fun remainingMs(): Long = maxOf(0L, startedAt + timeoutMs - clock())

    /** 아직 사람을 기다리는가. */
    fun waiting(): Boolean = result == null && remainingMs() > 0L

    /**
     * 브라우저에서 온 "다시 띄우기"를 들어줄까(10.6의 2): 같은 요청이고, 아직 기다리는 중이고, 창이 화면에 없을 때만.
     * 읽기만 한다 - 숫자·틀린 횟수·시간은 그대로다.
     */
    fun mayReshow(requestId: String, onScreen: Boolean): Boolean = requestId == req.requestId && !onScreen && waiting()

    /** 사람이 입력한 숫자. 맞으면 true(다음은 생체인증), 틀리면 false — 3번째에 CodeFailed로 끝난다. */
    fun submitCode(code: String): Boolean {
        if (result != null) return false
        if (expireIfLate()) return false
        if (codeOk) return true // 생체를 다시 시도하는 경우 — :auth의 일회용 판정을 두 번 부르지 않는다
        val digits = code.trim()
        // :auth는 ASCII 바이트로 비교한다 — 다른 문자권 숫자(아랍 숫자 등)는 여기서도 숫자로 치지 않는다
        val ok = digits.length == 4 && digits.all { it in '0'..'9' } && try { req.verifyCode(digits) } catch (_: Exception) { false }
        if (ok) { codeOk = true; return true }
        wrongCodes++
        if (wrongCodes >= MAX_WRONG) finish(ConsentResult.CodeFailed)
        return false
    }

    /** 생체인증을 통과했다. 숫자가 맞은 뒤에만 승인으로 끝난다. [viewOnly]면 보기 권한만. */
    fun biometricPassed(viewOnly: Boolean): ConsentResult? {
        if (result != null || !codeOk || expireIfLate()) return result
        val scopes = if (viewOnly) req.requestedScopes.intersect(setOf(Scope.READ)).ifEmpty { setOf(Scope.READ) } else req.requestedScopes
        return finish(ConsentResult.Approved(scopes))
    }

    fun deny(): ConsentResult = finish(ConsentResult.Denied)
    fun timeOut(): ConsentResult = finish(ConsentResult.Timeout)

    fun expireIfLate(): Boolean { if (result == null && remainingMs() <= 0L) { finish(ConsentResult.Timeout); return true }; return result is ConsentResult.Timeout }

    @Synchronized private fun finish(r: ConsentResult): ConsentResult { if (result == null) result = r; return result!! }

    companion object {
        const val TIMEOUT_MS = 120_000L
        const val MAX_WRONG = 3
        /** 높이 [height]의 화면에서 [bottom]까지 보이게 하는 스크롤 자리. 이미 보이면 [now] 그대로, [top]보다 더 넘기지는 않는다. */
        fun scrollToShow(now: Int, height: Int, top: Int, bottom: Int): Int =
            if (now + height >= bottom && now <= top) now else minOf(bottom - height, top).coerceAtLeast(0)
        /** 입력칸용: 어느 문자권 숫자든 ASCII 0~9로 바꾸고 나머지는 버린다(아랍 숫자 키보드로 쳐도 맞는 숫자가 된다). */
        fun toAsciiDigits(text: CharSequence): String = buildString {
            for (ch in text) { val d = Character.digit(ch, 10); if (d >= 0) append('0' + d) }
        }
        /** 창에 크게 보일 호스트(주소 모양 정리 — 제어 문자·공백 제거, 80자). */
        fun displayHost(h: String): String = h.replace(Regex("[\\p{Cc}\\p{Cf}\\s]"), "").take(80)
        /** 클라이언트가 스스로 붙인 이름(외부 글) — 참고용 칸에만, 60자. */
        fun displayClientName(n: String): String = n.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim().take(60)
    }
}
