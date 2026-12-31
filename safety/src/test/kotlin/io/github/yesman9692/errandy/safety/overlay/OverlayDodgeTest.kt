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

    // ───────── F11: 옮긴 것이 화면에 반영되기 전에 또 보기 ─────────
    /** 적은 자리(params)가 [settle] 뒤에야 실제 자리(real)가 되는 창. [bar]는 창 좌표와 화면 좌표의 차이. */
    private inner class Lagging(var params: Pair<Int, Int>, val bar: Int = 0) {
        val spot = WindowSpot()
        var real: Pair<Int, Int>? = params.first to params.second + bar
        fun settle() { real = params.first to params.second + bar }
        /** AgentOverlay.dodge와 같은 순서. 옮겼으면 true. */
        fun dodge(vararg blocks: Box): Boolean {
            val now = spot.screen(real, params)
            if (!OverlayDodge.hits(Box(now.first, now.second, now.first + w, now.second + h), null, blocks.toList(), m)) return false
            val to = OverlayDodge.choose(tall, w, h, now, listOf(now.first), null, blocks.toList(), m)!!
            params = spot.move(real, params, to); return true
        }
        fun shown() = Box(params.first, params.second + bar, params.first + w, params.second + bar + h)
    }
    private val card = Box(40, 350, 1040, 1500)
    private fun inside(r: Box) = r.top >= tall.top && r.bottom <= tall.bottom && r.left >= tall.left && r.right <= tall.right

    @Test fun `F11 반영되기 전에 이어서 두 번 봐도 한 번만 옮긴다`() {
        for (bar in listOf(0, 80)) {
            val win = Lagging(36 to 368 - bar, bar)
            assertTrue(win.dodge(card)); val once = win.shown()
            win.dodge(card)
            assertEquals("상태 막대 $bar", once, win.shown()); assertTrue("${win.shown()}", inside(win.shown()))
            win.settle(); assertFalse(win.dodge(card)); assertEquals(once, win.shown())
        }
    }

    @Test fun `F11 자리는 늘 화면 안으로 자른다`() {
        assertEquals(36 to tall.bottom - h, OverlayDodge.clamp(tall, w, h, 36 to 9_000))
        assertEquals(tall.left to tall.top, OverlayDodge.clamp(tall, w, h, -500 to -500))
        assertEquals("창이 더 크면 왼쪽 위", 0 to 80, OverlayDodge.clamp(tall, 2_000, 5_000, 300 to 300))
    }

    @Test fun `F11 비킨 것이 반영되기 전에 원래 자리로 돌아가도 다음 셈이 맞다`() {
        val win = Lagging(36 to 288, 80); val first = win.params
        assertTrue(win.dodge(card))
        win.spot.moving(win.real, win.params); win.params = first // AgentOverlay.goHome
        assertEquals(36 to 368, win.spot.screen(win.real, win.params))
        assertTrue(win.dodge(card)); assertTrue(inside(win.shown())); assertFalse(OverlayDodge.hits(win.shown(), null, listOf(card), m))
    }

    @Test fun `F11 붙인 뒤 아직 놓이지 않았으면 적어 둔 자리로 셈한다`() {
        val win = Lagging(36 to 368); win.real = null
        assertTrue(win.dodge(card)); val once = win.shown(); win.dodge(card); assertEquals(once, win.shown()); assertTrue(inside(once))
    }

    @Test fun `F11 여쭤보는 창이 닫히고 피할 창이 없어진 다음 한 번 돌아간다`() {
        val r = ReturnAfterAsk()
        assertFalse(r.now(0, false))
        r.closed(); assertFalse("창이 닫히는 중", r.now(1, false)); assertFalse("지문 창", r.now(0, true)); assertTrue(r.now(0, false))
        r.done(); assertFalse(r.now(0, false))
        r.closed(); r.opened(); assertFalse("다시 여쭤보는 중", r.now(0, false))
    }
}
