package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.contracts.DenyReasons
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.PromptLines
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 승인 창 모델: 기존 정보를 빠짐없이 보이고(숨김 없음), 요약 줄로 위험 배지를 속일 수 없다. */
class PromptCardTest {
    private val ko = TestTexts.ko
    private fun raw(s: String) = io.github.yesman9692.errandy.safety.text.Raw(s)
    private val send = ApprovalPrompt(raw("카카오톡"), "com.kakao.talk", raw("'전송' 단추 누르기"), OutKind.SEND, recipient = "가족", content = "오늘 7시쯤 도착해요. 저녁 먼저 드세요", rule = raw("글자 입력 뒤 같은 앱의 클릭"))
    private val pay = ApprovalPrompt(raw("쿠팡이츠"), "com.coupang.mobile.eats", raw("'29,900원 결제하기' 단추 누르기"), OutKind.PAY, value = krw(29_900L))

    @Test fun sendCardKeepsEveryField() {
        val c = PromptCard.from(send, ko)
        assertEquals("카카오톡", c.appName); assertEquals("com.kakao.talk", c.packageName)
        assertEquals("'전송' 단추 누르기", c.summary)
        assertEquals(OutKind.SEND, c.kind); assertEquals(RiskTier.MID, c.tier)
        assertEquals("가족", c.recipient); assertEquals("오늘 7시쯤 도착해요. 저녁 먼저 드세요", c.content)
        assertEquals("글자 입력 뒤 같은 앱의 클릭", c.rule); assertFalse(c.recipientUnread); assertTrue(c.extras.isEmpty())
        // 옛 한 덩어리 글(평문 변환)은 작업 전과 같은 줄 모양이다
        assertEquals("카카오톡\n패키지: com.kakao.talk\n'전송' 단추 누르기\n[보내기]\n받는 사람(Claude가 적음): 가족\n내용: 오늘 7시쯤 도착해요. 저녁 먼저 드세요\n(글자 입력 뒤 같은 앱의 클릭)", send.plainText(ko))
    }

    @Test fun payCardIsHighWithAmount() {
        val c = PromptCard.from(pay, ko)
        assertEquals(OutKind.PAY, c.kind); assertEquals(RiskTier.HIGH, c.tier); assertEquals("29,900원", c.amountText); assertFalse(c.amountUnread)
        assertEquals("쿠팡이츠\n패키지: com.coupang.mobile.eats\n'29,900원 결제하기' 단추 누르기\n[결제·주문 · 29,900원]", pay.plainText(ko))
        assertEquals("[Payment or order · ₩29,900]", pay.plainText(TestTexts.en).lines().last())
    }

    @Test fun unreadAmountAndRecipientGetWarnings() {
        val c = PromptCard.from(ApprovalPrompt(raw("쿠팡이츠"), "a.b", raw("결제하기"), OutKind.PAY), ko)
        assertTrue(c.amountUnread); assertNull(c.amountText)
        val s = PromptCard.from(ApprovalPrompt(raw("텔레그램"), "org.telegram.messenger", raw("이름 없는 단추 누르기"), OutKind.SEND, recipientUnread = true, outOfPlan = raw("계획의 받는 사람과 다름")), ko)
        assertTrue(s.recipientUnread); assertNull(s.recipient); assertEquals("계획의 받는 사람과 다름", s.outOfPlan)
        assertEquals("텔레그램\n패키지: org.telegram.messenger\n이름 없는 단추 누르기\n[보내기]\n${PromptLines.recipientUnreadText(ko)}\n작업 승인 범위 밖: 계획의 받는 사람과 다름", ApprovalPrompt(raw("텔레그램"), "org.telegram.messenger", raw("이름 없는 단추 누르기"), OutKind.SEND, recipientUnread = true, outOfPlan = raw("계획의 받는 사람과 다름")).plainText(ko))
    }

