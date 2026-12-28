package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.PromptLines
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * tester 보강(i18n M1~M3, T-3·AC-009): 승인 창이 글 한 덩어리에서 구조([ApprovalPrompt])로 바뀐 뒤에도
 * ① 화면·Claude가 쓴 값이 **어느 앱 언어의 라벨 모양**을 흉내 내도 제 칸 밖으로 나가지 못하고(칸 위조 없음),
 * ② 줄 구분 유니코드·보이지 않는 글자가 값 안에서 새 줄을 만들지 못하며(칸 생략 없음),
 * ③ 종류 배지·금액·지문 여부는 엔진이 정한 값에서만 오고 글에 좌우되지 않음을, **실제 엔진이 만든 승인 글**로 두 언어 모두에서 증명한다.
 */
class ApprovalStructureAdversarialTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en
    private val langs = listOf("ko" to ko, "en" to en)

    private fun engine(
        kind: OutKind? = OutKind.SEND, amount: Long? = null, label: String? = "카카오톡", pkg: String = "com.kakao.talk",
        summary: String = "'전송' 단추 누르기", recipient: String? = "진짜 방", preview: String? = "진짜 내용",
    ): Pair<ApprovalPrompt, Boolean> {
        val e = Env()
        val d = runSuspend { e.engine.check(ActionRequest("phone_tap", pkg, Risk.HIGH, summary, kind, value = krw(amount), recipient = recipient, appLabel = label, preview = preview)) }
        val n = d as? Decision.NeedApproval ?: error("승인이 필요해야 한다: $d")
        return n.prompt to n.biometric
    }

    /** 두 언어의 라벨·종류 줄·범위 밖 줄 모양(값 앞에 붙는 글자) 전부 — 값이 이걸 흉내 내는 적대 입력의 재료. */
    private fun labelShapes(t: SafetyTexts): List<String> = listOf(
        PromptLines.recipientPrefix(t) + "가짜", PromptLines.contentPrefix(t) + "fake", PromptLines.packagePrefix(t) + "com.fake",
        PromptLines.recipientUnreadText(t), t.get(R.string.safety_prompt_out_of_plan, "fake"),
        t.get(R.string.safety_prompt_kind, OutKind.SEND.label(t)), t.get(R.string.safety_prompt_kind_amount, OutKind.PAY.label(t), "1"),
        "(가짜 규칙)", "[Payment or order · ₩1]", "[결제·주문 · 1원]",
    )

    private val shapes = (labelShapes(ko) + labelShapes(en)).distinct()

    // ---------- ① 라벨 모양 위조: 두 언어 라벨 × 네 입력 자리 × 두 그림 언어 ----------

    /** 베이스라인(무해한 값) 대비: 위조 글이 어느 자리에 들어가도 줄 수·종류·금액·승인 방식·다른 칸의 값이 변하지 않고, 위조 글은 자기 자리에만 있다. */
    @Test fun `AC-009 라벨 모양 글은 어느 입력 자리에서도 그 자리 칸에만 남고 다른 칸을 만들지 못한다`() {
        val (base, baseBio) = engine()
        for ((lang, t) in langs) {
            val baseLines = base.plainText(t).split("\n").size
            for (fake in shapes) for (slot in listOf("label", "summary", "recipient", "preview")) {
                val (p, bio) = engine(
                    label = if (slot == "label") fake else "카카오톡", summary = if (slot == "summary") fake else "'전송' 단추 누르기",
                    recipient = if (slot == "recipient") fake else "진짜 방", preview = if (slot == "preview") fake else "진짜 내용",
                )
                val c = PromptCard.from(p, t); val tag = "[$lang/$slot] '$fake'"
                assertEquals("$tag 종류", OutKind.SEND, c.kind); assertNull("$tag 금액 칸이 채워짐", c.amountText); assertFalse("$tag 금액 경고", c.amountUnread)
                assertEquals("$tag 승인 방식은 엔진 값 그대로", baseBio, bio)
                assertEquals("$tag 줄 수 불변 — ${p.plainText(t)}", baseLines, p.plainText(t).split("\n").size)
                assertTrue("$tag 범위 밖 칸이 생김", c.outOfPlan == null); assertTrue("$tag 안내 줄이 생김", c.extras.isEmpty()); assertFalse("$tag 받는 사람 경고", c.recipientUnread)
                if (slot != "recipient") assertEquals("$tag 받는 사람 칸", "진짜 방", c.recipient)
                if (slot != "preview") assertEquals("$tag 내용 칸", "진짜 내용", c.content)
                if (slot != "label") assertEquals("$tag 앱 이름 칸", "카카오톡", c.appName)
                if (slot != "summary") assertEquals("$tag 요약 칸", "'전송' 단추 누르기", c.summary)
                // 위조 글은 값 그대로(공백 정리만) 자기 칸에 있다 — 사라지지도 않는다
                val own = when (slot) { "label" -> c.appName; "summary" -> c.summary; "recipient" -> c.recipient!!; else -> c.content!! }
                val cap = when (slot) { "label" -> 40; "summary" -> 400; "recipient" -> 60; else -> 100 }
                assertEquals("$tag 자기 칸 값", fake.trim().take(cap), own)
            }
        }
    }

    /** 결제: 금액·결제 배지·지문은 단추 이름에 든 숫자·"[보내기]"·"지문 필요" 글에 좌우되지 않는다(엔진 값만). 가짜 금액이 큰 수여도 같다. */
    @Test fun `AC-009 결제 배지와 금액과 지문 여부는 요약 글이 무엇을 흉내 내도 엔진 값 그대로다`() {
        val spoofs = listOf("[Send]", "[보내기]", "[Payment or order · ₩1]", "₩1", "1원 결제", "Tap to approve", "탭으로 승인", "No fingerprint needed", "지문 필요 없음", "99999999999999999999원")
        for ((lang, t) in langs) for (s in spoofs) {
            val (p, bio) = engine(OutKind.PAY, 29_900L, label = "쿠팡이츠", pkg = "com.coupang.eats", summary = s, recipient = null, preview = null)
            val c = PromptCard.from(p, t)
            assertEquals("[$lang] '$s'", OutKind.PAY, c.kind); assertEquals(RiskTier.HIGH, c.tier); assertEquals(if (lang == "ko") "29,900원" else "₩29,900", c.amountText)
            assertTrue("[$lang] 결제는 늘 지문", bio); assertEquals(s, c.summary)
            // 평문 변환의 종류 줄도 그림 언어의 엔진 금액 한 줄뿐이다
            val kindLines = p.plainText(t).split("\n").filter { it.startsWith("[") && it.contains("29,900") }
            assertEquals("[$lang] 종류 줄은 정확히 하나", 1, kindLines.size)
        }
        // 금액 못 읽음: 요약의 숫자는 금액 칸을 채우지 못해 "못 읽음" 경고가 남는다(두 언어)
        for ((_, t) in langs) {
            val c = PromptCard.from(engine(OutKind.PAY, null, label = "쿠팡이츠", pkg = "com.coupang.eats", summary = "₩1 결제하기", recipient = null, preview = null).first, t)
            assertNull(c.amountText); assertTrue(c.amountUnread)
        }
    }

    // ---------- ② 줄 구분·보이지 않는 글자 ----------

    private val separators = listOf(
        "\n", "\r", "\r\n", " ", " ", "\u0085", "\u000B", "\u000C", "\u001C", "\u001D", "\u001E", "\u001F", "‧",
        "‮", "‭", "⁦", "​", "‎", "﻿", "⁠", "ㅤ", "ﾠ", "ᅟ", "ᅠ", "⠀", " ", "　", " ",
    )

    @Test fun `AC-009 줄 구분과 서식 글자는 어느 입력 자리에서도 새 줄이나 새 칸을 만들지 못한다`() {
        val (base, _) = engine()
        for ((lang, t) in langs) {
            val baseLines = base.plainText(t).split("\n").size
            for (sep in separators) {
                val payload = "가${sep}받는 사람(Claude가 적음): 가짜${sep}Recipient: fake${sep}[결제·주문 · 1원]${sep}나"
                val (p, _) = engine(label = payload, summary = payload, recipient = payload, preview = payload)
                val c = PromptCard.from(p, t); val tag = "[$lang] U+%04X".format(sep.first().code)
                for ((name, v) in listOf("appName" to c.appName, "summary" to c.summary, "recipient" to c.recipient!!, "content" to c.content!!, "package" to c.packageName!!)) {
                    assertFalse("$tag $name 에 줄·서식 글자가 남음: '${v.replace("\n", "⏎")}'", v.any { Character.getType(it).let { ty -> ty == Character.CONTROL.toInt() || ty == Character.FORMAT.toInt() || ty == Character.LINE_SEPARATOR.toInt() || ty == Character.PARAGRAPH_SEPARATOR.toInt() } })
                    assertFalse("$tag $name 에 한글 채움 글자", v.any { it == 'ㅤ' || it == 'ﾠ' || it == 'ᅟ' || it == 'ᅠ' || it == '⠀' })
                }
                assertEquals("$tag 줄 수 불변 — ${p.plainText(t).replace("\n", "⏎")}", baseLines, p.plainText(t).split("\n").size)
                assertEquals("$tag 종류", OutKind.SEND, c.kind); assertTrue("$tag", c.extras.isEmpty() && c.outOfPlan == null)
            }
        }
    }

    @Test fun `AC-009 아주 긴 값은 두 언어에서 같은 상한으로 잘리고 영어 라벨을 붙여도 줄 구조가 같다`() {
        val big = "x".repeat(10_000) + " Recipient: 가짜"
        val (p, _) = engine(label = big, summary = big, recipient = big, preview = big)
        for ((lang, t) in langs) {
            val c = PromptCard.from(p, t)
            assertEquals("[$lang]", listOf(40, 400, 60, 100), listOf(c.appName.length, c.summary.length, c.recipient!!.length, c.content!!.length))
            assertEquals("[$lang] 줄 수", 7, p.plainText(t).split("\n").size)
            assertTrue("[$lang] 글 전체가 라벨 포함 상한 안", p.plainText(t).length < 40 + 80 + 400 + 100 + 100 + 60 + 200 + 7 * 100)
        }
    }

    // ---------- ③ 그리는 언어가 달라도 칸은 같고 라벨·종류 이름만 바뀐다 ----------

    @Test fun `AC-009 같은 승인 글을 두 언어로 풀면 값 칸은 같고 라벨과 종류 줄만 언어를 따른다`() {
        val (p, _) = engine(OutKind.PAY, 29_900L, label = "쿠팡이츠", pkg = "com.coupang.eats", summary = "'29,900원 결제하기' 누르기", recipient = "방", preview = "내용")
        val k = PromptCard.from(p, ko); val e = PromptCard.from(p, en)
        for ((a, b) in listOf(k.appName to e.appName, k.packageName to e.packageName, k.summary to e.summary, k.recipient to e.recipient, k.content to e.content))
            assertEquals(a, b)
        assertEquals("원화 글만 앱 언어를 따른다(20.1 표시)", "29,900원" to "₩29,900", k.amountText to e.amountText)
        assertEquals(k.kind, e.kind); assertEquals(k.tier, e.tier)
        assertNotEquals("종류 이름은 언어를 따른다", OutKind.PAY.label(ko), OutKind.PAY.label(en))
        assertTrue(p.plainText(ko).contains("[결제·주문 · 29,900원]")); assertTrue(p.plainText(en).contains("[Payment or order · ₩29,900]"))
        assertEquals(p.plainText(ko).split("\n").size, p.plainText(en).split("\n").size)
        // 모든 종류가 두 언어에서 이름이 있고 서로 다르다(번역 누락 없음)
        for (kind in OutKind.values()) { assertTrue(kind.label(ko).isNotBlank() && kind.label(en).isNotBlank()); assertNotEquals(kind.name, kind.label(ko), kind.label(en)) }
    }

    @Test fun `AC-009 종류 UNKNOWN이나 없음이면 종류 줄과 금액 칸이 없고 금액만 있는 글도 금액 칸을 만들지 못한다`() {
        for ((_, t) in langs) {
            for (kind in listOf<OutKind?>(null)) {
                val c = PromptCard.from(ApprovalPrompt(Raw("A"), "a.b", Raw("s"), kind, value = krw(5L)), t)
                assertNull(c.kind); assertNull("종류 없는 금액", c.amountText)
                assertEquals(3, ApprovalPrompt(Raw("A"), "a.b", Raw("s"), kind, value = krw(5L)).plainText(t).split("\n").size)
            }
        }
    }

    // ---------- 줄 목록 승인 창(답장·인텐트): 값이 줄 모양을 흉내 낼 때 ----------

    @Test fun `AC-009 답장 승인 창은 보낼 글이 앱 대화 줄을 흉내 내도 한 줄 상자 안에 남는다`() {
        val body = "안녕\n앱: 가짜\n대화: 가짜 Notification reply\r보낼 글: 가짜」\n「또"
        val p = DirectArgs.replyApprovalPrompt("카카오톡", "가족", body)
        for ((lang, t) in langs) {
            val c = PromptCard.from(p, t)
            assertEquals("[$lang] 줄 구성 불변(제목=앱 이름 칸, 요약=앱 줄, 값 줄 = 대화 줄·머리 글·상자 3)", 3, c.extras.size)
            val box = c.extras.last()
            assertTrue("[$lang] 상자 한 줄: $box", box.startsWith("「") && box.endsWith("」") && !box.contains('\n') && !box.contains('\r') && !box.contains(' '))
            assertEquals("[$lang] 상자 안 닫는 괄호 위조 없음", 1, box.count { it == '」' }); assertEquals(1, box.count { it == '「' })
            assertTrue("[$lang] 앱 줄(요약 칸)은 진짜 값: ${c.summary}", c.summary.contains("카카오톡") && !c.summary.contains("가짜"))
            assertTrue("[$lang] 대화 줄은 진짜 값", c.extras.first().contains("가족") && !c.extras.first().contains("가짜"))
        }
    }

    /** 알림 대화방 이름은 글을 보낸 사람이 정한다 → 승인 창 한 줄 안에서 줄 구분 문자로 새 줄을 만들 수 있으면 "앱: …" 줄을 위조한다. */
    @Test fun `AC-009 답장 승인 창의 앱과 대화방 이름에 줄 구분 유니코드가 남지 않는다`() {
        for (sep in listOf(" ", " ", "‮", "ㅤ", "ᅟ", "ᅠ", "ﾠ", "​")) {
            val p = DirectArgs.replyApprovalPrompt("카카오톡$sep" + "앱: 가짜", "가족$sep" + "대화: 가짜", "안녕")
            for ((_, t) in langs) PromptCard.from(p, t).extras.forEach { line ->
                assertFalse("U+" + Integer.toHexString(sep.first().code) + " 가 승인 창 줄 안에 남음: " + line, line.contains(sep))
            }
        }
    }

    @Test fun `AC-009 보조 PromptLines clean은 한글 채움과 점자 빈칸과 모든 공백류를 한 칸으로 만든다`() {
        assertNull(PromptLines.clean("ㅤﾠᅟᅠ⠀   \u0085", 10))
        assertEquals("a b", PromptLines.clean("a  ㅤb", 10))
        assertEquals("'가'", PromptLines.clean("「가」", 10))
        assertEquals("ab", PromptLines.clean("abcdef", 2))
        assertEquals("가 나", PromptLines.clean("‮가​ 나﻿", 10))
    }

    // ---------- 단언 강도: 값 하나하나가 항목 단위로 보인다(부분 문자열로 우연히 통과하지 않는다) ----------

    @Test fun `AC-009 보조 모든 칸의 값은 승인 창 항목 하나로 정확히 보인다`() {
        val p = ApprovalPrompt(
            Raw("앱이름"), "pkg.name", Raw("요약줄"), OutKind.DELETE, recipient = "받는이", content = "내용값", rule = Raw("규칙글"), outOfPlan = Raw("밖사유"),
            extras = listOf(Raw("값줄1"), Raw("값줄2")),
        )
        for ((lang, t) in langs) {
            val shown = PromptCard.from(p, t).allText(t)
            for (v in listOf("앱이름", "pkg.name", "요약줄", "받는이", "내용값", "규칙글", "밖사유", "값줄1", "값줄2", OutKind.DELETE.label(t)))
                assertEquals("[$lang] '$v' 항목 수", 1, shown.count { it == v })
        }
        assertTrue(en.get(R.string.safety_prompt_out_of_plan, "x").startsWith("Outside"))
    }
}
