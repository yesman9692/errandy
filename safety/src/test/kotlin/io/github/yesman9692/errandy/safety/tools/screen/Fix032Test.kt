package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.15 시험: 시계 앱 삭제 예외(사용자 결정 2026-12-11), 화면 회전 좌표계, 떠 있는 창 경로 판정. */
class Fix032Test {
    private val clock = "com.sec.android.app.clockpackage"
    private val gclock = "com.google.android.deskclock"

    // ---------- 1. 시계 앱 삭제는 승인 없이 ----------




    // 승인 관문: 시계 앱 Delete는 승인 창 없이 실행, 메시지 앱 Delete는 승인 창
    private class S(override val visiblePackages: List<String>) : SceneFacts {
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }
    private fun auth(e: Env, a: Auth): Boolean = runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } }


    // ---------- 2. 회전 좌표계 ----------
    @Test fun landscapeUsesTheSameRotatedCoordinatesEverywhere() {
        // 가로: 화면 3120x1440, 스크린샷 비트맵 2340x1080(0.75배)
        val dw = 3120; val dh = 1440
        val kb = ShotMask.imeBoxOrNull(Box(0, 700, 3120, 1440), dw, dh, 40, 720, 168)!!
        assertEquals("키보드(가로): 창 사각형 + 위쪽 여유", Box(0, 700 - 168, 3120, 1440), kb)
        assertEquals(Box(0, 399, 2340, 1080), ShotMask.scale(listOf(kb), dw, dh, 2340, 1080).single().let { Box(it.left, it.top, it.right, it.bottom) }.let { it })
        // 비트맵이 화면과 같은 크기여도 같은 비율
        assertEquals(Box(0, 532 - 24, 3120, 1440), ShotMask.scale(listOf(kb), dw, dh, 3120, 1440, ShotMask.PAD_PX).single())
        // 85% 초과 분기와 아래 45% 띠는 현재 화면 높이(회전 좌표계)를 쓴다
        val frame = Box(0, 60, 3120, 1440)
        assertEquals(Box(0, 1440 - 1440 * 45 / 100, 3120, 1440), ShotMask.imeDecision(frame, dw, dh, 0, null, 168, true).box)
        // 가는 세로 띠 판정은 회전 좌표계의 너비·높이 비율로
        assertNull(ShotMask.imeDecision(Box(2900, 0, 3120, 1440), dw, dh, 40, 0, 168, true).box)
    }

    @Test fun edgeHandleAndSliverRulesFollowTheCurrentDisplaySize() {
        // 엣지 손잡이(80x457)는 가로 화면의 오른쪽 가장자리에서도 띠이고, 가운데 있는 같은 크기 창은 띠가 아니다
        assertTrue(EdgeOverlay.isEdgeStrip("com.sec.android.app.launcher", Box(3040, 400, 3120, 857), 3120, 1440))
        assertFalse(EdgeOverlay.isEdgeStrip("com.sec.android.app.launcher", Box(1500, 400, 1580, 857), 3120, 1440))
        assertFalse("일반 앱 창은 해당 없음", EdgeOverlay.isEdgeStrip("com.kakao.talk", Box(3040, 400, 3120, 857), 3120, 1440))
        // 알림창 판정도 같은 방식으로 현재 크기를 쓴다
        assertTrue(NoticeExposure.panelLike(listOf(Box(0, 0, 3120, 400)), 3120, 1440))
        assertFalse(NoticeExposure.panelLike(listOf(Box(0, 0, 3120, 60)), 3120, 1440))
    }

    @Test fun swipeAndTapShapeAreRotationIndependent() {
        // 48dp 기준은 밀도(dp -> px)만 쓰므로 회전과 무관
        assertTrue(GestureShape.isTapLike(100, 100, 100, 140, 3f))
        assertFalse(GestureShape.isTapLike(100, 100, 100, 600, 3f))
        val p = swipeFor(Direction.DOWN, 0, 0, 3120, 1440)
        assertEquals(listOf(1560, 1440 / 2 + 432, 1560, 1440 / 2 - 432), p.toList())
    }

    // ---------- 3. 떠 있는 창 경로 판정 ----------
    @Test fun floatingWindowRejectsOnlyPathsThatReallyCrossIt() {
        // 실측: 떠 있는 창 (45,463)~(769,590). (720,600)에서 (720,2700)으로 내려가는 긴 밀기는 창 아래에서 시작해 멀어지므로 지나가지 않는다
        val m = 3
        val l = 45 - m; val t = 463 - m; val r = 769 + m; val b = 590 + m
        assertFalse(SegmentRect.intersects(720, 600, 720, 2700, l, t, r, b))
        // 창 위를 실제로 지나는 경로는 거부
        assertTrue(SegmentRect.intersects(720, 100, 720, 2700, l, t, r, b))     // 위에서 아래로 창을 가로지름
        assertTrue(SegmentRect.intersects(720, 500, 720, 2700, l, t, r, b))     // 시작점이 창 안
        assertTrue(SegmentRect.intersects(720, 2700, 720, 560, l, t, r, b))     // 끝점이 창 안
        assertTrue(SegmentRect.intersects(0, 520, 1000, 520, l, t, r, b))       // 가로로 지남
        assertFalse(SegmentRect.intersects(900, 100, 900, 2700, l, t, r, b))    // 창 오른쪽 옆을 지남
        assertEquals("여유는 줄었다", 3, io.github.yesman9692.errandy.safety.overlay.AgentOverlay.OVERLAY_MARGIN_PX)
        // 창 모서리(여유 안)에 걸치는 경우는 거부(경계 포함)
        assertTrue(SegmentRect.intersects(720, 592, 720, 2700, l, t, r, b))
        assertFalse(SegmentRect.intersects(720, 594, 720, 2700, l, t, r, b))
    }
}
