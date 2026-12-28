package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.tools.screen.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 17.1 A1·A3: 작은 창이 비키는 자리. */
class OverlayDodgeTest {
    private val m = 16
    private val w = 700
    private val h = 120

    private fun pick(area: Box, now: Pair<Int, Int>, path: IntArray? = null, blocks: List<Box> = emptyList()): Pair<Int, Int>? {
        val at = OverlayDodge.choose(area, w, h, now, listOf(now.first, 24, area.right - w - 24), path, blocks, m) ?: return null
        val r = Box(at.first, at.second, at.first + w, at.second + h)
        assertTrue("화면 안: $r", r.left >= area.left && r.top >= area.top && r.right <= area.right && r.bottom <= area.bottom)
        assertFalse("겹치지 않음: $r", OverlayDodge.hits(r, path, blocks, m))
        return at
    }

    private val tall = Box(0, 80, 1080, 2200)
    private val wide = Box(0, 60, 2200, 1000)

    @Test fun `A1 누를 점을 가리면 가장 가까운 위나 아래로`() {
        val at = pick(tall, 36 to 270, path = intArrayOf(200, 330, 200, 330))!!
        assertEquals(36, at.first)
        assertTrue(at.second in (330 - m - h - 2)..(330 + m + 2))
    }

    @Test fun `A1 세로로 긴 밀기, 가로, 분할, 키보드`() {
        assertNotNull(pick(tall, 36 to 270, path = intArrayOf(540, 1800, 540, 300))) // 옆으로는 좁아 위아래를 찾는다
        assertNotNull(pick(wide, 36 to 200, path = intArrayOf(400, 800, 400, 100)))
        assertNotNull("분할: 화면 전체에서 고른다", pick(tall, 36 to 270, path = intArrayOf(300, 100, 300, 1100)))
        assertNotNull(pick(tall, 36 to 1500, path = intArrayOf(200, 1560, 200, 1560), blocks = listOf(Box(0, 1400, 1080, 2200))))
    }

    @Test fun `A1 자리가 없으면 없다고 답한다`() {
        assertNull(pick(tall, 36 to 270, blocks = listOf(Box(0, 0, 1080, 2300))))
        assertNull("화면을 다 쓰는 밀기 둘", pick(Box(0, 0, 720, 200), 10 to 40, path = intArrayOf(360, 0, 360, 199)))
    }

    @Test fun `A3 처음 자리만 기억하고, 사용자가 옮기면 잊는다`() {
        val home = DodgeHome()
        assertNull(home.takeBack())
        home.leaving(36, 270); home.leaving(36, 900)
        assertEquals(36 to 270, home.takeBack())
        assertFalse(home.away)
        home.leaving(36, 270); home.forget()
        assertNull(home.takeBack())
    }

    @Test fun `A3 비키기는 저장값을 건드리지 않고, 누름 전후로 부른다`() {
        val overlay = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/AgentOverlay.kt").readText()
        val dodge = overlay.substring(overlay.indexOf("fun dodge("), overlay.indexOf("fun largestSize("))
        for (no in listOf("dockStore", "dockTo(")) assertFalse(no, dodge.contains(no))
        assertFalse(Regex("dock(Side|YFrac) = ").containsMatchIn(dodge))
        val tools = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        val stroke = tools.substring(tools.indexOf("private suspend fun ToolCtx.guardedStroke("), tools.indexOf("private fun ToolCtx.plainStroke("))
        val first = stroke.indexOf("WorkSession.dodge(")
        val auth = stroke.indexOf("authorize(auth)")
        val again = stroke.indexOf("WorkSession.dodge(", auth)
        assertTrue(first in 1 until auth && again > auth && again < stroke.indexOf("svc.dispatchStroke("))
    }
}
