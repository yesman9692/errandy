package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.StatusRules
import io.github.yesman9692.errandy.safety.tools.Risk
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.12 시험: 키보드 칠하기 회귀, status 일관성, 가로 스크롤 판정, 모양 판정 홈 오판, 잠금 해제 검사(L-32), 스마트홈 앱(L-34). */
class Fix029Test {
    private val dw = 1440; private val dh = 3120
    private val launcher = "com.sec.android.app.launcher"

    // ---------- 1. 키보드 칠하기 ----------
    @Test fun normalBottomKeyboardIsPaintedByItsBoundsFloor() {
        val win = Box(0, 1775, 1440, 3120)
        val b = ShotMask.imeBoxOrNull(win, dw, dh, nodeCount = 40, nodesTop = 1800, marginPx = 168)!!
        assertTrue("창 사각형 위쪽보다 아래로 내려가지 않는다", b.top <= win.top)
        assertTrue(b.bottom >= win.bottom && b.left <= win.left && b.right >= win.right)
        assertEquals("노드가 안쪽이면 창 사각형 + 위쪽 64dp 여유(0.2.15)", Box(0, 1775 - 168, 1440, 3120), ShotMask.imeBoxOrNull(win, dw, dh, 40, 1800, 168))
        assertEquals("노드를 못 읽어도 창 사각형 + 여유", Box(0, 1775 - 168, 1440, 3120), ShotMask.imeBoxOrNull(win, dw, dh, 0, null, 168))
        assertEquals("후보 줄이 창 위에 붙으면 위로 넓힌다", 1500 - 168, ShotMask.imeBoxOrNull(win, dw, dh, 40, 1500, 168)!!.top)
    }

    @Test fun fullScreenFrameKeyboardWindowDoesNotBlackOutTheScreen() {
        // 실측 회귀: frame이 (0,127~1440,3120)으로 화면 거의 전체 - 0.2.9~0.2.11은 화면 전체를 칠했다
        val frame = Box(0, 127, 1440, 3120)
        assertNull("닫혔거나 노드가 없으면(보일 키가 없다) 칠하지 않는다", ShotMask.imeBoxOrNull(frame, dw, dh, 0, null, 168))
        assertEquals("0.2.13 M-23: 노드가 1개 이상이면(클립보드·이모지 같은 노드 적은 화면) 칠한다", Box(0, 2000 - 168, 1440, 3120), ShotMask.imeBoxOrNull(frame, dw, dh, 3, 2000, 168))
        val band = ShotMask.imeBoxOrNull(frame, dw, dh, 40, 1900, 168)!!
        assertEquals("노드가 충분하면 노드 맨 위 − 여유부터 아래까지만", Box(0, 1900 - 168, 1440, 3120), band)
        assertTrue("화면 전체가 아니다", band.top > 1000)
    }

    @Test fun noKeyboardWindowOrNonKeyboardShapesArePaintedNot() {
        assertNull("빈 사각형", ShotMask.imeBoxOrNull(Box(0, 0, 0, 0), dw, dh, 40, 0, 168))
        assertNull("높이 0", ShotMask.imeBoxOrNull(Box(0, 2000, 1440, 2000), dw, dh, 40, 2000, 168))
        assertNull("화면 밖", ShotMask.imeBoxOrNull(Box(0, 3200, 1440, 3500), dw, dh, 40, 3200, 168))
        assertNull("오른쪽 가장자리 가는 세로 띠(키보드가 아니다)", ShotMask.imeBoxOrNull(Box(1353, 0, 1440, 3120), dw, dh, 40, 0, 168))
        // 떠 있는 키보드(너비 70%, 높이 25%)는 칠한다 - 애매하면 칠하는 쪽
        val floating = Box(200, 1500, 1200, 2300)
        assertEquals(floating, ShotMask.imeBoxOrNull(floating, dw, dh, 40, 1600, 168)!!.let { Box(it.left, floating.top, it.right, it.bottom) })
        assertTrue(ShotMask.imeBoxOrNull(floating, dw, dh, 0, null, 168) != null)
    }

