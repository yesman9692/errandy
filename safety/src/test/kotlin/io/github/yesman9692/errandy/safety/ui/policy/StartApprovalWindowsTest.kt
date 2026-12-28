package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.MidCompare
import io.github.yesman9692.errandy.safety.policy.MidReason
import io.github.yesman9692.errandy.safety.policy.PlanEndCause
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

/**
 * 시작 승인 개편 묶음 C(창과 화면): 중간 창 내용 모델([MidCard]), 색(SA-FR-38) (3.7의 요약 줄은 3.13 한 화면으로 바뀌어 없어졌다 — [LevelDraftTest]).
 * 요구사항 번호: SA-FR-30·31·34·38·104 / 완료 기준 SA-AC-20~22·24·44.
 */
class StartApprovalWindowsTest {
    private val langs = listOf("ko" to TestTexts.ko, "en" to TestTexts.en)
    private val claudeWords = listOf("CLAUDE-TITLE", "CLAUDE-STEP", "CLAUDE-WHY")
    private val coupang = PlanItem(PlanItemKind.PAY, "쿠팡이츠", 1, max = krw(30_000))

    private fun prompt(compare: MidCompare, kind: OutKind? = OutKind.PAY, amount: Long? = 41_900, recipient: String? = null) = ApprovalPrompt(
        title = Raw("쿠팡이츠"), summary = Raw("CLAUDE-TITLE"), kind = kind, value = krw(amount), recipient = recipient,
        rule = Raw("CLAUDE-WHY"), extras = listOf(Raw("CLAUDE-STEP")), compare = compare,
    )

    private fun card(reason: MidReason, t: SafetyTexts, biometric: Boolean = false, apply: (MidCompareArgs) -> Unit = {}): MidCard {
        val a = MidCompareArgs().also(apply)
        val c = MidCompare(
            reason, endCause = a.endCause, approved = a.approved, over = krw(a.over), spent = krw(a.spent), usedCount = a.used, nowText = a.nowText,
            approvedCurrency = if (reason == MidReason.CURRENCY_DIFFERS) "KRW" else null,
        )
        return MidCard.from(prompt(c, a.kind, a.amount, a.recipient), biometric, t) ?: error("compare가 있으면 카드가 나와야 한다")
    }

    private class MidCompareArgs {
        var endCause: PlanEndCause? = null
        var approved: List<PlanItem> = emptyList()
        var over: Long? = null; var spent: Long? = null; var used: Int? = null
        var nowText: String? = null
        var kind: OutKind? = OutKind.PAY; var amount: Long? = 41_900; var recipient: String? = null
    }

    /** 이유마다 필요한 값을 채운다. */
    private fun fill(reason: MidReason): (MidCompareArgs) -> Unit = { a ->
        a.approved = listOf(coupang)
        when (reason) {
            MidReason.PLAN_ENDED -> { a.endCause = PlanEndCause.SCREEN_OFF; a.approved = emptyList() }
            MidReason.NO_PLAN -> a.approved = emptyList()
            MidReason.OVER_AMOUNT -> a.over = 11_900
            MidReason.OVER_WITH_SPENT -> { a.over = 5_000; a.spent = 20_000; a.amount = 15_000 }
            MidReason.COUNT_USED -> a.used = 1
            MidReason.AMOUNT_UNREAD -> a.amount = null
            MidReason.TEXT_DIFFERS -> a.nowText = "오늘 8시쯤 도착해요"
            MidReason.RECIPIENT_DIFFERS -> { a.kind = OutKind.SEND; a.amount = null; a.recipient = "다른 방" }
            else -> {}
        }
    }

