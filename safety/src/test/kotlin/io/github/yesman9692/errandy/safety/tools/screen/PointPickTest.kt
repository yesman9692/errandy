package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointPickTest {
    private fun n(name: String, vararg kids: PointPick.Cand<String>, click: Boolean = false, text: Boolean = false) =
        PointPick.Cand(name, kids.toList(), click, text)

    private val button = n("button", n("송금하기", text = true), click = true)

    /** kids는 위에 그려진 것이 먼저. */
    @Test fun `빈 덮개가 위에 있어도 단추를 찾는다`() {
        val p = PointPick.pick(n("root", n("cover", n("empty")), n("box", button)))
        assertEquals(listOf("root", "box", "button", "송금하기"), p.path)
    }

    @Test fun `빈 덮개가 아래에 있어도 같다`() {
        assertEquals("button", PointPick.pick(n("root", n("box", button), n("cover"))).path[2])
    }

    @Test fun `진짜 단추 둘이 겹치면 위의 것, 아래 것은 나머지에 남는다`() {
        val p = PointPick.pick(n("root", n("top", click = true, text = true), n("under", click = true, text = true)))
        assertEquals("top", p.path.last())
        assertEquals(listOf("under"), p.rest)
        assertTrue(p.above.isEmpty())
    }

    @Test fun `누를 수 있는 것 위에 그린 글은 그 단추의 이름이 된다`() {
        val p = PointPick.pick(n("root", n("label", text = true), n("background", click = true)))
        assertEquals("background", p.path.last())
        assertEquals(listOf("label"), p.above)
    }

    @Test fun `누를 것이 없으면 글 있는 가지, 그것도 없으면 맨 위`() {
        assertEquals("t", PointPick.pick(n("root", n("empty"), n("box", n("t", text = true)))).path.last())
        assertEquals("a", PointPick.pick(n("root", n("a"), n("b"))).path.last())
    }

    @Test fun `그리기 순서가 클수록 위, 같으면 목록 뒤가 위`() {
        assertEquals(listOf("b", "c", "a"), PointPick.topFirst(listOf("a" to 1, "b" to 3, "c" to 2)) { it.second }.map { it.first })
        assertEquals(listOf("c", "b", "a"), PointPick.topFirst(listOf("a", "b", "c")) { 0 })
    }

}
