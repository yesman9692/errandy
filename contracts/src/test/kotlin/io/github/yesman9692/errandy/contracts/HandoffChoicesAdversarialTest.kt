package io.github.yesman9692.errandy.contracts

import kotlin.test.Test
import kotlin.test.Ignore
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 시험자(tester)가 더한 confirm·choices 격리 우회 시험(A6-FR-001~004, A6-AC-001~003): 링크·긴 숫자·한글 채움 문자·도메인 모양.
 * 이름이 DEFECT_로 시작하는 시험은 spec 문장대로 거부돼야 하는데 현재 통과해 버리는 입력이다(docs/test-report-alpha6.md 3절).
 */
class HandoffChoicesAdversarialTest {
    private fun bad(ask: String, ch: List<String>?, why: String? = null) {
        val r = HandoffChoices.check(ask, ch)
        assertIs<HandoffChoices.Result.Rejected>(r, "거부돼야 함: $ask $ch")
        if (why != null) assertTrue(r.why.contains(why), r.why)
    }
    private fun ok(ask: String, ch: List<String>?) = assertIs<HandoffChoices.Result.Ok>(HandoffChoices.check(ask, ch), "$ask $ch")

    // ---------- 한글 채움·보이지 않는 글자 ----------
    @Test fun invisibleAndFillerCharactersAreRejectedAsChoices() {
        val fillers = listOf(0x3164, 0x115F, 0x1160, 0xFFA0, 0x3165, 0x318D, 0x200B, 0x200C, 0x200D, 0x2800, 0x00AD, 0xFE0F, 0x034F, 0x2060, 0xFEFF, 0x202E, 0x2066)
        for (cp in fillers) {
            val f = String(Character.toChars(cp))
            bad("고르세요", listOf("엄마" + f, "아빠"), "outside")
            bad("고르세요", listOf(f, "아빠"))
            bad("고르세요" + f, listOf("엄마", "아빠"), "outside")
        }
    }

    @Test fun fillerCannotBeUsedToSplitDigitsOrBypassDuplicates() {
        bad("고르세요", listOf("1ㅤ2ㅤ3ㅤ4ㅤ5", "b"), "outside")
        bad("고르세요", listOf("예", "예ㅤ"), "outside")
        bad("고르세요", listOf("예", "예​"), "outside")
    }

    @Test fun spaceLikeCharactersCollapseSoPaddedDuplicatesAreCaught() {
        for (sp in listOf(" ", "　", " ", "\t", "\n", " ", "\u0000", "\u0085")) {
            bad("고르세요", listOf("예", "예$sp"), "duplicate")
            bad("고르세요", listOf(sp, "아빠"), "empty")
        }
        bad("고르세요", listOf("예 예", "예　예"), "duplicate")
    }

    @Test fun surrogatesAndEmojiAreRejected() {
        bad("고르세요", listOf("엄마😀", "b"), "outside")
        bad("고르세요", listOf("엄마\uD800", "b"), "outside")
        bad("고르세요", listOf("\uDC00", "b"))
    }

    // ---------- 긴 숫자 ----------
    @Test fun nonAsciiDigitsAreRejectedSoTheyCannotSlipUnderTheDigitCap() {
        for (d in listOf("１２３４５", "①②③④⑤", "١٢٣٤٥", "²³⁴", "一二三四五", "Ⅳ")) bad("고르세요", listOf(d, "b"), "outside")
    }

    @Test fun digitsAreCappedAcrossAskAndEveryChoiceHoweverTheyAreSplit() {
        ok("고르세요", listOf("1", "2", "3", "4"))
        bad("1", listOf("2", "3", "4", "5"), "numbers")
        bad("고르세요", listOf("12", "34", "5", "b"), "numbers")
        bad("고르세요", listOf("1 2 3 4", "b"), "numbers")                // 공백은 간격이 아니다
        bad("고르세요", listOf("1가나2가나3가나4가나5", "b"), "numbers")   // 둘 이상 글자로 갈라도 합계로 막는다
        bad("계좌 123", listOf("4", "5", "b"), "numbers")
        bad("고르세요", listOf("1234", "b"), "numbers")
        bad("고르세요", listOf("1-2-3-4", "b"), "numbers")
        ok("v1.2 맞나요", listOf("1번", "2번"))
    }

