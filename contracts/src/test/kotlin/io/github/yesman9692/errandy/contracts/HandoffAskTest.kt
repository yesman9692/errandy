package io.github.yesman9692.errandy.contracts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 넘겨주기 `ask`(Claude가 남긴 말) 격리 규칙(S1·H-FR-013·H-AC-009). */
class HandoffAskTest {
    private fun ok(s: String) = (HandoffAsk.check(s) as? HandoffAsk.Result.Ok)?.text
    private fun rejected(s: String) = HandoffAsk.check(s) is HandoffAsk.Result.Rejected

    @Test fun controlsAndNewlinesBecomeOneLine() {
        assertEquals("가 나 다", ok("가\n나\r\n\t다"))
        assertEquals("가 나", ok("  가\u0000\u2028나  "))
    }

    @Test fun sixtyCodePointsPassSixtyOneDoNot() {
        assertEquals(60, ok("가".repeat(60))!!.length)
        assertTrue(rejected("가".repeat(61)))
        assertTrue(rejected("😀".repeat(61)), "이모지도 코드포인트로 센다"); assertTrue(rejected("😀".repeat(60)), "이모지는 허용 목록 밖")
        assertTrue(rejected("")); assertTrue(rejected(" \n "))
    }

    @Test fun linksAreRejectedInAnyCase() {
        for (s in listOf("http://a.b", "HTTPS://A.B", "ftp://x", "www.naver.com", "WWW.a", "x://y")) assertTrue(rejected(s), s)
        assertTrue(!rejected("웹 주소 없음"))
    }

    @Test fun lookAlikeDigitsAndFullWidthLinksAreFoldedBeforeChecking() {
        val mathBold1234 = "\uD835\uDFCF\uD835\uDFD0\uD835\uDFD1\uD835\uDFD2" // 수학 굵은 숫자 1234(BMP 밖)
        val cases = listOf(mathBold1234, "①②③④", "¹²³⁴⁵", "ｗｗｗ．ａ．ｃｏｍ", "ｈｔｔｐ：／／ａ", "١٢٣٤")
        for (s in cases) assertTrue(rejected(s), s)
        assertTrue(rejected("①②③ 가"), "허용 목록 밖 글자(원문자)는 3개여도 거부")
    }

    @Test fun fourOrMoreDigitsAreRejectedEvenWhenDisguised() {
        for (s in listOf("1234", "010-1234-5678", "1 2 3 4", "12,34", "1-2-3-4", "１２３４", "١٢٣٤", "12\u200B34", "12\u201334", "계좌 110-123-456789"))
            assertTrue(rejected(s), s)
        for (s in listOf("123", "12 가나 34", "3명 4건", "5만 원", "1.5배")) assertTrue(!rejected(s), s)
    }

    @Test fun allowListRejectsEverythingOutsideTheSet() {
        val cases = listOf("가́", "가😀", "가​나", "가‮나", "「가」", "『가』", "가 \"나\"", "가 “나”", "[다 했어요]", "가:나", "가/나", "가_나", "가@나", "가—나")
        for (s in cases) assertTrue(rejected(s), s.map { Integer.toHexString(it.code) }.toString())
    }

    @Test fun domainShapedTextIsRejectedButVersionsAndSentencesPass() {
        for (s in listOf("naver-pay.help", "a.com", "pay.me", "Mr.Kim")) assertTrue(rejected(s), s)
        for (s in listOf("v1.2", "가나. 다라", "1.5배", "end. Next")) assertTrue(!rejected(s), s)
    }

    @Test fun digitLeadingDomainsAreRejected() {
        for (s in listOf("kb24.com", "24kb.net", "toss1.me", "kb24.com 에서 확인", "3pay.kr")) assertTrue(rejected(s), s)
        for (s in listOf("v1.2", "1.5배", "3.5 가나", "오후 3.30")) assertTrue(!rejected(s), s)
    }

    @Test fun invisibleHangulFillersAreNotLetters() {
        val fillers = listOf("\u3164", "\u115F", "\u1160", "\uFFA0")
        for (f in fillers) {
            assertTrue(rejected(f), "채움 문자만: " + Integer.toHexString(f[0].code))
            assertTrue(rejected("110$f$f" + "123$f$f" + "456$f$f" + "789"), "채움 문자로 끊은 숫자: " + Integer.toHexString(f[0].code))
            assertTrue(rejected("가${f}나"), "글 사이 채움 문자")
        }
        for (s in listOf("ㅋㅋ 고마워요", "ㅎㅇ", "해 주세요ㅠㅠ")) assertTrue(!rejected(s), s)
    }

    @Test fun oldHangulJamoLookalikesAreRejected() {
        for (f in listOf("ㆍ", "ㅥ", "ㆎ")) {
            assertTrue(rejected("110$f$f" + "123$f$f" + "456$f$f" + "789"), "옛 자모로 끊은 숫자: " + Integer.toHexString(f[0].code))
        }
        for (s in listOf("ㄱㄴㄷ", "ㅏㅣ", "ㅋㅋ", "ㅠㅠ")) assertTrue(!rejected(s), s)
    }

    @Test fun digitChunksAreSummedAcrossSingleGaps() {
        for (s in listOf("1.2.3.4", "12.34.56.78", "1a2b3c4", "1 - 2 - 3 - 4", "12 가 34", "010.123.4567", "300.000", "1/2/3/4", "1_2_3_4")) assertTrue(rejected(s), s)
        for (s in listOf("12 가나 34", "3 people, 4 items", "1.2 가나 3.4")) assertTrue(!rejected(s), s)
    }

    @Test fun ordinaryKoreanRequestsPass() {
        val samples = listOf(
            "비밀번호를 직접 입력해 주세요", "인증 화면에서 확인해 주실 수 있나요?", "지문 인식을 부탁드려요", "로그인이 필요해요. 도와주세요!",
            "은행 앱에서 본인 확인을 해 주세요", "화면 잠금을 풀어 주세요", "보안 키패드가 나왔어요 (직접 입력 부탁)", "카드 앞쪽 확인 후 알려 주세요",
            "다음 단계 진행해도 될까요?", "약관 동의 화면이에요, 읽어 보고 눌러 주세요", "OTP 입력창이 떴어요", "2단계 인증이 필요해요",
            "앱이 업데이트를 요구해요", "계정을 고르는 화면이에요", "SMS로 온 코드를 직접 넣어 주세요", "Please log in yourself",
            "Could you unlock the screen?", "I'm waiting for your tap", "얼굴 인식 부탁해요 - 마스크는 벗어 주세요", "번호는 직접 눌러 주세요 · 저는 못 봐요",
            "3번째 화면까지 왔어요", "약 5분 걸려요", "ㄱㄴㄷ 순서로 골라 주세요", "Café menu를 열었어요",
        )
        assertTrue(samples.size >= 20)
        for (s in samples) assertEquals(s, ok(s), s)
    }
}
