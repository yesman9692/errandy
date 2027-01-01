package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.overlay.SwitchRules
import io.github.yesman9692.errandy.safety.policy.DevStatus
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.handledByHand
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

/** 0.2.5 실기 버그 묶음 시험: 막힌 화면 탈출(B), Claude 앱 창 식별(C), 엣지 패널(D), 사용자 전환(E), 개발자 옵션 보강(M-16), 스크린샷 가리기(L-28). */
class Fix025Test {
    private val dw = 1440
    private val dh = 3120
    private val launcher = "com.sec.android.app.launcher"
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val claude = "com.anthropic.claude"

    private fun err(r: JSONObject) = r.optString("error")

    // ---------- B: 막힌 화면에서 홈·앱 열기 ----------
    private class P(var wins: List<WindowInfo>, var err: ScreenUnavailable? = null, var fg: String? = null) : ScreenProbe {
        override fun windows(): List<WindowInfo> = err?.let { throw it } ?: wins
        override fun isLockedOrOff() = false
        override fun foregroundPackage(): String? = fg
    }

    private class Rig(val e: Env) {
        val glob = e.add(FakeTool("phone_global", Tier.SIDE, Risk.LOW_WRITE, null, "전역"))
        val open = e.add(FakeTool("phone_open_app", Tier.SIDE, Risk.LOW_WRITE, "com.android.deskclock", "시계 열기"))
        val openBank = FakeTool("phone_open_app", Tier.SIDE, Risk.LOW_WRITE, "com.kbstar.kbbank", "은행 열기")
        val tap = e.add(FakeTool("phone_tap", Tier.SIDE, Risk.LOW_WRITE, "com.kakao.talk", "누르기"))
        val read = e.add(FakeTool("phone_read_screen", Tier.SIDE, Risk.READ))
        val shot = e.add(FakeTool("phone_screenshot", Tier.SIDE, Risk.READ))
        fun g(a: String) = e.send("phone_global", JSONObject().put("action", a))
    }

