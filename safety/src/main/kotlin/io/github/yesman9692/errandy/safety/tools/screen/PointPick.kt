package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 한 점 아래에 겹쳐 있는 요소들 가운데 눌림을 받을 가지를 고른다(2026-12-23).
 *
 * 형제는 위에 그려지는 순서(`AccessibilityNodeInfo.getDrawingOrder`, 클수록 위)로 본다. 접근성 자식 목록의 순서는 그리기 순서가 아니어서,
 * 빈 덮개 하나만 따라 내려가면 진짜 단추를 못 만난다. 안드로이드는 누름을 받지 않는 보기를 지나 아래로 넘기므로:
 * 1) 누를 수 있는 것이 든 가지 중 맨 위 2) 없으면 글이 있는 가지 중 맨 위 3) 없으면 맨 위.
 */
internal object PointPick {
    /** 점을 품은 요소 하나. [kids]는 점을 품은 자식들이고 **위에 그려진 것이 먼저**다. */
    class Cand<N>(val node: N, val kids: List<Cand<N>>, val actionable: Boolean, val hasText: Boolean) {
        val anyAction: Boolean = actionable || kids.any { it.anyAction }
        val anyText: Boolean = hasText || kids.any { it.anyText }
    }

    /**
     * @param path 뿌리에서 고른 잎까지
     * @param above 고른 누를 수 있는 가지보다 위에 그려진 글(눈에는 그 단추의 이름이다)
     * @param rest 그 밖에 점을 품은 요소 전부
     */
    class Pick<N>(val path: List<N>, val above: List<N>, val rest: List<N>)

    /** 자식 목록 순서의 [items]를 위에 그려진 순으로. 같은 값이면 목록 뒤쪽이 위. */
    fun <T> topFirst(items: List<T>, drawingOrder: (T) -> Int): List<T> = items.asReversed().sortedByDescending(drawingOrder)

    /** 27절 B: 점을 품은 요소 가운데 웹 화면([isWeb]인 것) 아래의 것 전부. 그 점이 웹 화면 위가 아니면 null. */
    fun <N> underWeb(root: Cand<N>, isWeb: (N) -> Boolean): List<N>? {
        var web = false
        val out = ArrayList<N>()
        fun walk(c: Cand<N>, inside: Boolean) {
            if (inside) out += c.node
            val below = inside || isWeb(c.node)
            if (below) web = true
            c.kids.forEach { walk(it, below) }
        }
        walk(root, false)
        return out.takeIf { web }
    }

    fun <N> pick(root: Cand<N>): Pick<N> {
        val path = arrayListOf(root.node)
        val above = ArrayList<N>()
        val rest = ArrayList<N>()
        fun all(c: Cand<N>, into: (Cand<N>) -> Unit) { into(c); c.kids.forEach { all(it, into) } }
        var cur = root
        while (true) {
            val next = cur.kids.firstOrNull { it.anyAction } ?: cur.kids.firstOrNull { it.anyText } ?: cur.kids.firstOrNull() ?: break
            var higher = next.anyAction
            for (k in cur.kids) {
                if (k === next) { higher = false; continue }
                all(k) { if (higher && it.hasText) above += it.node else rest += it.node }
            }
            path += next.node
            cur = next
        }
        return Pick(path, above, rest)
    }
}
