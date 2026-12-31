package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.confirmForTest
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.8 재검수 반영 시험: H-5, M-9, M-11, M-12, M-15, L-13 등. */
class Fix028Test {
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val launcher = "com.sec.android.app.launcher"
    private val blocked = { p: String -> p == bank }

    private class S(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"), override val unknownApp: Boolean = false,
    ) : SceneFacts {
        override val protectedHit: Boolean = false
        override val noticePanelOpen: Boolean = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }
    private fun code(block: () -> Unit): String? = try { block(); null } catch (e: ToolException) { e.code }
    private fun auth(e: Env, a: Auth): Boolean = runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } }

    // ---------- L-13: 단어 경계 일치 ----------
    private val labels = setOf("토스", "pass", "kb스타뱅킹")

    @Test fun nameMatchUsesWordBoundariesAndKoreanParticles() {
        assertTrue(NameMatch.contains("토스", "토스"))
        assertTrue("조사", NameMatch.contains("토스를 열어줘", "토스"))
        assertTrue(NameMatch.contains("토스로 송금", "토스"))
        assertTrue(NameMatch.contains("토스으로 보내", "토스"))
        assertTrue("앞뒤가 글자가 아님", NameMatch.contains("앱: 토스, 알림 1개", "토스"))
        assertTrue(NameMatch.contains("Open PASS now", "pass"))
        assertTrue(NameMatch.contains("PASS", "pass"))
        assertFalse("토스트", NameMatch.contains("토스트 메시지", "토스"))
        assertFalse("Passwords", NameMatch.contains("Passwords", "pass"))
        assertFalse("1Password", NameMatch.contains("1Password", "pass"))
        assertFalse("앞이 글자", NameMatch.contains("마토스", "토스"))
        assertFalse("조사가 아닌 글자", NameMatch.contains("토스터", "토스"))
        assertFalse(NameMatch.contains(null, "토스")); assertFalse(NameMatch.contains("", "토스"))
        assertTrue("뒤쪽에 다시 나오는 진짜 일치", NameMatch.contains("토스트 토스", "토스"))
    }

    @Test fun surfacesUseTheSameMatchRuleForClicksTypingAndHeaders() {
        assertFalse(LaunchSurfaces.rejectsClick(launcher, "토스트", labels))
        assertTrue(LaunchSurfaces.rejectsClick(launcher, "토스", labels))
        // 0.2.9 L-19: 입력은 부분 일치(이름이 들어 있으면 거부), 단어 경계는 누르기·제목 판정에만
        assertTrue(LaunchSurfaces.rejectsTyped("com.google.android.googlequicksearchbox", "Passwords", labels))
        assertTrue(LaunchSurfaces.rejectsTyped("com.google.android.googlequicksearchbox", "토스열어줘", labels))
        assertFalse(LaunchSurfaces.rejectsTyped("com.google.android.googlequicksearchbox", "날씨", labels))
        assertTrue(LaunchSurfaces.rejectsTyped("com.google.android.googlequicksearchbox", "토스 열어줘", labels))
        val by = labels.associateWith { setOf("pkg.$it") }
        assertTrue(LaunchSurfaces.namedApps(listOf("1Password"), by).isEmpty())
        assertEquals(1, LaunchSurfaces.namedApps(listOf("앱 정보", "KB스타뱅킹"), by).size)
    }

    // ---------- H-5 ③: 누르기·입력 사전 거부 집합 통일 ----------
    @Test fun clickAndTypeRejectionSurfacesAreTheSameSet() {
        assertEquals(LaunchSurfaces.PACKAGES, LaunchSurfaces.TYPE_SURFACES)
        for (p in listOf("com.samsung.android.app.galaxyfinder", "com.google.android.googlequicksearchbox", "com.samsung.android.bixby.agent", "com.samsung.android.app.spage", launcher, "android"))
            assertTrue(p, LaunchSurfaces.rejectsClick(p, "토스", labels))
    }

    // ---------- M-9: 설정 계열 화면에서 차단 앱 이름이 든 줄 거부 ----------
    @Test fun settingsWellbeingAndGmsRowsWithBlockedAppNamesAreRejected() {
        for (p in listOf("com.android.settings", "com.samsung.android.settings", "com.samsung.android.forest", "com.google.android.apps.wellbeing", "com.google.android.gms", "com.google.android.gms.some"))
            assertTrue(p, LaunchSurfaces.rejectsClick(p, "KB스타뱅킹 / 사용 시간 2시간", labels))
        assertTrue("이름으로 추정한 디지털 웰빙 패키지", LaunchSurfaces.rejectsClick("com.vendor.digitalwellbeing", "토스 앱 타이머", labels))
        assertFalse("차단 앱 이름 없는 줄", LaunchSurfaces.rejectsClick("com.android.settings", "Wi-Fi", labels))
        assertFalse("일반 앱", LaunchSurfaces.rejectsClick(talk, "토스", labels))
    }

    // ---------- H-5 ①: 새로 생긴 패키지 모르는 창은 감시로 ----------
    @Test fun postCheckVerdicts() {
        assertEquals(PostActionGuard.Verdict.BOUNCE, PostActionGuard.verdict(S(listOf(bank)), blocked, false))
        assertEquals("패키지 모르는 새 창은 되튕기지 않고 감시", PostActionGuard.Verdict.WATCH, PostActionGuard.verdict(S(unknownApp = true), blocked, false))
        assertEquals("동작 전에도 있던 모르는 창", PostActionGuard.Verdict.NONE, PostActionGuard.verdict(S(unknownApp = true), blocked, true))
        assertEquals(PostActionGuard.Verdict.NONE, PostActionGuard.verdict(S(), blocked, false))
        assertEquals("차단 앱이 보이면 모르는 창이 있어도 되튕김", PostActionGuard.Verdict.BOUNCE, PostActionGuard.verdict(S(listOf(bank), unknownApp = true), blocked, false))
    }

    // ---------- H-5 ②·0.2.9 H-6: 이벤트 감시 ----------
    @Test fun eventWatchBouncesInsideWindowRegardlessOfWhoOpenedIt() {
        val now = 100_000L
        assertTrue("차단 앱의 앱 창이 보이면", LaunchWatch.shouldBounceOnEvent(now, true, 0L, 0, false) { true })
        assertFalse("차단 앱 앱 창이 없으면", LaunchWatch.shouldBounceOnEvent(now, true, 0L, 0, false) { false })
        assertFalse("감시 창이 닫힘(작업 끝·정지 포함)", LaunchWatch.shouldBounceOnEvent(now, false, 0L, 0, false) { true })
        // 0.2.10 L-27: 되튕긴 직후 1.2초 안에 같은 차단 앱이 다시 앞에 오면 다시 튕긴다. 연속 상한(5회)을 넘으면 간격이 지날 때까지 멈춘다
        assertTrue(LaunchWatch.shouldBounceOnEvent(now, true, now - 500, 1, false) { true })
        assertTrue(LaunchWatch.shouldBounceOnEvent(now, true, now - 500, LaunchWatch.MAX_STREAK - 1, false) { true })
        assertFalse(LaunchWatch.shouldBounceOnEvent(now, true, now - 500, LaunchWatch.MAX_STREAK, false) { true })
        assertTrue("간격이 지나면 상한과 무관", LaunchWatch.shouldBounceOnEvent(now, true, now - LaunchWatch.REBOUNCE_GAP_MS - 1, LaunchWatch.MAX_STREAK, false) { true })
    }

    // ---------- 0.2.10 오탐: 홈의 삼성월렛 힌트 오버레이 ----------
    @Test fun walletHintOverlayDoesNotBounceButStillHidesScreen() {
        val spay = "com.samsung.android.spay"
        val blockedSpay = { p: String -> p == spay }
        // 홈(런처 앱 창) + 월렛 힌트 오버레이(앱 창 유형이 아님)
        val home = QuickScene.of(listOf(launcher to true, spay to false))
        assertEquals("되튕김 대상 아님", PostActionGuard.Verdict.NONE, PostActionGuard.verdict(home, blockedSpay, false))
        assertTrue("가림은 오버레이에도 적용(visiblePackages에 남는다)", home.visiblePackages.any(blockedSpay))
        assertTrue(LaunchWatch.shouldBounceOnEvent(100_000L, true, 0L, 0, false) { home.bouncePackages.any(blockedSpay) }.not())
        // 가림 판정(authorizeWith): 읽기·스크린샷은 hidden, 조작은 거부
        val e = Env()
        assertTrue(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", S(home.visiblePackages), launcher, "읽기")))
        assertTrue(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", S(home.visiblePackages), launcher, "스크린샷")))
        // 은행 앱 액티비티 창이 뜨면 되튕김
        val bankApp = QuickScene.of(listOf(bank to true, launcher to true))
        assertEquals(PostActionGuard.Verdict.BOUNCE, PostActionGuard.verdict(bankApp, blocked, false))
        assertTrue(LaunchWatch.shouldBounceOnEvent(100_000L, true, 0L, 0, false) { bankApp.bouncePackages.any(blocked) })
        // 은행 앱의 오버레이(앱 창 유형 아님)만 있으면 되튕기지 않는다
        assertEquals(PostActionGuard.Verdict.NONE, PostActionGuard.verdict(QuickScene.of(listOf(talk to true, bank to false)), blocked, false))
    }

    @Test fun finishDoesNotDisarmAndStopButtonDoes() {
        // 0.2.10 H-7: tap -> finish -> 늦게 뜬 차단 앱 이벤트가 오면 되튕긴다
        LaunchWatch.sessionActive = { false }
        LaunchWatch.arm(1_000L)            // tap
        LaunchWatch.onWorkFinished()       // phone_finish / 작업 종료
        assertTrue(LaunchWatch.armed(1_000L + 5_000L))
        assertTrue("늦게 열린 차단 앱", LaunchWatch.shouldBounceOnEvent(6_000L, LaunchWatch.armed(6_000L), 0L, 0, false) { true })
        assertFalse("마지막 조작 뒤 10초가 지나면 끝(시간 규칙 예외 없음)", LaunchWatch.armed(1_000L + LaunchWatch.WINDOW_MS))
        // 정지 단추: 즉시 끄고, 다음 에이전트 조작 명령이 켤 때까지 꺼져 있다
        LaunchWatch.arm(1_000L); LaunchWatch.disarm()
        assertFalse(LaunchWatch.armed(2_000L))
        LaunchWatch.arm(5_000L); assertTrue(LaunchWatch.armed(6_000L))
    }

    @Test fun watchStaysOnWhileWorkSessionIsActiveOrLastCommandWindowWhicheverIsLonger() {
        // 0.2.10 M-20
        LaunchWatch.arm(1_000L)
        LaunchWatch.sessionActive = { true }
        assertTrue("작업이 켜져 있으면 10초 뒤에도", LaunchWatch.armed(1_000L + 60_000L))
        LaunchWatch.sessionActive = { false }
        assertFalse(LaunchWatch.armed(1_000L + 60_000L))
        assertTrue("작업이 꺼져도 마지막 조작 뒤 10초", LaunchWatch.armed(1_000L + 9_000L))
        LaunchWatch.sessionActive = { true }; LaunchWatch.disarm()
        assertFalse("정지 단추는 작업 활성 표시보다 우선", LaunchWatch.armed(2_000L))
        LaunchWatch.sessionActive = { false }
    }

    @Test fun noticeHasNoAppName() {
        assertEquals("허용하지 않은 앱을 닫았어요. 열려면 작은 창의 정지를 누르세요", LaunchWatch.bounceNotice(TestTexts.ko))
        assertFalse(LaunchWatch.bounceNotice(TestTexts.ko).contains("KB") || LaunchWatch.bounceNotice(TestTexts.ko).contains("토스"))
    }

    // ---------- 0.2.10 M-20: 루틴 앱 안의 쓰기는 HIGH ----------

    @Test fun watchWindowIsTenSecondsAndBouncedFlagIsReadOnce() {
        LaunchWatch.arm(1_000L)
        assertTrue(LaunchWatch.armed(1_000L + LaunchWatch.WINDOW_MS - 1))
        assertFalse(LaunchWatch.armed(1_000L + LaunchWatch.WINDOW_MS))
        LaunchWatch.consumeBounced()
        LaunchWatch.markBounced(5L)
        assertTrue(LaunchWatch.consumeBounced())
        assertFalse("한 번만 알린다", LaunchWatch.consumeBounced())
        LaunchWatch.markBounced(6L, listOf("com.a")); LaunchWatch.markBounced(7L, listOf("com.b", "com.a"))
        assertEquals("알리기 전에 튕긴 앱은 모두", listOf("com.a", "com.b"), LaunchWatch.takeBounced()); assertEquals(null, LaunchWatch.takeBounced())
        assertEquals("bounced_blocked_app", LaunchWatch.FLAG)
    }

    @Test fun nextCommandWhileWatchIsOpenIsStillStoppedByTheExistingGate() {
        // 감시 창이 열려 있는 동안 차단 앱이 떠 있으면 다음 조작 명령은 기존 관문이 막고, 읽기는 가려진 화면으로 답한다
        val e = Env(); val sc = S(listOf(talk, bank))
        for (act in listOf(ScreenAction.TAP, ScreenAction.TYPE, ScreenAction.SCROLL, ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE))
            assertEquals(act.name, ErrorCode.DENIED, code { auth(e, Auth(act, "phone_x", sc, talk, "동작", label = "목록")) })
        assertTrue(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", sc, talk, "읽기")))
        assertTrue(auth(e, Auth(ScreenAction.SCREENSHOT, "phone_screenshot", sc, talk, "스크린샷")))
    }

    // ---------- M-12·M-15: 밀기 고위험은 가로만 ----------


    // ---------- 런처 허용 목록 잔여: 폴더·검색 분기는 자기 글자만 ----------
    private val allow = LauncherAllow(listOf("Chrome"))

    @Test fun structuralBranchEmitsOnlyOwnTextNotCollectedInnerText() {
        val id = "com.sec.android.app.launcher:id/folder_icon"
        assertEquals("업무", allow.allowedText(launcher, "업무 / 계좌 잔액 1,000원", id, false, ownText = "업무"))
        assertNull("자기 글자가 없으면(안쪽 글자만 있으면) 내보내지 않는다", allow.allowedText(launcher, "계좌 잔액 1,000원", id, false, ownText = ""))
        assertEquals("검색", allow.allowedText(launcher, "검색 / x", "com.sec.android.app.launcher:id/search_box", true, ownText = "검색"))
        // 앱 이름 분기는 그대로(첫 조각만)
        assertEquals("Chrome", allow.allowedText(launcher, "Chrome / 계좌 잔액", null, false, ownText = ""))
    }

    // ---------- 0.2.8 H-5 실측: 가벼운 창 점검 ----------
    @Test fun quickSceneTreatsApplicationWindowWithoutPackageAsUnknownAndKeepsPackages() {
        val q = QuickScene.of(listOf("com.sec.android.app.popupcalculator" to true, null to true, "com.android.systemui" to false))
        assertTrue(q.unknownApp)
        assertEquals(listOf("com.sec.android.app.popupcalculator", "com.android.systemui"), q.visiblePackages)
        assertFalse("앱 창이 아닌 패키지 모르는 창은 unknownApp이 아니다", QuickScene.of(listOf(null to false, talk to true)).unknownApp)
        assertTrue("못 읽으면 빈 장면(되튕기지 않고 감시에 맡긴다)", QuickScene.of(null).visiblePackages.isEmpty())
        // 스플래시(패키지 모름) -> 본 창이 차단 앱: 첫 점검은 감시로, 다음 점검은 되튕김
        assertEquals(PostActionGuard.Verdict.WATCH, PostActionGuard.verdict(QuickScene.of(listOf(null to true)), blocked, false))
        assertEquals(PostActionGuard.Verdict.BOUNCE, PostActionGuard.verdict(QuickScene.of(listOf(null to true, bank to true)), blocked, false))
    }

    // ---------- 0.2.9 M-17: 최근 앱 노드 모양 ----------
    private fun n(cls: String, w: Int, h: Int, left: Int, click: Boolean = false, text: Boolean = false, id: String = "") = ShapeNode(cls, id, w, h, left, click, text)

    @Test fun recentsShapeByContainerMarker() {
        assertTrue(RecentsShape.looks(listOf(n("com.android.quickstep.views.TaskView", 600, 1200, 100)), launcher, 1080, 2340))
        assertTrue(RecentsShape.looks(listOf(n("android.view.View", 10, 10, 0, id = "$launcher:id/overview_panel")), launcher, 1080, 2340))
        assertFalse("다른 패키지의 아이디는 표지가 아니다", RecentsShape.looks(listOf(n("android.view.View", 10, 10, 0, id = "com.kbstar.kbbank:id/overview")), launcher, 1080, 2340))
    }

    @Test fun recentsShapeByBigHorizontalCardsWithoutIconGrid() {
        val cards = listOf(n("android.view.View", 700, 1400, 40), n("android.view.View", 700, 1400, 820))
        assertTrue(RecentsShape.looks(cards, launcher, 1080, 2340))
        val icons = (0 until 8).map { n("android.widget.TextView", 150, 180, it * 10, click = true, text = true) }
        assertTrue("0.2.10 M-21: 추천 앱 줄(아이콘)이 있어도 큰 카드 2개면 최근 앱", RecentsShape.looks(cards + icons, launcher, 1080, 2340))
        assertFalse("아이콘만 있으면 홈 화면", RecentsShape.looks(icons, launcher, 1080, 2340))
        assertFalse("큰 노드가 하나뿐", RecentsShape.looks(listOf(n("android.view.View", 1080, 2000, 0)), launcher, 1080, 2340))
        assertFalse("같은 가로 위치의 큰 노드 둘", RecentsShape.looks(listOf(n("a.B", 700, 1400, 40), n("a.B", 700, 1400, 40)), launcher, 1080, 2340))
        assertFalse(RecentsShape.looks(emptyList(), launcher, 1080, 2340))
        assertFalse(RecentsShape.looks(cards, launcher, 0, 0))
    }

    @Test fun recentsDiagnosticsHaveClassAndCountsButNoText() {
        val nodes = listOf(n("android.widget.TextView", 150, 180, 0, click = true, text = true), n("android.view.View", 700, 1400, 40), n("android.view.View", 700, 1400, 820))
        val s = RecentsShape.summary("com.sec.android.app.launcher.activities.LauncherActivity", nodes, 1080, 2340)
        assertTrue(s.contains("LauncherActivity") && s.contains("nodes=3") && s.contains("icons=1") && s.contains("cards=2") && s.contains("View=2") && s.contains("TextView=1"))
        assertEquals("class=? 처리", true, RecentsShape.summary(null, emptyList(), 1080, 2340).contains("class=?"))
    }

    // ---------- 0.2.9 L-18: 목록이 바뀌면 알린다 ----------
    @Test fun blockListChangesNotifyListeners() {
        val store = io.github.yesman9692.errandy.safety.policy.BlockListStore(io.github.yesman9692.errandy.safety.policy.InMemoryStore())
        var n = 0
        store.onChanged = { n++ }
        store.confirmForTest()
        assertTrue("첫 확인", n > 0)
        val before = n
        store.addUser("com.foo.bank")
        assertTrue("사용자 추가", n > before)
        val b2 = n
        store.addPending("com.bar.pay")
        assertTrue("대기 추가", n > b2)
    }

    // ---------- 0.2.10: 키보드 칠하기 하한 ----------
    @Test fun imeBoxNeverPaintsLessThanTheWindowRect() {
        val win = Box(0, 1775, 1440, 3120)
        // 0.2.8 사고: 노드 맨 위(첫 줄 키)에서 48px만 올려 창 위쪽보다 아래로 내려갔다 -> 지금은 창 사각형 아래로 못 내려간다
        val b = ShotMask.imeBox(win, null, nodesTop = 1800, marginPx = 48)
        assertTrue(b.top <= win.top); assertTrue(b.bottom >= win.bottom); assertTrue(b.left <= win.left); assertTrue(b.right >= win.right)
        // 실제 영역이 창보다 작아도 창 사각형을 덮는다
        val c = ShotMask.imeBox(win, Box(0, 1900, 1440, 3000), 1900, 100)
        assertEquals(win.top, c.top); assertEquals(win.bottom, c.bottom)
        // 후보 줄·툴바가 창 위에 붙어 있으면 위로 넓힌다
        assertEquals(1500 - 168, ShotMask.imeBox(win, null, 1500, 168).top)
        assertEquals(1700, ShotMask.imeBox(win, Box(0, 1700, 1440, 3120), null, 0).top)
        // 어떤 입력에서도 창 사각형 이상
        for (nt in listOf(null, 0, 1775, 2000, 3000, 5000)) for (rg in listOf(null, Box(0, 0, 1, 1), Box(0, 2500, 1440, 3000), Box(5, 5, 5, 5)))
            for (m in listOf(0, 48, 168)) {
                val r = ShotMask.imeBox(win, rg, nt, m)
                assertTrue("nt=$nt rg=$rg m=$m", r.top <= win.top && r.bottom >= win.bottom && r.left <= win.left && r.right >= win.right)
            }
    }

    @Test fun paintingScalesPhysicalWindowRectsToTheBitmap() {
        // 물리 1440x3120 기준 창 사각형 -> 1080x2340 비트맵(0.75배). 키보드 위쪽 1775는 비트맵 1331.25 -> 내림 1331(덜 칠하지 않음), 여유 24px 포함
        val kb = ShotMask.imeBox(Box(0, 1775, 1440, 3120), null, null, 0)
        assertEquals(Box(0, 1331, 1080, 2340), ShotMask.scale(listOf(kb), 1440, 3120, 1080, 2340).single())
        assertEquals(Box(0, 1313, 1080, 2340), ShotMask.scale(listOf(kb), 1440, 3120, 1080, 2340, ShotMask.PAD_PX).single())
        // 비트맵이 화면과 같은 크기(1440)여도 같은 비율
        assertEquals(Box(0, 1751, 1440, 3120), ShotMask.scale(listOf(kb), 1440, 3120, 1440, 3120, ShotMask.PAD_PX).single())
    }

    // ---------- 0.2.10 M-17: 최근 앱 클래스 확정 표지 ----------
    @Test fun recentsClassIsADefiniteMarker() {
        val c = object : () -> Long { var t = 1_000L; override fun invoke() = t }
        val r = RecentsState(c)
        r.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity")
        assertTrue("앞에 앱 없이도 클래스로 확정", r.active())
        r.onWindowEvent(launcher, "com.sec.android.app.launcher.activities.LauncherActivity")
        assertFalse("홈 클래스로 풀린다", r.active())
        assertTrue(RecentsState.isRecentsClass("com.android.quickstep.RecentsActivity"))
        assertTrue(RecentsState.isRecentsClass("com.foo.recents.Panel"))
        assertFalse(RecentsState.isRecentsClass("com.sec.android.app.launcher.activities.LauncherActivity"))
        assertFalse(RecentsState.isRecentsClass(null))
        assertTrue(SystemProtection.isRecentsScreen(launcher, "com.android.quickstep.RecentsActivity"))
        assertFalse(SystemProtection.isRecentsScreen(launcher, "com.sec.android.app.launcher.activities.LauncherActivity"))
        assertFalse("최근 앱은 보호 화면이 아니다", io.github.yesman9692.errandy.safety.policy.ProtectedScreens.isProtected(io.github.yesman9692.errandy.safety.policy.WindowInfo(launcher, "com.android.quickstep.RecentsActivity")))
        assertFalse(io.github.yesman9692.errandy.safety.policy.ProtectedScreens.isProtected(io.github.yesman9692.errandy.safety.policy.WindowInfo(launcher, "com.sec.android.app.launcher.activities.LauncherActivity")))
    }

    @Test fun blockListSeenKeyDoesNotInvalidateLabels() {
        val store = io.github.yesman9692.errandy.safety.policy.BlockListStore(io.github.yesman9692.errandy.safety.policy.InMemoryStore())
        store.confirmForTest()
        var n = 0
        store.onChanged = { n++ }
        store.markSeen("com.foo.app")
        assertEquals("이미 본 앱 기록은 차단 판정과 무관", 0, n)
        store.reconcileInstalled(listOf("com.plain.app" to "Plain"))
        assertEquals(0, n)
        store.addUser("com.foo.bank"); assertTrue(n > 0)
    }

    // ---------- 0.2.11 M-22: 잠금 화면에서는 되튕기지 않는다 ----------
    @Test fun noBounceWhileKeyguardLockedButBounceAfterUnlock() {
        val now = 100_000L
        // 잠금 화면에서 사용자이 결제 앱(차단 앱)을 직접 연다: 감시가 켜져 있어도 튕기지 않는다
        assertFalse(LaunchWatch.shouldBounceOnEvent(now, true, 0L, 0, true) { true })
        // 잠금이 풀린 뒤 앞에 남은 차단 앱: 그때 오는 이벤트로 다시 판정 - 사람이 연 앱이라는 이유로 막히지 않고, 감시가 켜져 있으면 되튕긴다
        assertTrue(LaunchWatch.shouldBounceOnEvent(now + 800, true, 0L, 0, false) { true })
        // 감시가 꺼져 있으면(작업 끝 10초 뒤·정지) 풀려도 안 튕긴다
        assertFalse(LaunchWatch.shouldBounceOnEvent(now + 800, false, 0L, 0, false) { true })
        // 잠금 중에도 가림은 그대로(화면 도구는 잠금 중 전부 거부) - 가림 판정은 키가드와 무관하게 visiblePackages로 한다
        val e = Env()
        assertTrue(auth(e, Auth(ScreenAction.READ_SCREEN, "phone_read_screen", S(listOf(bank)), bank, "읽기")))
    }

    // ---------- 0.2.11 M-20r: 자동화 앱 ----------

    // ---------- 0.2.11 L-31: 이미 본 앱 기록을 덮어쓰지 않고 합친다 ----------
    @Test fun reconcileMergesSeenInsteadOfOverwriting() {
        val mem = io.github.yesman9692.errandy.safety.policy.InMemoryStore()
        val store = io.github.yesman9692.errandy.safety.policy.BlockListStore(mem)
        store.confirmForTest()
        store.markSeen("com.locked.profile.app") // 잠긴 프로필 앱(이번 훑기에는 안 보인다)
        store.reconcileInstalled(listOf("com.plain.app" to "Plain"))
        val seen = store.seen()
        assertTrue("이번 훑기에 안 보인 앱이 기록에서 빠지지 않는다", "com.locked.profile.app" in seen)
        assertTrue("com.plain.app" in seen)
    }
}
