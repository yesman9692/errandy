package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * alpha.6 M7 작은 창 치우기·꺼내기(A6-FR-080~091, A6-AC-080~088). 규칙은 순수 함수로, 창 모양은 소스 구조로 확인한다.
 * 실제 끌기·깜빡임·뒤로 가기 손짓·카톡/은행 위 모양·녹화에 얇게만 보이는지는 **실기 필요**(V-14, V-5).
 */
class DockRulesTest {
    private val d = 3f // 밀도
    private val sw = 1080

    // ---------- AC-080 ----------
    @Test fun sixtyPercentOutsideTheRightEdgeDocksButFortyPercentDoesNot() {
        val w = 800
        assertEquals(DockSide.RIGHT, DockRules.dockSideOnDrop(sw - (w * 0.4).toInt(), w, sw)) // 60%가 오른쪽 밖
        assertNull(DockRules.dockSideOnDrop(sw - (w * 0.6).toInt(), w, sw))                    // 40%만 밖
        assertEquals(DockSide.LEFT, DockRules.dockSideOnDrop(-(w * 0.6).toInt(), w, sw))
        assertNull(DockRules.dockSideOnDrop(-(w * 0.4).toInt(), w, sw))
        assertEquals("정확히 절반도 숨긴다", DockSide.RIGHT, DockRules.dockSideOnDrop(sw - w / 2, w, sw))
        assertNull("화면 안", DockRules.dockSideOnDrop(100, w, sw))
        assertNull("폭을 모르면", DockRules.dockSideOnDrop(-500, 0, sw))
    }

    @Test fun handleSizesMatchTheSpec() {
        assertEquals(12, DockRules.HANDLE_W_DP); assertEquals(56, DockRules.HANDLE_H_DP); assertEquals(48, DockRules.HIT_INWARD_DP)
        assertEquals((60 * d).toInt(), DockRules.handleWidthPx(d)); assertEquals((56 * d).toInt(), DockRules.handleHeightPx(d))
        assertEquals(0, DockRules.handleLeft(DockSide.LEFT, sw, 180)); assertEquals(sw - 180, DockRules.handleLeft(DockSide.RIGHT, sw, 180))
    }

    // ---------- AC-081 ----------
    @Test fun pullingInwardMoreThanTwentyFourDpBringsItBack() {
        assertTrue(DockRules.pulledOut(DockSide.LEFT, 30 * d, d)); assertFalse(DockRules.pulledOut(DockSide.LEFT, 20 * d, d))
        assertTrue(DockRules.pulledOut(DockSide.RIGHT, -30 * d, d)); assertFalse(DockRules.pulledOut(DockSide.RIGHT, 30 * d, d)) // 바깥쪽으로 끌면 아니다
        assertFalse("정확히 24dp는 아직", DockRules.pulledOut(DockSide.LEFT, 24 * d, d))
    }

    @Test fun restoredPositionIsTwelveDpInsideTheEdgeAtTheSameHeight() {
        assertEquals((12 * d).toInt(), DockRules.restoredLeft(DockSide.LEFT, 700, sw, d))
        assertEquals(sw - 700 - (12 * d).toInt(), DockRules.restoredLeft(DockSide.RIGHT, 700, sw, d))
        assertEquals("창이 화면보다 넓어도 음수가 되지 않는다", 0, DockRules.restoredLeft(DockSide.RIGHT, 2000, sw, d))
    }

    // ---------- AC-082 ----------
    private class MemPrefs : DockPrefs { val m = HashMap<String, String>(); override fun getString(key: String) = m[key]; override fun putString(key: String, value: String) { m[key] = value } }

    @Test fun sideHeightAndHiddenAreRemembered() {
        val p = MemPrefs(); val store = OverlayDockStore(p)
        assertEquals(DockState(DockSide.LEFT, DockRules.DEFAULT_Y_FRAC, false), store.load())
        store.save(DockState(DockSide.RIGHT, 0.37f, true))
        assertEquals(DockState(DockSide.RIGHT, 0.37f, true), OverlayDockStore(p).load())
    }

    @Test fun brokenStoredValuesFallBackAndHeightIsClamped() {
        val p = MemPrefs(); p.m[OverlayDockStore.K_SIDE] = "up"; p.m[OverlayDockStore.K_Y] = "NaN"; p.m[OverlayDockStore.K_HIDDEN] = "yes"
        assertEquals(DockState(DockSide.LEFT, DockRules.DEFAULT_Y_FRAC, false), OverlayDockStore(p).load())
        p.m[OverlayDockStore.K_Y] = "7.5"; assertEquals(1f, OverlayDockStore(p).load().yFrac)
        p.m[OverlayDockStore.K_Y] = "-2"; assertEquals(0f, OverlayDockStore(p).load().yFrac)
    }

    @Test fun rotationKeepsTheSameHeightRatioAndPullsOffscreenHeightsBackIn() {
        assertEquals(1200, DockRules.topFor(0.5f, 2400, 168)); assertEquals(540, DockRules.topFor(0.5f, 1080, 168))
        assertEquals("저장한 높이가 화면 밖이면 화면 안으로", 1080 - 168, DockRules.topFor(0.99f, 1080, 168))
        assertEquals(0.5f, DockRules.yFracOf(1200, 2400), 0.0001f)
        assertEquals(0, DockRules.topFor(0.2f, 100, 168))
    }

