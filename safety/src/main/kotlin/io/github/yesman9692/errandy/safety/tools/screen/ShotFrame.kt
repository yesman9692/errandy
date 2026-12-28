package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.ToolNames
import io.github.yesman9692.errandy.safety.tools.Risk

/**
 * 마지막 스크린샷의 "틀"(alpha.5 13번, docs/spec-alpha5.md 5.5): 사진의 좌표를 화면 좌표로 되돌리는 데 필요한 값. 연결 기기 창구마다 마지막 1장만 기억하고 PC로 보내지 않는다.
 * [cropL]..[cropB]는 사진이 덮는 **화면 좌표** 사각형(분할 화면이면 대상 앱 쪽, 아니면 화면 전체). 안드로이드 클래스 없는 순수 값이라 JVM 시험이 된다.
 */
data class ShotFrame(
    val cropL: Int, val cropT: Int, val cropR: Int, val cropB: Int,
    val imgW: Int, val imgH: Int, val displayW: Int, val displayH: Int, val rotation: Int, val takenAtMs: Long,
)

/**
 * Claude에게 보내는 사진의 크기(spec-claude-judge 23절). 받는 쪽이 다시 줄이면 `coords=image`의 자리가 어긋나므로, 어느 쪽도 다시 줄이지 않을 크기로 보낸다:
 * 긴 변 [MAX_LONG] 이하이고 그림 토큰(28px 칸 수)이 [MAX_TOKENS] 이하(공식 문서의 표준 등급 두 한도). 작은 그림은 키우지 않는다.
 */
object ShotSize {
    const val MAX_LONG = 1568
    const val MAX_TOKENS = 1568

    fun tokens(w: Int, h: Int): Int = ((w + 27) / 28) * ((h + 27) / 28)

    /** [w]×[h] 사진을 보낼 크기 [폭, 높이]. 비율은 지킨다. */
    fun of(w: Int, h: Int): IntArray {
        val long = maxOf(w, h); val short = minOf(w, h)
        var to = minOf(long, MAX_LONG)
        fun other() = if (to == long) short else ((short.toLong() * to + long / 2) / long).toInt().coerceAtLeast(1)
        while (to > 1 && tokens(to, other()) > MAX_TOKENS) to--
        return if (w >= h) intArrayOf(to, other()) else intArrayOf(other(), to)
    }
}

/**
 * 27절 B의 조건: Claude가 방금 그 창의 사진을 봤는가. 좌표 틀([ShotFrames])과 따로 둔다 - 여기 것은 짧게 살고 조작이 하나라도 있으면 비운다.
 * 화면이 저절로 바뀌는 것은 재지 않는다.
 */
object SeenShot {
    /** 사진을 "방금 본 것"으로 치는 시간. */
    const val TTL_MS = 60_000L
    private const val MAX_CHANNELS = 16

    private class Seen(val windows: Set<Int>, val atMs: Long)
    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>?): Boolean = size > MAX_CHANNELS
    }

    /** 사진을 실제로 내보낼 때만 부른다. 창구 식별자가 없는("") 연결은 저장하지 않는다. */
    fun put(channel: String, windows: Set<Int>, nowMs: Long) { if (channel.isEmpty()) return; synchronized(seen) { seen[channel] = Seen(windows, nowMs) } }

    fun covers(channel: String, window: Int, nowMs: Long): Boolean = synchronized(seen) {
        val s = seen[channel] ?: return false
        window in s.windows && nowMs - s.atMs in 0..TTL_MS
    }

    /**
     * 명령 하나가 끝날 때. 읽기가 아니면 모든 연결의 기록을 비운다(어느 연결의 조작이든 화면이 바뀐다).
     * 누름 계열이 아무것도 보내지 않고 인자·자리 안내로 끝난 것은 조작이 아니다 - label을 고쳐 다시 누를 때 사진을 또 찍지 않는다.
     */
    fun afterCommand(command: String, error: String?) {
        if (command in ToolNames.QUEUED_READS || command == "status") return
        if (command in ToolNames.CLICK && error in NOTHING_SENT) return
        synchronized(seen) { seen.clear() }
    }

    private val NOTHING_SENT = setOf(ErrorCodes.BAD_ARGS, ErrorCodes.PRESS_BY_XY, ErrorCodes.LOOK_FIRST)

    fun clearForTest() { synchronized(seen) { seen.clear() } }
}

