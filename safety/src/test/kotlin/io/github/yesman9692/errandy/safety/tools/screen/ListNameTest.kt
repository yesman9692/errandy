package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** 19절: 목록 줄의 이름은 따로 누를 수 있는 자식의 글을 빼고 짓는다. */
class ListNameTest {
    private class N(val text: String = "", val click: Boolean = false, val kids: List<N> = emptyList())

    private val tree = object : InnerLabel.Tree<N> {
        override fun count(n: N) = n.kids.size
        override fun child(n: N, i: Int) = n.kids[i]
        override fun visible(n: N) = true
        override fun skip(parent: N, child: N) = false
        override fun text(n: N) = n.text
        override fun masked(n: N) = false
    }

    private fun parts(n: N) = InnerLabel.listParts(tree, n) { it.click }

    @Test fun `a separately tappable child does not name the row`() {
        val row = N(click = true, kids = listOf(N("watch Camera", click = true), N("Camera"), N("$10")))
        assertEquals(listOf("Camera", "$10"), parts(row))
    }

    @Test fun `the skipped child does not use up the four parts`() {
        val heart = N(click = true, kids = listOf(N("a"), N("b"), N("c"), N("d")))
        assertEquals(listOf("title", "price"), parts(N(click = true, kids = listOf(heart, N("title"), N("price")))))
    }

    @Test fun `a nameless coordination row is not named by its heart`() {
        val row = N(click = true, kids = listOf(N("좋아요", click = true), N("무신사 코디"), N("33"), N("6")))
        assertEquals(listOf("무신사 코디", "33", "6"), parts(row))
    }

    @Test fun `text under the skipped child is still listed on its own`() {
        val badge = N("2 left")
        val plain = N("title")
        val row = N(click = true, kids = listOf(N("Save", click = true, kids = listOf(badge)), plain))
        val found = ArrayList<N>()
        InnerLabel.belowSeparate(tree, row, { it.click }, { found += it })
        assertEquals(listOf(badge), found)
    }

    @Test fun `nothing left means the caller keeps the old name`() {
        assertEquals(emptyList<String>(), parts(N(click = true, kids = listOf(N("Buy", click = true)))))
    }
}
