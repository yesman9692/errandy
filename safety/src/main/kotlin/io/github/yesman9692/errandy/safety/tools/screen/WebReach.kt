package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 18절: WebView 아래에서는 바깥 칸이 높이 0이거나 내용보다 작게 알려지기도 한다. 그 안으로 내려가되, 번호·후보가 되는 것은 그 요소 자신의 보임·크기로 정한다.
 * WebView 밖에서는 지금까지처럼 안 보이는 칸에서 멈춘다. 순수 함수 - 시험이 된다.
 */
internal object WebReach {
    /** 안 보이는 칸을 지나 내려가는 한도(한 번 훑을 때). */
    const val MAX_PASSED = 8000
    /**
     * 돈 좌표 누름의 자리 찾기 한도. 지문을 누르는 순간 메인 스레드에서 다시 훑으므로(그동안 [정지]가 안 눌린다)
     * 이보다 큰 화면은 지문 창을 띄우기 전에 거절한다(L-27).
     */
    const val MONEY_MAX_PASSED = 4000
    /** WebView 아래의 깊이 한도(`WindowText`와 같다). 그 밖은 호출하는 쪽의 한도. */
    const val MAX_DEPTH = 60

    fun shown(visible: Boolean, inWeb: Boolean, hasArea: Boolean): Boolean = visible && (!inWeb || hasArea)

    /** 안 보이는 칸을 지나가는 수를 센다. */
    class Passing {
        private var n = 0
        /** 이 칸의 자식으로 내려가도 되나. */
        fun enter(visible: Boolean, inWeb: Boolean): Boolean = visible || (inWeb && n++ < MAX_PASSED)
    }

    /**
     * [root]: 점을 품은 요소의 나무. [passed]: 안 품거나 안 보이는 칸을 지나 만난 누를 수 있는 요소가 있다.
     * [cut]: WebView 아래를 깊이·칸 수 한도 때문에 다 못 봤다 - 위에 무엇이 있는지 모른다.
     */
    class At<N>(
        val root: PointPick.Cand<N>, val inWidget: Boolean, val passed: Boolean, val cut: Boolean,
        /** 진단용 숫자만: 지나간 칸·점을 품은 칸·가장 깊이 내려간 곳·걸린 한도. */
        val tally: String = "",
    )

    /**
     * 자리 확인은 23의 훑기([classic])가 먼저다: 거기서 누를 수 있는 요소가 나오면 그대로 쓴다(눈에 보이는 고정 막대가 밑에 깔린 칸 때문에 막히지 않게).
     * 안 나올 때만 지나가며 훑은 것([through])을 쓴다. [strict](돈)는 늘 지나가서 찾은 후보까지 센다.
     */
    fun <N> choose(
        strict: Boolean, classic: () -> At<N>, through: () -> At<N>, clickable: (N) -> Boolean,
        /** 좌표 누름(x,y)만: 지나가며 찾은 것이 겹쳐 가를 수 없으면 23처럼 판정한다(23에서 되던 자리를 막지 않게). 한도에 걸린 것은 그대로 거절. */
        coordinate: Boolean = false, ambiguous: (At<N>) -> Boolean = { false },
    ): At<N> {
        if (strict) return through()
        fun found(a: At<N>) = PointPick.pick(a.root).path.drop(1).any(clickable)
        val old = classic()
        if (found(old)) return old
        val new = through()
        if (new.cut) return new
        return if (found(new) && !(coordinate && ambiguous(new))) new else old
    }

    /** 어느 것이 위인지 모른다: 한도 때문에 다 못 봤거나, 지나온 요소가 섞였는데 남남인 누를 수 있는 요소가 겹쳤다. */
    fun <N> unsure(
        at: At<N>, clickable: (N) -> Boolean, parent: (N) -> N?,
        /** 돈 누름: 고른 누를 수 있는 요소가 없어도 그 점에 누를 수 있는 것이 있으면 모른다(L-25). */
        strict: Boolean = false,
    ): Boolean {
        if (at.cut) return true
        if (!at.passed) return false
        val pick = PointPick.pick(at.root)
        val best = pick.path.lastOrNull(clickable) ?: return strict && (pick.above + pick.rest).any(clickable)
        return WebTap.otherClickable(pick.path + pick.above + pick.rest, best, clickable, parent)
    }

    /** [boxes]: 고른 요소의 칸에 걸친 남의 칸. [cut]: 한도 때문에 다 못 봤다. */
    class Others(val boxes: List<Box>, val cut: Boolean)

