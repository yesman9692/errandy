package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotCheckTest {
    private class N(val text: String?, val top: Int, val bottom: Int, vararg val kids: N)
    private fun at(root: N, y: Int) = SpotCheck.innerAt(root, { it.kids.toList() }, { y >= it.top && y < it.bottom }, { !it.text.isNullOrBlank() }, { false }).map { it.text!! }

    /** 27절 S1: 목록 전체가 누를 수 있는 한 칸. 점은 "높은 가격순" 줄 위다. */
    @Test fun `S1 한 칸 안의 다른 줄 이름은 받지 않고, 그 줄과 목록 이름 전체는 받는다`() {
        val list = N(null, 0, 400, N("인기순", 0, 100), N("판매순", 100, 200), N("낮은 가격순", 200, 300), N(null, 300, 300, N("높은 가격순", 300, 400)))
        val names = at(list, 350)
        assertEquals(listOf("높은 가격순"), names) // 높이 0인 바깥 칸 아래도 내려간다
        val whole = listOf("인기순 / 판매순 / 낮은 가격순 / 높은 가격순")
        assertNotNull(SpotCheck.refusal("인기순", names, whole))
        assertNotNull("일부만 적은 것", SpotCheck.refusal("인기순 / 판매순 / 낮은 가격순", names, whole))
        assertNull(SpotCheck.refusal("높은 가격순", names, whole))
        assertNull(SpotCheck.refusal("인기순 / 판매순 / 낮은 가격순 / 높은 가격순", names, whole))
        assertNotNull(SpotCheck.refusal("(none)", names, whole))
    }

    @Test fun `S2 그 점에 안쪽 글이 없으면 고를 것이 없다(지금 규칙 그대로)`() {
        val card = N(null, 0, 400, N(null, 0, 300), N("상품 이름", 300, 400))
        assertEquals(emptyList<String>(), at(card, 100))
    }

    @Test fun `이름을 안 적으면 누르지 않는다`() {
        for (v in listOf(null, "", "  ")) assertEquals(SpotCheck.MISSING, SpotCheck.refusal(v, listOf("시작하기")))
        assertEquals(SpotCheck.MISSING, SpotCheck.refusal(null, emptyList()))
    }

    @Test fun `띄어쓰기와 대소문자, 일부만 적은 것은 같다`() {
        assertNull(SpotCheck.refusal("무료로시작하기", listOf("무료로 시작하기")))
        assertNull(SpotCheck.refusal("start free trial", listOf("Start Free Trial")))
        assertNull(SpotCheck.refusal("시작하기", listOf("무료로 시작하기")))
        assertNull(SpotCheck.refusal("확인", listOf("확인하기")))
        assertNull(SpotCheck.refusal("김민지 생일 선물 보내기", listOf("김민지 생일 선물 보내기 화면으로 가는 아주 긴 줄의 글")))
        assertNull(SpotCheck.refusal("(hint) 검색어를 입력하세요", listOf("검색어를 입력하세요")))
    }

    @Test fun `짧은 조각은 다른 단추에 맞지 않고, 거부 글에 그 자리 글은 없다`() {
        assertFalse(SpotCheck.matches("확인", "구매 확정 내역 확인"))
        assertFalse(SpotCheck.matches("기", "시작하기"))
        assertFalse(SpotCheck.matches("무료로 시작하기", "시작"))
        val r = SpotCheck.refusal("검색", listOf("무료로 시작하기"))!!
        assertTrue(r, "nothing was pressed" in r && "무료" !in r)
        assertFalse(SpotCheck.refusal("검색", listOf("인증번호 123456"))!!.contains("123"))
        assertFalse(SpotCheck.refusal("(none)", listOf("카카오뱅크"))!!.contains("카카오뱅크"))
    }

    @Test fun `label의 바깥 따옴표는 무시한다`() {
        for (v in listOf("\"확인\"", "'확인'", "“확인”", " \"확인\" ")) assertNull(v, SpotCheck.refusal(v, listOf("확인")))
        assertNull(SpotCheck.refusal("\"(none)\"", emptyList()))
        assertEquals(SpotCheck.MISSING, SpotCheck.refusal("\"\"", listOf("확인")))
        assertNotNull(SpotCheck.refusal("\"취소\"", listOf("확인")))
    }

    @Test fun `이름 없는 자리는 이름 없음이라고 적었을 때만`() {
        assertNull(SpotCheck.refusal("(none)", emptyList()))
        assertNotNull(SpotCheck.refusal("구독하기", emptyList()))
        assertNotNull(SpotCheck.refusal("(none)", listOf("시작하기")))
    }
}