object ShotFrames {
    /** 사진을 쓸 수 있는 시간(10분). 화면은 그사이 바뀔 수 있지만 좌표 판정은 지금과 똑같이 다시 한다. */
    const val TTL_MS = 10 * 60_000L
    private const val MAX_CHANNELS = 16

    private val frames = object : LinkedHashMap<String, ShotFrame>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShotFrame>?): Boolean = size > MAX_CHANNELS
    }

    /** 창구 식별자가 없는("") 연결은 틀을 저장하지 않는다 - 서로 다른 연결이 한 틀을 함께 쓰지 않게(리뷰 L-7). 그 연결의 `coords=image`는 사진이 없다는 bad_args가 된다. */
    fun put(channel: String, f: ShotFrame) { if (channel.isEmpty()) return; synchronized(frames) { frames[channel] = f } }
    fun get(channel: String): ShotFrame? = if (channel.isEmpty()) null else synchronized(frames) { frames[channel] }
    fun clearForTest() { synchronized(frames) { frames.clear() } }

    sealed class Conv {
        data class Ok(val x: Int, val y: Int) : Conv()
        /** [why]는 폰이 만든 고정 영어 문장(bad_args의 detail). */
        data class Bad(val why: String) : Conv()
    }

    /**
     * 사진이 덮는 화면 좌표 사각형 [왼, 위, 오른, 아래]: 분할 화면([split] = 앱 창이 대상 창보다 많다)이면 대상 창들의 합집합, 아니면 화면 전체. 스크린샷을 찍을 때와
     * `coords=image`로 변환할 때가 **같은 식**을 쓴다(리뷰 M-2 - 칸 경계가 바뀌었는지 비교하려고).
     */
    fun cropOf(split: Boolean, targets: List<IntArray>, dw: Int, dh: Int): IntArray {
        var l = 0; var t = 0; var r = dw; var b = dh
        if (split && targets.isNotEmpty()) {
            l = targets.minOf { it[0] }; t = targets.minOf { it[1] }; r = targets.maxOf { it[2] }; b = targets.maxOf { it[3] }
        }
        return intArrayOf(l.coerceIn(0, dw), t.coerceIn(0, dh), r.coerceIn(0, dw), b.coerceIn(0, dh))
    }

    /** `X = 자른왼쪽 + round(x × 자른폭 / 사진폭)`(y도 같은 식). 틀이 없거나 낡았거나 화면 크기·회전·분할 칸 경계가 달라졌거나 사진 밖이면 [Conv.Bad]. */
    fun convert(f: ShotFrame?, x: Int, y: Int, nowMs: Long, displayW: Int, displayH: Int, rotation: Int, currentCrop: IntArray? = null): Conv {
        if (f == null) return Conv.Bad("coords=image needs a screenshot from this connection: take one with phone_screen mode=image first")
        val age = nowMs - f.takenAtMs
        if (age < 0 || age > TTL_MS) return Conv.Bad("The screenshot for coords=image is older than 10 minutes: take a new one")
        if (f.displayW != displayW || f.displayH != displayH || f.rotation != rotation) return Conv.Bad("The screen size or rotation changed since the screenshot: take a new one")
        // 분할 화면 칸 경계가 바뀌었거나 분할이 생기고 사라졌으면 옛 자른 사각형으로 환산하면 엉뚱한 자리가 눌린다(리뷰 M-2)
        if (currentCrop != null && !(currentCrop[0] == f.cropL && currentCrop[1] == f.cropT && currentCrop[2] == f.cropR && currentCrop[3] == f.cropB))
            return Conv.Bad("The split-screen layout changed since the screenshot: take a new one")
        if (x < 0 || y < 0 || x >= f.imgW || y >= f.imgH) return Conv.Bad("The point is outside the screenshot (${f.imgW}x${f.imgH})")
        val cw = (f.cropR - f.cropL).toLong(); val ch = (f.cropB - f.cropT).toLong()
        if (cw <= 0 || ch <= 0 || f.imgW <= 0 || f.imgH <= 0) return Conv.Bad("The screenshot frame is not usable: take a new one")
        val sx = f.cropL + Math.round(x.toDouble() * cw / f.imgW).toInt()
        val sy = f.cropT + Math.round(y.toDouble() * ch / f.imgH).toInt()
        // 반올림이 사각형 끝(오른쪽·아래 경계)에 닿으면 한 칸 안으로
        return Conv.Ok(sx.coerceAtMost(f.cropR - 1), sy.coerceAtMost(f.cropB - 1))
    }
}
