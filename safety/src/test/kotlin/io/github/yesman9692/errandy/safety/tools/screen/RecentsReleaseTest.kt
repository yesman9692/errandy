package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 최근 앱 표시를 지금 창을 보고 풀기(R-1·R-2)와 알림창 앞의 뒤로 가기 규칙. */
class RecentsReleaseTest {
    private val pay = "com.kbcard.cxh.appcard"
    private val launcher = "com.sec.android.app.launcher"
    private class Clock(var t: Long = 1_000L) : () -> Long { override fun invoke() = t }

    private fun app(pkg: String? = pay, active: Boolean = true) = FrontLook(pkg, isApp = true, active = active, sliver = false)
    private fun home(sliver: Boolean = false, active: Boolean = false) = FrontLook(launcher, isApp = true, active = active, sliver = sliver)

    /** 사람이 최근 앱을 열자마자 앱을 누른 상태: 앱 신호가 유예 안에 와서 버려졌다. */
    private fun stuck(c: Clock) = RecentsState(c).also {
        it.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity")
        c.t += 400; it.onWindowEvent(pay, "a.B"); assertTrue("유예 안이라 신호로는 안 풀린다", it.active())
        c.t += 10_000; assertTrue("새 신호가 없으면 남는다", it.active())
    }

    private fun RecentsState.look(c: Clock, first: List<FrontLook>, second: List<FrontLook>? = first, mayWait: Boolean = true, between: () -> Unit = {}): Boolean =
        activeNow(first, mayWait, { c.t += it; between() }) { second }

    @Test fun `R-1 앱이 앞에 있으면 0_3초 간격으로 두 번 보고 1초 안에 푼다`() {
        val c = Clock(); val r = stuck(c); val t0 = c.t
        assertFalse(r.look(c, listOf(app()))); assertFalse(r.active())
        assertEquals(RecentsState.LOOK_GAP_MS, c.t - t0); assertTrue(c.t - t0 < 1_000)
    }

    @Test fun `R-1 도구로 연 확정 상태와 30초 후보도 같다 - 가장자리 조각은 세지 않는다`() {
        val c = Clock(); val r = RecentsState(c)
        r.onRecentsRequested(); assertFalse(r.look(c, listOf(home(sliver = true), app())))
        r.onWindowEvent(pay, "a.B"); c.t += 100; r.onWindowEvent(launcher, null); assertTrue(r.active())
        assertFalse(r.look(c, listOf(app())))
    }

    @Test fun `R-2 런처 창이 하나라도 있으면 풀지 않고 기다리지도 않는다 - 나눈 화면도 같다`() {
        for (wins in listOf(listOf(home(active = true)), listOf(app(), home()), listOf(home(), app()), listOf(app(), FrontLook(" COM.android.quickstep ", false, false, false)))) {
            val c = Clock(); val r = stuck(c); val t0 = c.t
            assertTrue(r.look(c, wins)); assertTrue(r.active()); assertEquals(t0, c.t)
        }
    }

    @Test fun `R-2 두 번째에 런처가 보이거나 창을 못 읽으면 풀지 않는다 - 드나드는 움직임`() {
        for (second in listOf(listOf(app(), home()), emptyList(), null)) {
            val c = Clock(); val r = stuck(c); assertTrue(r.look(c, listOf(app()), second)); assertTrue(r.active())
        }
    }

    @Test fun `R-2 두 번 보는 사이 최근 앱이 다시 열리면 풀지 않는다`() {
        val c = Clock(); val r = stuck(c)
        assertTrue(r.look(c, listOf(app())) { r.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity") })
        assertTrue(r.look(c, listOf(app())) { r.onRecentsRequested() }); assertTrue(r.active())
    }

    @Test fun `어느 앱인지 모르거나 활성이 아니거나 시스템 UI·Errandy뿐이면 풀지 않는다`() {
        for (w in listOf(app(null), app(active = false), app("com.android.systemui"), app(SystemProtection.OWN_PACKAGE), FrontLook(pay, isApp = false, active = true, sliver = false)))
            assertFalse("$w", RecentsState.appInFront(listOf(w)))
        assertFalse(RecentsState.appInFront(emptyList())); assertTrue(RecentsState.appInFront(listOf(app())))
    }

    @Test fun `메인 스레드에서는 기다리지 않고 막힌 채 둔다`() {
        val c = Clock(); val r = stuck(c); val t0 = c.t
        assertTrue(r.look(c, listOf(app()), mayWait = false)); assertEquals(t0, c.t)
    }

    @Test fun `푼 뒤에 다시 최근 앱을 열면 다시 막는다`() {
        val c = Clock(); val r = stuck(c); r.look(c, listOf(app()))
        c.t += 200; r.onWindowEvent(launcher, "com.android.quickstep.RecentsActivity"); assertTrue(r.active())
        r.look(c, listOf(app())); c.t += 200; r.onWindowEvent(launcher, null); assertTrue("클래스를 모르면 후보로", r.active())
    }

    // ───────── 뒤로 가기 ─────────
    private fun decide(which: String = "back", resumed: Boolean = false, blocks: Boolean = false, panel: Boolean = false, claude: Boolean = false) =
        BackRules.decide(which, resumed, blocks, panel, claude)

    @Test fun `뒤로 - Claude가 연 알림창이면 알림창만 닫고 아니면 지금처럼`() {
        assertEquals(BackRules.Act.CLOSE_SHADE, decide(blocks = true, panel = true, claude = true))
        assertEquals("이미 닫혔으면 평소의 뒤로", BackRules.Act.PRESS, decide(claude = true))
        assertEquals("사용자가 연 알림창은 관문이 기다리게 한다", BackRules.Act.PRESS, decide(blocks = true, panel = true))
        assertEquals(BackRules.Act.PRESS, decide())
    }

    @Test fun `뒤로 - 사용자가 연 알림창이 걷힌 뒤에는 누르지 않고 끝낸다 - 다른 동작은 그대로 실행`() {
        assertEquals(BackRules.Act.SKIP, decide(resumed = true))
        assertEquals("30초 뒤에도 그대로면 관문이 거부한다", BackRules.Act.PRESS, decide(resumed = true, blocks = true, panel = true))
        for (w in listOf("home", "recents", "notifications")) assertEquals(BackRules.Act.PRESS, decide(w, resumed = true, panel = true, claude = true))
    }

    @Test fun `닫지 못했을 때의 작은 창 글`() {
        val res = File("src/main/res")
        assertEquals("Swipe the shade up and I'll continue", ResStrings.en(res).get("safety_overlay_shade_still"))
        assertEquals("알림창을 올려 주시면 이어서 할게요", ResStrings.ko(res).get("safety_overlay_shade_still"))
    }
}
