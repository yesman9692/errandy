package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.Clock

// V-FR-022. 유효한 토큰은 아래 두 실패 제한을 보지 않는다(AuthService가 토큰을 먼저 확인).
// 반환값 0 = 지금 제한 없음, 1 이상 = 429 + 그만큼 기다리라(초).

private const val MINUTE_MS = 60_000L
private const val MAX_DELAY_SEC = 300

private fun secondsUp(ms: Long): Int = ((ms + 999) / 1000).toInt()

/** 시각 [now] 기준 최근 1분만 남긴다(시계가 뒤로 가서 "미래"가 된 것도 버림). */
private fun ArrayDeque<Long>.keepLastMinute(now: Long) {
    removeAll { it > now || now - it >= MINUTE_MS }
}

/**
 * 인증 실패의 **전체 한 통**(통로 뒤에서는 접속 주소가 모두 127.0.0.1): 1분 30회를 넘으면 1→2→4…300초.
 * 대기 중에 온 실패도 횟수에는 들어가지만 대기를 늘리지는 않는다. 대기가 끝난 뒤에도 1분 30회를 넘으면 두 배.
 */
internal class GlobalFailureLimit(private val clock: Clock) {
    private val times = ArrayDeque<Long>()
    private var delaySec = 0
    private var blockedUntilMs = 0L

    @Synchronized
    fun recordFailure(): Int {
        val now = clock.nowMs()
        times.keepLastMinute(now)
        times.addLast(now)
        while (times.size > PER_MINUTE + 1) times.removeFirst()   // 넘었는지만 알면 된다
        if (blockedUntilMs - now > MAX_DELAY_SEC * 1000L) blockedUntilMs = 0L   // 시계가 뒤로 감
        if (now < blockedUntilMs) return secondsUp(blockedUntilMs - now)
        if (times.size <= PER_MINUTE) {
            delaySec = 0
            return 0
        }
        delaySec = if (delaySec == 0) 1 else minOf(delaySec * 2, MAX_DELAY_SEC)
        blockedUntilMs = now + delaySec * 1000L
        return delaySec
    }

    companion object {
        const val PER_MINUTE = 30
    }
}

/** 실제 접속 주소가 보이는 통로(와이파이·VPN)의 **추가** 한도: 주소별 1분 10회를 넘으면 5분. */
internal class AddressFailureLimit(private val clock: Clock) {
    private class State {
        val times = ArrayDeque<Long>()
        var blockedUntilMs = 0L
    }

    // 주소를 바꿔 가며 보내도 표가 끝없이 크지 않게(가장 오래 안 쓴 것부터 버림 — 전체 한 통은 그대로 걸린다)
    private val states = object : LinkedHashMap<String, State>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>?) = size > MAX_ADDRESSES
    }

    @Synchronized
    fun recordFailure(address: String): Int {
        val now = clock.nowMs()
        val s = states.getOrPut(address) { State() }
        if (s.blockedUntilMs - now > BLOCK_MS) s.blockedUntilMs = 0L
        if (now < s.blockedUntilMs) return secondsUp(s.blockedUntilMs - now)
        s.times.keepLastMinute(now)
        s.times.addLast(now)
        if (s.times.size <= PER_MINUTE) return 0
        s.times.clear()
        s.blockedUntilMs = now + BLOCK_MS
        return secondsUp(BLOCK_MS)
    }

    companion object {
        const val PER_MINUTE = 10
        const val BLOCK_MS = 5 * MINUTE_MS
        const val MAX_ADDRESSES = 256
    }
}

/** 열쇠별 [windowMs]에 [limit]번(OAuth 경로). 반환 0 = 넘지 않음, 아니면 기다릴 초. 열쇠는 256개까지만 기억한다. */
internal class KeyedRate(private val clock: Clock, private val limit: Int, private val windowMs: Long) {
    private val times = object : LinkedHashMap<String, ArrayDeque<Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArrayDeque<Long>>?) = size > 256
    }

    @Synchronized
    fun record(key: String): Int {
        val now = clock.nowMs()
        val q = times.getOrPut(key) { ArrayDeque() }
        q.removeAll { it > now || now - it >= windowMs }
        if (q.size >= limit) return secondsUp(q.first() + windowMs - now)   // 거절한 것은 세지 않는다
        q.addLast(now)
        return 0
    }
}

/** 연결 기기별 분당 요청 상한(설계서 `[가정]` 120). 거절한 요청은 세지 않는다. */
internal class DeviceRequestLimit(private val clock: Clock) {
    private val times = HashMap<ClientId, ArrayDeque<Long>>()

    @Synchronized
    fun tryAcquire(id: ClientId): Int {
        val now = clock.nowMs()
        // 끊긴 기기처럼 1분 동안 조용한 ID는 표에서 뺀다(ID는 다시 쓰이지 않는다)
        times.values.removeAll { it.keepLastMinute(now); it.isEmpty() }
        val q = times.getOrPut(id) { ArrayDeque() }
        if (q.size >= PER_MINUTE) return secondsUp(q.first() + MINUTE_MS - now)
        q.addLast(now)
        return 0
    }

    internal val trackedDevices: Int @Synchronized get() = times.size

    companion object {
        const val PER_MINUTE = 120
    }
}
