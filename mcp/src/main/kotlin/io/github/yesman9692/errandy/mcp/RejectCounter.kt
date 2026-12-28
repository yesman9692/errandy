package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.Clock

/**
 * `Host`·`Origin` 거절을 1분 묶음으로 센다(V-FR-023 ②, 설계서 2026-12-17 담당 나눔 — 401·429·OAuth 실패는 :auth가 센다).
 * 한 건씩 쓰지 않고 (상태 코드, 경로)별 건수를 모았다가 **분이 바뀔 때** 한 줄씩 [sink]로 넘긴다.
 * 분이 바뀐 걸 알아채는 때: 다음 거절이 들어올 때, 서버의 1분 주기 [tick], 서버를 끌 때 [flushAll].
 *
 * 경로는 공격자가 마음대로 보낼 수 있는 글이라 그대로 쓰지 않고 [normalizePath]로 좁힌다(기록 오염·키 폭증 방지). 한 분에 키는 [maxKeys]개까지.
 */
internal class RejectCounter(
    private val clock: Clock,
    private val sink: (minuteStartMs: Long, status: Int, path: String, count: Int) -> Unit,
    private val maxKeys: Int = 32,
) {
    private val lock = Any()
    private var minute = Long.MIN_VALUE
    private val counts = LinkedHashMap<Pair<Int, String>, Int>()

    fun record(status: Int, rawPath: String) {
        val done = synchronized(lock) {
            val out = rollIfNeeded(minuteOf(clock.nowMs()))
            var key = status to normalizePath(rawPath)
            if (key !in counts && counts.size >= maxKeys) key = status to OTHER
            counts[key] = (counts[key] ?: 0) + 1
            out
        }
        emit(done)
    }

    /** 분이 바뀌었으면 지난 분을 넘긴다(서버의 주기 확인). */
    fun tick() = emit(synchronized(lock) { rollIfNeeded(minuteOf(clock.nowMs())) })

    /** 지금 모인 것을 분이 끝나지 않았어도 넘긴다(서버를 끌 때). */
    fun flushAll() = emit(synchronized(lock) { drain() })

    /** 다음 분 경계까지 남은 밀리초(주기 확인 간격). */
    fun msToNextMinute(): Long = MINUTE - Math.floorMod(clock.nowMs(), MINUTE)

    private fun rollIfNeeded(now: Long): List<Line> {
        if (now == minute) return emptyList()
        val out = drain()
        minute = now
        return out
    }

    private fun drain(): List<Line> {
        if (counts.isEmpty()) return emptyList()
        val out = counts.map { (k, n) -> Line(minute, k.first, k.second, n) }
        counts.clear()
        return out
    }

    private fun emit(lines: List<Line>) = lines.forEach { runCatching { sink(it.minute, it.status, it.path, it.count) } }

    private data class Line(val minute: Long, val status: Int, val path: String, val count: Int)

    companion object {
        const val MINUTE = 60_000L
        const val OTHER = "other"

        fun minuteOf(ms: Long): Long = ms - Math.floorMod(ms, MINUTE)

        /** `/mcp`, `/.well-known/<이름>`, `/oauth/<이름>`만 그대로(이름은 소문자·숫자·`-`·`_` 40자까지), 나머지는 "other". */
        fun normalizePath(p: String): String {
            if (p == "/mcp") return p
            for (prefix in listOf("/.well-known/", "/oauth/")) {
                if (p.startsWith(prefix)) {
                    val seg = p.removePrefix(prefix).substringBefore('/')
                    return if (seg.length in 1..40 && seg.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) prefix + seg else OTHER
                }
            }
            return OTHER
        }
    }
}