    // ---------- AC-085 ----------
    @Test fun attentionStatesAreBlockedPausedStoppedOnly() {
        assertFalse(DockRules.needsAttention(false, false, false))
        assertTrue(DockRules.needsAttention(true, false, false)); assertTrue(DockRules.needsAttention(false, true, false)); assertTrue(DockRules.needsAttention(false, false, true))
        assertTrue("마지막 도구가 오류로 끝난 막힘 표정(Mood.ERROR)도 주의 상태", DockRules.needsAttention(false, false, false, error = true))
    }

    @Test fun alertBlinksThreeTimesAtHalfSecondThenStaysOrange() {
        val seq = (0..6).map { DockRules.alertVisible(it * 500L) }
        assertEquals(listOf(true, false, true, false, true, false, true), seq)
        for (t in listOf(3000L, 3500L, 10_000L, 600_000L)) assertTrue(DockRules.alertVisible(t))
    }

    @Test fun startBlinkIsTwoBlinksThenNormal() {
        assertEquals(listOf(true, false, true, false, true), (0..4).map { DockRules.startBlinkVisible(it * 500L) })
        assertTrue(DockRules.startBlinkVisible(60_000L))
    }

    // ---------- 소스 구조(창 모양, A6-AC-083·084·086~088) ----------
    private val overlay = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/AgentOverlay.kt").readText()
    private fun fn(name: String): String {
        val i = overlay.indexOf("private fun $name(") .takeIf { it >= 0 } ?: overlay.indexOf("fun $name(")
        assertTrue(name, i >= 0)
        var depth = 0; var j = overlay.indexOf('{', i); val start = j
        while (j < overlay.length) { if (overlay[j] == '{') depth++ else if (overlay[j] == '}') { depth--; if (depth == 0) break }; j++ }
        return overlay.substring(start, j + 1)
    }

    @Test fun handleTapOnlyBringsTheWindowBackAndNeverStops() {
        // 손잡이 손짓에는 정지 길이 없다(정지는 나온 작은 창의 [정지] 단추, 상주 알림의 [긴급 정지]는 그대로, A6-FR-084)
        val handler = overlay.substring(overlay.indexOf("handleView.setOnTouchListener"), overlay.indexOf("접근성 사용자용 동작"))
        assertTrue(handler.contains("undock()")); assertFalse(handler.contains("onStop")); assertFalse(handler.contains("onPause")); assertFalse(handler.contains("WorkSession"))
        assertEquals("onStop은 정지 단추 한 곳에서만 부른다", 1, Regex("""\bonStop\(\)""").findAll(overlay).count())
        val svc = File("../app/src/main/kotlin/io/github/yesman9692/errandy/app/ServerService.kt").takeIf { it.exists() }?.readText().orEmpty()
        if (svc.isNotEmpty()) assertTrue("상주 알림의 긴급 정지는 그대로", svc.contains("ACTION_EMERGENCY_STOP"))
    }

    @Test fun alertNeverBringsTheWindowBackOnItsOwn() {
        assertFalse("주의 상태는 손잡이 색만 바꾼다", fn("updateAlert").contains("undock"))
        assertFalse(fn("paintHandle").contains("undock"))
        assertTrue(fn("updateAlert").contains("if (!docked) return"))
    }

    @Test fun touchingTheWindowOrHandleIsNotAHumanTouchForTheTask() {
        for (name in listOf("dockTo", "undock", "relayoutDock")) {
            val b = fn(name)
            for (bad in listOf("WorkSession", "pauseNow", "stopNow", "ClickAudit", "PolicyRuntime")) assertFalse("$name 에 $bad", b.contains(bad))
        }
        val drag = overlay.substring(overlay.indexOf("val drag = View.OnTouchListener"), overlay.indexOf("handleView.setOnTouchListener"))
        assertFalse(drag.contains("WorkSession") || drag.contains("pause") || drag.contains("record"))
    }

    @Test fun dockedRootIsTheHandleSoCrossingAndCaptureTreatThatAsTheWindow() {
        // 손잡이로 바뀌면 보이는 자식은 손잡이 하나뿐이라 창의 사각형이 곧 손잡이 사각형이다(contains·screenRect·captureHidden이 그대로 손잡이를 다룬다, A6-FR-087·088)
        val dock = fn("dockTo")
        assertTrue(dock.contains("c === hb") && dock.contains("View.GONE"))
        assertTrue(fn("screenRect").contains("val r = root")); assertTrue(fn("contains").contains("val r = root"))
        assertTrue(fn("applyVisibility").contains("captureHidden || handoffHidden")) // 찍기·사람 차례 카드 동안 손잡이도 숨는다
        assertTrue(overlay.contains("systemGestureExclusionRects")) // 뒤로 가기 손짓 제외 영역(A6-FR-090)
        assertTrue(overlay.contains("FLAG_LAYOUT_NO_LIMITS"))
    }

    @Test fun accessibilityActionNamesExistInBothLanguages() {
        val res = File("src/main/res")
        val en = ResStrings.en(res); val ko = ResStrings.ko(res)
        for (k in listOf("a_overlay_dock_action", "a_overlay_undock_action", "a_overlay_handle_desc", "cap_saved", "cap_saved_fin")) { assertTrue(k, en.get(k).isNotBlank()); assertTrue(k, ko.get(k).isNotBlank()) }
        assertEquals("작은 창 치우기", ko.get("a_overlay_dock_action")); assertEquals("Bring back the small window", en.get("a_overlay_undock_action"))
    }
}
