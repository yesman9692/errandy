package io.github.yesman9692.errandy.contracts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 넘겨주기 `ask`(Claude가 남긴 말) 적대적 입력 시험(tester 보강, H-AC-009 / S1).
 * 기대값의 출처는 spec 5.3·S1: "링크(`://`·`www.`)·4자리 이상 숫자열(사이 공백·`-`·`,` 무시)이면 거부".
 * 결함 D-1·D-2(docs/test-report-handoff.md)는 개정 1(허용 목록)로 고쳐졌고 시험을 켰다.
 * (보이지 않는 글자는 소스에 그대로 두면 읽을 수 없어 전부 \\u 이스케이프로 적는다.)
 */
class HandoffAskAdversarialTest {
    private fun rejected(s: String) = HandoffAsk.check(s) is HandoffAsk.Result.Rejected
    private fun ok(s: String) = (HandoffAsk.check(s) as? HandoffAsk.Result.Ok)?.text
    private fun hex(s: String) = s.map { Integer.toHexString(it.code) }.toString()

    // ---- 경계 ----
    @Test fun `AC-009 보조 - 숫자 3개는 통과하고 4개째에서 거부된다`() {
        assertEquals("123", ok("123"))
        assertTrue(rejected("1234"))
        assertEquals("가 123 나다 45", ok("가 123 나다 45")) // 글자 두 자 이상으로 끊기면 통과(정상 경로)
        assertTrue(rejected("가 123 나 45"), "글자 한 자 간격은 한 덩어리(개정 1)")
    }

    @Test fun `AC-009 보조 - 공백 붙임표 쉼표로 쪼갠 4자리는 합쳐서 본다`() {
        for (s in listOf("1 2 3 4", "1-2-3-4", "1,2,3,4", "12 34", "12-34", "1  2   3 4", "1\t2\n3 4", "1 - 2 , 3 - 4"))
            assertTrue(rejected(s), s)
    }

    @Test fun `AC-009 보조 - 전각 공백과 비분리 공백으로 쪼갠 숫자도 거부`() {
        for (s in listOf("12\u300034", "12\u00A034", "12\u200934", "12\u202F34", "1\u30002\u30003\u30004")) assertTrue(rejected(s), hex(s))
    }

    @Test fun `AC-009 보조 - 보이지 않는 글자를 숫자 사이에 끼워도 거부`() {
        for (s in listOf("12\u200B34", "12\u200C34", "12\u200D34", "12\u206034", "12\uFEFF34", "12\u00AD34", "1\u200B2\u200B3\u200B4", "12\u202E34", "12\u200E34"))
            assertTrue(rejected(s), hex(s))
    }

    @Test fun `AC-009 보조 - 모양만 다른 숫자는 접어서 거부`() {
        val cases = listOf(
            "\uFF11\uFF12\uFF13\uFF14", // 전각
            "\u2460\u2461\u2462\u2463", // 원문자
            "\u00B9\u00B2\u00B3\u2074", // 위첨자
            "\u2081\u2082\u2083\u2084", // 아래첨자
            "\uD835\uDFCF\uD835\uDFD0\uD835\uDFD1\uD835\uDFD2", // 수학 굵은
            "\uD835\uDFD9\uD835\uDFDA\uD835\uDFDB\uD835\uDFDC", // 수학 이중선
            "\u0661\u0662\u0663\u0664", // 아랍-인도
            "\u06F1\u06F2\u06F3\u06F4", // 확장 아랍-인도
            "\u0967\u0968\u0969\u096A", // 데바나가리
            "\u0E51\u0E52\u0E53\u0E54", // 태국
            "\uFF11\uFF12 \uFF13\uFF14", "\u2460-\u2461-\u2462-\u2463", "1\uFF12\u24624",
        )
        for (s in cases) assertTrue(rejected(s), hex(s))
    }

