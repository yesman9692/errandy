package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.DefaultBlockList
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.SuspiciousAppScanner
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.7 적대적 검수 반영 시험: C-1~3, H-1·2·4, M-1~8. */
class Fix027bTest {
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val launcher = "com.sec.android.app.launcher"

    private class Scene2(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"),
        override val protectedHit: Boolean = false, override val recentsScreen: Boolean = false,
    ) : SceneFacts {
        override val unknownApp: Boolean = false
        override val noticePanelOpen: Boolean = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }
    private open class N(val connected: Boolean = true) : NoticeInfo {
        override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false
        override fun listenerConnected() = connected
    }
    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }
    private fun auth(e: Env, a: Auth, n: NoticeInfo = N()): Boolean = runSuspend { authorizeWith(e.engine, a, n, {}, TestTexts.ko) { a.scene } }

    // ---------- C-3: 패키지 키는 정규화한 모양(소문자)이어야 한다 ----------

    @Test fun lotteCardPackageIsBlocked() {
        assertTrue(DefaultBlockList.matches(PackageNames.normalize("com.lcacApp")!!))
        assertTrue(DefaultBlockList.matches("com.lcacapp"))
    }

    // ---------- H-2: 금융 의심 낱말·기본 목록 확장 ----------
    @Test fun newFinanceKeywordsAndDefaultAppsAreSuspicious() {
        for ((pkg, label) in listOf(
            "com.foo.app" to "Crypto Trader", "com.foo.app" to "My Invest", "com.foo.app" to "코인 시세", "com.foo.app" to "거래소", "com.foo.app" to "머니", "com.foo.app" to "주식 앱",
            "com.foo.app" to "지갑", "com.foo.app" to "Remit Now", "com.foo.app" to "Stock Pro", "com.foo.broker" to "x", "com.foo.app" to "Exchange",
        )) assertTrue("$pkg $label", SuspiciousAppScanner.evaluate(pkg, label).suspicious)
        for (pkg in listOf("com.commbank.netbank", "com.anz.android.gomoney", "au.com.nab.mobile", "com.westpac.bank", "au.com.ingdirect.android", "au.com.bankwest.mobile",
            "com.transferwise.android", "com.revolut.revolut", "com.coinbase.android", "com.binance.dev", "coinone.co.kr.official", "com.korbit.exchange", "com.samsung.android.samsungpass"))
            assertTrue(pkg, DefaultBlockList.matches(pkg))
        assertFalse(SuspiciousAppScanner.evaluate("com.google.android.deskclock", "Clock").suspicious)
        assertFalse(SuspiciousAppScanner.evaluate(talk, "카카오톡").suspicious)
    }

    // ---------- M-3·M-8: 돈·약정 낱말 (개정 6: 낱말 부분 일치 대신 단추 이름 판정 - OutboundRulesTest가 예시표 전체를 돈다) ----------

    // ---------- H-1: 전화·연락처·메시지 앱의 밀기 ----------

    // ---------- C-2: 차단 앱을 다른 길로 열기 ----------
    private val labels = setOf("kb스타뱅킹", "토스", "kb pay")

    @Test fun launcherShareSheetRecentsRejectBlockedAppNames() {
        assertTrue(LaunchSurfaces.rejectsClick(launcher, "KB스타뱅킹", labels))
        assertTrue("알림 꼬리·대소문자", LaunchSurfaces.rejectsClick(launcher, "kb스타뱅킹, 새 알림 1개", labels))
        assertTrue("공유 시트", LaunchSurfaces.rejectsClick("android", "토스", labels))
        assertTrue(LaunchSurfaces.rejectsClick("com.android.intentresolver", "KB Pay", labels))
        assertTrue(LaunchSurfaces.rejectsClick("com.samsung.android.app.sharelive", "토스", labels))
        assertFalse("일반 앱 화면은 해당 없음", LaunchSurfaces.rejectsClick(talk, "토스", labels))
        assertFalse("차단 앱 이름이 없는 줄", LaunchSurfaces.rejectsClick(launcher, "Chrome", labels))
        assertFalse(LaunchSurfaces.rejectsClick(launcher, "", labels))
        assertFalse(LaunchSurfaces.rejectsClick(launcher, null, labels))
    }

    @Test fun typingBlockedAppNameIntoLauncherSearchOrAssistantIsRejected() {
        assertTrue(LaunchSurfaces.rejectsTyped("com.google.android.googlequicksearchbox", "토스 열어줘", labels))
        assertTrue(LaunchSurfaces.rejectsTyped(launcher, "kb스타뱅킹", labels))
        assertFalse(LaunchSurfaces.rejectsTyped(talk, "토스 얘기", labels))
        assertFalse(LaunchSurfaces.rejectsTyped(launcher, "날씨", labels))
    }

    @Test fun bounceWhenBlockedAppAppearsAfterAction() {
        val blocked = { p: String -> p == bank }
        assertTrue(PostActionGuard.shouldBounce(Scene2(listOf(bank)), blocked))
        assertTrue("분할 화면에 같이 보여도", PostActionGuard.shouldBounce(Scene2(listOf(talk, bank)), blocked))
        assertFalse(PostActionGuard.shouldBounce(Scene2(listOf(talk)), blocked))
        assertFalse(PostActionGuard.shouldBounce(Scene2(emptyList()), blocked))
    }

    // ---------- C-1·M-2: 스크린샷 칠하기 ----------
    @Test fun screenshotMasksClaudeOwnAndKeyboardWindows() {
        val claudePopup = Box(100, 200, 900, 900)
        val own = Box(0, 0, 200, 200)
        val ime = Box(0, 1600, 1080, 2340)
        val boxes = ShotMask.maskBoxes(
            listOf("com.anthropic.claude" to claudePopup, talk to Box(0, 0, 1080, 2340), SystemProtection.OWN_PACKAGE to own, "com.android.systemui" to Box(0, 0, 1080, 80)),
            listOf(ime),
        )
        assertEquals(setOf(claudePopup, own, ime), boxes.toSet())
        assertTrue("대상 앱 창은 칠하지 않는다", Box(0, 0, 1080, 2340) !in boxes)
    }

    @Test fun maskBoxesScaleToBitmapPixelsAndClamp() {
        // 화면 1080x2340, 사진 540x1170(절반)
        assertEquals(listOf(Box(50, 100, 450, 450)), ShotMask.scale(listOf(Box(100, 200, 900, 900)), 1080, 2340, 540, 1170))
        assertEquals("사진 밖으로 나가지 않는다", listOf(Box(0, 0, 540, 1170)), ShotMask.scale(listOf(Box(-50, -50, 5000, 5000)), 1080, 2340, 540, 1170))
        // 0.2.8 M-10: 24px 여유(화면 픽셀 기준)를 두고 환산
        assertEquals(listOf(Box(38, 88, 462, 462)), ShotMask.scale(listOf(Box(100, 200, 900, 900)), 1080, 2340, 540, 1170, ShotMask.PAD_PX))
        assertTrue("빈 영역은 뺀다", ShotMask.scale(listOf(Box(10, 10, 10, 50)), 1080, 2340, 540, 1170).isEmpty())
        assertTrue(ShotMask.scale(listOf(Box(0, 0, 10, 10)), 0, 0, 540, 1170).isEmpty())
    }

    // ---------- M-1: 알림 리스너가 끊기면 스크린샷을 가린다 ----------
    @Test fun screenshotHiddenWhenNotificationListenerDisconnected() {
        val e = Env()
        assertTrue(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", Scene2(), talk, "스크린샷"), N(connected = false)))
        assertFalse(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", Scene2(), talk, "스크린샷"), N(connected = true)))
        // 읽기는 그대로
        assertFalse(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", Scene2(), talk, "읽기"), N(connected = false)))
    }

    // ---------- H-4: 최근 앱 화면 추적 ----------
    /** 앱이 앞에 온 뒤 지금 창을 본다. 앱의 신호만으로는 풀리지 않는다. */
    private fun RecentsState.lookAtApp(c: Clock): Boolean { assertTrue("신호만으로는 안 풀린다", active()); val w = listOf(FrontLook(talk, isApp = true, active = true, sliver = false)); return activeNow(w, true, { c.t += it }) { w } }
    private class Clock(var t: Long = 1_000L) : () -> Long { override fun invoke() = t }

    @Test fun recentsTrackedUntilHomeOrAnotherApp() {
        val c = Clock(); val r = RecentsState(c)
        assertFalse(r.active())
        r.onRecentsRequested(); assertTrue(r.active())
        c.t += 100; r.onWindowEvent(talk, "com.kakao.talk.Main") // 열리는 중 이벤트: 무시
        assertTrue("유예 안의 이벤트는 무시", r.active())
        c.t += 1_000; r.onWindowEvent("com.android.systemui", "x.Y"); assertTrue("시스템 UI 이벤트는 무시", r.active())
        r.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity"); assertTrue("최근 앱 클래스는 유지", r.active())
        r.onWindowEvent(launcher, null); assertTrue("클래스를 모르는 런처 이벤트는 유지(닫힌 쪽)", r.active())
        r.onWindowEvent(launcher, "com.sec.android.app.launcher.activities.LauncherActivity")
        assertTrue("0.2.8 M-11: 확정 상태는 런처 이벤트로 풀지 않는다", r.active())
        r.onWindowEvent(talk, "com.kakao.talk.Main"); assertFalse("앱이 앞에 있으면 푼다", r.lookAtApp(c))
    }

    @Test fun launcherAfterAppWithUnknownClassBecomesCandidateButHomeClassDoesNot() {
        val c = Clock(); val r = RecentsState(c)
        // 일반 홈 화면 사용: 앱 -> 홈 클래스 런처 = 후보 아님
        r.onWindowEvent(talk, "com.kakao.talk.Main"); c.t += 300
        r.onWindowEvent(launcher, "com.sec.android.app.launcher.activities.LauncherActivity"); assertFalse(r.active())
        // 제스처로 최근 앱: 앱 -> 클래스 모르는 런처 이벤트 = 후보
        r.onWindowEvent(talk, "com.kakao.talk.Main"); c.t += 300
        r.onWindowEvent(launcher, null); assertTrue(r.active())
        r.onWindowEvent(launcher, "x.Y"); assertTrue("후보도 클래스 모르는 런처 이벤트로는 안 풀린다", r.active())
        r.onWindowEvent(launcher, "com.sec.android.app.launcher.activities.LauncherActivity"); assertFalse("후보는 홈 클래스가 확인되면 풀린다", r.active())
        // 최근 앱 클래스(0.2.10 확정 표지)는 후보가 아니라 확정: 30초가 지나도 유지되고 다른 앱·홈 클래스로 풀린다
        r.onWindowEvent(talk, "com.kakao.talk.Main"); c.t += 300
        r.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity"); assertTrue(r.active())
        c.t += RecentsState.CANDIDATE_MS + 1; assertTrue(r.active())
        r.onWindowEvent(talk, "a.B"); assertFalse(r.lookAtApp(c))
        // 클래스를 모르는 후보는 짧게만 유지
        c.t += 300; r.onWindowEvent(launcher, null); assertTrue(r.active())
        c.t += RecentsState.CANDIDATE_MS + 1; assertFalse(r.active())
        r.onWindowEvent(launcher, null); assertFalse("앞에 앱이 없었다", r.active())
        c.t += 10_000; r.onWindowEvent(talk, "a.B"); c.t += RecentsState.APP_TO_LAUNCHER_MS + 1; r.onWindowEvent(launcher, null)
        assertFalse("앱 창이 오래 전에 사라졌다", r.active())
    }

    @Test fun homeActionClearsAndOwnOrSystemUiEventsAreIgnored() {
        val c = Clock(); val r = RecentsState(c)
        r.onRecentsRequested(); c.t += 2_000
        r.onWindowEvent(SystemProtection.OWN_PACKAGE, "a.B"); r.onWindowEvent("com.android.systemui", "a.B")
        assertTrue(r.active())
        r.clear(); assertFalse(r.active())
    }

    @Test fun homeClassRecognition() {
        assertTrue(RecentsState.isHomeClass("com.sec.android.app.launcher.activities.LauncherActivity"))
        assertFalse(RecentsState.isHomeClass("com.android.quickstep.RecentsActivity"))
        assertFalse(RecentsState.isHomeClass(null)); assertFalse(RecentsState.isHomeClass("android.widget.FrameLayout"))
    }

    @Test fun recentsClearsWhenAnotherAppOrHomeAction() {
        val c = Clock(); val r = RecentsState(c)
        r.onRecentsRequested(); c.t += 2_000; r.onWindowEvent(talk, "com.kakao.talk.Main"); assertFalse(r.lookAtApp(c))
        r.onRecentsRequested(); r.clear(); assertFalse(r.active())
        r.onRecentsRequested(); c.t += RecentsState.MAX_MS + 1; assertTrue("도구로 연 표시는 시간만으로 풀지 않는다", r.active())
    }

    @Test fun recentsScreenIsReadableButNotPhotographed() {
        val e = Env()
        val rs = Scene2(listOf(launcher), recentsScreen = true)
        for (g in listOf("back", "home", "notifications")) assertFalse(g, auth(e, Auth(ScreenAction.GLOBAL, "phone_global", rs, launcher, g, label = g, globalName = g)))
        assertFalse(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", rs, launcher, "읽기")))
        for (act in listOf(ScreenAction.SCREENSHOT, ScreenAction.CAPTURE)) {
            var why: String? = null
            // 알림 확인이 끊긴 것보다 먼저 답한다
            assertTrue(runSuspend { authorizeWithShade(e.engine, Auth(act, "phone_screenshot", rs, launcher, "사진"), N(connected = false), {}, TestTexts.ko, null, { why = it }) { rs } })
            assertEquals(DenyCauses.RECENTS_PHOTO, why)
        }
        // 최근 앱 화면에 막힌 앱의 창이 함께 있으면 그대로 막는다
        assertTrue(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", Scene2(listOf(launcher, bank), recentsScreen = true), launcher, "읽기")))
        // 보호 화면에서는 뒤로도 거부
        val prot = Scene2(listOf("com.android.settings"), protectedHit = true)
        assertEquals(ErrorCode.DENIED, code { auth(e, Auth(ScreenAction.GLOBAL, "phone_global", prot, "com.android.settings", "뒤로", label = "back", globalName = "back")) })
    }

    // ---------- M-5: 설정 화면 보호 확대 ----------
    @Test fun namesAreMatchedToEveryAppThatUsesThem() {
        val by = mapOf("kb스타뱅킹" to setOf(bank), "메모" to setOf("com.a.memo", "com.b.memo"))
        assertEquals(listOf(bank), LaunchSurfaces.namedApps(listOf("앱 정보", "KB스타뱅킹"), by))
        assertEquals("이름이 같은 앱은 모두", listOf("com.a.memo", "com.b.memo"), LaunchSurfaces.namedApps(listOf("메모"), by))
        assertEquals(emptyList<String>(), LaunchSurfaces.namedApps(listOf("앱 정보", "시계", "메모장"), by))
        assertEquals(emptyList<String>(), LaunchSurfaces.namedApps(emptyList(), by)); assertEquals(emptyList<String>(), LaunchSurfaces.namedApps(listOf("KB스타뱅킹"), emptyMap()))
        assertEquals(listOf(bank), LaunchSurfaces.typedApps("kb스타뱅킹열어줘", by)); assertEquals(emptyList<String>(), LaunchSurfaces.typedApps("날씨", by))
    }

    @Test fun f4_blockedAppInfoIsReadableButItsButtonsAreRefusedWithTheName() {
        val e = Env(); val settings = "com.android.settings"
        val info = object : SceneFacts by Scene2(listOf(settings)) { override fun blockedAppsInTitle(pkg: String?) = if (pkg == settings) listOf(bank) else emptyList() }
        fun act(a: ScreenAction, label: String? = null, global: String? = null) = Auth(a, "phone_x", info, settings, "s", label = label, globalName = global, does = io.github.yesman9692.errandy.safety.tools.Does.NONE)
        for (a in listOf(ScreenAction.READ_SCREEN, ScreenAction.SCREENSHOT)) assertFalse("$a", auth(e, act(a)))
        for ((a, l) in listOf(ScreenAction.TAP to "강제 중지", ScreenAction.TAP to "삭제", ScreenAction.LONG_PRESS to "삭제", ScreenAction.GESTURE_TAP to "강제 중지", ScreenAction.TYPE to "검색", ScreenAction.TYPE_SUBMIT to "검색")) {
            val x = try { auth(e, act(a, l)); null } catch (t: ToolException) { t }
            assertEquals("$a $l", ErrorCode.DENIED, x?.code); assertEquals("reason=policy", x!!.message); assertEquals(listOf(bank), x.blocked)
        }
        assertFalse(auth(e, act(ScreenAction.GESTURE_SWIPE))); assertFalse(auth(e, act(ScreenAction.SCROLL)))
        assertFalse(auth(e, act(ScreenAction.GLOBAL, "back", "back"))); assertFalse(auth(e, act(ScreenAction.GLOBAL, "home", "home")))
    }

    @Test fun settingsWindowStaysRefusedAfterItsTitleScrollsAway() {
        val t = TitledWindows(); val settings = "com.android.settings"; val shop = "com.a.shop"
        val blocked = hashSetOf(bank, shop)
        fun look(id: Int, vararg named: String, pkg: String = settings) = t.look(id, pkg, named.toList()) { it in blocked }
        assertEquals("맞은 적 없는 창", emptyList<String>(), look(1))
        assertEquals(listOf(bank), look(1, bank))
        assertEquals("제목이 밀려 사라져도", listOf(bank), look(1))
        assertEquals("다른 설정 창은 막지 않는다", emptyList<String>(), look(2))
        assertEquals("번호가 같아도 다른 앱의 창이면 아니다", emptyList<String>(), look(1, pkg = "com.google.android.gms"))
        assertEquals("하위 화면에 다녀와도", listOf(bank), look(1))
        assertEquals("한 창에서 다른 앱의 화면으로 바뀌면 지금 제목의 앱", listOf(shop), look(1, shop))
        assertEquals(listOf(bank, shop), look(1))
        blocked -= bank
        assertEquals("허용한 앱은 빠진다", listOf(shop), look(1))
        blocked += bank; assertEquals("빠진 뒤에는 다시 맞아야 한다", listOf(shop), look(1))
        blocked.clear(); assertEquals(emptyList<String>(), look(1)); assertEquals("오래된 이름 목록으로도 허용한 앱은 안 막는다", emptyList<String>(), look(1, bank))
    }

    private val names = mapOf("kb스타뱅킹" to setOf(bank), "토스" to setOf("viva.republica.toss"))
    private val phoneApps = setOf("kb스타뱅킹", "토스", "카카오톡", "galaxy store", "시계")
    private fun titled(vararg t: SettingsText) = LaunchSurfaces.titledApps(t.toList(), names) { phoneApps }
    private fun plain(s: String, top: Boolean = false, id: String? = null, visible: Boolean = true) = SettingsText(s, top, false, id, visible)
    private fun row(s: String, id: String? = null) = SettingsText(s, false, true, id)

    @Test fun appInfoIsRecognizedWhereverTheNameSits() {
        assertEquals("위쪽 제목", listOf(bank), titled(plain("KB스타뱅킹 알림", top = true)))
        val head = plain("App info", top = true)
        // 작은 화면·큰 글씨: 이름이 위쪽을 벗어난다. 줄 안의 다른 앱 이름(스토어)은 목록의 증거가 아니다
        assertEquals(listOf(bank), titled(head, plain(" KB스타뱅킹 ", id = "s:id/entity_header_title"), plain("버전 1.2"), row("강제 중지"), row("삭제"), row("Galaxy Store", "android:id/summary")))
        assertEquals("접힌 제목과 큰 제목이 함께", listOf(bank), titled(plain("KB스타뱅킹"), plain("KB스타뱅킹"), row("강제 중지")))
        assertEquals("허용한 앱의 정보", emptyList<String>(), titled(head, plain("카카오톡"), row("강제 중지")))
        assertEquals("글 속의 이름은 제목이 아니다", emptyList<String>(), titled(head, plain("KB스타뱅킹에서 설치한 앱")))
        assertEquals("안 보이는 글", emptyList<String>(), titled(head, plain("KB스타뱅킹", visible = false)))
    }

    @Test fun appListsAreNotTakenForOneAppsPage() {
        val head = plain("앱", top = true)
        assertEquals("누를 수 있는 줄", emptyList<String>(), titled(head, row("카카오톡"), row("KB스타뱅킹"), row("시계")))
        assertEquals("누를 수 없는 줄", emptyList<String>(), titled(head, plain("카카오톡"), plain("KB스타뱅킹")))
        assertEquals("막힌 앱만 둘", emptyList<String>(), titled(head, plain("토스"), plain("KB스타뱅킹")))
        assertEquals("막힌 앱 줄만 꺼져 있어도", emptyList<String>(), titled(head, row("카카오톡", "android:id/title"), plain("KB스타뱅킹", id = "android:id/title")))
        assertEquals("이름을 읽을 일이 없으면 앱 목록도 읽지 않는다", emptyList<String>(), LaunchSurfaces.titledApps(listOf(head, plain("소리")), names) { error("불렀다") })
    }

    @Test fun aSwitchWithoutANameIsJudgedByItsRow() {
        val settings = "com.android.settings"
        for (label in listOf("", "켜짐", null)) assertTrue("$label", LaunchSurfaces.rejectsPress(settings, label, listOf("KB스타뱅킹 / 매일 3개"), names.keys))
        assertFalse(LaunchSurfaces.rejectsPress(settings, "", listOf("카카오톡 / 매일 3개"), names.keys))
        assertTrue("이름이 있으면 전처럼", LaunchSurfaces.rejectsPress(settings, "KB스타뱅킹", emptyList(), names.keys))
        assertFalse("설정 계열이 아니면 줄을 보지 않는다", LaunchSurfaces.rejectsPress(talk, "", listOf("KB스타뱅킹"), names.keys))
        assertTrue(LaunchSurfaces.needsRow("", false, 1000, 1080)); assertTrue(LaunchSurfaces.needsRow("켜짐", true, 150, 1080))
        assertFalse("줄 전체가 스위치면 이름을 스스로 갖는다", LaunchSurfaces.needsRow("카카오톡", true, 1000, 1080)); assertFalse(LaunchSurfaces.needsRow("강제 중지", false, 300, 1080))
    }

    /** 설정 첫 화면에서 막힌 앱 이름 줄(0~1080 × 1500~1700)에서 시작하는 획이 그 이름 때문에 거절되나. */
    private fun strokeRefused(x1: Int, y1: Int, x2: Int, y2: Int, recents: Boolean = false): Boolean {
        val line = Box(0, 1500, 1080, 1700)
        val long = !GestureShape.isTapLike(x1, y1, x2, y2, 3f)
        // 표본 점이 모두 한 줄 안이면 누르기로 분류된다(viewAt과 같은 규칙)
        val swipe = long && !GestureShape.insideOneClickable(GestureShape.samples(x1, y1, x2, y2, true).map { (x, y) -> if (line.contains(x, y)) line else null })
        val action = if (swipe) ScreenAction.GESTURE_SWIPE else ScreenAction.GESTURE_TAP
        return LaunchSurfaces.checksName(action, recents && RecentsCards.turns(long, x1, y1, x2, y2), GestureShape.scrolls(swipe, line, x1, y1, x2, y2, 24), recents) &&
            LaunchSurfaces.rejectsPress("com.android.settings", "KB스타뱅킹", emptyList(), names.keys)
    }

    @Test fun scrollingUpOrDownFromABlockedAppsRowIsNotAPress() {
        // 방향 스크롤의 대신 밀기: 목록 영역 안을 긋는다
        for (dir in listOf(Direction.DOWN, Direction.UP)) {
            val p = swipeFor(dir, 0, 0, 1080, 2200)
            assertFalse("$dir", LaunchSurfaces.checksName(ScreenAction.GESTURE_SWIPE, false, GestureShape.scrolls(true, Box(0, p[1] - 100, 1080, p[1] + 100), p[0], p[1], p[2], p[3], 24), false))
        }
        assertFalse("좌표로 위로", strokeRefused(540, 1600, 540, 700)); assertFalse("좌표로 아래로", strokeRefused(540, 1600, 540, 2100)); assertFalse("조금 비스듬해도", strokeRefused(540, 1600, 700, 900))
        assertTrue("누르기", strokeRefused(540, 1600, 540, 1600)); assertTrue("짧은 밀기", strokeRefused(540, 1600, 540, 1500))
        assertTrue("한 줄 안에서 끝나는 밀기", strokeRefused(540, 1510, 540, 1690)); assertTrue("줄 가장자리에서 끝나 누르기가 될 수 있는 밀기", strokeRefused(540, 1690, 540, 1490))
        assertTrue("가로 밀기", strokeRefused(900, 1600, 100, 1600)); assertTrue("가로로 더 긴 밀기", strokeRefused(900, 1600, 100, 1000)); assertTrue("딱 대각선", strokeRefused(900, 1600, 300, 1000))
        for (a in listOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP)) assertTrue("$a", LaunchSurfaces.checksName(a, false, true, false))
    }

    @Test fun recentsCardsAreJudgedAsBefore() {
        assertTrue("세로로 밀면 카드가 닫힌다", strokeRefused(540, 1600, 540, 700, recents = true)); assertFalse("카드 넘기기", strokeRefused(900, 1600, 100, 1600, recents = true))
        assertTrue(RecentsCards.refuses(ScreenAction.GESTURE_SWIPE, false, listOf("KB스타뱅킹"), { phoneApps }, { names.keys }))
    }

    @Test fun aScrollOverABlockedAppsScreenIsStillRefused() {
        val e = Env(); val x = try { auth(e, Auth(ScreenAction.GESTURE_SWIPE, "phone_gesture", Scene2(listOf(bank)), bank, "s", does = io.github.yesman9692.errandy.safety.tools.Does.NONE).also { it.scrolls = true }); null } catch (t: ToolException) { t }
        assertEquals("reason=blocked_app", x!!.message)
    }

    private class V(val text: String = "", val top: Int = 0, val bottom: Int = 100, val clickable: Boolean = false, val checkable: Boolean = false, val scrolls: Boolean = false, vararg val kids: V) {
        var up: V? = null
        init { kids.forEach { it.up = this } }
    }
    private fun row(v: V): List<String> = LaunchSurfaces.rowTexts(v, object : LaunchSurfaces.RowTree<V> {
        override fun parent(n: V) = n.up
        override fun children(n: V) = n.kids.toList()
        override fun clickable(n: V) = n.clickable
        override fun checkable(n: V) = n.checkable
        override fun scrolls(n: V) = n.scrolls
        override fun span(n: V) = n.top to n.bottom
        override fun own(n: V) = n.text
        override fun texts(n: V): List<String> = if (n.text.isNotEmpty()) listOf(n.text) else n.kids.flatMap { texts(it) }
    })
    private fun toggle(top: Int = 20, bottom: Int = 80, text: String = "") = V(text, top, bottom, clickable = true, checkable = true)

    @Test fun theRowIsFoundThroughAFrame() {
        val a = toggle(); V(clickable = true, kids = arrayOf(V("KB스타뱅킹"), a)); assertEquals(listOf("KB스타뱅킹"), row(a))
        val b = toggle(); V(clickable = true, kids = arrayOf(V("KB스타뱅킹"), V(kids = arrayOf(V("켜짐"), b)))); assertEquals("안쪽 칸의 상태 글보다 누를 수 있는 줄", listOf("KB스타뱅킹", "켜짐"), row(b))
        val c = toggle(); V(kids = arrayOf(V("KB스타뱅킹", 0, 40), V("매일 3개", 40, 100), V(clickable = true, kids = arrayOf(c)))); assertEquals("스위치만 감싼 틀의 바깥 줄 전체", listOf("KB스타뱅킹", "매일 3개"), row(c))
        assertEquals(emptyList<String>(), row(toggle()))
    }

    /** 픽셀 설정의 앱별 알림 목록: 이름 줄과 스위치가 스크롤 목록 바로 아래의 형제다. */
    private fun appNotifications(scrolls: Boolean, switchText: String = "", edge: Int = 0): Map<String, V> {
        val apps = listOf("Calendar", "KB스타뱅킹", "Clock")
        val switches = apps.indices.map { toggle(400 + it * 216 - edge, 400 + it * 216 + 216 + edge, switchText) }
        val rows = apps.indices.map { V(top = 400 + it * 216, bottom = 616 + it * 216, clickable = true, kids = arrayOf(V(apps[it], 430 + it * 216, 500 + it * 216), V("3 minutes ago", 500 + it * 216, 560 + it * 216))) }
        V(scrolls = scrolls, top = 200, bottom = 2300, kids = (listOf(V("Most recent", 220, 380, clickable = true)) + apps.indices.flatMap { listOf(rows[it], switches[it]) }).toTypedArray())
        return apps.zip(switches).toMap()
    }

    @Test fun aSwitchBesideItsNameInTheListIsJudgedByThatRowOnly() {
        val settings = "com.android.settings"
        // edge: 스위치의 누르는 자리가 위아래 이웃 줄과 조금 겹친다. scrolls=false: 짧아서 스크롤되지 않는 목록
        for (scrolls in listOf(true, false)) for (state in listOf("", "On")) for (edge in listOf(-36, 0, 12)) {
            val on = appNotifications(scrolls, state, edge); val why = "scrolls=$scrolls state=$state edge=$edge"
            for ((app, sw) in on) assertEquals(why, listOf(app, "3 minutes ago"), row(sw))
            // 번호 누르기의 이름은 줄에서 오거나 상태 글이고, 좌표 누르기는 화면이 읽은 이름이다: 어느 쪽이든 줄의 글로 가른다
            fun refused(app: String) = LaunchSurfaces.needsRow(state, true, 150, 1080) && LaunchSurfaces.rejectsPress(settings, state, listOf(row(on.getValue(app)).joinToString(" / ")), names.keys)
            assertTrue(why, refused("KB스타뱅킹")); assertFalse(why, refused("Calendar")); assertFalse(why, refused("Clock"))
        }
    }

    @Test fun onlyThingsOnTheSameLineAreBeside() {
        assertTrue(LaunchSurfaces.sameLine(100 to 200, 120 to 180)); assertTrue(LaunchSurfaces.sameLine(120 to 180, 100 to 200)); assertTrue(LaunchSurfaces.sameLine(0 to 100, 40 to 140))
        assertFalse("맞닿은 이웃", LaunchSurfaces.sameLine(0 to 100, 100 to 200)); assertFalse("가장자리만", LaunchSurfaces.sameLine(0 to 110, 90 to 200)); assertFalse("자리가 없는 칸", LaunchSurfaces.sameLine(0 to 100, 50 to 50))
    }

    @Test fun onlyTheLatestTitledWindowsAreKept() {
        val t = TitledWindows(); fun look(id: Int, vararg named: String) = t.look(id, "com.android.settings", named.toList()) { true }
        for (i in 0 until TitledWindows.MAX) look(i, bank)
        look(0) // 다시 본 창은 최근 것이 된다
        for (i in 100 until 200) look(i) // 맞지 않은 창은 자리를 차지하지 않는다
        look(50, bank)
        assertEquals(listOf(bank), look(0)); assertEquals("가장 오래된 하나만 빠진다", emptyList<String>(), look(1)); assertEquals(listOf(bank), look(2))
    }

    @Test fun f1_theGateNamesExactlyTheAppsThatBlockedIt() {
        val e = Env(); val two = Scene2(listOf("com.kakao.talk", bank))
        val x = try { auth(e, Auth(ScreenAction.TAP, "phone_tap", two, "com.kakao.talk", "s")); null } catch (t: ToolException) { t }
        assertEquals("reason=blocked_app", x!!.message); assertEquals(listOf(bank), x.blocked)
        assertEquals(listOf(bank), blockedFor("blocked_app", two, e.engine))
        assertEquals("다른 까닭에는 이름이 없다", emptyList<String>(), blockedFor("notice_panel", two, e.engine))
    }

    @Test fun paymentAndAppTimerSettingsScreensAreProtected() {
        for (h in listOf("NFC 비접촉 결제", "Contactless payments", "Google 결제 및 구독", "Payments & subscriptions", "앱 타이머", "App timers"))
            assertTrue(h, SystemProtection.isProtectedSettings(listOf(h), null))
        assertFalse(SystemProtection.isProtectedSettings(listOf("디스플레이"), null))
    }

    @Test fun nullHelperSanity() { assertNull(null as String?) }
}
