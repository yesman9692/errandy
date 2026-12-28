package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.ScreenBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PM-AC-2·5·15·16: spec-pay-match 3절 글자 대조와 4절 누르기 직전 견주기(순수 함수). */
class PayMatchTest {
    private fun node(t: String, x: Int, y: Int, w: Int = 200, h: Int = 60, win: Int = 7) =
        TextNode(text = t, left = x, top = y, right = x + w, bottom = y + h, windowId = win)
    /** 한 줄에 하나씩. */
    private fun col(vararg t: String) = TextScene(t.mapIndexed { i, s -> node(s, 40, 100 + i * 100) }, windowId = 7)
    private fun matches(screen: String, value: String) = PayMatch.find(col(screen).nodes, value).why == null

    @Test fun `3절의 예가 적힌 대로다`() {
        assertTrue(matches("５,０００원", "5,000원"))
        assertTrue(matches("500달러", "500 달러"))
        assertFalse(matches("1 5,000원", "15,000원"))
        assertFalse(matches("15,000원", "5,000원"))
        assertFalse(matches("-5,000원", "5,000원"))
        assertFalse(matches("\$840", "840"))
        assertFalse(matches("AUD840", "840"))
        assertFalse(matches("5만원", "5"))
        assertFalse(matches("10,000원", "10,000"))
        assertTrue(matches("10,000원을 보내요", "10,000원"))
        assertFalse(matches("10,000원", "10000원"))
        assertTrue(matches("\$500 보내기", "\$500"))
        assertFalse(matches("홍길동", "홍*동"))
        assertTrue(matches("홍*동", "홍*동"))
        // 폰이 막지 못하는 예(8절) - 창의 비교와 테두리로 알아챈다
        assertTrue(matches("1만 5천원", "5천원"))
        assertTrue(matches("홍길동순님께", "홍길동"))
    }

    @Test fun `값 앞뒤에 숫자를 하나씩 붙인 모든 변형은 안 맞는다`() {
        for (v in listOf("500원", "5,000원", "10,000", "\$12.50", "500 달러", "AUD 840", "500$", "¥1,000"))
            for (d in 0..9) {
                assertFalse("$d$v", matches("$d$v", v))
                if (v.last().isDigit()) assertFalse("$v$d", matches("$v$d", v))
            }
    }

    @Test fun `나뉜 두 글은 바로 붙어 있을 때만 잇는다`() {
        fun two(a: String, b: String, gap: Int) = listOf(node(a, 100, 100), node(b, 300 + gap, 100))
        assertNull(PayMatch.find(two("50,000", "원", 10), "50,000원").why)
        assertEquals(PayMatch.NOT_ON_SCREEN, PayMatch.find(two("50,000", "원", 200), "50,000원").why) // 넓은 틈
        assertTrue(PayMatch.find(two("5", "0,000원", 10), "50,000원").why != null) // 이음매 양쪽이 숫자
        assertNull(PayMatch.find(two("50,000", "원", 200), "50,000").why) // 떨어지면 숫자만 적는다
    }

    @Test fun `못 맞춘 까닭은 닫힌 값이다`() {
        assertEquals(PayMatch.MISSING, PayMatch.find(col("5,000원").nodes, null).why)
        assertEquals(PayMatch.MISSING, PayMatch.find(col("5,000원").nodes, "1".repeat(PayMatch.MAX_LEN + 1)).why)
        assertEquals(PayMatch.PART_OF_LONGER, PayMatch.find(col("15,000원").nodes, "5,000원").why)
        assertEquals(PayMatch.NOT_ON_SCREEN, PayMatch.find(col("15,000원").nodes, "7,000원").why)
    }

    @Test fun `PM-AC-16 받는 분이 단추 이름과 같아도 단추 글과는 맞지 않는다`() {
        val scene = col("받는 분", "보내는 금액", "5,000원", "확인")
        val button = scene.nodes.last().let { ScreenBox(it.left, it.top, it.right, it.bottom) }
        assertTrue(PayMatch.check(scene, "5,000원", "확인", button, listOf("확인")).to.why != null)
        assertTrue(PayMatch.check(scene, "5,000원", "확인", null, listOf("확인")).to.why != null)
    }

    @Test fun `다른 창과 안 보이는 글은 보지 않는다`() {
        val scene = TextScene(listOf(node("5,000원", 40, 100, win = 9), node("7,000원", 40, 200).copy(visible = false),
            node("8,000원", 40, 300).copy(hint = true), node("송금", 40, 400)), windowId = 7)
        for (v in listOf("5,000원", "7,000원", "8,000원")) assertTrue(v, PayMatch.check(scene, v, null, null, emptyList()).amount.why != null)
    }





}
