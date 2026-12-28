package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectWindow
import io.github.yesman9692.errandy.contracts.ConsentResult

/** "새 연결 받기" 창(V-FR-024): 사람이 켠 뒤 최대 5분. 시계가 뒤로 가면 닫는다. */
class TimedConnectWindow(private val clock: Clock) : ConnectWindow {
    private var openedAtMs = 0L
    private var durationMs = 0L

    @Synchronized
    override fun open(durationMs: Long) {
        openedAtMs = clock.nowMs()
        this.durationMs = durationMs.coerceIn(0L, MAX_OPEN_MS)
    }

    @Synchronized
    override fun close() {
        durationMs = 0L
    }

    @Synchronized
    override fun remainingMs(): Long {
        val elapsed = clock.nowMs() - openedAtMs
        if (elapsed < 0 || elapsed >= durationMs) {
            durationMs = 0L
            return 0L
        }
        return durationMs - elapsed
    }

    companion object {
        const val MAX_OPEN_MS = 5 * 60_000L
    }
}

/**
 * 연결 승인 창을 띄워도 되는지(V-FR-024): 한 번에 하나, 거절 뒤 60초 대기, 10분에 5번까지.
 *
 * `/oauth/authorize/start`가 "새 연결 받기" 창을 확인한 다음 이것을 거쳐 `ConsentPresenter.ask`를 부르고,
 * 결과(예외·취소면 null)로 반드시 [release]한다.
 */
internal class ConsentGate(private val clock: Clock) {
    enum class Entry { OK, BUSY, COOLDOWN, LIMITED }

    private var busy = false
    private var rejectedAtMs: Long? = null
    private val shownAtMs = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(): Entry {
        if (busy) return Entry.BUSY
        val now = clock.nowMs()
        rejectedAtMs?.let {
            val at = minOf(it, now)   // 시계가 뒤로 가면 그때부터 다시 60초
            rejectedAtMs = at
            if (now - at < COOLDOWN_MS) return Entry.COOLDOWN
        }
        for (i in shownAtMs.indices) if (shownAtMs[i] > now) shownAtMs[i] = now
        shownAtMs.removeAll { now - it >= WINDOW_MS }
        if (shownAtMs.size >= MAX_PER_WINDOW) return Entry.LIMITED
        shownAtMs.addLast(now)
        busy = true
        return Entry.OK
    }

    /** 거절·시간 초과·숫자 3회 틀림은 모두 "거절"로 보고 60초 대기. */
    @Synchronized
    fun release(result: ConsentResult?) {
        if (!busy) return
        busy = false
        when (result) {
            ConsentResult.Denied, ConsentResult.Timeout, ConsentResult.CodeFailed -> rejectedAtMs = clock.nowMs()
            ConsentResult.Busy -> shownAtMs.removeLastOrNull()   // 창이 안 떴으니 횟수에서 뺀다
            else -> Unit
        }
    }

    /** 지금 떠 있는 요청이 시작된 뒤 지난 시간. 없으면 null. 페이지에 기다릴 시간을 적는 데만 쓴다. */
    @Synchronized
    fun busyForMs(): Long? = if (busy) (clock.nowMs() - (shownAtMs.lastOrNull() ?: 0L)).coerceAtLeast(0L) else null

    /** 쉬는 시간이 얼마나 남았나(0 = 안 쉼). 읽기만 하고 판정은 [tryAcquire]가 한다. */
    @Synchronized
    fun cooldownLeftMs(): Long {
        val at = rejectedAtMs ?: return 0L
        val now = clock.nowMs()
        return (COOLDOWN_MS - (now - minOf(at, now))).coerceAtLeast(0L)
    }

    companion object {
        const val COOLDOWN_MS = 60_000L
        const val WINDOW_MS = 10 * 60_000L
        const val MAX_PER_WINDOW = 5
    }
}
