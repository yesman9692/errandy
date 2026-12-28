package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.tools.screen.Box
import io.github.yesman9692.errandy.safety.tools.screen.SegmentRect

/**
 * 17.1: 작은 창이 "잠깐 비키는" 자리 고르기(순수 함수). 창의 x·y만 바꾸고 저장하지 않는다.
 * 좌표는 모두 화면 px. [path]는 누를 점(시작=끝)이나 미는 길 [x1,y1,x2,y2], [blocks]는 키보드·Errandy 창처럼 통째로 피할 네모.
 */
object OverlayDodge {
    const val MARGIN_DP = 8
    const val EDGE_DP = 12

    /** 창 네모 [r]가 피할 곳(둘레 [margin])과 겹치나. */
    fun hits(r: Box, path: IntArray?, blocks: List<Box>, margin: Int): Boolean =
        (path != null && SegmentRect.intersects(path[0], path[1], path[2], path[3], r.left - margin, r.top - margin, r.right + margin, r.bottom + margin)) ||
            blocks.any { r.left - margin < it.right && it.left < r.right + margin && r.top - margin < it.bottom && it.top < r.bottom + margin }

    /**
     * [now](지금 왼쪽 위)에서 가장 가까운, 크기 [w]×[h] 창이 [area] 안에 다 들어오고 피할 곳과 겹치지 않는 왼쪽 위. 없으면 null.
     * [xs]: 가로 후보(지금 자리·왼쪽 끝·오른쪽 끝). 손잡이는 같은 쪽 하나만 넘긴다.
     */
    fun choose(area: Box, w: Int, h: Int, now: Pair<Int, Int>, xs: List<Int>, path: IntArray?, blocks: List<Box>, margin: Int): Pair<Int, Int>? {
        val ys = ArrayList<Int>()
        ys += now.second; ys += area.top; ys += area.bottom - h
        for (b in blocks) { ys += b.top - margin - h - 1; ys += b.bottom + margin + 1 }
        if (path != null) { ys += minOf(path[1], path[3]) - margin - h - 1; ys += maxOf(path[1], path[3]) + margin + 1 }
        var best: Pair<Int, Int>? = null
        var bestD = Long.MAX_VALUE
        for (x in xs.distinct()) for (y in ys.distinct()) {
            val r = Box(x, y, x + w, y + h)
            if (r.left < area.left || r.right > area.right || r.top < area.top || r.bottom > area.bottom) continue
            if (hits(r, path, blocks, margin)) continue
            val dx = (x - now.first).toLong(); val dy = (y - now.second).toLong()
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = x to y }
        }
        return best
    }
}

/** 비키기 전 원래 자리(메모리에만). 비킨 자리에서 또 비켜도 처음 것을 지킨다. */
class DodgeHome {
    private var home: Pair<Int, Int>? = null
    val away: Boolean get() = home != null
    fun leaving(x: Int, y: Int) { if (home == null) home = x to y }
    /** 돌아갈 자리를 꺼낸다(없으면 null). */
    fun takeBack(): Pair<Int, Int>? = home.also { home = null }
    /** 사용자가 끌었거나 치웠다/꺼냈다, 화면을 돌렸다: 지금 자리가 새 원래 자리다. */
    fun forget() { home = null }
}
