package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.ErrorDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 20.2: 보내기·게시·삭제의 x,y도 겹친 자리에서 거절(X1), 거절 글이 끝까지 간다(X3). */
class StrictSpotTest {
    private val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()

    @Test fun moneySendPostAndDeleteCountOverlaps() {
        assertEquals(listOf(Does.MONEY, Does.SEND, Does.POST, Does.DELETE).toSet(),
            Does.values().filter { DoesArgs(it, null, null).strictSpot }.toSet())
    }

    /** 겹친 자리의 거절은 승인을 묻기 전이다(창도 계획 횟수도 쓰지 않는다). 밀기는 버전 25와 같다. */
    @Test fun theUnsureSpotIsRefusedBeforeAnyApproval() {
        val stroke = src.substringAfter("suspend fun ToolCtx.guardedStroke(")
        assertTrue("val strict = money || (!isSwipe && doesArgs?.strictSpot == true)" in stroke)
        // 거절은 viewAt 안에서 나고, 첫 viewAt은 겹침 판정 값으로 승인(authorize(auth))보다 먼저 불린다
        assertTrue("it?.unsure == true" in src.substringAfter("private fun viewAt").substringBefore("private suspend fun ToolCtx.guardedStroke("))
        val first = stroke.indexOf("val before = viewAt(")
        assertTrue("strict, limit, loose)" in stroke.substring(first).substringBefore("\n"))
        // 27절 B(2026-12-26 허용): 겹침 거절을 푸는 것은 loosens가 참일 때뿐(does=none·승인 창 없음, WebPressByNameTest)
        assertTrue("val loose = spot != null && SpotCheck.loosens(spot.field, isSwipe || longSwipe, doesArgs?.does," in stroke)
        assertTrue(first in 0 until stroke.indexOf("authorize(auth)"))
    }

    @Test fun refusalTextsArriveWhole() {
        for (name in listOf("UNSURE_SPOT", "CUT_SPOT")) {
            val text = Regex("private const val $name = \"(.*)\"").find(src)!!.groupValues[1]
            assertEquals(name, text, ErrorDetail.clean(text))
            assertTrue(name, text.endsWith("hand off.") || text.endsWith("(phone_handoff)."))
        }
    }
}