    private fun checkEscape(probe: P, expectEscape: Boolean) {
        val e = Env(); e.engine.probe = probe; if (probe.err == null) e.handledByHand()
        val r = Rig(e)
        if (expectEscape) {
            assertTrue("home", r.g("home").getBoolean("ok"))
            assertTrue("open_app", e.send("phone_open_app").getBoolean("ok"))
            assertTrue("실행 기록에 탈출이 남는다", e.audit.any { it.startsWith("ESCAPE phone_global") })
            assertTrue(e.audit.any { it.startsWith("ESCAPE phone_open_app") })
        } else {
            assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r.g("home")))
            assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_open_app")))
        }
        // 나머지는 어떤 경우에도 그대로 막힌다
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r.g("back")))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r.g("recents")))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r.g("notifications")))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        assertEquals(0, r.tap.ran)
        if (probe.err == null && probe.wins.any { it.pkg == bank }) {
            for (n in listOf("phone_read_screen", "phone_screenshot")) assertTrue(e.send(n).getJSONObject("result").getBoolean("hidden_screen"))
        } else {
            assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_read_screen")))
            assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_screenshot")))
        }
        assertEquals(0, r.read.ran + r.shot.ran)
    }

    @Test fun blockedAppVisibleAllowsHomeAndOpenAppOnly() = checkEscape(P(listOf(WindowInfo(talk), WindowInfo(bank))), true)

    @Test fun protectedOwnAppScreenAllowsHomeAndOpenAppOnly() = checkEscape(P(listOf(WindowInfo("io.github.yesman9692.errandy", "MainActivity"))), true)

    @Test fun unknownWindowAllowsHomeAndOpenAppOnly() =
        checkEscape(P(emptyList(), ScreenUnavailable(BlockReasons.UNKNOWN_WINDOW, "type=1 area=100% nodes=0")), true)

    @Test fun otherUnavailableReasonsStayClosed() {
        for (r in listOf(BlockReasons.NO_WINDOWS, BlockReasons.ACCESSIBILITY_OFF, BlockReasons.SCREEN_ERROR))
            checkEscape(P(emptyList(), ScreenUnavailable(r)), false)
    }

    @Test fun openingBlockedOrProtectedAppFromHiddenScreenIsStillDenied() {
        val e = Env(); e.engine.probe = P(listOf(WindowInfo(bank)))
        e.add(FakeTool("phone_open_app", Tier.SIDE, Risk.LOW_WRITE, bank, "은행 열기"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_open_app")))
        val e2 = Env(); e2.engine.probe = P(listOf(WindowInfo(talk), WindowInfo(bank)))
        e2.add(FakeTool("phone_open_app", Tier.SIDE, Risk.LOW_WRITE, "com.android.permissioncontroller", "권한 앱"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e2.send("phone_open_app")))
    }

    @Test fun escapeMarkDoesNotLeakToNextCommand() {
        val e = Env(); val p = P(listOf(WindowInfo(bank))); e.engine.probe = p; e.handledByHand()
        val r = Rig(e)
        assertTrue(r.g("home").getBoolean("ok"))
        // 다음 명령(탭)은 표시가 지워진 채로 판정된다
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        assertNull(e.engine.escapeNote)
    }

    @Test fun statusWhileEscapingStillHidesScreen() {
        val e = Env(); e.engine.probe = P(listOf(WindowInfo(bank)))
        val s = e.engine.statusJson()
        assertTrue(s.getBoolean("hidden_screen")); assertEquals(BlockReasons.BLOCKED_APP, s.getString("block_reason"))
    }

    // authorizeWith: 장면이 막혀 있어도 홈·앱 열기는 통과, 뒤로는 거부
    private class FakeScene(
        override val visiblePackages: List<String> = listOf(talk0),
        override val unknownApp: Boolean = false, override val protectedHit: Boolean = false, override val noticePanelOpen: Boolean = false,
    ) : SceneFacts { override val primaryPackage: String? get() = visiblePackages.firstOrNull() }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }
    private companion object { const val talk0 = "com.kakao.talk" }

    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }
    private fun auth(e: Env, a: Auth): Boolean = runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } }

    @Test fun gateLetsHomeAndOpenAppThroughBlockedProtectedUnknownScenes() {
        for (sc in listOf(FakeScene(listOf(talk0, bank)), FakeScene(protectedHit = true), FakeScene(unknownApp = true))) {
            val e = Env()
            assertFalse(auth(e, Auth(ScreenAction.GLOBAL, "phone_global", sc, sc.primaryPackage, "홈", label = "home", globalName = "home")))
            assertFalse(auth(e, Auth(ScreenAction.OPEN_APP, "phone_open_app", sc, "com.android.deskclock", "시계", label = "시계")))
            assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.GLOBAL, "phone_global", sc, sc.primaryPackage, "뒤로", label = "back", globalName = "back")) })
            assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.SCROLL, "phone_scroll", sc, sc.primaryPackage, "스크롤")) })
            assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.TAP, "phone_tap", sc, sc.primaryPackage, "누르기", label = "확인")) })
        }
    }

    @Test fun gateStillDeniesOpeningBlockedTargetFromBlockedScene() {
        val e = Env()
        val sc = FakeScene(listOf(talk0, bank))
        assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.OPEN_APP, "phone_open_app", sc, bank, "은행", label = "KB")) })
    }

    // ---------- C: 창 번호로 패키지 기억 ----------
    @Test fun windowPackagesKeepsPackageWhenRootTemporarilyUnreadable() {
        val w = WindowPackages()
        assertNull("기억이 없으면 모르는 그대로(M-14 닫힌 쪽)", w.resolve(7, null))
        assertEquals(claude, w.resolve(7, claude))
        assertEquals("루트를 잠깐 못 읽어도 같은 창은 같은 앱", claude, w.resolve(7, null))
        assertNull("다른 창은 영향 없음", w.resolve(8, null))
    }

    @Test fun windowPackagesLearnFromEventAndForgetClosedWindows() {
        val w = WindowPackages()
        w.learn(5, bank)
        assertEquals("루트를 못 읽는 은행 창도 이벤트의 패키지로 차단 앱으로 식별", bank, w.resolve(5, null))
        w.learn(-1, claude); w.learn(9, null); w.learn(9, " ")
        assertEquals(1, w.size())
        w.retain(setOf(1, 2))
        assertEquals(0, w.size())
        assertNull(w.resolve(5, null))
    }

    @Test fun windowPackagesStayBounded() {
        val w = WindowPackages(maxEntries = 3)
        for (i in 1..10) w.learn(i, "p$i")
        assertEquals(3, w.size())
    }

    @Test fun statusMarksClaudeForegroundAndReadsStayBlockedForItsContent() {
        val e = Env(); e.engine.probe = P(listOf(WindowInfo(claude)), fg = claude)
        val s = e.engine.statusJson()
        assertEquals(claude, s.getString("foreground")); assertTrue(s.getBoolean("claude_app_foreground"))
        assertFalse(s.has("block_reason"))
        e.engine.probe = P(listOf(WindowInfo(talk)), fg = talk)
        assertFalse(e.engine.statusJson().has("claude_app_foreground"))
    }

    // ---------- D: 엣지 패널 ----------
    @Test fun edgeHandleStripIsIgnoredEvenWithManyNodes() {
        val handle = Box(1360, 1200, 1440, 1657) // 80x457, 오른쪽 가장자리
        assertTrue(EdgeOverlay.isEdgeStrip(launcher, handle, dw, dh))
        assertTrue(EdgeOverlay.isEdgeStrip("com.samsung.android.app.cocktailbarservice", handle, dw, dh))
        assertFalse("은행 앱은 어떤 모양이어도 해당 없음", EdgeOverlay.isEdgeStrip(bank, handle, dw, dh))
        assertFalse("패키지 모름", EdgeOverlay.isEdgeStrip(null, handle, dw, dh))
        assertFalse("가장자리에서 떨어진 런처 창", EdgeOverlay.isEdgeStrip(launcher, Box(600, 1200, 680, 1657), dw, dh))
        assertFalse("넓은 런처 창(홈 화면)", EdgeOverlay.isEdgeStrip(launcher, Box(0, 0, dw, dh), dw, dh))
        assertFalse("작지만 띠가 아닌 런처 팝업", EdgeOverlay.isEdgeStrip(launcher, Box(1100, 1200, 1440, 1500), dw, dh))
    }

    @Test fun edgePanelNodesAreNotRead() {
        assertTrue(EdgeOverlay.isEdgePanelLabel(launcher, "Edge panels"))
        assertTrue(EdgeOverlay.isEdgePanelLabel(launcher, " 엣지 패널 "))
        assertFalse("설정 앱 안의 같은 글자는 읽는다", EdgeOverlay.isEdgePanelLabel("com.android.settings", "Edge panels"))
        assertFalse(EdgeOverlay.isEdgePanelLabel(launcher, "시계"))
        assertFalse(EdgeOverlay.isEdgePanelLabel(launcher, null))
    }

    // ---------- L-28: 스크린샷 가리기 ----------
    @Test fun screenshotHidesOnUnknownNonAppOverlayButNotOnKnownLauncherEdgeWindow() {
        assertTrue(EdgeOverlay.hasUnknownOverlay(listOf(talk to true, null to false)))
        assertFalse("엣지 패널을 켠 상태: 런처 창은 패키지를 안다", EdgeOverlay.hasUnknownOverlay(listOf(talk to true, launcher to false)))
        assertFalse("시스템 UI 창", EdgeOverlay.hasUnknownOverlay(listOf(talk to true, "com.android.systemui" to false)))
        assertFalse("패키지 모르는 앱 창은 unknown_window 규칙이 따로 막는다", EdgeOverlay.hasUnknownOverlay(listOf(null to true)))
        assertFalse(EdgeOverlay.hasUnknownOverlay(emptyList()))
    }

    // ---------- E: 사용자 전환 ----------
    @Test fun agentOpenedAppAndItsFollowUpWindowsAreNotUserSwitch() {
        val agent = setOf("com.sec.android.app.camera")
        val ime = setOf("com.samsung.android.honeyboard")
        assertFalse(SwitchRules.isUserSwitch("com.sec.android.app.camera", agent, ime, Long.MAX_VALUE))
        assertFalse("키보드 창", SwitchRules.isUserSwitch("com.samsung.android.honeyboard", agent, ime, Long.MAX_VALUE))
        assertFalse("권한 창", SwitchRules.isUserSwitch("com.google.android.permissioncontroller", agent, ime, Long.MAX_VALUE))
        assertFalse("런처·엣지", SwitchRules.isUserSwitch(launcher, agent, ime, Long.MAX_VALUE))
        assertFalse("Claude 앱으로 돌아옴", SwitchRules.isUserSwitch(claude, agent, ime, Long.MAX_VALUE))
        assertFalse("열기 직후 15초 안에 뜬 다른 패키지 창", SwitchRules.isUserSwitch("com.samsung.android.app.galleryWidget", agent, ime, 4_000))
        assertTrue("한참 뒤 낯선 앱", SwitchRules.isUserSwitch(talk, agent, ime, 60_000))
        assertTrue("연 적 없이 낯선 앱", SwitchRules.isUserSwitch(talk, agent, ime, Long.MAX_VALUE))
    }

    // ---------- M-16 ----------
    @Test fun devFingerprintFindsKoreanAndEnglishDeveloperWords() {
        for (t in listOf("USB 디버깅", "usb debugging", "무선 디버깅", "Wireless debugging", "OEM 잠금 해제", "OEM unlocking",
            "IP 주소 및 포트", "IP address & port", "페어링 코드", "Pairing code", "개발자 옵션", "Developer options"))
            assertTrue(t, SystemProtection.hasDevFingerprint(listOf("무관한 글", t)))
        assertFalse(SystemProtection.hasDevFingerprint(listOf("Wi-Fi", "블루투스", "휴대전화 정보", "빌드 번호", "소프트웨어 정보")))
        assertFalse(SystemProtection.hasDevFingerprint(emptyList()))
    }

    @Test fun settingsPackageScope() {
        assertTrue(SystemProtection.isSettingsPackage("com.android.settings"))
        assertTrue(SystemProtection.isSettingsPackage("com.samsung.android.settings"))
        assertTrue(SystemProtection.isSettingsPackage("com.android.settings.intelligence"))
        assertFalse(SystemProtection.isSettingsPackage("com.kakao.talk"))
        assertFalse(SystemProtection.isSettingsPackage(null))
    }

    @Test fun devEntranceIsRejectedInSettingsOnly() {
        for (l in listOf("개발자 옵션", "빌드 번호 / X000NKSU1AAA1", "Build number", "무선 디버깅", "Wireless debugging", "Developer options / 개발자 옵션 켜짐"))
            assertTrue(l, SystemProtection.isDevEntrance("com.android.settings", l))
        assertFalse(SystemProtection.isDevEntrance("com.android.settings", "Wi-Fi"))
        assertFalse("설정 앱이 아니면 대상 아님", SystemProtection.isDevEntrance(talk, "개발자 옵션"))
        assertFalse(SystemProtection.isDevEntrance("com.android.settings", null))
    }

    @Test fun gateRejectsDevEntranceTapsAndCoordinateGesturesEvenWhenScreenIsOpen() {
        val e = Env()
        val sc = FakeScene(listOf("com.android.settings"))
        for (act in listOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP)) {
            assertEquals(act.name, ErrorCode.DENIED, code {
                auth(e, Auth(act, "t", sc, "com.android.settings", "누르기", label = "빌드 번호 / 1.0"))
            })
            assertEquals(act.name, ErrorCode.DENIED, code {
                auth(e, Auth(act, "t", sc, "com.android.settings", "누르기", label = "개발자 옵션 / 앱 설정")) // 설정 검색 결과 줄
            })
        }
        assertEquals(0, e.presenter.shown)
        // 같은 설정 앱의 다른 줄은 영향 없다
        assertFalse(auth(e, Auth(ScreenAction.TAP, "t", sc, "com.android.settings", "누르기", label = "Wi-Fi")))
    }

    @Test fun devStatusIsReadOnlyDisplayAndNeverBlocks() {
        val o = JSONObject()
        DevStatus.put(o) { k -> if (k == DevStatus.DEVELOPMENT_SETTINGS_ENABLED) 1 else 0 }
        assertTrue(o.getBoolean("developer_options_enabled")); assertFalse(o.getBoolean("adb_wifi_enabled"))
        val o2 = JSONObject()
        DevStatus.put(o2) { null }
        assertTrue(o2.isNull("developer_options_enabled")); assertTrue(o2.isNull("adb_wifi_enabled"))
        val o3 = JSONObject()
        DevStatus.put(o3) { throw SecurityException("x") }
        assertTrue(o3.isNull("adb_wifi_enabled"))
        // 켜져 있어도 엔진 판정은 그대로(도구를 멈추지 않는다)
        val e = Env(); e.engine.probe = P(listOf(WindowInfo(talk)), fg = talk)
        assertFalse(e.engine.statusJson().getBoolean("hidden_screen"))
    }
}