    @Test fun paintedKeyboardNeverStartsBelowTheWindowForNormalWindows() {
        val win = Box(0, 1775, 1440, 3120)
        for (nc in listOf(0, 5, 9, 10, 100)) for (nt in listOf(null, 0, 1775, 2000, 3000, 5000)) for (m in listOf(0, 48, 168)) {
            val r = ShotMask.imeBoxOrNull(win, dw, dh, nc, nt, m)!!
            assertTrue("nc=$nc nt=$nt m=$m", r.top <= win.top && r.bottom >= win.bottom && r.left <= win.left && r.right >= win.right)
        }
    }

    // ---------- 3. status 일관성 ----------
    @Test fun statusValuesAreMadeConsistentFromTheBlockReason() {
        val s = JSONObject().put("hidden_screen", false).put("foreground", "com.sec.android.app.launcher").put("block_reason", "blocked_app").put("claude_app_foreground", true)
        StatusRules.enforceConsistency(s)
        assertTrue(s.getBoolean("hidden_screen")); assertTrue(s.isNull("foreground")); assertFalse(s.has("claude_app_foreground"))
        val n = JSONObject().put("hidden_screen", false).put("foreground", "x").put("block_reason", "notice_panel")
        StatusRules.enforceConsistency(n); assertTrue(n.getBoolean("hidden_screen")); assertTrue(n.isNull("foreground"))
        val ok = JSONObject().put("hidden_screen", false).put("foreground", "com.kakao.talk")
        StatusRules.enforceConsistency(ok); assertEquals("com.kakao.talk", ok.getString("foreground")); assertFalse(ok.getBoolean("hidden_screen"))
        val prot = JSONObject().put("hidden_screen", false).put("foreground", JSONObject.NULL).put("block_reason", "protected_screen")
        StatusRules.enforceConsistency(prot); assertFalse("보호 화면은 가림 표시를 바꾸지 않는다", prot.getBoolean("hidden_screen"))
    }

    // ---------- 4. 가로 스크롤 판정 ----------
    @Test fun horizontalScrollLayoutByChildPlacement() {
        assertTrue(ScrollLayout.horizontal(listOf(Box(0, 100, 300, 400), Box(320, 100, 620, 400), Box(640, 100, 940, 400))))
        assertFalse("세로 목록", ScrollLayout.horizontal(listOf(Box(0, 100, 1000, 300), Box(0, 320, 1000, 520), Box(0, 540, 1000, 740))))
        assertFalse("자식 하나", ScrollLayout.horizontal(listOf(Box(0, 0, 100, 100))))
        assertFalse("자식 없음", ScrollLayout.horizontal(emptyList()))
    }

    // ---------- 6. 노드 모양 판정이 홈을 최근 앱으로 오판하지 않는다 ----------
    private fun n(cls: String, w: Int, h: Int, left: Int, click: Boolean = false, text: Boolean = false) = ShapeNode(cls, "", w, h, left, click, text)

    @Test fun homeMeasuredShapeIsNotRecents() {
        // 실측 홈: nodes=79 icons=16 cards=16 (카드로 센 것은 화면을 거의 다 덮는 페이지·홈 컨테이너)
        val containers = (0 until 16).map { n("android.widget.FrameLayout", 1440, 2900 + it, if (it % 2 == 0) 0 else 0) }
        val icons = (0 until 16).map { n("android.widget.TextView", 200, 240, it * 80, click = true, text = true) }
        val images = (0 until 18).map { n("android.widget.ImageView", 160, 160, it * 70) }
        val home = containers + icons + images
        assertFalse(RecentsShape.looks(home, launcher, dw, dh))
        // 컨테이너의 왼쪽 위치가 달라도(옆 페이지 일부) 화면 거의 전체를 덮는 노드는 카드가 아니다
        val shifted = (0 until 4).map { n("android.widget.FrameLayout", 1440, 2900, it * 300) }
        assertFalse(RecentsShape.looks(shifted + icons, launcher, dw, dh))
    }

