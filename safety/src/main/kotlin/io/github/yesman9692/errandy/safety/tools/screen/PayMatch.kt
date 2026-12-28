package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.ScreenBox
import java.text.Normalizer
import java.util.Locale

/**
 * 돈 승인의 글자 대조(docs/spec-pay-match.md 3절·4절). 폰은 금액을 **해석하지 않는다** - Claude가 적은 글이 지금 화면에 그대로 있는지만 본다.
 * 순수 함수. 앱 이름·통화·낱말 목록이 없다. 값은 메모리에만 있고 응답·기록에 싣지 않는다.
 */
object PayMatch {
    /** 내는 값의 길이 상한(PM-FR-1). */
    const val MAX_LEN = 60

    /** 못 맞춘 까닭(닫힌 값) - Claude에게는 이것만 돌려준다. */
    const val MISSING = "missing"
    const val NOT_ON_SCREEN = "not_on_screen"
    const val PART_OF_LONGER = "part_of_longer_text"

    /** 맞은 곳 하나: [visible] 목록에서의 번호(붙은 두 글이면 둘). */
    class Found(val hits: List<List<Int>>, val why: String?) {
        override fun toString() = "Found(${hits.size}, $why)"
    }

    /** ㉮: 전각 → 반각, 안 보이는 글자 지움, 대소문자 무시. */
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).replace(Regex("\\p{Cf}+"), "").lowercase(Locale.ROOT).trim()

    /** PM-FR-2: 누를 단추가 있는 창에서 지금 눈에 보이는 글. 그림 설명(desc)·입력 칸의 힌트·다른 창은 뺀다. */
    fun visible(scene: TextScene): List<TextNode> = scene.nodes.filter {
        it.visible && !it.hint && it.text.isNotBlank() && (it.windowId == null || scene.windowId == null || it.windowId == scene.windowId)
    }

    private fun joins(c: Char) = c.isLetterOrDigit() || Character.getType(c) == Character.CURRENCY_SYMBOL.toInt()

    /** ㉯: 띄어쓰기는 무시하되 숫자와 숫자 사이의 띄어쓰기는 남긴다. */
    private fun pattern(value: String): Regex {
        val b = StringBuilder()
        var prev: Char? = null
        var space = false
        for (c in value) {
            if (c.isWhitespace()) { space = true; continue }
            prev?.let { p -> b.append(if (p.isDigit() && c.isDigit()) (if (space) "\\s+" else "") else "\\s*") }
            b.append(Regex.escape(c.toString()))
            prev = c
            space = false
        }
        return Regex(b.toString())
    }

    /** ㉰·㉱: [text] 안에 [value]가 더 긴 글의 조각이 아닌 채로 있는가. 둘 다 [norm]을 거친 글. */
    private fun matches(text: String, value: String, re: Regex): Boolean {
        var m = re.find(text)
        while (m != null) {
            val a = m.range.first
            val z = m.range.last + 1
            val before = text.getOrNull(a - 1)
            val after = text.getOrNull(z)
            val headOk = before == null || !(joins(before) || before in ",.+−" || Character.getType(before) == Character.DASH_PUNCTUATION.toInt())
            val tailOk = !value.last().isDigit() || after == null ||
                !(joins(after) || (after in ",." && text.getOrNull(z + 1)?.isDigit() == true))
            if (headOk && tailOk) return true
            m = re.find(text, a + 1)
        }
        return false
    }

    /** ㉲: 같은 줄에서 바로 붙어 있는 두 글인가. 사이가 글자 높이보다 넓으면 잇지 않는다. */
    private fun adjacent(ns: List<TextNode>, i: Int, j: Int): Boolean {
        val a = ns[i]; val b = ns[j]
        val h = minOf(a.bottom - a.top, b.bottom - b.top)
        if (h <= 0 || minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) <= h / 2) return false
        val gap = b.left - a.right
        if (b.left <= a.left || gap > h || gap < -h / 2) return false
        return ns.indices.none { k -> k != i && k != j && ns[k].left >= a.right && ns[k].right <= b.left && minOf(a.bottom, ns[k].bottom) > maxOf(a.top, ns[k].top) }
    }

    /**
     * [raw]가 [ns]의 어디에 있는가. [skip]은 보지 않는 글(받는 분을 찾을 때의 누를 단추).
     */
    fun find(ns: List<TextNode>, raw: String?, skip: (TextNode) -> Boolean = { false }): Found {
        val value = raw?.let { norm(it) }.orEmpty()
        if (value.isEmpty() || value.length > MAX_LEN) return Found(emptyList(), MISSING)
        val re = pattern(value)
        val texts = ns.map { norm(it.text) }
        val hits = ArrayList<List<Int>>()
        for (i in ns.indices) if (!skip(ns[i]) && matches(texts[i], value, re)) hits += listOf(i)
        if (hits.isEmpty()) for (i in ns.indices) for (j in ns.indices) {
            if (i == j || skip(ns[i]) || skip(ns[j]) || !adjacent(ns, i, j)) continue
            val a = texts[i]; val b = texts[j]
            if (a.isEmpty() || b.isEmpty() || (a.last().isDigit() && b.first().isDigit())) continue // 이음매 양쪽이 숫자면 잇지 않는다
            if (matches(a + b, value, re)) hits += listOf(i, j)
        }
        if (hits.isNotEmpty()) return Found(hits, null)
        val bare = value.filterNot { it.isWhitespace() }
        val inside = texts.indices.any { !skip(ns[it]) && texts[it].filterNot { c -> c.isWhitespace() }.contains(bare) }
        return Found(emptyList(), if (inside) PART_OF_LONGER else NOT_ON_SCREEN)
    }

    fun boxes(ns: List<TextNode>, f: Found): List<ScreenBox> = f.hits.map { g ->
        ScreenBox(g.minOf { ns[it].left }, g.minOf { ns[it].top }, g.maxOf { ns[it].right }, g.maxOf { ns[it].bottom })
    }.distinct()

    /** 누를 단추의 글인가: 단추 네모를 알면 그 안의 글, 모르면 단추 이름과 같은 글. */
    fun isButton(box: ScreenBox?, names: List<String>): (TextNode) -> Boolean {
        val set = names.map { norm(it) }.toSet()
        return { n -> if (box != null) n.left >= box.left && n.top >= box.top && n.right <= box.right && n.bottom <= box.bottom else norm(n.text) in set }
    }

    /** 한 누르기의 대조 결과. 정책은 [amount]·[to]의 까닭만 보고, 창은 네모를, . */
    class Check(val amountText: String?, val toText: String?, val amount: Found, val to: Found, val amountBoxes: List<ScreenBox>, val toBoxes: List<ScreenBox>, val screenKey: Int) {
        override fun toString() = "Check(amount=$amount, to=$to)"
    }

    fun check(scene: TextScene, amount: String?, to: String?, buttonBox: ScreenBox?, buttonNames: List<String>): Check {
        val ns = visible(scene)
        val a = find(ns, amount)
        val t = find(ns, to, isButton(buttonBox, buttonNames))
        return Check(amount?.trim(), to?.trim(), a, t, boxes(ns, a), boxes(ns, t), ns.map { norm(it.text) }.sorted().hashCode())
    }
}
