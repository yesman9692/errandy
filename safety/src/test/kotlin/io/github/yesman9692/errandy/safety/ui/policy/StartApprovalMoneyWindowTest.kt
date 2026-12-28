package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.MidCompare
import io.github.yesman9692.errandy.safety.policy.MidReason
import io.github.yesman9692.errandy.safety.policy.PlanItem
import io.github.yesman9692.errandy.safety.policy.PlanItemKind
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.OutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 결제·송금 창(시안 21 ③·22 ①)과 [화면 보기](22 ②③)의 순수 모델 — SA-FR-25~29. */
class StartApprovalMoneyWindowTest {
    private val ko = TestTexts.ko
    private val langs = listOf<Pair<String, SafetyTexts>>("ko" to TestTexts.ko, "en" to TestTexts.en)

    private fun planned(kind: OutKind, amount: Long?, payee: String? = null) = ApprovalPrompt(
        title = Raw(if (kind == OutKind.MONEY) "보기은행" else "쿠팡이츠"), summary = Raw("CLAUDE-TITLE"), kind = kind, value = krw(amount), guardRecipient = payee,
        rule = Raw("CLAUDE-WHY"), extras = listOf(Raw("CLAUDE-STEP")), compare = MidCompare(MidReason.PLANNED_MONEY, cap = krw(30_000)),
    )

    @Test fun `planned payment shows the read amount the limit and a fingerprint pay button (SA-FR-25 26 27)`() {
        val c = MoneyCard.from(planned(OutKind.PAY, 27_900), ko)!!
        assertEquals("마지막 확인", c.chip); assertEquals("결제할까요?", c.title)
        assertEquals("승인하신 금액 안이에요. 돈이 나가기 전에 지문으로 확인해요", c.body)
        assertEquals("쿠팡이츠", c.appName); assertEquals("27,900원", c.amountText); assertEquals("27,900", c.amountNumber)
        assertEquals("승인하신 한도 30,000원까지", c.capText)
        assertEquals("멈추기", c.stop); assertEquals("지문으로 결제", c.confirm)
        assertFalse(c.isTransfer); assertNull(c.payee)
    }

    @Test fun `transfer adds the payee read by the phone and says transfer`() {
        val c = MoneyCard.from(planned(OutKind.MONEY, 20_000, "김보기"), ko)!!
        assertEquals("송금할까요?", c.title); assertEquals("지문으로 송금", c.confirm)
        assertEquals("받는 분", c.payeeLabel); assertEquals("김보기", c.payee); assertEquals("20,000원", c.amountText)
    }

    @Test fun `texts written by Claude never appear in the money window (SA-FR-27)`() {
        for ((_, t) in langs) for (k in listOf(OutKind.PAY, OutKind.MONEY)) {
            val all = MoneyCard.from(planned(k, 20_000, "김보기"), t)!!.allText().joinToString("\n")
            for (w in listOf("CLAUDE-TITLE", "CLAUDE-WHY", "CLAUDE-STEP")) assertFalse(w, all.contains(w))
            assertTrue(all.isNotBlank())
        }
    }

    @Test fun `only planned money makes a money window - every other situation stays an amber window (SA-FR-28)`() {
        for (r in MidReason.entries.filter { it != MidReason.PLANNED_MONEY }) {
            val p = ApprovalPrompt(title = Raw("쿠팡이츠"), summary = Raw(""), kind = OutKind.PAY, value = krw(41_900), compare = MidCompare(r, over = krw(1), spent = krw(1), usedCount = 1, endCause = io.github.yesman9692.errandy.safety.policy.PlanEndCause.IDLE))
            assertNull(r.name, MoneyCard.from(p, ko))
        }
        assertNull(MoneyCard.from(ApprovalPrompt(title = Raw("앱"), summary = Raw("")), ko))
    }

    @Test fun `unread amount carries no digit - the money window is never built for it`() {
        val c = MoneyCard.from(planned(OutKind.PAY, null), ko)!!
        assertEquals("금액이 적히지 않았어요", c.amountText); assertNull(c.amountNumber)
    }

    // ---------- [화면 보기](SA-FR-29) ----------
    private fun mid(reason: MidReason, kind: OutKind, amount: Long?) = MidCard.from(
        ApprovalPrompt(title = Raw("쿠팡이츠"), summary = Raw(""), kind = kind, value = krw(amount), compare = MidCompare(
            reason, approved = listOf(PlanItem(PlanItemKind.PAY, "쿠팡이츠", 1, max = krw(30_000))),
            over = krw(11_900), spent = krw(1), usedCount = 1, endCause = io.github.yesman9692.errandy.safety.policy.PlanEndCause.IDLE, approvedCurrency = "KRW",
        )), true, ko,
    )!!

    @Test fun `see screen button only when the amount or the chat name was not read (SA-FR-29)`() {
        assertEquals(SeeScreen.TOP, mid(MidReason.AMOUNT_UNREAD, OutKind.PAY, null).seeScreen) // 금액을 못 읽었으면 띠는 위
        assertEquals(SeeScreen.BOTTOM, mid(MidReason.RECIPIENT_UNREAD, OutKind.SEND, null).seeScreen) // 대화방만 못 읽었으면 아래
        assertNull("받는 분을 못 읽은 송금은 창 대신 넘기므로 단추도 없다", mid(MidReason.RECIPIENT_UNREAD, OutKind.MONEY, null).seeScreen)
        for (r in MidReason.entries.filter { it != MidReason.AMOUNT_UNREAD && it != MidReason.RECIPIENT_UNREAD }) assertNull(r.name, mid(r, OutKind.PAY, 41_900).seeScreen)
    }

    @Test fun `unread amount line is emphasized and shows no number for this amount`() {
        val c = mid(MidReason.AMOUNT_UNREAD, OutKind.PAY, null)
        assertEquals(1, c.emphasizeLine); assertEquals("금액이 적히지 않았어요", c.nowLines[1])
        assertNull(mid(MidReason.NO_PLAN, OutKind.PAY, 41_900).emphasizeLine)
    }

    // ---------- 색 ----------
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }
    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun `money window head and strip text has contrast of at least 4_5 to 1`() {
        for ((name, m) in listOf("light" to MoneyColors.LIGHT, "dark" to MoneyColors.DARK)) {
            for ((k, pair) in mapOf("head title" to (m.headText to m.headBg), "head sub" to (m.headSub to m.headBg), "chip" to (m.headText to m.chipBg), "strip" to (m.stripText to m.stripBg)))
                assertTrue("$name $k ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5)
        }
    }
}