    @Test fun recentsMeasuredShapeIsRecentsEvenWithRecommendedAppsRow() {
        val cards = (0 until 3).map { n("android.view.View", 900, 1700, 60 + it * 960) }
        val row = (0 until 6).map { n("android.widget.TextView", 220, 260, it * 230, click = true, text = true) }
        assertTrue(RecentsShape.looks(cards + row, launcher, dw, dh))
    }

    @Test fun homeClassSkipsShapeAndIsRecognizedBySimpleName() {
        assertTrue(RecentsState.isHomeClass("com.sec.android.app.launcher.Launcher"))
        assertTrue(RecentsState.isHomeClass("com.sec.android.app.launcher.activities.LauncherActivity"))
        assertFalse(RecentsState.isHomeClass("com.android.quickstep.RecentsActivity"))
        assertFalse("패키지 경로의 launcher 낱말에 속지 않는다", RecentsState.isHomeClass("com.sec.android.app.launcher.quickstep.TaskPanel"))
        assertTrue(RecentsState.isRecentsClass("com.android.quickstep.RecentsActivity"))
    }

    // ---------- L-32: 잠금 해제 직후 한 번 검사 ----------
    @Test fun lockedWatchMarksUnlockCheckThenOneShotBounceAfterUnlock() {
        val now = 1_000_000L
        // 감시가 켜진 동안 잠금 화면에서 차단 앱이 보이면: 되튕기지 않고 표시만
        assertEquals(LaunchWatch.Action.MARK_UNLOCK_CHECK, LaunchWatch.decide(now, true, false, true, 0L, 0, true))
        assertEquals("잠금 중 차단 앱이 없으면 아무것도 안 한다", LaunchWatch.Action.NONE, LaunchWatch.decide(now, true, false, true, 0L, 0, false))
        // 감시가 꺼진 상태(정지·작업과 무관)의 잠금 화면 결제에는 표시가 생기지 않는다
        assertEquals(LaunchWatch.Action.NONE, LaunchWatch.decide(now, false, false, true, 0L, 0, true))
        // 잠금이 풀리고 감시 창은 이미 끝났지만 표시가 있으면 그 한 번은 되튕긴다
        assertEquals(LaunchWatch.Action.BOUNCE, LaunchWatch.decide(now + 60_000, false, true, false, 0L, 0, true))
        // 표시도 감시도 없으면 평소 결제를 건드리지 않는다
        assertEquals(LaunchWatch.Action.NONE, LaunchWatch.decide(now + 60_000, false, false, false, 0L, 0, true))
        // 표시가 있어도 차단 앱이 없으면 아무 일 없음
        assertEquals(LaunchWatch.Action.NONE, LaunchWatch.decide(now + 60_000, false, true, false, 0L, 0, false))
        // 감시가 켜져 있으면 풀린 뒤 평소처럼
        assertEquals(LaunchWatch.Action.BOUNCE, LaunchWatch.decide(now, true, false, false, 0L, 0, true))
    }

    @Test fun unlockCheckMarkIsOneShotExpiresAndStopButtonClearsIt() {
        LaunchWatch.consumeUnlockCheck()
        assertFalse(LaunchWatch.unlockCheckPending(1_000L))
        LaunchWatch.markUnlockCheck(1_000L)
        assertTrue(LaunchWatch.unlockCheckPending(1_000L + LaunchWatch.UNLOCK_CHECK_MS - 1))
        assertFalse("5분이 지나면 만료", LaunchWatch.unlockCheckPending(1_000L + LaunchWatch.UNLOCK_CHECK_MS))
        LaunchWatch.consumeUnlockCheck()
        assertFalse("한 번 쓰면 지운다", LaunchWatch.unlockCheckPending(2_000L))
        LaunchWatch.markUnlockCheck(1_000L)
        LaunchWatch.disarm() // 정지 단추
        assertFalse("정지 단추는 표시도 지운다", LaunchWatch.unlockCheckPending(2_000L))
        assertEquals(5 * 60_000L, LaunchWatch.UNLOCK_CHECK_MS)
    }

    // ---------- L-34: 스마트홈 앱 ----------
    private val st = "com.samsung.android.oneconnect"
    private val home = "com.google.android.apps.chromecast.app"


}
