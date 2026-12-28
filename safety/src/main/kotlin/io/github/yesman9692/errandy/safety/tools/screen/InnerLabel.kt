package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 누르는 요소(자기 글이 없는 목록 줄·단추)의 이름을 안쪽 자식 글로 모으는 규칙(순수 — 시험이 된다).
 * 검수 M-3: 줄 안의 가린 글(own_masked)은 누르는 줄의 이름에 섞여 비서에게 새면 안 된다 — 가린 자식은 글을 읽지 않고
 * "(가린 줄)"만 넣으며 그 아래로 내려가지도 않는다. 다른 규칙(보이는 것만·4단계 깊이·4조각까지·위젯 하위 트리 제외)은 그대로.
 */
object InnerLabel {
    const val MAX_DEPTH = 4
    const val MAX_PARTS = 4

    /** 노드 종류에 매이지 않는 트리 보기(안드로이드는 접근성 노드, 시험은 가짜 트리). */
    interface Tree<N> {
        fun count(n: N): Int
        fun child(n: N, i: Int): N?
        fun visible(n: N): Boolean
        /** 부모 [parent] 아래 [child]의 하위 트리를 글 모으기에서 뺄지(위젯 호스트·다른 패키지). */
        fun skip(parent: N, child: N): Boolean
        fun text(n: N): String
        /** 이 노드 자신이 가린 줄 표식(own_masked)을 달았나. */
        fun masked(n: N): Boolean
    }

    /**
     * 19절: Claude에게 주는 목록에서만 쓰는 조각. 따로 누를 수 있는 자식([separate])의 글은 그 자식의 이름이므로 뺀다.
     * 빈 목록이면 부르는 쪽이 지금까지의 이름을 쓴다. 승인·돈 대조에는 쓰지 않는다.
     */
    fun <N> listParts(tree: Tree<N>, n: N, separate: (N) -> Boolean): List<String> {
        val own = object : Tree<N> by tree {
            override fun skip(parent: N, child: N) = tree.skip(parent, child) || separate(child)
        }
        return ArrayList<String>(MAX_PARTS).also { collect(own, n, 0, it, null) }
    }

    /** [separate]인 자식 아래(깊이 [MAX_DEPTH]까지)의 요소를 [found]에 넘긴다. 가린 줄은 건드리지 않는다. */
    fun <N> belowSeparate(tree: Tree<N>, n: N, separate: (N) -> Boolean, found: (N) -> Unit, depth: Int = 0, inside: Boolean = false) {
        if (depth > MAX_DEPTH) return
        for (i in 0 until tree.count(n)) {
            val c = tree.child(n, i) ?: continue
            if (tree.masked(c)) continue
            if (inside) found(c)
            belowSeparate(tree, c, separate, found, depth + 1, inside || separate(c))
        }
    }

    fun <N> collect(tree: Tree<N>, n: N, depth: Int, out: MutableList<String>, consumed: MutableSet<N>?) {
        if (depth > MAX_DEPTH || out.size >= MAX_PARTS) return
        for (i in 0 until tree.count(n)) {
            val c = tree.child(n, i) ?: continue
            if (!tree.visible(c)) continue
            if (tree.skip(n, c)) continue
            if (tree.masked(c)) { // 가린 줄: 글은 읽지 않는다(아래 자식도 같은 줄이라 내려가지 않는다). 따로 한 번 더 나오지 않게 먹은 것으로 표시
                if (OwnUi.MASKED_TEXT !in out) out += OwnUi.MASKED_TEXT
                consumed?.add(c)
                if (out.size >= MAX_PARTS) return
                continue
            }
            val t = tree.text(c)
            if (t.isNotEmpty()) { out += t; consumed?.add(c) }
            collect(tree, c, depth + 1, out, consumed)
            if (out.size >= MAX_PARTS) return
        }
    }
}
