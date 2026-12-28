package io.github.yesman9692.errandy.safety.alert

/**
 * 사용자 손이 필요한 창의 진동 차례(spec-claude-judge 21절): 뜨면 잠시 뒤 한 번, 답이 없으면 20초 간격으로 모두 [MAX]번.
 * 기다리는 창이 몇이든 차례는 하나라 진동이 겹치지 않는다. 안드로이드를 모르는 순수 부품이고, 여기서 난 실패는 밖으로 나가지 않는다.
 */
class BuzzCycle(
    private val later: (Long, Runnable) -> Unit,
    private val remove: (Runnable) -> Unit,
    /** 울리기 직전마다 묻는다(무음·방해 금지). 읽지 못하면 울리지 않는다. */
    private val allowed: () -> Boolean,
    private val buzz: () -> Unit,
    private val quiet: () -> Unit,
) {
    private val waiting = HashSet<String>()
    private var left = 0
    private val tick: Runnable = object : Runnable {
        override fun run() {
            synchronized(this@BuzzCycle) {
                if (waiting.isEmpty() || left <= 0) return
                left--
                try { if (allowed()) buzz() } catch (_: Throwable) {}
                if (left > 0) later(INTERVAL_MS, this)
            }
        }
    }

    /** 창이 떴다. 차례를 처음부터 다시 센다. */
    @Synchronized fun start(key: String) {
        waiting.add(key); left = MAX
        remove(tick); later(FIRST_DELAY_MS, tick)
    }

    /** 그 창이 끝났다(승인·거절·시간 만료·정지). 남은 창이 없으면 멈춘다. */
    @Synchronized fun stop(key: String) { if (waiting.remove(key) && waiting.isEmpty()) halt() }

    /** 사용자가 창을 만졌다. */
    @Synchronized fun touched() { if (waiting.isNotEmpty()) { waiting.clear(); halt() } }

    private fun halt() {
        remove(tick); left = 0
        try { quiet() } catch (_: Throwable) {}
    }

    companion object {
        const val MAX = 3
        const val INTERVAL_MS = 20_000L
        /** 창이 뜬 것을 본 뒤에 울린다. 진동 모드의 시스템 알림 진동은 [AlertChannel]이 없앤다. */
        const val FIRST_DELAY_MS = 500L
    }
}
