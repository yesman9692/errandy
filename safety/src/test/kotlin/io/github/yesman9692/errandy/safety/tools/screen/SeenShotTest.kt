package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.ToolHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** 27절 B의 조건: 방금 그 창의 사진을 본 뒤에만. */
class SeenShotTest {
    @Before fun clear() = SeenShot.clearForTest()

    private fun shot() = SeenShot.put("a", setOf(7), 1_000)

    @Test fun `no picture, other connection, other window and old picture do not count`() {
        assertFalse(SeenShot.covers("a", 7, 1_000))
        shot()
        assertTrue(SeenShot.covers("a", 7, 2_000))
        assertFalse(SeenShot.covers("b", 7, 2_000))
        assertFalse(SeenShot.covers("a", 8, 2_000))
        assertTrue(SeenShot.covers("a", 7, 1_000 + SeenShot.TTL_MS))
        assertFalse(SeenShot.covers("a", 7, 1_001 + SeenShot.TTL_MS))
        SeenShot.put("", setOf(7), 1_000)
        assertFalse(SeenShot.covers("", 7, 1_000))
    }

    @Test fun `any operation makes the picture old, reads do not`() {
        for (read in listOf("read_screen", "screenshot", "wait", "notifications", "status")) { shot(); SeenShot.afterCommand(read, null); assertTrue(read, SeenShot.covers("a", 7, 2_000)) }
        for (op in listOf("tap", "long_press", "gesture", "scroll", "type", "global", "open_app", "intent", "reply_notification", "handoff", "new_tool")) {
            shot(); SeenShot.afterCommand(op, null); assertFalse(op, SeenShot.covers("a", 7, 2_000))
        }
        // 조작은 실패해도 비운다. 누름이 아무것도 안 보내고 안내로 끝난 것만 남긴다
        shot(); SeenShot.afterCommand("tap", ErrorCodes.ACTION_FAILED); assertFalse(SeenShot.covers("a", 7, 2_000))
        shot(); SeenShot.afterCommand("type", ErrorCodes.BAD_ARGS); assertFalse(SeenShot.covers("a", 7, 2_000))
        for (e in listOf(ErrorCodes.BAD_ARGS, ErrorCodes.PRESS_BY_XY, ErrorCodes.LOOK_FIRST)) { shot(); SeenShot.afterCommand("tap", e); assertTrue(e, SeenShot.covers("a", 7, 2_000)) }
    }

    @Test fun `only a press that 27 would have refused needs the picture`() {
        assertFalse(SpotCheck.onlyByB("담기", listOf("담기"), emptyList(), unsure = false))
        assertTrue(SpotCheck.onlyByB("담기", listOf("담기"), emptyList(), unsure = true))
        assertTrue(SpotCheck.onlyByB("담기", listOf("닫기"), emptyList(), unsure = false))
    }

    @Test fun `the message is short and the press path asks for the picture`() {
        assertTrue(SpotCheck.LOOK_FIRST.length <= 300)
        // 검수 M-10: Claude가 부를 수 있는 도구 이름만
        assertTrue(SpotCheck.LOOK_FIRST.contains("phone_screen mode=image"))
        ToolHints.NAME_REGEX.findAll(SpotCheck.LOOK_FIRST).forEach { assertTrue(it.value, it.value in ToolHints.PUBLIC_TOOL_NAMES) }
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        assertEquals(1, Regex("SeenShot\\.put\\(").findAll(src).count())
        assertTrue(src.contains("needsLook && SpotCheck.onlyByB(spot.label, names, exact, v.unsure) && !SeenShot.covers(channel, v.windowId,"))
        // 자리만 알려 주는 D의 확인만 사진 없이
        assertEquals(1, Regex("needsLook = false").findAll(src).count())
    }
}
