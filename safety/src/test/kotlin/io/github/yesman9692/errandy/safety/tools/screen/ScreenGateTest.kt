package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 화면 도구가 실제로 타는 관문(authorizeWith)을 진짜 정책 엔진·진짜 위험 분류기로 시험한다.
 * 안드로이드 접근성 서비스가 필요한 부분(창 목록 읽기·제스처 실행)만 가짜 SceneFacts로 대신한다.
 */
class ScreenGateTest {
    private val talk = "com.kakao.talk"
    private val bank = "com.kbstar.kbbank"

    private class FakeScene(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"),
        override val unknownApp: Boolean = false,
        override val protectedHit: Boolean = false,
        override val noticePanelOpen: Boolean = false,
    ) : SceneFacts {
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }

    private class FakeNotice(var active: Boolean? = false, var recent: Boolean = false) : NoticeInfo {
        override fun activeBlocked() = active
        override fun blockedRecently(withinMs: Long) = recent
    }

    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }

    private fun auth(e: Env, a: Auth, notice: NoticeInfo = FakeNotice(), rescene: () -> SceneFacts = { a.scene }): Boolean =
        runSuspend { authorizeWith(e.engine, a, notice, {}, TestTexts.ko, rescene) }

    private fun gestureTap(label: String, resolved: Boolean, scene: SceneFacts = FakeScene()) =
        Auth(ScreenAction.GESTURE_TAP, "phone_gesture", scene, talk, "좌표 누르기", label = label)

    // ---------- M-9: K4가 실제 화면 도구 경로에 연결돼 있다 ----------



    // P1: 옛 K4 "allow"(뜻 모르는 대상 바로 실행)는 계약에 없어 없앴다(K4 = deny|approve). 그 값은 받지 않고, 뜻 모르는 대상은 계속 승인이다.

    // ---------- M-9: 나가는 동작 판정은 한 벌(OutboundRules) ----------

    // ---------- M-11: 알림창·최근 스크린샷 ----------
    @Test fun noticePanelWithBlockedNotificationHidesReadsAndDeniesActions() {
        val e = Env()
        val panel = FakeScene(visiblePackages = listOf("com.android.systemui"), noticePanelOpen = true)
        for (act in listOf(ScreenAction.READ_SCREEN, ScreenAction.SCREENSHOT))
            assertTrue("$act", auth(e, Auth(act, "t", panel, null, "읽기"), FakeNotice(active = true)))
        assertTrue("리스너 상태를 모르면 가린다", auth(e, Auth(ScreenAction.READ_SCREEN, "t", panel, null, "읽기"), FakeNotice(active = null)))
        assertFalse("차단 앱 알림이 없다고 확인되면 가리지 않는다", auth(e, Auth(ScreenAction.READ_SCREEN, "t", panel, null, "읽기"), FakeNotice(active = false)))
        assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.SCROLL, "t", panel, null, "스크롤"), FakeNotice(active = true)) })
        // 홈으로 나가는 길은 열려 있다
        assertFalse(auth(e, Auth(ScreenAction.GLOBAL, "phone_global", panel, null, "홈", label = "home", globalName = "home"), FakeNotice(active = true)))
        // 알림창이 안 열려 있으면 알림 상태와 무관
        assertFalse(auth(e, Auth(ScreenAction.READ_SCREEN, "t", FakeScene(), talk, "읽기"), FakeNotice(active = true)))
    }

    @Test fun screenshotWithinTenSecondsOfBlockedNoticeIsHiddenButReadScreenIsNot() {
        val e = Env()
        val n = FakeNotice(recent = true)
        assertTrue(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", FakeScene(), talk, "스크린샷"), n))
        assertFalse(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", FakeScene(), talk, "읽기"), n))
        n.recent = false
        assertFalse(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", FakeScene(), talk, "스크린샷"), n))
    }

    @Test fun onlyARecentNoticeIsBriefAndALostListenerIsNot() {
        assertTrue(recentNoticeOnly(FakeNotice(recent = true)))
        assertFalse(recentNoticeOnly(FakeNotice(recent = false)))
        assertFalse(recentNoticeOnly(object : NoticeInfo {
            override fun activeBlocked(): Boolean? = null
            override fun blockedRecently(withinMs: Long) = true
            override fun listenerConnected() = false
        }))
    }

    @Test fun blockedNoticeWindowIsTenSeconds() = assertEquals(10_000L, SCREENSHOT_NOTICE_WINDOW_MS)


    @Test fun noticePanelGeometry() {
        val w = 1080; val h = 2340
        assertFalse("상태 표시줄", NoticeExposure.panelLike(listOf(Box(0, 0, w, 90)), w, h))
        assertFalse("내비게이션 바", NoticeExposure.panelLike(listOf(Box(0, h - 120, w, h)), w, h))
        assertTrue("내려온 알림창", NoticeExposure.panelLike(listOf(Box(0, 0, w, h)), w, h))
        assertTrue("헤드업 배너", NoticeExposure.panelLike(listOf(Box(20, 40, w - 20, 300)), w, h))
        assertFalse(NoticeExposure.panelLike(emptyList(), w, h))
    }

    @Test fun recentsIsRecognizedAndNotificationHistoryIsProtected() {
        assertTrue(SystemProtection.isRecentsScreen("com.sec.android.app.launcher", "com.android.quickstep.RecentsActivity"))
        assertFalse("홈 화면은 막지 않는다", SystemProtection.isRecentsScreen("com.sec.android.app.launcher", "com.sec.android.app.launcher.activities.LauncherActivity"))
        assertFalse(SystemProtection.isRecentsScreen("com.sec.android.app.launcher", null))
        assertTrue(SystemProtection.isProtectedSettings(emptyList(), "com.android.settings.notification.history.NotificationHistoryActivity"))
        assertTrue(SystemProtection.isProtectedSettings(listOf("알림 기록"), null))
        // 정책 엔진 쪽 판정(Dispatcher가 쓰는 것)도 같다
        assertFalse("최근 앱은 읽히므로 보호 화면이 아니다", ProtectedScreens.isProtected(WindowInfo("com.sec.android.app.launcher", "com.android.quickstep.RecentsActivity")))
        assertFalse(ProtectedScreens.isProtected(WindowInfo("com.sec.android.app.launcher", "com.sec.android.app.launcher.activities.LauncherActivity")))
        assertTrue(ProtectedScreens.isProtected(WindowInfo("com.android.settings", "com.android.settings.NotificationHistoryActivity")))
        assertFalse(ProtectedScreens.isProtected(WindowInfo("com.android.settings", "com.android.settings.SettingsSearchActivity")))
    }

    // ---------- M-10·L-17: 좌표 제스처 대상 ----------
    private fun view(label: String?, resolved: Boolean, ime: List<Box> = emptyList(), x: Int = 100, y: Int = 100, swipe: Boolean = false) =
        GestureTarget.view(swipe, talk, label, resolved, hitHasElement = resolved, points = listOf(x to y), ime = ime, keyboardLabel = TestTexts.ko.get(io.github.yesman9692.errandy.safety.R.string.safety_label_keyboard))

    @Test fun targetChangedAfterApprovalIsRejected() {
        val before = view("취소", true)
        GestureTarget.requireSame(before, view("취소", true))
        assertEquals(ErrorCode.TARGET_CHANGED, code { GestureTarget.requireSame(before, view("송금하기", true)) })
        assertEquals(ErrorCode.TARGET_CHANGED, code { GestureTarget.requireSame(before, view("취소", false)) })
        assertEquals(ErrorCode.TARGET_CHANGED, code { GestureTarget.requireSame(before, view(null, false)) })
        assertEquals(ErrorCode.TARGET_CHANGED, code { GestureTarget.requireSame(before, GestureTargetView("com.other", "취소", true, false)) })
    }


    // ---------- L-13: 열 수 없는 앱은 못 찾은 앱과 같은 응답 ----------
    @Test fun blockedProtectedAndMissingAppsAreIndistinguishable() {
        val e = Env()
        class Ref(val pkg: String)
        assertNull(openableApp(null as Ref?, { it.pkg }, e.engine))
        assertNull(openableApp(Ref(bank), { it.pkg }, e.engine))
        assertNull(openableApp(Ref("com.android.permissioncontroller"), { it.pkg }, e.engine))
        assertEquals("io.github.yesman9692.errandy", openableApp(Ref("io.github.yesman9692.errandy"), { it.pkg }, e.engine)?.pkg) // 0.2.21 자기 앱 열기 예외
        assertEquals(talk, openableApp(Ref(talk), { it.pkg }, e.engine)?.pkg)
        assertEquals("app_not_found", ErrorCode.APP_NOT_FOUND)
        assertEquals("target_changed", ErrorCode.TARGET_CHANGED)
        assertEquals("rate_limited", ErrorCodes.RATE_LIMITED)
    }
}
