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
}
