package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.ClickAudit
import io.github.yesman9692.errandy.safety.tools.screen.WidgetRules
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 실기 보완 7(One UI 홈 화면 막힘): 홈 창 안 위젯 패키지는 금융 기본 목록·K8로 막힌 앱일 때만 화면 전체를 가린다.
 * 허용 목록에 없을 뿐인 위젯 앱은 그 하위 트리만 읽기에서 빠진다. 스크린샷 가림은 지금처럼 엄격하다. 어느 위젯 때문인지는 폰 로컬 기록에만 남는다.
 */
class HomeWidgetHideTest {
    private val launcher = "com.sec.android.app.launcher"
    private val strangeWidget = "com.random.somewidget"   // 허용 목록에 없는 평범한 앱
    private val bank = "com.kbstar.kbbank"                // 금융 기본 목록
    private val log = ArrayList<String>()

    @Before fun setUp() { log.clear(); ClickAudit.resetWidgetHideThrottleForTest(); ClickAudit.sink = { log += it } }
    @After fun tearDown() { ClickAudit.sink = null }

    private fun home(vararg widgets: String) = listOf(WindowInfo(launcher)) + widgets.map { WindowInfo(it, null, widget = true) }

    @Test fun unallowedNonFinancialWidgetDoesNotHideHome() {
        val e = Env(); e.probe.wins = home(strangeWidget)
        assertEquals(ScreenVerdict.Open, e.engine.screenVerdict())
        assertTrue("정상 읽기 경로(phone_read_screen)도 막지 않는다", run {
            e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
            val r = e.send("phone_read_screen"); r.getBoolean("ok") && !r.getJSONObject("result").has("hidden_screen")
        })
        assertTrue("가림이 아니므로 기록도 없다", log.none { it.contains("SCREEN_HIDDEN_BY_WIDGET") })
    }

    @Test fun financialWidgetStillHidesWholeHomeAndOnlyThatAppIsNamed() {
        val e = Env(); e.probe.wins = home(strangeWidget, bank)
        val a = e.engine.assessScreen()
        assertEquals(ScreenVerdict.Hidden, a.verdict); assertEquals(BlockReasons.BLOCKED_APP, a.reason)
        assertFalse("PC로 가는 이유·진단 줄에 패키지 이름이 없다", (a.reason.orEmpty() + a.detail.orEmpty()).contains(bank))
        assertTrue(log.any { it.startsWith("SCREEN_HIDDEN_BY_WIDGET pkg=$bank") })
        e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
        val r = e.send("phone_read_screen")
        assertTrue(r.getJSONObject("result").getBoolean("hidden_screen"))
        for (o in listOf(r.getJSONObject("result"), e.engine.statusJson())) assertEquals("화면을 막은 은행 위젯의 앱만 적는다", "[\"$bank\"]", o.getJSONArray("blocked_apps").toString())
        assertFalse(r.toString().contains(strangeWidget))
    }

    @Test fun sameUnallowedPackageAsRealWindowStillHides() {
        // 위젯 하위 트리가 아니라 창이면 지금처럼 허용 목록으로 판정한다(회귀 방지)
        val e = Env(); e.probe.wins = listOf(WindowInfo(strangeWidget))
        assertEquals(ScreenVerdict.Hidden, e.engine.screenVerdict())
    }

    @Test fun financialWidgetOpenedByHumanOrK8OffDoesNotHide() {
        val e = Env(); e.probe.wins = home(bank)
        assertEquals(ScreenVerdict.Hidden, e.engine.screenVerdict())
        assertEquals(ChangeResult.Ok, e.bl.allowFinancial(bank, e.proof(), nowMs = e.now))
        assertEquals("사람이 따로 연 금융 앱", ScreenVerdict.Open, e.engine.screenVerdict())
        val e2 = Env(); e2.probe.wins = home(bank)
        e2.knobs.change(Knob.K8, "off", e2.proof())
        assertEquals("K8을 끄면 금융 기본 목록이 풀린다", ScreenVerdict.Open, e2.engine.screenVerdict())
    }

