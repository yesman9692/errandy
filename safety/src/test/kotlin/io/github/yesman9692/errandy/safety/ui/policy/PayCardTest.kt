package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.policy.MoneyAsk
import io.github.yesman9692.errandy.safety.policy.MoneyAskKind
import io.github.yesman9692.errandy.safety.policy.PlanMismatch
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TestTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 돈 승인 창의 글(시안 27 안 A·27b). */
class PayCardTest {
    private val ko = TestTexts.ko

    private fun ask(
        kind: MoneyAskKind = MoneyAskKind.TRANSFER, amount: String? = "50,000원", to: String? = "홍길동", amountFound: Boolean = true, toFound: Boolean = true,
        mismatch: PlanMismatch? = null, limit: Long? = null, plannedTo: String? = null,
        button: String? = null, value: io.github.yesman9692.errandy.contracts.MoneyValue? = null, cap: io.github.yesman9692.errandy.contracts.MoneyValue? = null,
    ) = MoneyAsk(kind, "보기은행", "com.example.bank", amount, to, amountFound = amountFound, toFound = toFound,
        mismatch = mismatch, limit = cap ?: krw(limit), plannedTo = plannedTo, buttonLabel = button, value = value)

    @Test fun `transfer shows the two values as written`() {
        val c = PayCard.from(ask(), ko)
        assertEquals("송금할까요?", c.title); assertEquals("Claude가 적은 값이에요. 앱 화면과 같나요?", c.line)
        assertEquals(listOf("받는 분" to "홍길동", "금액" to "50,000원"), c.rows.map { it.label to it.value })
        assertEquals("지문으로 송금", c.confirm); assertEquals("멈추기", c.stop)
        assertEquals("송금 확인", c.bioTitle); assertEquals("홍길동 · 50,000원", c.bioSubtitle); assertEquals("Errandy가 이어서 눌러요", c.bioDescription)
        assertFalse(c.amber); assertTrue(c.whys.isEmpty())
    }

    /** 5.3 2·시안 29: Claude가 적은 값은 그대로 보이고, 화면에서 못 찾은 값 옆에 "화면에서 못 찾았어요". 호박색이 아니라 보라색 그대로. */
    @Test fun `values not found on screen are kept and marked`() {
        val c = PayCard.from(ask(MoneyAskKind.PAY, "27,900원", "가게", toFound = false), ko)
        assertEquals("결제할까요?", c.title); assertEquals("Claude가 적은 값이에요. 직접 비교해 보세요", c.line)
        assertEquals(listOf(Triple("가게", "가게", true), Triple("금액", "27,900원", false)), c.rows.map { Triple(it.label, it.value, it.notFound) })
        assertEquals("화면에서 못 찾았어요", c.notFoundText); assertEquals("가게 · 27,900원", c.bioSubtitle)
        assertFalse(c.amber)
        val both = PayCard.from(ask(amountFound = false, toFound = false), ko)
        assertEquals(listOf(true, true), both.rows.map { it.notFound }); assertFalse(both.amber)
        assertTrue(PayCard.from(ask(), ko).rows.none { it.notFound })
    }

    /** 화면을 못 읽어도(아무것도 못 찾음) 넘기지 않고 창이 뜬다 — 둘 다 못 찾은 것으로 표시된다. */
    @Test fun `an unreadable screen shows both values as not found`() {
        val c = PayCard.from(ask(amountFound = false, toFound = false, mismatch = PlanMismatch.OTHER_PAYEE, plannedTo = "김보기"), ko)
        assertTrue(c.amber); assertEquals(listOf(true, true), c.rows.map { it.notFound })
    }

    /** 20.1 표시: 자기 통화는 평소 모양, 다른 통화는 코드. 괄호는 글이 완전히 같을 때만 뺀다. 통화가 다르면 늘 코드. */
    @Test fun `compared value is dropped only when identical and another currency is always shown as code`() {
        fun won(v: String) = io.github.yesman9692.errandy.contracts.MoneyValue.parse(v, "KRW")
        fun row(amount: String, v: String, t: io.github.yesman9692.errandy.safety.text.SafetyTexts = ko) =
            PayCard.from(ask(amount = amount, value = won(v)), t).rows.single { it.money }
        assertEquals("29,900원", row("29,900원", "29900").value); assertNull(row("29,900원", "29900").compare)
        assertEquals("29900원 (29,900원)", row("29900원", "29900").value)
        assertEquals("₩29,900", row("₩29,900", "29900", TestTexts.en).value)
        assertEquals("(JPY 5,000)", PayCard.from(ask(amount = "¥5,000", value = io.github.yesman9692.errandy.contracts.MoneyValue.parse("5000", "JPY")), ko).rows.single { it.money }.compare)
        val other = PayCard.from(ask(amount = "50,000원", value = won("50000"), mismatch = PlanMismatch.OTHER_CURRENCY, cap = io.github.yesman9692.errandy.contracts.MoneyValue.parse("50", "AUD")), ko)
        assertEquals("(KRW 50,000)", other.rows.single { it.money }.compare)
        assertEquals(listOf("승인하신 통화(AUD 50)와 달라요"), other.whys)
    }

    @Test fun `each mismatch shows one amber line`() {
        fun why(m: PlanMismatch, limit: Long? = null, to: String? = null) = PayCard.from(ask(mismatch = m, limit = limit, plannedTo = to), ko).also { assertTrue(it.amber) }.whys
        assertEquals(listOf("승인하신 30,000원보다 많아요"), why(PlanMismatch.OVER_LIMIT, limit = 30_000))
        assertEquals(listOf("승인하신 분은 김보기예요"), why(PlanMismatch.OTHER_PAYEE, to = "김보기"))
        assertEquals(listOf("금액 숫자나 통화가 없어서 승인하신 금액과 견줄 수 없어요"), why(PlanMismatch.UNCOUNTABLE))
        assertEquals(listOf("승인하신 분은 김보성이에요"), why(PlanMismatch.OTHER_PAYEE, to = "김보성"))
    }


    @Test fun `no amount yet shows only the button`() {
        val c = PayCard.from(ask(amount = null, to = null, button = "이체"), ko)
        assertEquals("이 단추로 돈이 나갈 수 있어요", c.title); assertEquals("화면에 금액이 없다고 Claude가 알려 줬어요", c.line)
        assertEquals(listOf("누를 단추" to "이체", "금액" to "화면에 없어요"), c.rows.map { it.label to it.value })
        assertEquals("지문으로 누르기", c.confirm); assertEquals("이체", c.bioSubtitle); assertTrue(c.amber)
    }

    @Test fun `every language resolves every state`() {
        for (t in listOf<SafetyTexts>(TestTexts.ko, TestTexts.en)) for (m in PlanMismatch.entries) for (k in MoneyAskKind.entries) {
            PayCard.from(ask(k, mismatch = m, limit = 1000, plannedTo = "Kim"), t)
            PayCard.from(ask(k, amount = null, to = null, mismatch = m), t)
        }
    }
}