    // ---------- SA-AC-20: 3.3 표의 16가지 상황 ----------
    private val table: Map<MidReason, Triple<String, String, String>> = mapOf(
        MidReason.PLAN_ENDED to Triple("한 번 더 확인할게요", "맡기신 승인이 끝났어요 · 화면이 꺼지거나 잠겼어요", ""),
        MidReason.NO_PLAN to Triple("계획에 없던 일이에요", "지금 맡기신 승인이 없어요", ""),
        MidReason.APP_DIFFERS to Triple("계획에 없던 일이에요", "승인하신 앱이 아니에요", ""),
        MidReason.KIND_DIFFERS to Triple("계획에 없던 일이에요", "승인하신 일에 없는 동작이에요", ""),
        MidReason.RECIPIENT_DIFFERS to Triple("계획에 없던 일이에요", "승인하신 받는 사람이 아니에요", ""),
        MidReason.RECIPIENT_UNREAD to Triple("계획에 없던 일이에요", "받는 사람 이름이 없어요", ""),
        MidReason.TEXT_DIFFERS to Triple("계획에 없던 일이에요", "보낼 글이 승인하신 글과 달라요", ""),
        MidReason.OVER_AMOUNT to Triple("계획에 없던 일이에요", "승인하신 금액보다 11,900원 많아요", ""),
        MidReason.OVER_WITH_SPENT to Triple("계획에 없던 일이에요", "앞에 쓴 돈과 합치면 승인하신 금액보다 5,000원 많아요", ""),
        MidReason.AMOUNT_UNREAD to Triple("계획에 없던 일이에요", "Claude가 금액을 적지 않았어요. 모르시면 멈춰 주세요", ""),
        MidReason.CURRENCY_DIFFERS to Triple("계획에 없던 일이에요", "승인하신 통화(KRW)와 달라요", ""),
        MidReason.COUNT_USED to Triple("계획에 없던 일이에요", "승인하신 1번을 이미 다 했어요", ""),
        MidReason.PLANNED_MONEY to Triple(TestTexts.ko.get(MidReason.PLANNED_MONEY.titleRes), "", ""),
        MidReason.ALWAYS_ASK to Triple("한 번 더 확인할게요", "이 일은 매번 여쭤요", ""),
    )

    @Test fun `every situation shows the title and guide text of the table in both languages (SA-AC-20)`() {
        assertEquals("표의 상황 수", MidReason.entries.size, table.size)
        for ((reason, exp) in table) {
            val ko = card(reason, TestTexts.ko, apply = fill(reason))
            assertEquals(reason.name, exp.first, ko.title)
            if (exp.second.isNotEmpty()) assertEquals(reason.name, exp.second, ko.body)
            assertEquals("잠깐 확인", ko.chip)
            assertEquals("멈추기", ko.stop)
            assertEquals("승인하신 것", ko.approvedLabel)
            assertEquals("지금 하려는 것", ko.nowLabel)
            // 영어도 비지 않고 한국어 글이 새어 들어가지 않는다
            val en = card(reason, TestTexts.en, apply = fill(reason))
            assertTrue(reason.name, en.title.isNotBlank() && en.body.isNotBlank())
            assertFalse(reason.name, en.allText().any { s -> s.any { it in '가'..'힣' && s != "쿠팡이츠" && !s.contains("쿠팡이츠") && !s.contains("다른 방") && !s.contains("오늘 8시") } })
        }
    }

    // ---------- SA-FR-31: Claude가 쓴 글은 이 창에 없다 ----------
    @Test fun `text written by Claude never appears in the mid window (SA-FR-31)`() {
        for ((_, t) in langs) for (reason in MidReason.entries) {
            val all = card(reason, t, apply = fill(reason)).allText().joinToString("\n")
            for (w in claudeWords) assertFalse("$reason $w", all.contains(w))
        }
    }

    @Test fun `approved box shows end state or none or the approved scope`() {
        assertEquals(listOf("이미 끝났어요"), card(MidReason.PLAN_ENDED, TestTexts.ko, apply = fill(MidReason.PLAN_ENDED)).approvedLines)
        assertEquals(listOf("없어요"), card(MidReason.NO_PLAN, TestTexts.ko, apply = fill(MidReason.NO_PLAN)).approvedLines)
        val kept = card(MidReason.KIND_DIFFERS, TestTexts.ko, apply = fill(MidReason.KIND_DIFFERS)).approvedLines
        assertEquals(listOf("쿠팡이츠 결제 30,000원까지"), kept)
    }

    // ---------- SA-AC-21·22 ----------
    @Test fun `over amount shows the difference and the spent line (SA-AC-21)`() {
        val over = card(MidReason.OVER_AMOUNT, TestTexts.ko, apply = fill(MidReason.OVER_AMOUNT))
        assertEquals("승인하신 금액보다 11,900원 많아요", over.body)
        assertEquals("41,900원", over.nowAmount)
        assertEquals("쿠팡이츠 결제 41,900원", over.nowLines.first())
        val spent = card(MidReason.OVER_WITH_SPENT, TestTexts.ko, apply = fill(MidReason.OVER_WITH_SPENT))
        assertEquals("앞에 쓴 돈과 합치면 승인하신 금액보다 5,000원 많아요", spent.body)
        assertTrue(spent.nowLines.contains("앞에 쓴 돈 20,000원"))
    }