    @Test fun summaryShapedLikeAKindLineCannotDowngradeThePayment() {
        // 화면·Claude가 쓴 요약이 "[보내기]" 꼴이어도 종류는 엔진이 칸으로 넣은 값뿐이다(T-3)
        val c = PromptCard.from(ApprovalPrompt(raw("쿠팡이츠"), "a.b", raw("[보내기]"), OutKind.PAY, value = krw(29_900L)), ko)
        assertEquals(OutKind.PAY, c.kind); assertEquals(RiskTier.HIGH, c.tier); assertEquals("[보내기]", c.summary)
        val onlySpoof = PromptCard.from(ApprovalPrompt(raw("쿠팡이츠"), "a.b", raw("[보내기]")), ko)
        assertNull("요약 줄은 종류가 아니다", onlySpoof.kind); assertEquals("[보내기]", onlySpoof.summary)
    }

    @Test fun everyFieldOfAnyPromptIsShownSomewhere() {
        val prompts = listOf(send, pay, ApprovalPrompt(raw("현재 화면"), null, raw("확인 누르기")),
            ApprovalPrompt(raw("A"), "x", raw("요약"), OutKind.DELETE, content = "안녕", rule = raw("규칙"), outOfPlan = raw("y"), extras = listOf(raw("이상한 줄"), raw("(규칙 둘)"), raw("패키지: 또"))),
            ApprovalPrompt(raw("A"), null, raw("요약"), recipient = "가", extras = listOf(raw("받는 사람(Claude가 적음): 나"))))
        for (p in prompts) {
            val c = PromptCard.from(p, ko); val shown = c.allText(ko).joinToString("\n")
            val values = listOfNotNull(p.title.resolve(ko), p.packageName, p.summary.resolve(ko), p.recipient, p.content, p.rule?.resolve(ko), p.outOfPlan?.resolve(ko)) + p.extras.map { it.resolve(ko) }
            for (v in values) assertTrue("'$v' 가 승인 창에서 사라짐 — ${p.plainText(ko)}", shown.contains(v))
        }
    }

    @Test fun cardsFromTheRealEngineKeepRecipientContentAndRule() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "'전송' 단추 누르기", OutKind.SEND, null, "가족"))
        e.send("phone_tap")
        val c = PromptCard.from(e.presenter.lastStruct!!, ko)
        assertEquals(OutKind.SEND, c.kind); assertEquals("가족", c.recipient)
        val pay = Env()
        pay.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.coupang.eats", "'29,900원 결제하기' 단추 누르기", OutKind.PAY, krw(29_900L)))
        pay.send("phone_tap")
        val p = PromptCard.from(pay.presenter.lastStruct!!, ko)
        assertEquals(OutKind.PAY, p.kind); assertEquals("29,900원", p.amountText); assertTrue(pay.presenter.lastBio)
    }

    @Test fun reasonChipsFollowTheContextAndAreClosedList() {
        val send = ApprovalReasons.choices(ko, PromptCard.from(send, ko)).map { it.code }
        assertEquals(listOf(DenyReasons.WRONG_RECIPIENT, DenyReasons.NOT_NOW, DenyReasons.OTHER_WAY), send)
        val pay = ApprovalReasons.choices(ko, PromptCard.from(pay, ko)).map { it.code }
        assertEquals(listOf(DenyReasons.AMOUNT_TOO_HIGH, DenyReasons.NOT_NOW, DenyReasons.OTHER_WAY), pay)
        for (code in send + pay) assertTrue(code in DenyReasons.ALL)
        assertEquals(setOf("받는 사람이 다름", "금액이 큼", "지금은 안 함", "다른 방법으로"), DenyReasons.ALL.map { ApprovalReasons.label(ko, it)!! }.toSet())
    }

    @Test fun riskTiersMatchTheDesign() {
        for (k in listOf(OutKind.PAY, OutKind.MONEY, OutKind.INSTALL, OutKind.CALL, OutKind.ACCOUNT)) assertEquals(k.name, RiskTier.HIGH, RiskTier.of(k))
        for (k in listOf(OutKind.SEND, OutKind.POST, OutKind.DELETE)) assertEquals(k.name, RiskTier.MID, RiskTier.of(k))
        assertEquals(RiskTier.LOW, RiskTier.of(null))
    }
}
