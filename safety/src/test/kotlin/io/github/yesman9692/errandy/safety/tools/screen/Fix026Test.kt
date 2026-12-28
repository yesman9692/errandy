package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.InMemoryStore
import io.github.yesman9692.errandy.safety.policy.DevStatus
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.ScreenUnavailable
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.6 반려 수정 시험: 제자리·짧은 밀기(H-2), 홈 화면 위젯(H-3), 연결 중지 영구 저장(M-17), 앱 열기 직전 재확인(L-31). */
class Fix026Test {
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val launcher = "com.sec.android.app.launcher"

    private class FakeScene(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"),
        override val unknownApp: Boolean = false, override val protectedHit: Boolean = false, override val noticePanelOpen: Boolean = false,
    ) : SceneFacts { override val primaryPackage: String? get() = visiblePackages.firstOrNull() }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }
    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }
    private fun auth(e: Env, a: Auth): Boolean = runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } }

    // ---------- H-2: 제자리·짧은 밀기 = 탭 ----------
    @Test fun shortOrInPlaceSwipeIsTapLike() {
        assertTrue("제자리", GestureShape.isTapLike(500, 900, 500, 900, 3f))
        assertTrue("몇 px", GestureShape.isTapLike(500, 900, 505, 903, 3f))
        assertTrue("47dp(밀도 3 = 141px)", GestureShape.isTapLike(0, 0, 141, 0, 3f))
        assertFalse("48dp 이상(144px)", GestureShape.isTapLike(0, 0, 144, 0, 3f))
        assertFalse("긴 밀기", GestureShape.isTapLike(100, 2000, 100, 800, 3f))
        assertTrue("밀도를 모르면 1로", GestureShape.isTapLike(0, 0, 40, 0, 0f))
    }

    @Test fun swipeSamplesCoverStartMiddleEnd() {
        assertEquals(listOf(0 to 0, 25 to 100, 50 to 200, 75 to 300, 100 to 400), GestureShape.samples(0, 0, 100, 400, longPath = true))
        assertEquals(listOf(10 to 10), GestureShape.samples(10, 10, 10, 10, longPath = false))
        assertEquals(listOf(10 to 10, 12 to 11), GestureShape.samples(10, 10, 12, 11, longPath = false))
    }



    @Test fun tinySwipeOnBlockedSceneIsDenied() {
        val e = Env()
        assertEquals(ErrorCode.DENIED, code {
            auth(e, Auth(ScreenAction.GESTURE_TAP, "phone_gesture", FakeScene(listOf(talk, bank)), talk, "누르기", label = "확인"))
        })
    }



    @Test fun devEntranceRejectedForEveryGestureShape() {
        val e = Env()
        val sc = FakeScene(listOf("com.android.settings"))
        // 제자리 밀기(= GESTURE_TAP)·긴 밀기(= GESTURE_SWIPE, 경로 위 요소 글자) 모두 입구 차단
        for (act in listOf(ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE)) {
            assertEquals(act.name, ErrorCode.DENIED, code {
                auth(e, Auth(act, "phone_gesture", sc, "com.android.settings", "제스처", label = "휴대전화 정보 / 빌드 번호"))
            })
        }
        assertEquals(0, e.presenter.shown)
    }

    @Test fun scrollOnTinyAreaWouldBeTapSoItIsRefused() {
        val p = swipeFor(Direction.DOWN, 100, 1000, 140, 1040) // 40px 상자
        assertTrue(GestureShape.isTapLike(p[0], p[1], p[2], p[3], 3f))
        val big = swipeFor(Direction.DOWN, 0, 300, 1080, 2300)
        assertFalse(GestureShape.isTapLike(big[0], big[1], big[2], big[3], 3f))
    }

    // ---------- H-3: 홈 화면 위젯 ----------
    @Test fun widgetHostClassesAreRecognized() {
        for (c in listOf("com.sec.android.app.launcher.widget.LauncherAppWidgetHostView", "android.appwidget.AppWidgetHostView", "com.samsung.android.app.cocktailbarservice.CocktailHostView"))
            assertTrue(c, WidgetRules.isHostClass(c))
        assertFalse(WidgetRules.isHostClass("android.widget.FrameLayout"))
        assertFalse(WidgetRules.isHostClass(null))
    }

    @Test fun launcherReadSkipsWidgetSubtreeAndForeignPackageSubtreeButNotNormalApps() {
        assertTrue(WidgetRules.skipSubtree(launcher, "android.appwidget.AppWidgetHostView", launcher))
        assertTrue("노드 패키지가 런처와 다른 하위 트리", WidgetRules.skipSubtree(launcher, "android.widget.TextView", bank))
        assertTrue(WidgetRules.skipSubtree("com.samsung.android.app.cocktailbarservice", "android.view.View", "com.samsung.android.spay"))
        assertFalse("런처 자기 노드는 읽는다", WidgetRules.skipSubtree(launcher, "android.widget.TextView", launcher))
        assertFalse("일반 앱 창은 해당 없음", WidgetRules.skipSubtree(talk, "android.appwidget.AppWidgetHostView", "other.pkg"))
    }

    @Test fun onlyLauncherHostWindowsAreScannedForWidgetPackages() {
        assertTrue(WidgetRules.scanWindow(launcher)); assertTrue(WidgetRules.scanWindow("com.samsung.android.app.cocktailbarservice"))
        assertFalse(WidgetRules.scanWindow("com.android.systemui")); assertFalse(WidgetRules.scanWindow(talk)); assertFalse(WidgetRules.scanWindow(null))
    }

    @Test fun screenshotHiddenWhenWidgetsShownAndBlockedProviderInstalledOrUnknown() {
        val blocked = { p: String -> p == bank }
        assertTrue("차단 앱 위젯 제공자 설치", WidgetRules.screenshotHidden(true, listOf("com.google.android.deskclock", bank), blocked))
        assertTrue("제공 앱을 확정 못 하면 닫힌 쪽", WidgetRules.screenshotHidden(true, null, blocked))
        assertFalse("차단 앱 위젯 제공자 없음", WidgetRules.screenshotHidden(true, listOf("com.google.android.deskclock"), blocked))
        assertFalse("위젯이 화면에 없으면 영향 없음", WidgetRules.screenshotHidden(false, listOf(bank), blocked))
        assertFalse("위젯이 없고 조회도 실패해도 영향 없음", WidgetRules.screenshotHidden(false, null, blocked))
    }

    @Test fun openEdgePanelCountsAsWidgetHostEvenWithoutHostNodes() {
        assertTrue(WidgetRules.hostPresent("com.samsung.android.app.cocktailbarservice", WidgetScan.NONE))
        assertTrue(WidgetRules.hostPresent(launcher, WidgetScan(1, emptySet())))
        assertFalse(WidgetRules.hostPresent(launcher, WidgetScan.NONE))
    }

    @Test fun blockedPackageInsideWidgetHidesWholeScreen() {
        // Scene.visiblePackages에 위젯 안 차단 패키지가 합쳐지면 모든 읽기류는 가려진 화면, 그 밖의 동작은 거부된다
        val e = Env()
        val sc = FakeScene(listOf(launcher, bank))
        assertTrue(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", sc, launcher, "읽기")))
        assertTrue(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", sc, launcher, "스크린샷")))
        assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.TAP, "phone_tap", sc, launcher, "누르기", label = "시계")) })
    }

    @Test fun probeReportsWidgetPackagesAsWindowsSoEngineHidesScreen() {
        val e = Env()
        e.engine.probe = object : io.github.yesman9692.errandy.safety.policy.ScreenProbe {
            override fun windows() = listOf(io.github.yesman9692.errandy.safety.policy.WindowInfo(launcher), io.github.yesman9692.errandy.safety.policy.WindowInfo(bank))
            override fun isLockedOrOff() = false
            override fun foregroundPackage(): String? = launcher
        }
        assertTrue(e.engine.statusJson().getBoolean("hidden_screen"))
    }

    // ---------- M-17: 연결 중지 영구 ----------
    // (P1 이식: userStopSurvivesProcessRestartAndOnlyUserStartClearsIt 는 버린 코드 시험이라 뺌 — docs/notes/P1.md)

    // (P1 이식: corruptStopFlagMeansStopped 는 버린 코드 시험이라 뺌 — docs/notes/P1.md)

    // ---------- L-31: 앱 열기 직전 재확인 ----------
    @Test fun openAppRecheckRefusesTargetThatBecameBlockedOrProtected() {
        val e = Env()
        assertEquals("com.android.deskclock", openableApp("com.android.deskclock", { it }, e.engine))
        e.bl.addUser("com.android.deskclock") // 승인·대기 사이 사용자가 차단 목록에 추가
        assertNull(openableApp("com.android.deskclock", { it }, e.engine))
        assertNull(openableApp("com.android.permissioncontroller", { it }, e.engine))
        assertEquals("io.github.yesman9692.errandy", openableApp("io.github.yesman9692.errandy", { it }, e.engine)) // 0.2.21: 자기 앱 메인 화면 열기 예외
    }
}
