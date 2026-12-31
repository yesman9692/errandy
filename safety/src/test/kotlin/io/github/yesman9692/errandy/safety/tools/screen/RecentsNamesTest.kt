package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.RuntimeSystemPackages
import io.github.yesman9692.errandy.safety.policy.SystemComponents
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 최근 앱 화면: 이름만 읽고(F5), 허용한 앱의 카드만 누른다(F6). 고정 목록에 없는 런처도 같다. */
class RecentsNamesTest {
    private val fixed = "com.sec.android.app.launcher"
    private val other = "com.q.homescreen"
    private val recentsClass = "com.android.quickstep.RecentsActivity"
    private val open = setOf("chrome", "카카오톡", "메모")
    private val blocked = setOf("kb스타뱅킹", "토스")

    @After fun reset() { SystemProtection.deviceLaunchers = { emptySet() } }

    private fun refuses(action: ScreenAction, vararg names: String, turns: Boolean = false) = RecentsCards.refuses(action, turns, names.toList(), { open }, { blocked })

    @Test fun `F5 최근 앱에서는 앱 이름만 나온다`() {
        val a = LauncherAllow(listOf("Chrome", "KB스타뱅킹"), namesOnly = true)
        assertEquals("KB스타뱅킹", a.allowedText(fixed, "KB스타뱅킹", null, false))
        assertEquals("Chrome", a.allowedText(fixed, "Chrome / 받은 편지 3통", null, false))
        assertNull("미리보기 글", a.allowedText(fixed, "잔액 1,234,567원", null, false))
        assertNull(a.allowedText(fixed, "Page 1 of 3", null, false))
        assertNull(a.allowedText(fixed, "검색", "$fixed:id/search_box", true))
        assertNull(a.allowedText(fixed, "업무", "$fixed:id/folder_name", false))
    }

    @Test fun `F5 이 폰의 런처도 런처로 알아보되 허용 목록에는 더하지 않는다`() {
        assertFalse(SystemProtection.isLauncherPackage(other)); assertFalse(WidgetRules.scanWindow(other))
        SystemProtection.deviceLaunchers = { setOf(other) }
        assertTrue(SystemProtection.isLauncherPackage(" COM.q.homescreen "))
        assertTrue(SystemProtection.showsRecents(other, recentsClass)); assertFalse(SystemProtection.showsRecents(other, "com.q.homescreen.Main"))
        assertTrue("이름만 읽는 창", WidgetRules.scanWindow(other)); assertTrue(EdgeOverlay.isHost(other))
        assertTrue("위젯은 뺀다", WidgetRules.skipSubtree(other, "android.widget.TextView", "com.kbstar.kbbank"))
        assertTrue(LaunchSurfaces.rejectsClick(other, "토스", blocked)); assertTrue(LaunchSurfaces.rejectsTyped(other, "토스", blocked))
        assertFalse("허용 판정은 그대로", SystemComponents.isSystem(other))
        assertFalse("저절로 이어 가기 판정은 넓어지지 않는다", SystemProtection.isRecentsScreen(other, recentsClass))
        assertTrue(SystemProtection.isRecentsScreen(fixed, recentsClass))
    }

    @Test fun `런처 목록을 못 읽으면 고정 목록만 본다`() {
        SystemProtection.deviceLaunchers = { throw IllegalStateException() }
        assertTrue(SystemProtection.isLauncherPackage(fixed)); assertFalse(SystemProtection.isLauncherPackage(other)); assertFalse(SystemProtection.isLauncherPackage(null))
    }

    @Test fun `런처 고르기 - 기본 홈과 시스템 홈 앱, 설정과 고르는 창은 뺀다`() {
        val homes = listOf("com.Sec.android.app.launcher" to true, "com.android.settings" to true, "com.q.other" to false, "android" to true, "com.android.systemui" to true)
        assertEquals(setOf(fixed, "com.q.home"), RuntimeSystemPackages.pickLaunchers("com.q.home", homes))
        assertEquals(setOf(fixed), RuntimeSystemPackages.pickLaunchers(null, homes))
        assertTrue(RuntimeSystemPackages.pickLaunchers(null, emptyList()).isEmpty())
    }