    // ---------- 링크·도메인 모양 ----------
    @Test fun linkShapesAreRejected() {
        for (l in listOf("kb.com", "KB.COM", "a.b", "naver.kr", "kb24.com", "24kb.net", "www.kb", "WWW.x", "http://x", "https://kb", "kb.com/a", "a@b.c", "kb。com", "kb．com", "kb․com", "kb%2Ecom", "kb[.]com"))
            bad("고르세요", listOf("엄마", l))
        bad("kb.com 맞나요", listOf("엄마", "아빠"), "links")
    }

    /** 점을 괄호로 감싼 흉내(`kb(.)com`)는 사람이 읽으면 도메인이다. 현재 검사는 통과시킨다. */
    @Test fun DEFECT_parenthesizedDotDomainIsRejected() {
        val leaked = listOf("kb(.)com", "kb (.) com").filter { HandoffChoices.check("고르세요", listOf("엄마", it)) is HandoffChoices.Result.Ok }
        assertTrue(leaked.isEmpty(), "괄호 점 도메인이 통과함: $leaked")
    }

    @Test fun dotsThatAreNotLinksAreAccepted() {
        ok("1.5배 맞나요", listOf("네.", "아니요."))
        ok("v1.2", listOf("a", "b"))
    }

    /** 점 앞이 한글(`국민.com`·`하나은행.kr`)이어도 한글 도메인(IDN)이다. 현재 검사는 점 앞이 라틴·숫자일 때만 거부한다. */
    @Test fun DEFECT_domainWithHangulLabelBeforeDotIsRejectedLikeAnyDomain() {
        val leaked = listOf("국민.com", "하나은행.kr", "네이버.com").filter { HandoffChoices.check("고르세요", listOf("엄마", it)) is HandoffChoices.Result.Ok }
        assertTrue(leaked.isEmpty(), "한글 라벨 도메인이 통과함: $leaked")
    }

    /** 점 뒤가 한글인 최상위 도메인(`kb.한국`)도 같다. */
    @Test fun DEFECT_domainWithHangulTldIsRejected() {
        val leaked = listOf("kb.한국", "naver.한국").filter { HandoffChoices.check("고르세요", listOf("엄마", it)) is HandoffChoices.Result.Ok }
        assertTrue(leaked.isEmpty(), "한글 TLD 도메인이 통과함: $leaked")
    }

    // ---------- 길이·개수 경계 ----------
    @Test fun lengthBoundariesCountCodePointsAfterCleaning() {
        ok("가".repeat(60), listOf("나".repeat(20), "다"))
        bad("가".repeat(61), listOf("나", "다"), "longer than 60")
        bad("고르세요", listOf("나".repeat(21), "다"), "longer than 20")
        ok("고르세요", listOf("  " + "나".repeat(20) + "  ", "다"))             // 앞뒤 공백은 길이에 안 센다
        bad("고르세요", listOf("나".repeat(10) + "\n" + "나".repeat(10), "다"), "longer than 20") // 21자(가운데 줄바꿈=공백 한 칸)
        bad("", listOf("a", "b"), "empty")
        bad("   ", listOf("a", "b"), "empty")
    }

    @Test fun cleanedChoicesKeepOrderAndIndexMeaning() {
        val r = assertIs<HandoffChoices.Result.Ok>(HandoffChoices.check("고르세요\n", listOf(" 가\t", "나  나", "다")))
        assertEquals(listOf("가", "나 나", "다"), r.choices)
    }

    @Test fun choicesNullIsFixedButtonsEmptyListIsRejected() {
        ok("맞나요?", null)
        bad("맞나요?", emptyList(), "2-4")
    }
}
