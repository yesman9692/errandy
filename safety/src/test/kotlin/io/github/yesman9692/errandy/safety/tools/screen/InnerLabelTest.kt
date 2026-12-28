package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 검수 재심사 1 M-3: 누르는 줄(자기 글 없음) 아래 가린 글이 줄 이름에 섞여 비서에게 가지 않는다 — 접근성 노드 없이 가짜 트리로 읽기를 흉내 낸다. */
class InnerLabelTest {
    private class F(val text: String = "", val masked: Boolean = false, val visible: Boolean = true, val skip: Boolean = false, vararg kids: F) { val children = kids.toList() }

    private val tree = object : InnerLabel.Tree<F> {
        override fun count(n: F) = n.children.size
        override fun child(n: F, i: Int): F? = n.children[i]
        override fun visible(n: F) = n.visible
        override fun skip(parent: F, child: F) = child.skip
        override fun text(n: F) = n.text
        override fun masked(n: F) = n.masked
    }

    private fun label(root: F, consumed: MutableSet<F>? = null): String {
        val parts = ArrayList<String>(); InnerLabel.collect(tree, root, 0, parts, consumed); return parts.joinToString(" / ")
    }

    /** 보안 설정의 "Claude가 다룰 앱" 줄 = 누르는 LinearLayout > 세로 LinearLayout > [첫 줄 글, 가린 둘째 줄 글]. */
    private fun appsRow(second: String = "12개 허용 · 금융 앱 3개 가려 둠") =
        F("", false, true, false, F("", false, true, false, F("Claude가 다룰 앱"), F(second, masked = true)))

    @Test fun `가린 둘째 줄의 글은 누르는 줄의 이름에 나오지 않는다 - 금융 앱 개수가 새지 않는다`() {
        val name = label(appsRow())
        assertEquals("Claude가 다룰 앱 / ${OwnUi.MASKED_TEXT}", name)
        assertFalse(name.contains("금융")); assertFalse(name.contains("3개")); assertFalse(name.contains("허용"))
    }

    @Test fun `가린 자식은 먹은 것으로 표시돼 따로 한 번 더 나오지 않는다`() {
        val row = appsRow(); val consumed = HashSet<F>()
        label(row, consumed)
        val masked = row.children[0].children[1]
        assertTrue(masked in consumed)
    }

    @Test fun `가린 줄 아래 더 깊은 글도 읽지 않는다`() {
        val deep = F("", false, true, false, F("제목"), F("", masked = true, kids = arrayOf(F("은행앱 이름"), F("", false, true, false, F("더 깊은 글")))))
        val name = label(deep)
        assertEquals("제목 / ${OwnUi.MASKED_TEXT}", name)
        assertFalse(name.contains("은행앱")); assertFalse(name.contains("깊은"))
    }

    @Test fun `가린 줄이 여럿이어도 표시는 한 번`() {
        val r = F("", false, true, false, F("a", masked = true), F("b", masked = true), F("c"))
        assertEquals("${OwnUi.MASKED_TEXT} / c", label(r))
    }

    @Test fun `가리지 않은 줄은 예전처럼 안쪽 글을 이어 붙인다 - 4조각까지`() {
        val r = F("", false, true, false, F("하나"), F("", false, true, false, F("둘"), F("셋")), F("넷"), F("다섯"))
        assertEquals("하나 / 둘 / 셋 / 넷", label(r))
    }

    @Test fun `안 보이는 노드와 건너뛸 하위 트리는 예전처럼 뺀다`() {
        val r = F("", false, true, false, F("숨김", visible = false), F("위젯", skip = true), F("보임"))
        assertEquals("보임", label(r))
    }

    @Test fun `거부 이유 글은 둘째 줄에도 맞는 말이다`() {
        assertTrue(OwnUi.MASKED_REASON.startsWith("Masked lines"))
    }
}