    /**
     * 19절: 나무를 한 번 훑어 [target] 칸에 걸친 남의 칸을 모은다. 남 = [activated]의 조상([ancestors])도 자손도 아닌,
     * 스스로 보이고 크기가 있으며 누를 수 있거나 글·설명이 있는 것(종류로 가르지 않는다), 그리고 그런 것을 담은 칸.
     * 자손은 따로 누를 수 있는 것만 남이다. 누를 수 없고 자식이 있으며 [around](activated의 칸)를 통째로 감싸는 것은
     * 조상 같은 배경이라 뺀다(그 안의 글·단추는 따로 센다).
     * WebView 아래는 안 보이는 칸도 지나간다. 읽지 않는 하위 트리([skip])는 그 칸 전체가 남이다.
     */
    fun <N> others(
        root: N, activated: N, ancestors: Set<N>, target: Box, around: Box, children: (N) -> List<N>, isWeb: (N) -> Boolean,
        visible: (N) -> Boolean, box: (N) -> Box, skip: (N) -> Boolean, clickable: (N) -> Boolean, named: (N) -> Boolean,
        maxDepth: Int, maxNodes: Int = MAX_PASSED,
    ): Others {
        val out = ArrayList<Box>()
        var cut = false
        var seen = 0
        /** 돌려주는 값: 이 아래에 [target]에 걸친 남의 누를 것·글이 있다. */
        fun walk(p: N, depth: Int, inWeb: Boolean, own: Boolean): Boolean {
            val web = inWeb || isWeb(p)
            val kids = children(p)
            if (depth >= (if (web) maxOf(maxDepth, MAX_DEPTH) else maxDepth)) { if (web && kids.isNotEmpty()) cut = true; return false }
            var any = false
            for (c in kids) {
                if (cut) break
                if (web && seen++ >= maxNodes) { cut = true; break }
                val shown = visible(c)
                if (!shown && !web) continue
                val mine = own || c == activated
                val b = if (shown) box(c) else null
                val over = b != null && b.width > 0 && b.height > 0 &&
                    b.left < target.right && target.left < b.right && b.top < target.bottom && target.top < b.bottom
                if (skip(c)) { if (over) { out += b!!; any = true }; continue }
                val other = c != activated && c !in ancestors
                val click = over && other && clickable(c)
                val thing = click || (over && other && !mine && named(c))
                val holds = walk(c, depth + 1, web, mine)
                if (thing || holds) any = true
                if (over && other && !mine) {
                    val background = !click && b!!.left <= around.left && b.top <= around.top && b.right >= around.right && b.bottom >= around.bottom &&
                        children(c).isNotEmpty()
                    if (click || (!background && (thing || holds))) out += b!!
                } else if (click) out += b!!
            }
            return any
        }
        walk(root, 0, false, root == activated)
        return Others(out, cut)
    }

    /** 그 점의 요소 나무. [contains]는 그 요소 자신의 네모, [skip]은 읽지 않는 하위 트리(위젯·타 패키지). */
    fun <N> at(
        root: N, children: (N) -> List<N>, isWeb: (N) -> Boolean, visible: (N) -> Boolean, contains: (N) -> Boolean,
        skip: (N) -> Boolean, drawingOrder: (N) -> Int, actionable: (N) -> Boolean, hasText: (N) -> Boolean,
        maxDepth: Int, maxNodes: Int,
        /** false면 버전 23의 훑기: 안 보이거나 점을 안 품는 칸에서 멈춘다. */
        passThrough: Boolean = true,
        maxPassed: Int = MAX_PASSED,
        /** 웹이 아닌 나무도 깊이·칸 수 한도에 걸리면 [At.cut](24절: 맨 위를 다 못 봤으면 자리를 누르지 않는다). */
        cutAnywhere: Boolean = false,
    ): At<N> {
        var inWidget = false
        var passed = false
        var cut = false
        var seen = 0
        var passCount = 0
        var deepest = 0
        var depthCut = false
        fun cand(n: N, depth: Int, inWeb: Boolean): PointPick.Cand<N> {
            /** [n]의 자식 중 후보(위에 그려진 것이 먼저). 지나가는 칸의 후보는 그 칸의 순서 자리에 놓는다. */
            fun below(p: N, d: Int, web: Boolean): List<PointPick.Cand<N>> {
                val webNow = passThrough && (web || isWeb(p))
                if (d > (if (webNow) maxOf(maxDepth, MAX_DEPTH) else maxDepth)) {
                    if ((webNow || cutAnywhere) && children(p).isNotEmpty()) { cut = true; depthCut = true }
                    return emptyList()
                }
                if (d > deepest) deepest = d
                val items = ArrayList<Pair<N, Boolean>>()
                for (c in children(p)) {
                    val hit = visible(c) && contains(c)
                    if (!hit && !webNow) continue
                    // 점 아래 어느 가지든 위젯이 있으면 위젯 위로 본다(닫힌 쪽)
                    if (skip(c)) { if (hit) inWidget = true; continue }
                    if (hit) { if (seen++ < maxNodes) items += c to true else if (webNow || cutAnywhere) cut = true }
                    else if (passCount++ < maxPassed) items += c to false
                    else cut = true
                }
                return PointPick.topFirst(items) { drawingOrder(it.first) }.flatMap { (c, hit) ->
                    if (hit) listOf(cand(c, d + 1, webNow)) else below(c, d + 1, webNow).also { list -> if (list.any { it.anyAction }) passed = true }
                }
            }
            return PointPick.Cand(n, below(n, depth, inWeb), actionable = depth > 0 && actionable(n), hasText = depth > 0 && hasText(n))
        }
        val tree = cand(root, 0, false)
        return At(tree, inWidget, passed, cut,
            "passed=$passCount hit=$seen depth=$deepest passCut=${passCount > maxPassed} hitCut=${seen > maxNodes} depthCut=$depthCut")
    }
}