    @Test fun `AC-009 보조 - 링크는 대소문자와 전각 혼합으로도 거부`() {
        for (s in listOf("HtTp://a.b", "\uFF48\uFF54\uFF54\uFF50\uFF1A\uFF0F\uFF0F\uFF41", "\uFF57\uFF57\uFF57\uFF0E\uFF41\uFF0E\uFF42", "WwW.a.b", "x ://y", "a\n://b", "ftp://x", "file:///etc", "javascript://x"))
            assertTrue(rejected(s), hex(s))
    }

    @Test fun `AC-009 보조 - 길이는 코드포인트로 세고 정리한 뒤에 잰다`() {
        assertEquals(60, ok("\uAC00".repeat(60))!!.length)
        assertTrue(rejected("\uAC00".repeat(61)))
        assertEquals(60, ok("\n  " + "\uB098".repeat(60) + "  \r\n")!!.length, "앞뒤 공백 줄바꿈은 정리 뒤 60이라 통과")
        assertTrue(rejected("\uB098".repeat(60) + "\uB2E4"))
        assertTrue(rejected("\uD83D\uDE00".repeat(61)), "서로게이트 쌍 61개")
        assertTrue(rejected("\uD83D\uDE00".repeat(60)), "이모지는 개정 1 허용 목록 밖(길이는 통과해도 글자 종류에서 거부)")
    }

    @Test fun `AC-009 보조 - 빈 글과 제어문자만 있는 글은 거부`() {
        for (s in listOf("", " ", "\n\t\r", "\u0000\u0001", "\u2028\u2029", "\u0085")) assertTrue(rejected(s), hex(s))
    }

    @Test fun `AC-009 보조 - 제어문자와 줄바꿈과 탭은 공백 하나로 합쳐진다`() {
        assertEquals("\uAC00 \uB098", ok("\uAC00\u0000\u0000\n\r\n\t\u2028\u2029\uB098"))
        assertEquals("\uAC00 \uB098", ok("\uAC00\u0085\uB098"))
        assertTrue(!ok("a\nb\r\nc")!!.contains('\n'), "정리 뒤에는 줄바꿈이 없다")
    }

    // ---- 과잉 거부 방지 ----
    @Test fun `AC-009 보조 - 평범한 부탁 문장은 통과`() {
        for (s in listOf("Please check the recipient", "3 people, 4 items", "v1.2 only", "5 times"))
            assertTrue(ok(s) != null, s)
    }

    // ---- spec 5.6 S1이 "통과한다"고 적은 잔여 위험 — 현재 동작을 고정 ----
    @Test fun `AC-009 보조 - 한글 숫자만 통과하고 점 슬래시 밑줄로 쪼갠 숫자는 개정 1에서 거부된다`() {
        assertTrue(ok("\uC77C\uC774\uC0BC\uC0AC") != null, "한글 숫자는 알려진 잔여")
        for (s in listOf("1.2.3.4", "12.34.56.78", "1/2/3/4", "1_2_3_4", "110.123.456.789", "300.000")) assertTrue(rejected(s), s)
    }

    // ---- 결함 재현(D-1·D-2) ----
    @Test fun `AC-009 결함 D-1 - 숫자 사이의 결합 문자나 키캡 이모지로 4자리 숫자를 숨길 수 없다`() {
        for (s in listOf("1\u03012\u03013\u03014\u0301", "1\uFE0F\u20E32\uFE0F\u20E33\uFE0F\u20E34\uFE0F\u20E3", "1\u20DD2\u20DD3\u20DD4\u20DD", "1\u03362\u03363\u03364\u0336"))
            assertTrue(rejected(s), "거부돼야 함: " + hex(s))
    }

    @Test fun `AC-009 결함 D-2 - 보이지 않는 글자를 끼운 www 링크도 거부된다`() {
        for (s in listOf("www\u200B.naver.com", "w\u200Bww.naver.com", "ww\u00ADw.a.com", "http:\u200B//a.b"))
            assertTrue(rejected(s), "거부돼야 함: " + hex(s))
    }
}
