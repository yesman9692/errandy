package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 24절: 웹이 아닌 화면은 "그 점에서 맨 위에 있는 것이 고른 요소인가"로 정한다. 가짜 나무의 점은 늘 (540, 1900). */
class NativeTopTest {
    private class N(val name: String, val top: Int = 0, val bottom: Int = 2340, val click: Boolean = false, val order: Int = 0) {
        var parent: N? = null
        val kids = ArrayList<N>()
        operator fun invoke(vararg c: N): N { c.forEach { it.parent = this; kids += it }; return this }
    }

    private fun onTop(root: N, chosen: N, maxDepth: Int = 40): Boolean {
        val at = WebReach.at(
            root, { it.kids }, { false }, { true }, { 1900 >= it.top && 1900 < it.bottom }, { false }, { it.order }, { it.click }, { false },
            maxDepth, 400, passThrough = false, cutAnywhere = true,
        )
        val target = PointPick.pick(at.root).path.lastOrNull { it.click }
        val unsure = WebReach.unsure(at, { it.click }, { it.parent })
        return WebTap.onTop(unsure, at.cut, target, chosen) { false }
    }

    private fun button() = N("button", 1850, 1950, click = true)
    private fun sheet(button: N, order: Int = 0) = N("sheet", 1500, 2340, order = order)(button)

    @Test fun `바깥 덮개가 앞 형제, 뒤 형제(그리기 순서는 아래), 부모여도 시트의 단추는 맨 위다`() {
        val a = button(); assertTrue(onTop(N("window")(N("scrim", click = true, order = 1), sheet(a, 2)), a))
        val b = button(); assertTrue(onTop(N("window")(sheet(b, 2), N("scrim", click = true, order = 1)), b))
        val c = button(); assertTrue(onTop(N("window")(N("scrim", click = true)(sheet(c))), c))
    }

    @Test fun `뒤 목록이 남아 있어도 위의 단추는 맨 위다`() {
        val a = button()
        val list = N("list")(N("row1", 1800, 1920, click = true), N("row2", 1880, 2000, click = true))
        assertTrue(onTop(N("window")(list, sheet(a)), a))
    }

    @Test fun `drawingOrder가 모두 0이면 뒤 자식이 위다`() {
        val a = button()
        assertTrue(onTop(N("window")(N("scrim", click = true), sheet(a)), a))
        val b = button()
        assertFalse("덮개가 뒤에 있으면 덮개가 위", onTop(N("window")(sheet(b), N("scrim", click = true)), b))
    }

    @Test fun `진짜 위에 있는 덮개와 줄 안의 작은 단추는 번호로 간다`() {
        val a = button()
        assertFalse(onTop(N("window")(sheet(a, 1), N("cover", 1800, 2000, click = true, order = 2)), a))
        val small = N("small", 1880, 1920, click = true)
        val row = N("row", 1850, 1950, click = true)(small)
        assertFalse(onTop(N("window")(row), row))
    }

    @Test fun `깊이 한도에 걸려 다 못 봤으면 번호로 간다`() {
        val a = button()
        val deep = N("window")(N("x")(N("y")(a(N("label", 1850, 1950)))))
        assertTrue(onTop(deep, a))
        assertFalse(onTop(deep, a, maxDepth = 2))
    }
}