    @Test fun `F6 허용한 앱의 카드만 눌린다`() {
        for (act in listOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE)) {
            assertFalse("$act", refuses(act, "Chrome")); assertFalse("$act", refuses(act, "카카오톡, 새 알림 2개", "카카오톡"))
            assertTrue("$act 막힌 앱", refuses(act, "KB스타뱅킹"))
            assertTrue("$act 막힌 이름이 섞임", refuses(act, "Chrome", "토스"))
            assertTrue("$act 모르는 이름", refuses(act, "비밀 앱")); assertTrue("$act 이름 없음", refuses(act)); assertTrue(refuses(act, "", " "))
            assertTrue("$act 모두 닫기", refuses(act, "모두 닫기"))
            assertTrue("$act 여러 앱을 묶은 칸", refuses(act, "Chrome", "메모")); assertTrue(refuses(act, "Chrome / 메모"))
        }
        assertTrue("허용한 앱과 막힌 앱의 이름이 같다", RecentsCards.refuses(ScreenAction.TAP, false, listOf("토스"), { open + "토스" }, { blocked }))
        assertTrue("앱 목록을 못 읽었다", RecentsCards.refuses(ScreenAction.TAP, false, listOf("Chrome"), { emptySet() }, { blocked }))
    }

    @Test fun `F6 넘기기와 읽기와 뒤로는 되고 글 입력은 안 된다`() {
        assertFalse(refuses(ScreenAction.GESTURE_SWIPE, "KB스타뱅킹", turns = true))
        for (act in listOf(ScreenAction.READ_SCREEN, ScreenAction.GLOBAL, ScreenAction.OPEN_APP, ScreenAction.SCROLL)) assertFalse("$act", refuses(act))
        for (act in listOf(ScreenAction.TYPE, ScreenAction.TYPE_SUBMIT)) assertTrue("$act", refuses(act, "Chrome"))
        assertTrue(RecentsCards.turns(true, 900, 1000, 100, 1100))
        assertFalse("세로 밀기는 카드가 닫힐 수 있다", RecentsCards.turns(true, 500, 1500, 500, 300)); assertFalse(RecentsCards.turns(false, 900, 1000, 100, 1000))
    }

    // ───────── 도구로 연 표시 ─────────
    private class Clock(var t: Long = 1_000L) : () -> Long { override fun invoke() = t }
    private fun win(pkg: String?, active: Boolean = false) = FrontLook(pkg, isApp = true, active = active, sliver = false)
    private fun RecentsState.look(first: List<FrontLook>) = activeNow(first, false, {}) { first }

    @Test fun `도구로 연 표시는 런처가 보이는 동안 5분이 지나도 남고, 런처가 없으면 풀린다`() {
        val c = Clock(); val r = RecentsState(c); r.onRecentsRequested()
        c.t += RecentsState.MAX_MS + 1
        assertTrue(r.look(listOf(win(fixed, true)))); assertTrue("창 목록을 못 읽었다", r.look(emptyList()))
        assertFalse(r.look(listOf(win("com.kakao.talk")))); assertFalse(r.active())
        r.onRecentsRequested(); assertTrue("5분 안이면 기다리지 않는 자리에서는 그대로", r.look(listOf(win("com.kakao.talk", true))))
    }

    @Test fun `클래스로 안 표시는 전처럼 5분이면 풀린다`() {
        val c = Clock(); val r = RecentsState(c); r.onWindowEvent(fixed, recentsClass); assertTrue(r.active())
        c.t += RecentsState.MAX_MS + 1; assertFalse(r.active())
        r.onRecentsRequested(); r.clear(); r.onWindowEvent(fixed, recentsClass); c.t += RecentsState.MAX_MS + 1; assertFalse("앞서 도구로 연 것이 남지 않는다", r.active())
    }

    @Test fun `H-2 고정 목록 밖의 런처가 앞에 있어도 앱으로 잘못 보고 풀지 않는다`() {
        SystemProtection.deviceLaunchers = { setOf(other) }
        val c = Clock(); val r = RecentsState(c); r.onRecentsRequested(); c.t += 5_000
        r.onWindowEvent(other, "a.B"); assertTrue(r.active())
        assertTrue(r.activeNow(listOf(win(other, true)), true, { c.t += it }) { listOf(win(other, true)) })
        c.t += RecentsState.MAX_MS; assertTrue(r.look(listOf(win(other, true))))
    }

    // ───────── 앱의 늦은 창 신호 ─────────
    @Test fun `직전 앱의 늦은 창 신호로는 풀지 않는다 - 런처 창이 보인다`() {
        for (late in listOf(100L, 900L, 2_000L)) {
            val c = Clock(); val r = RecentsState(c)
            r.onWindowEvent("com.kakao.talk", "a.B"); c.t += 200; r.onRecentsRequested()
            r.onWindowEvent(fixed, "com.google.android.apps.nexuslauncher.NexusLauncherActivity")
            c.t += late; r.onWindowEvent("com.kakao.talk", "a.B")
            assertTrue("$late", r.activeNow(listOf(win(fixed, true)), true, { c.t += it }) { listOf(win(fixed, true)) })
            // 정말 앱으로 돌아왔으면 창을 보고 푼다
            assertFalse("$late", r.activeNow(listOf(win("com.kakao.talk", true)), true, { c.t += it }) { listOf(win("com.kakao.talk", true)) })
        }
    }

    @Test fun `표시가 남은 채 다시 최근 앱에 가면 시간을 새로 센다`() {
        val c = Clock(); val r = RecentsState(c)
        r.onWindowEvent(fixed, recentsClass); c.t += RecentsState.MAX_MS - 1_000; r.onWindowEvent("com.kakao.talk", "a.B"); r.onWindowEvent(fixed, recentsClass)
        c.t += RecentsState.MAX_MS - 1_000; assertTrue(r.active())
        c.t += 2_000; r.onWindowEvent(fixed, recentsClass); assertTrue("시간이 지난 표시가 새 표시를 막지 않는다", r.active())
        val q = RecentsState(c); q.onWindowEvent("com.kakao.talk", "a.B"); c.t += 100; q.onWindowEvent(fixed, null); assertTrue(q.active())
        c.t += RecentsState.CANDIDATE_MS - 100; q.onWindowEvent("com.kakao.talk", "a.B"); c.t += 50; q.onWindowEvent(fixed, null)
        c.t += RecentsState.CANDIDATE_MS - 100; assertTrue("후보도 같다", q.active())
    }

    @Test fun `손으로 연 최근 앱 - 홈과 클래스가 같은 런처는 큰 작업 카드로 알아본다`() {
        val px = "com.google.android.apps.nexuslauncher"
        fun n(id: String, w: Int, h: Int, cls: String = "android.view.View") = ShapeNode(cls, id, w, h, 100, true, true)
        fun looks(vararg n: ShapeNode) = RecentsShape.looks(n.toList(), px, 1080, 2340, homeClass = true)
        assertTrue(looks(n("$px:id/snapshot", 760, 1500))); assertTrue(looks(n("", 760, 1500, "com.android.quickstep.views.TaskView")))
        assertFalse("작은 것", looks(n("$px:id/snapshot", 100, 100))); assertFalse("다른 앱의 아이디", looks(n("com.q.widget:id/snapshot", 760, 1500)))
        assertFalse("홈의 큰 칸과 숨은 최근 앱 틀", looks(n("$px:id/workspace", 1080, 2000), n("$px:id/overview_panel", 1080, 2340), n("", 600, 900), n("", 500, 900)))
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenRuntime.kt").readText()
        assertFalse("홈 클래스라고 건너뛰지 않는다", src.contains("!RecentsState.isHomeClass("))
    }

    @Test fun `손으로 연 최근 앱도 앱의 늦은 신호로는 풀지 않는다`() {
        val c = Clock(); val r = RecentsState(c)
        r.onWindowEvent(fixed, recentsClass); c.t += 1_000; r.onWindowEvent("com.kakao.talk", "a.B")
        assertTrue(r.activeNow(listOf(win(fixed, true)), true, { c.t += it }) { listOf(win(fixed, true)) })
    }
}
