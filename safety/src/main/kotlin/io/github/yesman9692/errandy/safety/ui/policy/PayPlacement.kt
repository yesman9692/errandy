package io.github.yesman9692.errandy.safety.ui.policy

/**
 * 돈 승인 창을 놓을 자리(spec-pay-match PM-FR-9, 시안 27 ④). 순수 코틀린 — JVM 시험 대상.
 * 카드는 화면 폭을 거의 다 쓰므로 세로 범위만 본다. 좌표는 모두 화면 좌표(px).
 */
object PayPlacement {
    /** 세로 범위 [top, bottom). */
    data class Span(val top: Int, val bottom: Int) {
        fun overlaps(o: Span): Boolean = top < o.bottom && o.top < bottom
    }

    enum class Shape { CARD, STRIP }

    /** [boxes]: 맞은 글자·단추에 테두리를 그리나. 자리가 없어 아래쪽에 놓은 경우는 가릴 수 있으므로 그리지 않는다(5.3 4). */
    data class Spot(val shape: Shape, val top: Int, val boxes: Boolean = true)

    /**
     * 아래 카드 → 위 카드 → 얇은 띠 → 없으면 **맨 아래 카드**(넘기지 않는다. 가릴 수 있으니 테두리는 그리지 않는다, 5.3 4).
     * [safe]: 창을 놓을 수 있는 범위(상태 막대·내비게이션 막대를 뺀 곳). [mustShow]: 하나도 가리면 안 되는 것(맞은 금액 전부와 누를 단추).
     * [payees]: 맞은 받는 분들 — 적어도 하나는 안 가려야 한다(비었으면 조건 없음). [gap]: 테두리와 창 사이에 남길 틈.
     */
    fun choose(safe: Span, cardHeight: Int, stripHeight: Int, mustShow: List<Span>, payees: List<Span>, gap: Int): Spot {
        val middle = (safe.top + safe.bottom) / 2
        val card = spots(safe, cardHeight, mustShow, payees, gap)
        card.filter { it + cardHeight / 2 > middle }.maxOrNull()?.let { return Spot(Shape.CARD, it) }
        card.filter { it + cardHeight / 2 <= middle }.minOrNull()?.let { return Spot(Shape.CARD, it) }
        val strip = spots(safe, stripHeight, mustShow, payees, gap)
        strip.maxOrNull()?.let { return Spot(Shape.STRIP, it) }
        return if (cardHeight <= safe.bottom - safe.top) Spot(Shape.CARD, safe.bottom - cardHeight, boxes = false)
        else Spot(Shape.STRIP, (safe.bottom - stripHeight).coerceAtLeast(safe.top), boxes = false)
    }

    /** 높이 [h]가 들어가는 자리의 위쪽 좌표 후보(맨 위, 맨 아래, 가려선 안 되는 것의 바로 위·아래). */
    private fun spots(safe: Span, h: Int, mustShow: List<Span>, payees: List<Span>, gap: Int): List<Int> {
        if (h <= 0 || h > safe.bottom - safe.top) return emptyList()
        val candidates = ArrayList<Int>()
        candidates += safe.bottom - h
        candidates += safe.top
        (mustShow + payees).forEach { candidates += it.top - gap - h; candidates += it.bottom + gap }
        return candidates.distinct().filter { y ->
            val area = Span(y - gap, y + h + gap)
            y >= safe.top && y + h <= safe.bottom &&
                mustShow.none { area.overlaps(it) } &&
                (payees.isEmpty() || payees.any { !area.overlaps(it) })
        }
    }
}
