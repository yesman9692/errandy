package io.github.yesman9692.errandy.contracts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** alpha.6 M4: `reason=confirm`의 질문·선택지 검사(A6-FR-001~004, A6-AC-001~003). */
class HandoffChoicesTest {
    private fun bad(ask: String?, ch: List<String>?, why: String? = null) {
        val r = HandoffChoices.check(ask, ch)
        assertIs<HandoffChoices.Result.Rejected>(r, "$ask $ch")
        if (why != null) assertTrue(r.why.contains(why), r.why)
    }
    private fun ok(ask: String, ch: List<String>?) = assertIs<HandoffChoices.Result.Ok>(HandoffChoices.check(ask, ch), "$ask $ch")

    @Test fun confirmNeedsAsk() { bad(null, null, "ask: required for confirm") }

    @Test fun noChoicesIsFixedButtons() {
        val r = ok("받는 분이 두 분이에요. 누구에게?", null)
        assertEquals(emptyList(), r.choices)
    }

    @Test fun choiceCountBoundaries() {
        bad("누구에게?", listOf("엄마"), "2-4")
        bad("누구에게?", listOf("a", "b", "c", "d", "e"), "2-4")
        bad("누구에게?", emptyList(), "2-4")
        ok("누구에게?", listOf("엄마", "아빠"))
        ok("누구에게?", listOf("a", "b", "c", "d"))
    }

    @Test fun eachChoiceIsCheckedLikeAskWith20Chars() {
        bad("고르세요", listOf("엄마", "a".repeat(21)), "longer than 20")
        ok("고르세요", listOf("엄마", "a".repeat(20)))
        bad("고르세요", listOf("엄마", "kb.com"), "links")
        bad("고르세요", listOf("엄마", "https://x"), "outside")
        bad("고르세요", listOf("엄마", ""), "empty")
        bad("고르세요", listOf("엄마", "「아빠」"), "outside")
    }

    @Test fun duplicatesAfterCleaningAreRejectedCaseInsensitively() {
        bad("고르세요", listOf("Mom", "mom"), "duplicate")
        bad("고르세요", listOf("엄마 ", " 엄마"), "duplicate")
        bad("고르세요", listOf("a  b", "A B"), "duplicate")
    }

    @Test fun totalDigitsAcrossAskAndChoicesAreCappedAtFour() {
        ok("고르세요", listOf("1번", "2번", "3번", "4번"))
        bad("계좌 고르세요", listOf("110", "234", "56"), "numbers")
        bad("2번째 분이요", listOf("1번", "2번", "3번", "4번"), "numbers")
        // 질문 하나만 따져도 지금 규칙(덩어리 4자리 이상 거부)은 그대로
        bad("010-1234-5678", listOf("a", "b"))
    }

    @Test fun choicesAreReturnedCleaned() {
        val r = ok("고르세요\n", listOf("엄마\t", "아빠"))
        assertEquals("고르세요", r.ask); assertEquals(listOf("엄마", "아빠"), r.choices)
    }

    @Test fun askCheckWithLimitKeepsDefaultBehavior() {
        assertIs<HandoffAsk.Result.Ok>(HandoffAsk.check("a".repeat(60)))
        assertIs<HandoffAsk.Result.Rejected>(HandoffAsk.check("a".repeat(61)))
        assertIs<HandoffAsk.Result.Rejected>(HandoffAsk.check("a".repeat(21), 20))
    }

    @Test fun answersAreClosedValues() {
        assertEquals(setOf("yes", "no", "choice", "self"), HandoffAnswers.ALL)
        assertTrue(HandoffReasons.CONFIRM in HandoffReasons.ALL)
    }
}
