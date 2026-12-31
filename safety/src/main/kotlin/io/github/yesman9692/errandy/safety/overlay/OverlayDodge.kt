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

    /** 놓기 직전에 창 전체가 [area] 안에 있게 자른다. 창이 더 크면 왼쪽 위를 맞춘다. */
    fun clamp(area: Box, w: Int, h: Int, at: Pair<Int, Int>): Pair<Int, Int> =
        at.first.coerceAtMost(area.right - w).coerceAtLeast(area.left) to at.second.coerceAtMost(area.bottom - h).coerceAtLeast(area.top)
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

/**
 * 창이 놓인 자리 셈(화면 좌표). 창에 새 자리를 적어도 화면에서 읽히는 자리는 다음 그리기까지 옛 값이다. 그 사이에 다시 셈하면 같은 양을 또 옮기므로,
 * 읽힌 자리가 옮기기 직전 값([before])인 동안은 적어 둔 자리로 셈한다. 창 좌표와 화면 좌표는 상태 막대만큼 다를 수 있다([off]).
 */
class WindowSpot {
    private var off = 0 to 0
    private var before: Pair<Int, Int>? = null

    /** 지금 창의 왼쪽 위. [loc]는 화면에서 읽은 자리(붙인 뒤 아직 놓이지 않았으면 null), [params]는 창에 적어 둔 자리. */
    fun screen(loc: Pair<Int, Int>?, params: Pair<Int, Int>): Pair<Int, Int> =
        if (loc == null || loc == before) params.first + off.first to params.second + off.second else loc

    /** 자리를 바꾸거나 떼었다 붙이기 직전에 부른다. */
    fun moving(loc: Pair<Int, Int>?, params: Pair<Int, Int>) {
        if (loc == null || loc == before) return // 앞서 옮긴 것이 아직 반영되지 않았다
        off = loc.first - params.first to loc.second - params.second
        before = loc
    }

    /** [to](화면 좌표)로 옮길 때 창에 적을 자리. */
    fun move(loc: Pair<Int, Int>?, params: Pair<Int, Int>, to: Pair<Int, Int>): Pair<Int, Int> {
        moving(loc, params)
        return to.first - off.first to to.second - off.second
    }
}

/** 여쭤보는 창이 닫힌 뒤 작은 창이 돌아갈 때: 피하던 창이 모두 사라진 다음이다(닫히는 동안 돌아가면 또 비킨다). 메인 스레드에서만. */
class ReturnAfterAsk {
    private var due = false
    fun opened() { due = false }
    fun closed() { due = true }
    fun now(cardsLeft: Int, fingerprint: Boolean): Boolean = due && cardsLeft == 0 && !fingerprint
    fun done() { due = false }
}
