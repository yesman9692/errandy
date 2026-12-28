package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.Clock

/**
 * V-FR-023 ②: 실패를 한 건씩 쓰지 않고 1분 묶음([log])으로, 사람이 보는 작업 기록에는
 * "인증 실패 N회(최근 1시간)" 한 줄을 **한 시간에 한 번까지**. 토큰·머리말·주소는 받지도 않는다.
 *
 * 타이머는 없다: 지난 분의 묶음은 다음 [flushDue](요청마다) 때 나가고, 서버를 끌 때 [flushAll].
 * [path]에는 고정 경로 이름만 넣는다(요청에서 온 글을 넣지 않는다).
 */
internal class FailureRecorder(
    private val clock: Clock,
    private val log: (minuteStartMs: Long, status: Int, path: String, count: Int) -> Unit,
    private val activity: ActivityLog,
) {
    private data class Key(val minuteStartMs: Long, val status: Int, val path: String)

    private val pending = LinkedHashMap<Key, Int>()
    /** 분 시작 → 인증 실패 수(최근 1시간 요약용). */
    private val authFailures = LinkedHashMap<Long, Int>()
    private var summaryAtMs: Long? = null

    /** @param authFailure 토큰 확인에 실패한 것(요약에 넣음). 기기별 요청 상한 429는 false. */
    fun record(status: Int, path: String, authFailure: Boolean) {
        synchronized(this) {
            val minute = minuteOf(clock.nowMs())
            pending.merge(Key(minute, status, path), 1, Int::plus)
            if (authFailure) authFailures.merge(minute, 1, Int::plus)
        }
    }

    fun flushDue() = flush(all = false)

    fun flushAll() = flush(all = true)

    private fun flush(all: Boolean) {
        val now = clock.nowMs()
        val minute = minuteOf(now)
        val lines = ArrayList<Pair<Key, Int>>()
        var summary: ActivityEntry? = null
        synchronized(this) {
            val it = pending.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (all || e.key.minuteStartMs != minute) {
                    lines += e.key to e.value
                    it.remove()
                }
            }
            summary = takeSummary(now, minute, all)
        }
        lines.forEach { (k, count) -> runCatching { log(k.minuteStartMs, k.status, k.path, count) } }
        summary?.let { runCatching { activity.append(it) } }
    }

    /**
     * 아직 요약하지 않은 실패가 있고 지난 요약에서 1시간이 지났으면 한 줄. 횟수는 **가장 최근 실패까지의 1시간** 것이고
     * 시각도 그 분으로 적는다(몰린 뒤 한참 조용했어도 사라지지 않게).
     */
    private fun takeSummary(now: Long, currentMinute: Long, all: Boolean): ActivityEntry? {
        val newest = authFailures.keys.maxOrNull() ?: return null
        authFailures.keys.removeAll { newest - it >= HOUR_MS }
        val last = summaryAtMs
        if (last != null && now >= last && now - last < HOUR_MS) return null
        if (!all && authFailures.keys.all { it == currentMinute }) return null   // 첫 1분은 모아서
        val count = authFailures.values.sum()
        authFailures.clear()
        summaryAtMs = now
        return ActivityEntry(newest, null, AuthEvents.authFailed(count), "unauthorized", null, null)
    }

    private fun minuteOf(ms: Long) = ms - Math.floorMod(ms, 60_000L)

    companion object {
        private const val HOUR_MS = 60 * 60_000L
    }
}