    @Test fun financialAppNotAllowedStillHidesEvenWhenK8IsOff() {
        // K8을 꺼도 허용 목록에 없는 금융 앱은 차단이므로 그 위젯은 홈 전체를 계속 가린다(사람이 허용·예외로 연 앱만 풀린다)
        val e = Env(); e.probe.wins = home(bank)
        e.knobs.change(Knob.K8, "off", e.proof())
        e.bl.disallow(listOf(bank))
        assertTrue(e.bl.isBlocked(bank))
        assertEquals(ScreenVerdict.Hidden, e.engine.screenVerdict())
        assertTrue(e.bl.isFinancialBlocked(bank))
    }

    @Test fun unconfirmedAllowListIsStrict() {
        val e = Env(blockReady = false); e.probe.wins = home(strangeWidget)
        assertEquals(ScreenVerdict.Hidden, e.engine.screenVerdict())
        assertTrue(e.bl.isFinancialBlocked(strangeWidget))
    }

    @Test fun financialBlockedPredicate() {
        val e = Env()
        assertTrue(e.bl.isFinancialBlocked(bank)); assertTrue(e.bl.isFinancialBlocked("COM.KBSTAR.KBBANK"))
        assertFalse(e.bl.isFinancialBlocked(strangeWidget)); assertTrue("허용 목록 기준 차단은 그대로", e.bl.isBlocked(strangeWidget))
        assertFalse("시스템 구성 요소", e.bl.isFinancialBlocked("com.android.systemui"))
    }

    @Test fun screenshotMaskStaysStrictForUnallowedWidgetProviders() {
        val e = Env()
        // 스크린샷 가림은 허용 목록 기준(isBlockedPackage) 그대로: 허용 안 된 위젯 제공 앱이 깔려 있으면 가린다
        assertTrue(WidgetRules.screenshotHidden(true, listOf(strangeWidget)) { e.engine.isBlockedPackage(it) })
        assertFalse("그러나 화면 가림(위젯 하위 트리)은 아니다", e.engine.isWidgetHidingPackage(strangeWidget))
        assertTrue(e.engine.isWidgetHidingPackage(bank))
    }

    @Test fun hidingPackagesKeepsOnlyThoseThatHide() {
        assertEquals(listOf(bank), WidgetRules.hidingPackages(listOf(strangeWidget, bank)) { it == bank })
        assertEquals(emptyList<String>(), WidgetRules.hidingPackages(listOf(strangeWidget)) { false })
        assertEquals("정책 관문이 없으면(null) 닫힌 쪽", listOf(strangeWidget), WidgetRules.hidingPackages(listOf(strangeWidget)) { true })
    }

    @Test fun unallowedWidgetSubtreeIsStillSkippedFromReadAndGesturesAreRejectedByWidgetRule() {
        // 읽기: 런처 창 안의 다른 패키지 하위 트리는 허용 여부와 무관하게 통째로 빠진다 -> 번호·글자로 누를 대상이 아예 없다
        assertTrue(WidgetRules.skipSubtree(launcher, "android.widget.FrameLayout", strangeWidget))
        assertTrue(WidgetRules.skipSubtree(launcher, "android.appwidget.AppWidgetHostView", launcher))
        // 좌표 제스처가 위젯 위면 거부하는 규칙은 화면 가림 판정과 별개(NodeReader.inWidget, ScreenTools 제스처 경로)
    }

    @Test fun logIsThrottledPerPackage() {
        ClickAudit.recordWidgetHide("pkg.a", now = 1_000_000L); ClickAudit.recordWidgetHide("pkg.a", now = 1_000_000L + 10_000L)
        ClickAudit.recordWidgetHide("pkg.a", now = 1_000_000L + 61_000L); ClickAudit.recordWidgetHide("pkg.b", now = 1_000_000L)
        assertEquals(3, log.count { it.startsWith("SCREEN_HIDDEN_BY_WIDGET") })
    }
}
