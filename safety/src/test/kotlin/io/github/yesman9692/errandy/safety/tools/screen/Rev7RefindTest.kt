package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.21 B2: 낡은 요소를 같은 요소로 다시 잡는 규칙 */
class Rev7RefindTest {
    private fun f(id: String = "", cls: String = "android.widget.EditText", text: String = "", l: Int = 0, t: Int = 0, r: Int = 100, b: Int = 50, ed: Boolean = true) =
        NodeFacts(id, cls, text, l, t, r, b, ed)

    @Test fun editableSameIdSamePlaceIsSame() {
        assertTrue(Refind.same(f(id = "a:id/q", text = "검색"), f(id = "a:id/q", text = "")))
    }

    @Test fun editableDifferentIdIsNotSame() {
        assertFalse(Refind.same(f(id = "a:id/q"), f(id = "a:id/other")))
    }

    @Test fun farAwayIsNotSame() {
        assertFalse(Refind.same(f(id = "a:id/q"), f(id = "a:id/q", l = 500, r = 600)))
    }

    @Test fun unnamedNodeIsNeverRefoundByPositionAlone() {
        val b = f(cls = "android.widget.Button", ed = false)
        assertFalse(Refind.same(b, b.copy()))
    }

    @Test fun buttonNeedsSameText() {
        val b = f(cls = "android.widget.Button", text = "확인", ed = false)
        assertTrue(Refind.same(b, b.copy()))
        assertFalse(Refind.same(b, b.copy(text = "취소")))
    }

    @Test fun ambiguousIsNull() {
        val b = f(id = "a:id/q")
        assertNull(Refind.unique(b, listOf(b.copy(), b.copy())))
        assertEquals(1, Refind.unique(b, listOf(f(id = "x"), b.copy())))
    }
}

class Rev7SelectorTest {
    private fun n(i: Int, t: String, click: Boolean = true) = ScreenNode(i, "button", t, click, false, false, false, false, null, true)

    @Test fun oneHit() { assertEquals(SelectorResult.One(2), Selector.pick(listOf(n(1, "취소"), n(2, "확인")), "확인", false)) }
    @Test fun notFound() { assertEquals(SelectorResult.NotFound, Selector.pick(listOf(n(1, "취소")), "확인", false)) }
    @Test fun ambiguousListsCandidates() {
        val r = Selector.pick(listOf(n(1, "보내기 전"), n(2, "보내기 후")), "보내기", false)
        assertTrue(r is SelectorResult.Ambiguous && r.candidates.size == 2)
    }
    @Test fun exactWinsAmongSubstrings() { assertEquals(SelectorResult.One(2), Selector.pick(listOf(n(1, "확인 후"), n(2, "확인")), "확인", false)) }
    @Test fun exactFlag() { assertEquals(SelectorResult.NotFound, Selector.pick(listOf(n(1, "확인 후")), "확인", true)) }
    @Test fun hintIsInLine() {
        val line = ScreenTextFormatter.line(ScreenNode(3, "imagebutton", "", true, false, false, false, false, null, true, PositionHint.of(900, 100, 996, 196, "a.b:id/send")))
        assertTrue(line, line.contains("pos(948,148) 96x96 id=send"))
    }
}