    @Test fun `unread amount carries no digit for this amount or the difference (SA-AC-22)`() {
        for ((_, t) in langs) {
            val c = card(MidReason.AMOUNT_UNREAD, t, apply = fill(MidReason.AMOUNT_UNREAD))
            assertNull(c.nowAmount)
            val shown = (c.nowLines + c.title + c.body).joinToString("\n")
            assertFalse(shown, shown.any { it.isDigit() })
        }
    }

    @Test fun `bank money line says what could not be read`() {
        val c = MidCard.from(prompt(MidCompare(MidReason.PLANNED_MONEY), OutKind.MONEY, null), true, TestTexts.ko)!!
        assertTrue(c.nowLines.contains("금액이 적히지 않았어요"))
        assertTrue(c.nowLines.contains("받는 분을 읽지 못했어요"))
    }

    // ---------- SA-FR-34·104: 허용 단추 글 ----------
    @Test fun `allow button text follows the approval method (SA-FR-30 104)`() {
        assertEquals("확인했어요, 이번만 지문으로 허용", card(MidReason.NO_PLAN, TestTexts.ko, biometric = true, apply = fill(MidReason.NO_PLAN)).allow)
        assertEquals("확인했어요, 이번만 허용", card(MidReason.NO_PLAN, TestTexts.ko, biometric = false, apply = fill(MidReason.NO_PLAN)).allow)
    }

    @Test fun `window without comparison data is not a mid window`() {
        assertNull(MidCard.from(ApprovalPrompt(title = Raw("앱"), summary = Raw("요약")), false, TestTexts.ko))
    }

    // ---------- SA-AC-24: 색 ----------
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }
    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun `mid window colors match the table (SA-FR-38)`() {
        val l = MidColors.LIGHT; val d = MidColors.DARK
        assertEquals(listOf(0xFFFFF1DA, 0xFF1A1233, 0xFF6E5433, 0xFFFFDFAE, 0xFF7A4300, 0xFFFFF8EC, 0xFFE9B65F, 0xFF8A4B00, 0xFF1A1233, 0xFFFFFFFF, 0xFFE0A03C).map { it.toInt() },
            listOf(l.headBg, l.title, l.guide, l.chipBg, l.chipText, l.nowBg, l.nowLine, l.nowAccent, l.stopBg, l.stopText, l.bar))
        assertEquals(listOf(0xFF3A2A1C, 0xFFEEE9FF, 0xFFDCC5A2, 0xFF5C4020, 0xFFFFD08A, 0xFF2C2030, 0xFF9A6E30, 0xFFFFC277, 0xFFEEE9FF, 0xFF120C2B, 0xFFFFB15E).map { it.toInt() },
            listOf(d.headBg, d.title, d.guide, d.chipBg, d.chipText, d.nowBg, d.nowLine, d.nowAccent, d.stopBg, d.stopText, d.bar))
    }

    @Test fun `text on every mid window background has contrast of at least 4_5 to 1 (SA-AC-24)`() {
        for ((name, m, p) in listOf(Triple("light", MidColors.LIGHT, SafetyColors.LIGHT), Triple("dark", MidColors.DARK, SafetyColors.DARK))) {
            val pairs = mapOf(
                "title/head" to (m.title to m.headBg), "guide/head" to (m.guide to m.headBg), "chip" to (m.chipText to m.chipBg),
                "now accent/now" to (m.nowAccent to m.nowBg), "ink/now" to (p.ink to m.nowBg), "stop" to (m.stopText to m.stopBg),
                "ink/bg" to (p.ink to p.bg), "sub/bg" to (p.sub to p.bg), "ink/card" to (p.ink to p.card), "sub/card" to (p.sub to p.card),
            )
            for ((k, v) in pairs) assertTrue("$name $k ${contrast(v.first, v.second)}", contrast(v.first, v.second) >= 4.5)
        }
    }
}
