package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.7 시험: 홈 화면 위젯 보강(M-18), 스크롤 밀기 판정(L-33), 긴 밀기 = 누르기 분류(L-34), 스크롤 움직임 확인, status 맨 앞 앱. */
class Fix027Test {
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val launcher = "com.sec.android.app.launcher"
    private val blocked = { p: String -> p == bank }

    private class FakeScene(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"),
        override val unknownApp: Boolean = false, override val protectedHit: Boolean = false, override val noticePanelOpen: Boolean = false,
    ) : SceneFacts { override val primaryPackage: String? get() = visiblePackages.firstOrNull() }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }
    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }
    private fun auth(e: Env, a: Auth): Boolean = runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } }

    // ---------- M-18 a: 위젯 감지와 무관한 스크린샷 가림 ----------
    private val screen = Box(0, 0, 1080, 2340)

    @Test fun launcherVisibleAloneCountsEvenWithoutAnyWidgetHostDetected() {
        assertTrue("런처 창만 있다", WidgetRules.launcherShowing(listOf(true to screen)))
        // 가정 1·2가 모두 틀려 호스트 0·제공 패키지 = 런처로 보여도, 런처가 보이고 차단 앱 위젯 제공자가 있으면 가린다
        assertTrue(WidgetRules.screenshotHidden(WidgetRules.launcherShowing(listOf(true to screen)), listOf("com.google.android.deskclock", bank), blocked))
    }

    @Test fun launcherVisibleButProvidersLookupFailsHidesScreenshot() {
        assertTrue(WidgetRules.screenshotHidden(true, null, blocked))
    }

    @Test fun launcherVisibleWithoutBlockedProviderIsFine() {
        assertFalse(WidgetRules.screenshotHidden(true, listOf("com.google.android.deskclock"), blocked))
        assertFalse(WidgetRules.screenshotHidden(true, emptyList(), blocked))
    }

    @Test fun launcherCoveredByFullScreenAppIsNotVisible() {
        // 앞(위)에서 뒤 순서: 앱 창이 런처를 거의 다 덮고 있다 -> 사진에 런처는 안 찍힌다
        assertFalse(WidgetRules.launcherShowing(listOf(false to screen, true to screen)))
        assertFalse("내비게이션 바 높이만큼 작은 앱 창도 90% 이상 덮으면", WidgetRules.launcherShowing(listOf(false to Box(0, 0, 1080, 2250), true to screen)))
        assertFalse(WidgetRules.screenshotHidden(false, listOf(bank), blocked))
    }

    @Test fun launcherPartlyCoveredOrInFrontIsVisible() {
        assertTrue("분할 화면: 앱이 절반만", WidgetRules.launcherShowing(listOf(false to Box(0, 0, 1080, 1100), true to screen)))
        assertTrue("런처(엣지 패널)가 앱 앞에", WidgetRules.launcherShowing(listOf(true to Box(500, 0, 1080, 2340), false to screen)))
        assertTrue("면적을 모르면 보이는 것으로", WidgetRules.launcherShowing(listOf(false to screen, true to Box(0, 0, 0, 0))))
        assertFalse("런처 창이 없다", WidgetRules.launcherShowing(listOf(false to screen)))
        assertFalse(WidgetRules.launcherShowing(emptyList()))
    }

    // ---------- M-18 b: 런처 창 읽기 허용 목록 ----------
    private val allow = LauncherAllow(listOf("Chrome", "카카오톡", "설정"))

    @Test fun launcherAllowsInstalledAppIconLinesAndEmitsOnlyTheName() {
        assertEquals("Chrome", allow.allowedText(launcher, "Chrome", null, false))
        assertEquals("카카오톡", allow.allowedText(launcher, " 카카오톡 ", null, false))
        assertEquals("대소문자·공백 무시", "chrome", allow.allowedText(launcher, "chrome", null, false))
        // 알림 개수 같은 꼬리·위젯 글이 섞여 와도 이름만 내보낸다
        assertEquals("Chrome", allow.allowedText(launcher, "Chrome, 새 알림 2개", null, false))
        assertEquals("Chrome", allow.allowedText(launcher, "Chrome / 계좌 잔액 1,234,567원", null, false))
    }

    @Test fun launcherDropsWidgetTextAndUnknownNames() {
        assertNull("위젯 글", allow.allowedText(launcher, "계좌 잔액 1,234,567원", null, false))
        assertNull("거래 내역", allow.allowedText(launcher, "스타벅스 -4,500원", "com.sec.android.app.launcher:id/label", false))
        assertNull("글자 없는 노드", allow.allowedText(launcher, "", null, false))
        assertNull("앱 목록에 없는 이름", allow.allowedText(launcher, "KB스타뱅킹", null, false))
        assertNull("앱 이름을 닮은 위젯 글(첫 조각이 아님)", allow.allowedText(launcher, "내 Chrome 잔액", null, false))
    }

    /** F3: 막힌 앱도 이름은 나오고, 꼬리와 위젯 글은 나오지 않는다. */
    @Test fun blockedAppNamesAreReadButNothingElseOfTheirs() {
        val all = LauncherAllow(listOf("Chrome", "KB스타뱅킹"))
        assertEquals("KB스타뱅킹", all.allowedText(launcher, "KB스타뱅킹", null, false))
        assertEquals("KB스타뱅킹", all.allowedText(launcher, "KB스타뱅킹, 새 알림 1개", null, false))
        assertEquals("KB스타뱅킹", all.allowedText(launcher, "KB스타뱅킹 / 잔액 1,234,567원", null, false))
        assertNull(all.allowedText(launcher, "잔액 1,234,567원", null, false))
        assertTrue("위젯 하위 트리는 통째로 뺀다", WidgetRules.skipSubtree(launcher, "android.widget.TextView", bank))
    }

    /** 막힌 앱 이름을 목록에서 빼지 않는다(실제 목록을 만드는 자리). */
    @Test fun launcherAllowIsBuiltFromEveryLaunchableApp() {
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        val body = src.substring(src.indexOf("private fun launcherAllow("), src.indexOf("internal fun openAppNames("))
        assertTrue(body.contains("launchableApps(c).map { it.second }")); assertFalse(body.contains("filter"))
    }

    @Test fun launcherEmptyAllowListReadsNoAppLines() {
        assertNull(LauncherAllow.EMPTY.allowedText(launcher, "Chrome", null, false))
    }

    @Test fun launcherAllowsPageIndicatorFolderAndSearch() {
        assertEquals("Page 1 of 3", allow.allowedText(launcher, "Page 1 of 3", null, false))
        assertEquals("페이지 2/5", allow.allowedText(launcher, "페이지 2/5", null, false))
        assertEquals("폴더", "업무", allow.allowedText(launcher, "업무", "com.sec.android.app.launcher:id/folder_name", false))
        assertEquals("검색창", "검색", allow.allowedText(launcher, "검색", "com.sec.android.app.launcher:id/search_box", true))
        assertEquals("페이지 표시 뷰", "1", allow.allowedText(launcher, "1", "com.sec.android.app.launcher:id/page_indicator", false))
    }

    @Test fun structuralIdsMustBelongToTheWindowPackageNotAWidgetProvider() {
        // 위젯 화면은 위젯 제공 앱의 리소스 아이디를 달고 온다 -> folder/search 낱말이 있어도 창 패키지의 아이디가 아니면 버린다
        assertNull(allow.allowedText(launcher, "계좌 검색", "com.kbstar.kbbank:id/search_btn", false))
        assertNull(allow.allowedText(launcher, "내 폴더 잔액", "com.kbstar.kbbank:id/folder_amount", false))
        assertNull("아이디 없음", allow.allowedText(launcher, "계좌 검색", null, true))
        assertNull("입력 칸이어도 창 패키지 검색 아이디가 아니면", allow.allowedText(launcher, "입력", "com.kbstar.kbbank:id/search", true))
        assertNull("창 패키지를 모르면", allow.allowedText(null, "업무", "com.sec.android.app.launcher:id/folder_name", false))
    }

    @Test fun launcherAndEdgeWindowsAreTheOnesFiltered() {
        assertTrue(WidgetRules.scanWindow(launcher)); assertTrue(WidgetRules.scanWindow("com.samsung.android.app.cocktailbarservice"))
        assertFalse(WidgetRules.scanWindow(talk)); assertFalse(WidgetRules.scanWindow("com.android.systemui"))
    }

    @Test fun existingDetectionStillLayersOnTop() {
        // c: 기존 감지(클래스·타 패키지 하위 트리)는 그대로
        assertTrue(WidgetRules.skipSubtree(launcher, "android.appwidget.AppWidgetHostView", launcher))
        assertTrue(WidgetRules.skipSubtree(launcher, "android.widget.TextView", bank))
        assertFalse(WidgetRules.skipSubtree(launcher, "android.widget.FrameLayout", launcher))
    }

    // ---------- L-33: 스크롤 대체 밀기 판정 ----------

    @Test fun scrollFallbackPlainListNeedsNoApproval() {
        val e = Env()
        assertFalse(auth(e, Auth(ScreenAction.GESTURE_SWIPE, "phone_scroll", FakeScene(), talk, "스크롤(밀기)", label = "알람 목록 / 08:30")))
        assertEquals(0, e.presenter.shown)
    }

    @Test fun scrollFallbackDevEntranceWordIsDenied() {
        val e = Env()
        val sc = FakeScene(listOf("com.android.settings"))
        for (act in listOf(ScreenAction.GESTURE_SWIPE, ScreenAction.GESTURE_TAP)) {
            assertEquals(act.name, ErrorCode.DENIED, code {
                auth(e, Auth(act, "phone_scroll", sc, "com.android.settings", "스크롤(밀기)", label = "휴대전화 정보 / 빌드 번호"))
            })
        }
        assertEquals(0, e.presenter.shown)
    }

    @Test fun scrollFallbackOnBlockedSceneIsDenied() {
        val e = Env()
        assertEquals(ErrorCode.DENIED, code {
            auth(e, Auth(ScreenAction.GESTURE_SWIPE, "phone_scroll", FakeScene(listOf(talk, bank)), talk, "스크롤(밀기)", label = "목록"))
        })
    }

    // ---------- L-34: 긴 밀기라도 같은 클릭 요소 안이면 누르기 ----------
    @Test fun swipeInsideOneClickableIsClassifiedAsTap() {
        assertTrue(GestureShape.insideOneClickable(listOf("A", "A", "A", "A", "A")))
        assertFalse("하나라도 다른 요소", GestureShape.insideOneClickable(listOf("A", "A", "B", "A", "A")))
        assertFalse("누를 수 있는 요소가 없는 지점", GestureShape.insideOneClickable(listOf("A", null, "A")))
        assertFalse("전부 없음", GestureShape.insideOneClickable(listOf<String?>(null, null)))
        assertFalse("빈 목록", GestureShape.insideOneClickable(emptyList<String>()))
    }


    // ---------- 스크롤 움직임 확인 ----------
    @Test fun scrollMotionComparesFingerprints() {
        val a = listOf(NodeSig("알람", 0, 100, 200, 150), NodeSig("08:10", 0, 200, 200, 260))
        val sameAgain = listOf(NodeSig("알람", 0, 100, 200, 150), NodeSig("08:10", 0, 200, 200, 260))
        val scrolled = listOf(NodeSig("알람", 0, 100, 200, 150), NodeSig("08:10", 0, 80, 200, 140), NodeSig("08:40", 0, 300, 200, 360))
        assertEquals(false, ScrollMotion.moved(a, sameAgain))
        assertEquals(true, ScrollMotion.moved(a, scrolled))
        assertEquals("위치만 바뀌어도 움직임", true, ScrollMotion.moved(a, listOf(NodeSig("알람", 0, 100, 200, 150), NodeSig("08:10", 0, 190, 200, 250))))
        assertNull("지문을 못 읽으면 모름", ScrollMotion.moved(null, a))
        assertNull(ScrollMotion.moved(a, null))
        assertEquals("둘 다 빈 화면 = 안 바뀜", false, ScrollMotion.moved(emptyList(), emptyList()))
    }

    // ---------- status 맨 앞 앱 ----------
    private class FgProbe(var stale: String?, var fresh: String?, var freshFails: Boolean = false) : ScreenProbe {
        override fun windows() = listOf(WindowInfo("com.android.settings", "Settings"))
        override fun isLockedOrOff() = false
        override fun foregroundPackage(): String? = stale
        override fun foregroundFresh(): String? = if (freshFails) stale else fresh
    }

    @Test fun statusUsesFreshForegroundNotTheStaleOne() {
        val e = Env(); e.engine.probe = FgProbe(stale = "com.android.deskclock", fresh = "com.sec.android.app.launcher")
        assertEquals("com.sec.android.app.launcher", e.engine.statusJson().getString("foreground"))
    }

    @Test fun statusFallsBackToCurrentValueWhenFreshComputationFails() {
        val e = Env(); e.engine.probe = FgProbe(stale = "com.android.deskclock", fresh = null, freshFails = true)
        assertEquals("com.android.deskclock", e.engine.statusJson().getString("foreground"))
        val e2 = Env(); e2.engine.probe = object : ScreenProbe {
            override fun windows() = listOf(WindowInfo("com.android.settings", "Settings"))
            override fun isLockedOrOff() = false
            override fun foregroundPackage(): String? = "com.kakao.talk"
            override fun foregroundFresh(): String? = throw IllegalStateException("boom")
        }
        assertTrue("예외면 foreground를 모름으로 내되 status는 산다", e2.engine.statusJson().has("foreground"))
    }

    @Test fun defaultFreshForegroundIsTheSameAsPlainForForeignProbes() {
        val p = object : ScreenProbe {
            override fun windows() = emptyList<WindowInfo>()
            override fun isLockedOrOff() = false
            override fun foregroundPackage(): String? = "x.y"
        }
        assertEquals("x.y", p.foregroundFresh())
    }
}
