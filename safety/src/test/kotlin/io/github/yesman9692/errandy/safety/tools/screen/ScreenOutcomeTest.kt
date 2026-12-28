package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.DenyCauses
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 17.2 B1·B2: 결과를 단정하지 않는다. */
class ScreenOutcomeTest {
    private val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()

    private fun changed(moved: Boolean?, noNodes: Boolean = false, enter: Boolean = false) = JSONObject().also { ScreenOutcome.changed(it, moved, noNodes, enter) }
    private fun scroll(moved: Boolean?, noNodes: Boolean = false, side: String? = null) = JSONObject().also { ScreenOutcome.scroll(it, moved, noNodes, side) }

    @Test fun `B1 changed와 moved는 true 아니면 null, null에는 안내`() {
        assertEquals(true, changed(true).get("changed"))
        assertFalse(changed(true).has("note"))
        for (m in listOf(false, null)) {
            assertEquals(JSONObject.NULL, changed(m).get("changed"))
            assertEquals(ScreenOutcome.PRESS_NOTE, changed(m).getString("note"))
            assertEquals(JSONObject.NULL, scroll(m).get("moved"))
            assertEquals(ScreenOutcome.SCROLL_NOTE, scroll(m).getString("note"))
        }
        assertEquals(true, scroll(true).get("moved"))
        assertFalse(scroll(true).has("note"))
        assertEquals("옆 안내가 먼저", "side", scroll(false, side = "side").getString("note"))
        val none = changed(true, noNodes = true)
        assertEquals(JSONObject.NULL, none.get("changed")); assertTrue(none.getBoolean("no_nodes")); assertFalse(none.has("note"))
        assertEquals(JSONObject.NULL, scroll(true, noNodes = true).get("moved"))
    }

    @Test fun `B1 submitted true는 나오지 않는다 - 보냈으면 enter_sent와 안내`() {
        val sent = ScreenOutcome.enter(JSONObject(), true)
        assertTrue(sent.getBoolean("enter_sent")); assertFalse(sent.has("submitted"))
        assertEquals(false, ScreenOutcome.enter(JSONObject(), false).get("submitted"))
        for (m in listOf(true, null)) assertEquals(ScreenOutcome.ENTER_NOTE, changed(m, enter = true).getString("note"))
        assertFalse(src.contains("put(\"submitted\""))
        assertFalse(src.contains("put(\"moved\""))
        assertFalse(src.contains("put(\"changed\""))
    }

    @Test fun `B2 획을 못 놓은 것만 삼키고 정지·일시정지·막은 앱·승인 거절은 오류`() {
        for (cause in listOf(DenyCauses.OVERLAY_IN_PATH, DenyCauses.OTHER_WINDOW_IN_PATH)) assertTrue(cause, ScreenOutcome.strokeOnlyFailed(deniedBy(cause)))
        assertTrue(ScreenOutcome.strokeOnlyFailed(ToolException(ErrorCode.TARGET_CHANGED, "x")))
        for (cause in listOf(DenyCauses.BLOCKED_APP, DenyCauses.POLICY, DenyCauses.PROTECTED_SCREEN)) assertFalse(cause, ScreenOutcome.strokeOnlyFailed(deniedBy(cause)))
        for (code in listOf(ErrorCode.STOPPED, ErrorCode.PAUSED, ErrorCode.APPROVAL_DENIED, ErrorCode.APPROVAL_TIMEOUT)) assertFalse("$code", ScreenOutcome.strokeOnlyFailed(ToolException(code, "x")))
    }

    @Test fun `이미 밀린 화면은 새로 읽어 알아보고 한 번 더 긋지 않는다`() {
        // 대신 긋기는 "새로 읽어도 안 바뀜"일 때만이다: 견주는 두 값 모두 저장분을 비우는 windowSig로 읽는다
        val scroll = src.substring(src.indexOf("class ScrollTool"), src.indexOf("class GestureTool"))
        assertFalse(scroll.contains("NodeReader.signature("))
        assertTrue(scroll.contains("val before = c.windowSig(winId)"))
        assertEquals(2, Regex("after = c\\.windowSig\\(winId, before\\)").findAll(scroll).count())
        assertTrue(scroll.contains("if (!needDoes && (!done || moved == false))"))
    }
}
