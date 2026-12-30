package io.github.yesman9692.errandy.safety.alpha5

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.ToolNames
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ShadeEnv
import io.github.yesman9692.errandy.safety.tools.ShadeRules
import io.github.yesman9692.errandy.safety.tools.ShadeSceneKey
import io.github.yesman9692.errandy.safety.tools.ShadeWait
import io.github.yesman9692.errandy.safety.tools.ShadeWaitSignal
import io.github.yesman9692.errandy.safety.tools.ShadeWaiter
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import io.github.yesman9692.errandy.safety.tools.screen.Auth
import io.github.yesman9692.errandy.safety.tools.screen.ErrorCode
import io.github.yesman9692.errandy.safety.tools.screen.NoticeInfo
import io.github.yesman9692.errandy.safety.tools.screen.SceneFacts
import io.github.yesman9692.errandy.safety.tools.screen.ScreenAction
import io.github.yesman9692.errandy.safety.tools.screen.ShadeGate
import io.github.yesman9692.errandy.safety.tools.screen.ToolException
import io.github.yesman9692.errandy.safety.tools.screen.authorizeWithShade
import io.github.yesman9692.errandy.safety.policy.runSuspend
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** alpha.5 10번: 알림창 기다림(A5-AC-001~007·042). 안드로이드 접근성 서비스가 필요한 부분(창 목록 읽기)만 가짜 장면·가짜 시계로 대신한다. */
class Alpha5ShadeWaitTest {
    @Before @After fun reset() { ShadeWait.resetForTest() }

    companion object {
        val K0 = ShadeSceneKey(setOf("com.kakao.talk"), setOf(11), 11)
    }

    // ───────── 가짜 바깥 세계 ─────────
    private class FakeShade(var blockedUntil: Long? = null) : ShadeEnv {
        var t = 0L
        var waitShown = 0; var closingShown = 0; var stillShown = 0; var dismissCalls = 0; var finishedCalls = 0; var stillCalls = 0
        var waitAt = -1L; var closingAt = -1L; var dismissAt = -1L
        var canDismiss = true; var dismissClears = true; var cleared = false
        var interruptAt: Long? = null; var interruptKind = ShadeWaiter.Interrupt.STOPPED
        var onSleep: (Long) -> Unit = {}
        /** 지금 앞 화면의 열쇠(창 목록 모양). 시험이 바꿔 "기다리는 사이 화면이 바뀜"을 만든다. */
        var key: ShadeSceneKey? = K0
        var keyCalls = 0
        override fun sceneKey(): ShadeSceneKey? { keyCalls++; return key }
        override fun now() = t
        override fun sleep(ms: Long) { t += ms; onSleep(t) }
        fun stillBlockedNow(): Boolean = !cleared && (blockedUntil == null || t < blockedUntil!!)
        override fun stillBlocked(): Boolean { stillCalls++; return stillBlockedNow() }
        override fun interrupted() = interruptAt?.takeIf { t >= it }?.let { interruptKind }
        override fun showWait() { waitShown++; waitAt = t }
        override fun showClosing() { closingShown++; closingAt = t }
        override fun showStill() { stillShown++ }
        override fun takeDismiss() = canDismiss
        override fun dismiss(): Boolean { dismissCalls++; dismissAt = t; if (dismissClears) cleared = true; return true }
        override fun finished() { finishedCalls++ }
    }

    // ───────── 상태 기계(A5-AC-001·002·003·005) ─────────
    @Test fun `걷히면 한 번 다시 실행할 수 있게 Cleared - 닫기도 안내도 없다`() {
        val f = FakeShade(blockedUntil = 1_000)
        val o = ShadeWaiter(f).run()
        assertEquals(ShadeWaiter.Outcome.Cleared, o)
        assertEquals(1, f.waitShown); assertEquals(0, f.closingShown); assertEquals(0, f.dismissCalls); assertEquals(1, f.finishedCalls)
        assertTrue("250ms 간격으로 본다: ${f.t}", f.t in 1_000..1_250)
    }

    @Test fun `3초 뒤 안내가 바뀌고 8초에 알림창을 한 번만 닫는다`() {
        val f = FakeShade(blockedUntil = null)
        val o = ShadeWaiter(f).run()
        assertEquals(ShadeWaiter.Outcome.Cleared, o) // 닫은 뒤 걷힘
        assertEquals(1, f.waitShown); assertEquals(1, f.closingShown)
        assertTrue("3초 전에는 첫 문구, 3초 뒤 둘째 문구: ${f.closingAt}", f.closingAt in 3_000..3_250)
        assertEquals(1, f.dismissCalls)
        assertTrue("닫기는 시작 8초(±0.3초) 뒤 정확히 1번: ${f.dismissAt}", f.dismissAt in 7_700..8_300)
    }

    @Test fun `닫기를 못 하는 환경(API 30·60초 한도·잠금)이면 닫지 않고 30초까지 지켜본 뒤 StillBlocked`() {
        val f = FakeShade(blockedUntil = null).apply { canDismiss = false }
        assertEquals(ShadeWaiter.Outcome.StillBlocked, ShadeWaiter(f).run())
        assertEquals(0, f.dismissCalls); assertEquals(1, f.stillShown); assertTrue("30초: ${f.t}", f.t in 30_000..30_500)
    }

    @Test fun `닫아도 그대로면 StillBlocked - 닫기는 한 번뿐`() {
        val f = FakeShade(blockedUntil = null).apply { dismissClears = false }
        assertEquals(ShadeWaiter.Outcome.StillBlocked, ShadeWaiter(f).run())
        assertEquals(1, f.dismissCalls); assertEquals(1, f.stillShown); assertTrue(f.t in 30_000..30_500)
    }

    @Test fun `기다리는 중 정지·일시정지는 500ms 안에 끝나고 닫기는 보내지 않는다`() {
        for (kind in ShadeWaiter.Interrupt.values()) {
            val f = FakeShade(blockedUntil = null).apply { interruptAt = 400; interruptKind = kind }
            val o = ShadeWaiter(f).run()
            assertEquals(ShadeWaiter.Outcome.Interrupted(kind), o)
            assertTrue("500ms 안: ${f.t}", f.t <= 650); assertEquals(0, f.dismissCalls); assertEquals(1, f.finishedCalls)
        }
        // 8초 직전에 눌러도 닫기를 보내지 않는다
        val g = FakeShade(blockedUntil = null).apply { interruptAt = 7_900 }
        assertTrue(ShadeWaiter(g).run() is ShadeWaiter.Outcome.Interrupted); assertEquals(0, g.dismissCalls)
    }

    @Test fun `상태 기계 어느 길로 끝나도 finished를 부른다`() {
        val f = FakeShade(blockedUntil = null).apply { canDismiss = false }
        ShadeWaiter(f).run(); assertEquals(1, f.finishedCalls)
    }

    // ───────── 폰 전체 규칙(60초 한도·Claude가 연 알림창) ─────────
    @Test fun `알림창 닫기는 폰 전체 60초에 한 번`() {
        assertTrue(ShadeWait.tryTakeDismiss(0)); assertFalse(ShadeWait.tryTakeDismiss(30_000)); assertFalse(ShadeWait.tryTakeDismiss(59_999)); assertTrue(ShadeWait.tryTakeDismiss(60_000))
    }

    @Test fun `Claude가 phone_navigate notifications로 연 알림창은 60초 안에 닫힌 적이 없으면 기다리지 않는다`() {
        assertTrue(ShadeWait.canWait(true, false, 5_000))
        ShadeWait.noteOpenedByClaude(1_000)
        assertFalse("20초 뒤 읽기: 기다림 없음(A5-AC-004)", ShadeWait.canWait(true, false, 21_000))
        ShadeWait.observe(false, 1_200)   // 열리는 움직임 중 - 닫힘으로 세지 않는다
        assertFalse(ShadeWait.canWait(true, false, 21_000))
        ShadeWait.observe(false, 3_000)   // 한 번이라도 닫힌 것을 봤다
        assertTrue(ShadeWait.canWait(true, false, 21_000))
        ShadeWait.noteOpenedByClaude(100_000); assertFalse(ShadeWait.canWait(true, false, 159_999)); assertTrue("60초가 지나면 예외가 풀린다", ShadeWait.canWait(true, false, 160_001))
    }

    @Test fun `동작을 이미 보냈거나 Dispatcher가 켜지 않았으면 기다리지 않는다`() {
        assertFalse("이번 명령에 켜지 않았으면 기다리지 않는다", ShadeWait.canWait(false, false, 0))
        assertFalse("이미 동작을 보낸 뒤의 두 번째 관문(A5-AC-004)", ShadeWait.canWait(true, true, 0))
        assertTrue(ShadeWait.canWait(true, false, 0))
    }

    // ───────── 순수 판정표(A5-FR-001·009) ─────────
    @Test fun `알림창 막힘 판정표 - 32가지 전부`() {
        for (u in listOf(false, true)) for (v in listOf(false, true)) for (n in listOf(false, true)) for (c in listOf(false, true)) for (p in listOf(false, true)) {
            val want = !u && !v && (n || c) && !p
            assertEquals("unknown=$u visibleBlocked=$v notice=$n covering=$c protectedExceptSystemUi=$p", want, ShadeRules.shadeOnly(u, v, n, c, p))
        }
    }

    @Test fun `기다리는 중 가벼운 판정은 알림창 모양·알림 상태만 본다`() {
        assertTrue(ShadeRules.stillShade(panelOpen = true, activeBlocked = true, systemUiCovering = false))
        assertTrue("리스너를 모르면(null) 있다고 본다", ShadeRules.stillShade(true, null, false))
        assertFalse("차단 앱 알림이 없다고 확인되면 알림창만으로는 막지 않는다", ShadeRules.stillShade(true, false, false))
        assertTrue("시스템 UI가 화면을 덮으면 막는다", ShadeRules.stillShade(false, false, true))
        assertFalse(ShadeRules.stillShade(false, true, false))
    }

    @Test fun `AC-007 기다림의 안드로이드 구현은 화면 글·노드 글·사진·보호 화면 판정을 쓰지 않는다 - 소스 수준`() {
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ShadeEnvAndroid.kt").readText()
        val code = io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(src)
        for (bad in listOf("protectedHit", "windowTexts", "settingsHeaders", "takeBitmap", "NodeReader", "Scene(", "readScreen", "rootInActiveWindow", "performAction", "dispatchStroke"))
            assertFalse("기다리는 동안 $bad 를 쓰면 안 된다", code.contains(bad))
        assertTrue(code.contains("readWindowsOrNull"))
    }

    // ───────── 관문(authorizeWith): 신호는 거부·기록보다 먼저 ─────────
    private class FakeScene(
        override val visiblePackages: List<String> = listOf("com.kakao.talk"), override val unknownApp: Boolean = false, override val protectedHit: Boolean = false,
        override val noticePanelOpen: Boolean = false, override val systemUiCovering: Boolean = false, override val protectedHitExceptSystemUi: Boolean = protectedHit && !systemUiCovering,
        val fp: Int = 111, val ids: Set<Int> = setOf(11),
    ) : SceneFacts {
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
        override fun shadeKey(withFingerprint: Boolean) = ShadeSceneKey(visiblePackages.toSet(), ids, ids.firstOrNull(), withFingerprint, if (withFingerprint) fp else null)
    }
    private class FakeNotice(var active: Boolean? = true) : NoticeInfo {
        override fun activeBlocked() = active
        override fun blockedRecently(withinMs: Long) = false
    }
    private class Spy(val inner: io.github.yesman9692.errandy.safety.policy.PolicyEngine, var resume: ShadeSceneKey? = null) : PolicyGate by inner {
        var checks = 0; var blockedChecks = 0
        override fun shadeResumeKey(): ShadeSceneKey? = resume
        override fun clearShadeResume() { resume = null }
        override suspend fun check(req: ActionRequest): Decision { checks++; if (req.risk == Risk.BLOCKED) blockedChecks++; return inner.check(req) }
    }
    private val yes = ShadeGate { true }
    private val no = ShadeGate { false }

    private fun auth(e: Env, action: ScreenAction, scene: SceneFacts, notice: NoticeInfo = FakeNotice(), shade: ShadeGate?, spy: Spy = Spy(e.engine), cause: Array<String?> = arrayOfNulls(1)): Pair<Boolean?, Throwable?> =
        try {
            val a = Auth(action, "phone_tap", scene, scene.primaryPackage, "x", label = if (action == ScreenAction.GLOBAL) "home" else "버튼", globalName = if (action == ScreenAction.GLOBAL) "home" else null)
            runSuspend { authorizeWithShade(spy, a, notice, {}, TestTexts.ko, shade, { cause[0] = it }) { scene } } to null
        } catch (t: Throwable) { null to t }

    @Test fun `AC-001 알림창 막힘이면 읽기·조작 모두 신호를 던지고 기록(차단 화면)·K19를 남기지 않는다`() {
        for (action in listOf(ScreenAction.READ_SCREEN, ScreenAction.SCREENSHOT, ScreenAction.TAP, ScreenAction.GESTURE_SWIPE)) {
            val e = Env(); val spy = Spy(e.engine)
            val (r, t) = auth(e, action, FakeScene(noticePanelOpen = true), FakeNotice(active = true), yes, spy)
            assertTrue("$action: ${t ?: r}", t is ShadeWaitSignal)
            assertEquals("$action 관문 호출 0(K19 0)", 0, spy.checks); assertEquals(0, spy.blockedChecks)
        }
        // 시스템 UI 덮음(생체 창·알림창 끝까지)만으로도(알림 없음) 같다
        val e = Env(); val spy = Spy(e.engine)
        assertTrue(auth(e, ScreenAction.TAP, FakeScene(protectedHit = true, systemUiCovering = true, protectedHitExceptSystemUi = false), FakeNotice(active = false), yes, spy).second is ShadeWaitSignal)
        assertEquals(0, spy.checks)
    }

    @Test fun `기다릴 수 없으면(게이트 꺼짐) 지금과 똑같이 거부하고 이유가 붙는다`() {
        val e = Env(); val spy = Spy(e.engine); val cause = arrayOfNulls<String>(1)
        val (r, _) = auth(e, ScreenAction.READ_SCREEN, FakeScene(noticePanelOpen = true), FakeNotice(true), no, spy, cause)
        assertEquals(true, r); assertEquals(DenyCauses.NOTICE_PANEL, cause[0])
        val (_, t) = auth(Env(), ScreenAction.TAP, FakeScene(noticePanelOpen = true), FakeNotice(true), no, spy)
        assertTrue(t is ToolException); assertEquals(ErrorCode.DENIED, (t as ToolException).code); assertEquals("reason=notice_panel", t.message)
        assertTrue("거부할 때는 기록(차단 화면)이 남는다", spy.blockedChecks >= 1)
        // shade 게이트 자체가 없으면(기본·기존 시험) 같다
        val (_, t2) = auth(Env(), ScreenAction.TAP, FakeScene(noticePanelOpen = true), FakeNotice(true), null)
        assertEquals("reason=notice_panel", (t2 as ToolException).message)
        val (_, t3) = auth(Env(), ScreenAction.TAP, FakeScene(protectedHit = true, systemUiCovering = true, protectedHitExceptSystemUi = false), FakeNotice(false), no)
        assertEquals("reason=system_ui_covering", (t3 as ToolException).message)
    }

    @Test fun `AC-004 차단 앱·앱 모르는 창·다른 보호 화면이 섞이면 기다리지 않고 지금 응답을 낸다`() {
        val bank = "com.kbstar.kbbank"
        val (_, t1) = auth(Env(), ScreenAction.TAP, FakeScene(visiblePackages = listOf("com.kakao.talk", bank), noticePanelOpen = true), FakeNotice(true), yes)
        assertEquals("reason=blocked_app", (t1 as ToolException).message)
        val (_, t2) = auth(Env(), ScreenAction.TAP, FakeScene(unknownApp = true, noticePanelOpen = true), FakeNotice(true), yes)
        assertEquals("reason=unknown_window", (t2 as ToolException).message)
        // 알림창 + 다른 보호 갈래(최근 앱·설정 머리글 등)
        val (_, t3) = auth(Env(), ScreenAction.TAP, FakeScene(protectedHit = true, noticePanelOpen = true, protectedHitExceptSystemUi = true), FakeNotice(false), yes)
        assertEquals("reason=protected_screen", (t3 as ToolException).message)
        val (_, t4) = auth(Env(), ScreenAction.TAP, FakeScene(protectedHit = true, systemUiCovering = true, protectedHitExceptSystemUi = true), FakeNotice(false), yes)
        assertEquals("덮음과 다른 갈래가 함께면 사람이 해야 하는 protected_screen", "reason=protected_screen", (t4 as ToolException).message)
        // 읽기는 hidden + 같은 이유
        val c = arrayOfNulls<String>(1)
        assertEquals(true, auth(Env(), ScreenAction.READ_SCREEN, FakeScene(visiblePackages = listOf(bank), noticePanelOpen = true), FakeNotice(true), yes, cause = c).first); assertEquals("blocked_app", c[0])
    }

    @Test fun `홈·앱 열기처럼 빠져나가는 동작은 기다리지 않고 지금처럼 된다`() {
        val e = Env()
        val (r, t) = auth(e, ScreenAction.GLOBAL, FakeScene(noticePanelOpen = true), FakeNotice(true), yes)
        assertNull(t); assertEquals(false, r)
    }

    // ───────── Dispatcher 끝까지(A5-AC-001·002·005·042) ─────────
    private class ShadeTool(val e: Env, val shadeUp: () -> Boolean, val noteKey: ShadeSceneKey? = K0) : PhoneTool, io.github.yesman9692.errandy.safety.tools.FixedErrorDetail {
        override val name = "phone_tap"; override val tier = Tier.FULL
        var runs = 0; var checks = 0; var done = 0; var armedSeen = ArrayList<Boolean>(); var resumeSeen = ArrayList<ShadeSceneKey?>()
        override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
            runs++; armedSeen += policy.shadeWaitArmed(); resumeSeen += policy.shadeResumeKey()
            if (shadeUp()) {
                if (policy.shadeWaitArmed()) { noteKey?.let { policy.noteShadeScene(it) }; return ToolResult(false, error = ShadeWait.SIGNAL_CODE) }
                return ToolResult(false, JSONObject().put("message", DenyCauses.detail(DenyCauses.NOTICE_PANEL)), ErrorCodes.DENIED_BY_POLICY)
            }
            checks++
            when (val d = policy.check(ActionRequest("phone_tap", "com.kakao.talk", Risk.LOW_WRITE, "x"))) { is Decision.Deny -> return ToolResult(false, error = d.reason); else -> {} }
            done++
            return ToolResult(true, JSONObject().put("done", true))
        }
    }

    private class Rig(clearAt: Long?, noteKey: ShadeSceneKey? = K0) {
        val e = Env()
        var fake = FakeShade(blockedUntil = clearAt)
        val blockedCodes = ArrayList<String>()
        val tool = ShadeTool(e, { fake.stillBlockedNow() }, noteKey)
        init { e.add(tool) }
        val disp = Dispatcher(e.engine, { e.tools[it] ?: e.tools["phone_" + ToolNames.canonical(it)] }, { }, onBlocked = { blockedCodes += it }, shade = fake)
        fun send(cmd: String = "phone_tap", id: Int = 1): JSONObject = runSuspend { disp.handle(JSONObject().put("id", id).put("cmd", cmd).put("args", JSONObject())) }
    }

    @Test fun `AC-001 e2e - 1초 뒤 걷히면 done이고 차단 기록·막힘 표시가 없고 관문은 한 번만 센다`() {
        val r = Rig(clearAt = 1_000)
        val res = r.send()
        assertTrue(res.toString(), res.getBoolean("ok")); assertTrue(res.getJSONObject("result").getBoolean("done"))
        assertEquals("같은 명령이 처음부터 두 번 실행(기다림 뒤 1회)", 2, r.tool.runs)
        assertEquals("K19에 세는 관문 호출은 다시 실행한 1번뿐", 1, r.tool.checks)
        assertEquals(listOf(true, false), r.tool.armedSeen)
        assertTrue("작은 창 막힘(④) 표시 0", r.blockedCodes.isEmpty())
        assertNull("마지막 거부(last_block) 기록 0", r.e.engine.lastBlockJson())
        assertEquals(1, r.fake.waitShown); assertEquals(0, r.fake.dismissCalls)
        assertFalse("다 끝나면 다시 꺼진다(명령 상태)", r.e.engine.shadeWaitArmed()); assertNull(r.e.engine.shadeResumeKey())
        assertEquals("다시 실행은 첫 실행의 열쇠를 받는다", listOf(null, K0), r.tool.resumeSeen)
    }

    @Test fun `AC-002 e2e - 끝내 그대로면 8초 뒤 닫기 1번 - 걷히면 실행, 60초 안 두 번째는 닫기 없이 notice_panel 거부`() {
        // 첫 번째: 8초 뒤 닫기로 걷힘 -> 실행된다
        val r1 = Rig(clearAt = null)
        val ok = r1.send()
        assertTrue(ok.toString(), ok.getBoolean("ok")); assertEquals(1, r1.fake.dismissCalls); assertTrue(r1.fake.dismissAt in 7_700..8_300)
        // 두 번째: 60초 안에 같은 상황 -> 폰 전체 한도로 닫기 없음 -> 지금처럼 거부 + reason
        ShadeWait.tryTakeDismiss(1_000_000) // 방금 한 번 닫았다(폰 전체 60초에 1회) - 두 번째는 한도에 걸린다
        val r2 = Rig(clearAt = null).also { it.fake.canDismiss = ShadeWait.tryTakeDismiss(1_010_000) }
        assertFalse("60초 안이라 두 번째 닫기는 허락되지 않는다", r2.fake.canDismiss)
        val denied = r2.send()
        assertFalse(denied.getBoolean("ok")); assertEquals(ErrorCodes.DENIED_BY_POLICY, denied.getString("error")); assertEquals("reason=notice_panel", denied.getString("detail"))
        assertEquals(0, r2.fake.dismissCalls)
        assertEquals("거부는 이때만 기록·막힘 표시", listOf(ErrorCodes.DENIED_BY_POLICY), r2.blockedCodes)
        val lb = r2.e.engine.lastBlockJson()!!; assertEquals("notice_panel", lb.getString("reason"))
    }

    // ───────── 30초까지 기다리기(N1·N3·N4) ─────────
    @Test fun `N1 닫기 한도에 걸려도 20초에 알림창을 올리면 같은 명령이 이어진다`() {
        val r = Rig(clearAt = 20_000).also { it.fake.canDismiss = false }
        val res = r.send()
        assertTrue(res.toString(), res.getBoolean("ok")); assertEquals(2, r.tool.runs); assertEquals(1, r.tool.done)
        assertEquals(0, r.fake.dismissCalls); assertEquals("올려 달라는 글 한 번", 1, r.fake.stillShown)
        assertTrue("걷히면 곧 이어진다: ${r.fake.t}", r.fake.t in 20_000..20_250)
        assertTrue(r.blockedCodes.isEmpty())
    }

    @Test fun `N1 닫아 봤는데 안 걷혔어도 그 뒤에 걷히면 이어진다 - 닫기는 한 번뿐`() {
        val r = Rig(clearAt = 15_000).also { it.fake.dismissClears = false }
        val res = r.send()
        assertTrue(res.toString(), res.getBoolean("ok")); assertEquals(1, r.fake.dismissCalls); assertEquals(1, r.fake.stillShown)
    }

    @Test fun `N1 닫기로 걷히면 올려 달라는 글은 나오지 않는다`() {
        val f = FakeShade(blockedUntil = null)
        assertEquals(ShadeWaiter.Outcome.Cleared, ShadeWaiter(f).run()); assertEquals(0, f.stillShown); assertTrue(f.t < 9_000)
    }

    @Test fun `N3 닫지 못하고 더 기다리는 중에도 정지·일시정지가 바로 먹는다`() {
        for (kind in ShadeWaiter.Interrupt.values()) {
            val f = FakeShade(blockedUntil = null).apply { canDismiss = false; interruptAt = 20_000; interruptKind = kind }
            assertEquals(ShadeWaiter.Outcome.Interrupted(kind), ShadeWaiter(f).run())
            assertTrue("${f.t}", f.t in 20_000..20_250); assertEquals(1, f.finishedCalls)
        }
        val r = Rig(clearAt = null).also { it.fake.canDismiss = false; it.fake.interruptAt = 20_000 }
        r.fake.onSleep = { t -> if (t >= 20_000) r.e.engine.stopNow() }
        assertEquals(ErrorCodes.STOPPED_BY_USER, r.send().getString("error")); assertEquals(1, r.tool.runs)
    }

    @Test fun `N4 더 기다리는 사이 아래 화면이 바뀌면 누르지 않고 stale_screen`() {
        val r = Rig(clearAt = 20_000).also { it.fake.canDismiss = false }
        r.fake.onSleep = { t -> if (t >= 15_000) r.fake.key = ShadeSceneKey(setOf("com.q.shop"), setOf(22), 22) }
        assertStaleWithoutSecondRun(r, r.send())
    }

    // ───────── 뒤로 가기 ─────────
    private fun back(scene: SceneFacts, closes: Boolean): Throwable? = try {
        val a = Auth(ScreenAction.GLOBAL, "phone_global", scene, scene.primaryPackage, "x", label = "back", globalName = "back").also { it.closesShade = closes }
        runSuspend { authorizeWithShade(Spy(Env().engine), a, FakeNotice(true), {}, TestTexts.ko, no, { }) { scene } }; null
    } catch (t: Throwable) { t }

    @Test fun `N2 Claude가 연 알림창을 닫는 뒤로는 관문을 지난다 - 다른 것이 막고 있으면 그대로 거부`() {
        assertNull(back(FakeScene(noticePanelOpen = true), closes = true))
        assertNull(back(FakeScene(protectedHit = true, systemUiCovering = true, noticePanelOpen = true), closes = true))
        assertEquals("reason=notice_panel", (back(FakeScene(noticePanelOpen = true), closes = false) as ToolException).message)
        assertEquals("reason=blocked_app", (back(FakeScene(visiblePackages = listOf("com.kbstar.kbbank"), noticePanelOpen = true), closes = true) as ToolException).message)
        assertEquals("reason=unknown_window", (back(FakeScene(unknownApp = true, noticePanelOpen = true), closes = true) as ToolException).message)
        assertTrue(back(FakeScene(protectedHit = true, noticePanelOpen = true), closes = true) is ToolException)
    }

    @Test fun `Claude가 연 알림창을 닫으면 표시가 지워져 다음 알림창은 다시 기다린다`() {
        ShadeWait.noteOpenedByClaude(1_000); assertTrue(ShadeWait.claudeOpenedStillOpen(2_000)); assertFalse(ShadeWait.canWait(true, false, 2_000))
        ShadeWait.noteClosed(); assertFalse(ShadeWait.claudeOpenedStillOpen(2_000)); assertTrue(ShadeWait.canWait(true, false, 2_000))
    }

    @Test fun `AC-005 e2e - 기다리는 중 정지를 누르면 stopped_by_user로 끝나고 다시 실행하지 않는다`() {
        val r = Rig(clearAt = null)
        r.fake.onSleep = { t -> if (t >= 500) r.e.engine.stopNow() }
        r.fake.interruptKind = ShadeWaiter.Interrupt.STOPPED
        // 가짜 환경의 interrupted는 시간으로 정한다: 정지 시각에 맞춘다
        r.fake.interruptAt = 500
        val res = r.send()
        assertFalse(res.getBoolean("ok")); assertEquals(ErrorCodes.STOPPED_BY_USER, res.getString("error"))
        assertEquals("다시 실행하지 않는다", 1, r.tool.runs); assertTrue(r.fake.t <= 800)
    }

    @Test fun `AC-005 e2e - 일시정지도 paused_by_user로 즉시`() {
        val r = Rig(clearAt = null)
        r.fake.onSleep = { t -> if (t >= 250) r.e.engine.pauseNow("user") }
        r.fake.interruptAt = 250; r.fake.interruptKind = ShadeWaiter.Interrupt.PAUSED
        val res = r.send()
        assertEquals(ErrorCodes.PAUSED_BY_USER, res.getString("error")); assertEquals(1, r.tool.runs)
    }

    @Test fun `AC-042 e2e - 기다리는 중 폰이 잠기면 다시 실행의 preflight가 locked를 내고 작업 승인이 끝난다 - 기다리는 중 다른 명령은 busy`() {
        val r = Rig(clearAt = 2_000)
        val busy = ArrayList<String>()
        r.fake.onSleep = { t ->
            if (t == 250L) busy += runSuspend { r.disp.handle(JSONObject().put("id", 2).put("cmd", "phone_tap").put("args", JSONObject())) }.optString("error")
            if (t >= 1_000) r.e.probe.locked = true
        }
        val res = r.send()
        assertEquals(listOf(ErrorCodes.BUSY), busy)
        assertEquals(ErrorCodes.LOCKED, res.getString("error")); assertEquals("잠금이라 도구는 두 번째로 실행되지 않는다", 1, r.tool.runs)
    }

    @Test fun `기다림 뒤에 차단 앱이 앞에 와 있으면 다시 실행한 관문이 지금처럼 막는다(걷힌 뒤 새 장면)`() {
        val r = Rig(clearAt = 1_000)
        r.fake.onSleep = { t -> if (t >= 1_000) r.e.probe.wins = listOf(WindowInfo("com.kbstar.kbbank")) }
        val res = r.send()
        assertFalse(res.getBoolean("ok")); assertEquals(ErrorCodes.DENIED_BY_POLICY, res.getString("error")); assertEquals("reason=blocked_app", res.getString("detail"))
        assertEquals("도구는 다시 실행되지 않았다(preflight가 막았다)", 1, r.tool.runs)
    }

    // ───────── 리뷰 H-1: 기다리는 사이 앞 화면이 바뀌면 다시 실행하지 않는다 ─────────
    private fun assertStaleWithoutSecondRun(r: Rig, res: JSONObject) {
        assertFalse(res.toString(), res.getBoolean("ok")); assertEquals(ErrorCodes.STALE_SCREEN, res.getString("error"))
        assertTrue("고정 문장 안내: ${res.optString("detail")}", res.getString("detail").contains("changed while waiting"))
        assertEquals("도구는 두 번째로 실행되지 않았다", 1, r.tool.runs); assertEquals("동작 0번", 0, r.tool.checks); assertEquals(0, r.tool.done)
        assertNull("다시 실행 표시가 남지 않는다", r.e.engine.shadeResumeKey()); assertFalse(r.e.engine.shadeWaitArmed())
    }

    @Test fun `H-1 기다리는 사이 다른 허용 앱이 앞에 오면 stale_screen - 도구는 한 번만 실행`() {
        val r = Rig(clearAt = 1_000)
        r.fake.onSleep = { t -> if (t >= 500) r.fake.key = ShadeSceneKey(setOf("com.q.shop"), setOf(22), 22) } // 사용자가 알림창에서 다른 앱 알림을 눌렀다
        assertStaleWithoutSecondRun(r, r.send())
    }

    @Test fun `H-1 기다리는 사이 홈으로 바뀌면 stale_screen`() {
        val r = Rig(clearAt = 1_000)
        r.fake.onSleep = { t -> if (t >= 500) r.fake.key = ShadeSceneKey(setOf("com.sec.android.app.launcher"), setOf(3), 3) } // 차단 앱 알림을 눌러 홈으로 튕김
        assertStaleWithoutSecondRun(r, r.send())
    }

    @Test fun `H-1 같은 앱에서 창이 바뀌면(로그인 뒤 다음 화면 등) stale_screen`() {
        val r = Rig(clearAt = 1_000)
        r.fake.onSleep = { t -> if (t >= 500) r.fake.key = ShadeSceneKey(setOf("com.kakao.talk"), setOf(11, 12), 12) }
        assertStaleWithoutSecondRun(r, r.send())
    }

    @Test fun `H-1 알림창을 닫기 전에도 같은 화면인지 보고 다르면 닫지 않는다`() {
        val r = Rig(clearAt = null) // 알림창이 안 걷힌다 -> 8초 뒤 닫기 시도 직전
        r.fake.onSleep = { t -> if (t >= 5_000) r.fake.key = ShadeSceneKey(setOf("com.q.shop"), setOf(22), 22) }
        val res = r.send()
        assertStaleWithoutSecondRun(r, res)
        assertEquals("알림창 닫기 0번(사용자가 다른 앱으로 옮겼다)", 0, r.fake.dismissCalls)
    }

    @Test fun `H-1 걷힌 순간에 바뀌었어도 다시 실행하지 않는다 - 걷힘 직후 비교`() {
        val r = Rig(clearAt = 1_000)
        r.fake.onSleep = { t -> if (t >= 1_000) r.fake.key = ShadeSceneKey(emptySet(), emptySet(), null) } // 앱 창이 하나도 없다
        assertStaleWithoutSecondRun(r, r.send())
    }

    @Test fun `H-1 첫 실행이 장면 열쇠를 남기지 않았거나 지금 열쇠를 못 읽으면 닫힌 쪽 - stale_screen`() {
        val noKey = Rig(clearAt = 1_000, noteKey = null)
        assertStaleWithoutSecondRun(noKey, noKey.send())
        val unreadable = Rig(clearAt = 1_000); unreadable.fake.key = null
        assertStaleWithoutSecondRun(unreadable, unreadable.send())
    }

    @Test fun `H-1 장면이 같으면 지금처럼 다시 실행한다 - 열쇠가 같은 것만 통과`() {
        val r = Rig(clearAt = 1_000); r.fake.key = K0.copy()
        val res = r.send(); assertTrue(res.toString(), res.getBoolean("ok")); assertEquals(2, r.tool.runs); assertEquals(1, r.tool.done)
    }

    @Test fun `H-1 장면 열쇠는 앱 유형 창 모양만 - 시스템 UI·오버레이·조각은 넣지 않고 맨 위 앱 창이 맨 앞`() {
        val k = ShadeSceneKey.of(listOf(
            io.github.yesman9692.errandy.safety.tools.ShadeWin(1, "com.android.systemui", isApp = false, sliver = false, systemUi = true), // 알림창
            io.github.yesman9692.errandy.safety.tools.ShadeWin(2, "com.kakao.talk", isApp = true, sliver = false, systemUi = false),
            io.github.yesman9692.errandy.safety.tools.ShadeWin(3, "com.q.shop", isApp = true, sliver = false, systemUi = false),
            io.github.yesman9692.errandy.safety.tools.ShadeWin(4, "com.sec.edge", isApp = true, sliver = true, systemUi = false),
            io.github.yesman9692.errandy.safety.tools.ShadeWin(5, null, isApp = true, sliver = false, systemUi = false),
            io.github.yesman9692.errandy.safety.tools.ShadeWin(6, "io.github.yesman9692.errandy", isApp = false, sliver = false, systemUi = false), // 오버레이
        ))
        assertEquals(setOf("com.kakao.talk", "com.q.shop"), k.packages); assertEquals(setOf(2, 3), k.windowIds); assertEquals(2, k.frontId)
        assertTrue(k.matchesShape(k.copy())); assertFalse(k.matchesShape(null)); assertFalse(k.matchesShape(k.copy(frontId = 3)))
        // 지문은 요구할 때만 비교한다
        val a = k.copy(withFingerprint = true, fingerprint = 1); assertTrue(a.matches(k.copy(withFingerprint = true, fingerprint = 1))); assertFalse(a.matches(k.copy(withFingerprint = true, fingerprint = 2)))
        assertTrue(k.matches(k.copy(withFingerprint = true, fingerprint = 9)))
    }

    @Test fun `H-1 좌표 명령은 첫 실행 열쇠에 창 지문을 싣고 번호 누르기·읽기는 싣지 않는다`() {
        val coords = listOf(ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE, ScreenAction.SCROLL, ScreenAction.TYPE, ScreenAction.TYPE_SUBMIT, ScreenAction.GLOBAL)
        for (action in coords) {
            val t = auth(Env(), action, FakeScene(noticePanelOpen = true), FakeNotice(true), yes).second
            if (action == ScreenAction.GLOBAL) { assertNull("홈은 빠져나가는 동작이라 기다리지 않는다", t); continue }
            assertTrue("$action: $t", t is ShadeWaitSignal); assertTrue("$action 지문 포함", (t as ShadeWaitSignal).key.withFingerprint); assertEquals(111, t.key.fingerprint)
        }
        for (action in listOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.READ_SCREEN, ScreenAction.SCREENSHOT)) {
            val t = auth(Env(), action, FakeScene(noticePanelOpen = true), FakeNotice(true), yes).second as ShadeWaitSignal
            assertFalse("$action 은 지문 없음(번호 누르기는 낡은 번호표 검사가 따로 있다)", t.key.withFingerprint)
        }
        // 뒤로: 앱 화면 위에서는 기다릴 수 있고 지문을 싣는다
        val back = try { val e = Env(); val sc = FakeScene(noticePanelOpen = true); val a = Auth(ScreenAction.GLOBAL, "phone_global", sc, sc.primaryPackage, "x", label = "back", globalName = "back")
            runSuspend { authorizeWithShade(Spy(e.engine), a, FakeNotice(true), {}, TestTexts.ko, yes, { }) { sc } }; null } catch (t: Throwable) { t }
        assertTrue(back is ShadeWaitSignal); assertTrue((back as ShadeWaitSignal).key.withFingerprint)
    }

    @Test fun `H-1 다시 실행한 관문 - 창 지문이 같으면 통과하고 달라지면 stale_screen으로 동작 0번`() {
        val web = "com.coupang.eats"; val before = FakeScene(visiblePackages = listOf(web)).shadeKey(withFingerprint = true)
        for (action in listOf(ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE, ScreenAction.SCROLL, ScreenAction.TYPE)) {
            val e = Env(); val same = Spy(e.engine, resume = before)
            val ok = auth(e, action, FakeScene(visiblePackages = listOf(web)), spy = same, shade = null)
            assertEquals("$action 같은 지문: ${ok.second}", false, ok.first); assertEquals(1, same.checks)
            val e2 = Env(); val changed = Spy(e2.engine, resume = before)
            val t = auth(e2, action, FakeScene(visiblePackages = listOf(web), fp = 222), spy = changed, shade = null).second
            assertTrue("$action 지문이 달라짐: $t", t is ToolException); assertEquals(ErrorCode.STALE, (t as ToolException).code); assertEquals(ShadeWait.STALE_DETAIL, t.message)
            assertEquals("관문(승인·정책 검사)까지 가지 않는다", 0, changed.checks)
        }
        // 같은 앱 다른 창 번호·다른 앱도 같은 결과
        for (sc in listOf(FakeScene(visiblePackages = listOf(web), ids = setOf(11, 12)), FakeScene(visiblePackages = listOf("com.kakao.talk")))) {
            val e = Env(); val t = auth(e, ScreenAction.GESTURE_TAP, sc, spy = Spy(e.engine, resume = before), shade = null).second
            assertTrue(t is ToolException && t.code == ErrorCode.STALE)
        }
        // 번호 누르기(지문 없는 열쇠)는 지문이 달라도 막지 않는다 - 열쇠 모양만
        val shape = FakeScene(visiblePackages = listOf(web)).shadeKey(withFingerprint = false)
        val e = Env(); assertEquals(false, auth(e, ScreenAction.TAP, FakeScene(visiblePackages = listOf(web), fp = 999), spy = Spy(e.engine, resume = shape), shade = null).first)
    }

    @Test fun `H-1 빠져나가는 동작(홈)은 다시 실행 비교를 받지 않는다`() {
        val e = Env(); val before = FakeScene().shadeKey(true)
        val (r, t) = auth(e, ScreenAction.GLOBAL, FakeScene(visiblePackages = listOf("com.q.shop")), spy = Spy(e.engine, resume = before), shade = null)
        assertNull(t); assertEquals(false, r)
    }

    // ───────── 리뷰 M-3: 기다림 스위치는 명령 상태 ─────────
    @Test fun `M-3 기다림 켜짐은 이번 명령의 첫 실행에만 - 다른 엔진·다음 명령·끝난 뒤에는 꺼져 있다`() {
        val other = Env() // 다른 연결·엔진
        val r = Rig(clearAt = 1_000)
        assertFalse(r.e.engine.shadeWaitArmed())
        r.fake.onSleep = { assertFalse("기다리는 중 다른 엔진은 켜지지 않는다", other.engine.shadeWaitArmed()) }
        val res = r.send(); assertTrue(res.toString(), res.getBoolean("ok"))
        assertEquals(listOf(true, false), r.tool.armedSeen)
        assertFalse(r.e.engine.shadeWaitArmed())
        // 다음 명령(기다릴 일 없음): 이전 명령의 켜짐이 남아 있지 않다
        r.fake.cleared = true; r.tool.armedSeen.clear(); r.send(id = 2)
        assertEquals("두 번째 명령은 첫 실행도 Dispatcher가 새로 켠다", listOf(true), r.tool.armedSeen)
        // 직접 부른 길(Dispatcher 밖)에서는 꺼져 있어 기다리지 않는다
        assertFalse(Env().engine.shadeWaitArmed())
        r.e.engine.shadeArmed = true; r.e.engine.resetCommandState(); assertFalse("명령 상태 초기화가 지운다", r.e.engine.shadeWaitArmed())
    }

    // ───────── 리뷰 L-2·L-4·L-5 ─────────
    @Test fun `L-2 정책 관문의 hidden_screen 오류도 결과로 바뀔 때 reason을 잃지 않는다`() {
        val e = Env()
        e.add(object : PhoneTool { override val name = "phone_screen"; override val tier = Tier.FULL
            override suspend fun run(args: JSONObject, policy: PolicyGate) = ToolResult(false, error = ErrorCodes.HIDDEN_SCREEN) })
        val res = e.send("phone_screen")
        assertTrue(res.toString(), res.getBoolean("ok")); assertTrue(res.getJSONObject("result").getBoolean("hidden_screen"))
        assertEquals(DenyCauses.BLOCKED_APP, res.getJSONObject("result").getString("reason"))
    }

    @Test fun `L-4 기다리는 중 일시정지가 눌렸다 풀려도 사유는 paused_by_user - stopped_by_user가 아니다`() {
        val r = Rig(clearAt = null)
        r.fake.onSleep = { t -> if (t >= 250) r.e.engine.pauseNow("user") }
        r.fake.interruptAt = 250; r.fake.interruptKind = ShadeWaiter.Interrupt.PAUSED
        val res = r.send()
        assertEquals(ErrorCodes.PAUSED_BY_USER, res.getString("error"))
    }

    @Test fun `L-5 마지막 거부는 같은 연결 기기의 명령에만 보인다`() {
        val e = Env()
        e.add(ShadeTool(e, { false }, null).also { }) // 이름만 쓰는 자리 채우기 - 아래에서 직접 noteBlock을 부른다
        e.engine.beginCommand("기기A", "a"); e.engine.noteBlock(ErrorCodes.DENIED_BY_POLICY, DenyCauses.NOTICE_PANEL)
        assertNotNull(e.engine.lastBlockJson())
        e.engine.beginCommand("기기B", "b"); assertNull("다른 기기는 못 본다", e.engine.lastBlockJson())
        e.engine.beginCommand("기기A", "a"); assertEquals("notice_panel", e.engine.lastBlockJson()!!.getString("reason"))
    }

    // ───────── 리뷰 M-5: 다시 실행 비교는 첫 관문 1회 ─────────
    @Test fun `M-5 첫 관문이 통과하면 열쇠를 지운다 - 같은 도구의 두 번째 관문(입력 완료·글자 입력)은 바뀐 화면도 막지 않는다`() {
        val web = "com.coupang.eats"
        val before = FakeScene(visiblePackages = listOf(web)).shadeKey(withFingerprint = true)
        // phone_type submit=true: TYPE 관문 -> 글자 입력(지문이 바뀐다) -> TYPE_SUBMIT 관문
        val e = Env(); val spy = Spy(e.engine, resume = before)
        assertEquals(false, auth(e, ScreenAction.TYPE, FakeScene(visiblePackages = listOf(web)), spy = spy, shade = null).first)
        assertNull("통과하면 지운다", spy.resume)
        val second = auth(e, ScreenAction.TYPE_SUBMIT, FakeScene(visiblePackages = listOf(web), fp = 999), spy = spy, shade = null)
        assertFalse("두 번째 관문은 stale_screen을 던지지 않는다: ${second.second}", second.second.let { it is ToolException && it.code == ErrorCode.STALE })
        // phone_type x,y: 좌표 누르기 관문 -> 누른 뒤 지문이 바뀜 -> TYPE 관문
        val e2 = Env(); val spy2 = Spy(e2.engine, resume = before)
        assertEquals(false, auth(e2, ScreenAction.GESTURE_TAP, FakeScene(visiblePackages = listOf(web)), spy = spy2, shade = null).first)
        val t2 = auth(e2, ScreenAction.TYPE, FakeScene(visiblePackages = listOf(web), fp = 999), spy = spy2, shade = null).second
        assertFalse("x,y 두 번째(TYPE) 관문: $t2", t2 is ToolException && t2.code == ErrorCode.STALE)
        // 첫 관문이 실패하면(화면이 바뀜) 여전히 stale_screen이고 열쇠는 그대로다
        val e3 = Env(); val spy3 = Spy(e3.engine, resume = before)
        val t3 = auth(e3, ScreenAction.TYPE, FakeScene(visiblePackages = listOf(web), fp = 999), spy = spy3, shade = null).second
        assertTrue(t3 is ToolException && t3.code == ErrorCode.STALE); assertEquals(before, spy3.resume)
    }

    @Test fun `M-5 엔진의 clearShadeResume은 다시 실행 열쇠를 지운다`() {
        val e = Env(); e.engine.shadeResume = K0; assertEquals(K0, e.engine.shadeResumeKey()); e.engine.clearShadeResume(); assertNull(e.engine.shadeResumeKey())
    }

    // ───────── 리뷰 H-3: 창 지문은 대상 창 전부, 증명이 없으면 불일치 ─────────
    private val claudeWin = io.github.yesman9692.errandy.safety.tools.ShadeWin(10, "com.anthropic.claude", isApp = true, sliver = false, systemUi = false, target = false)
    private fun bankWin(id: Int = 20, pkg: String = "com.q.bank") = io.github.yesman9692.errandy.safety.tools.ShadeWin(id, pkg, isApp = true, sliver = false, systemUi = false, target = true)
    private fun keyOf(wins: List<io.github.yesman9692.errandy.safety.tools.ShadeWin>, prints: Map<Int, io.github.yesman9692.errandy.safety.tools.WinPrint?>) =
        ShadeSceneKey.of(wins, withFingerprint = true) { prints[it.id] }
    private fun p(h: Int, n: Int = 5) = io.github.yesman9692.errandy.safety.tools.WinPrint(h, n)

    @Test fun `H-3 분할에서 Claude 칸이 앞이어도 지문은 대상 창에서만 뜬다 - 은행 창만 바뀌면 불일치, Claude 창만 바뀌면 일치`() {
        val wins = listOf(claudeWin, bankWin()) // Claude 칸이 창 순서상 앞
        val asked = ArrayList<Int>()
        val before = ShadeSceneKey.of(wins, true) { asked += it.id; p(100) }
        assertEquals("Claude 창은 지문을 뜨지 않는다", listOf(20), asked); assertEquals(10, before.frontId)
        assertFalse("은행 창 내용이 바뀜", before.matches(keyOf(wins, mapOf(20 to p(101), 10 to p(100)))))
        assertTrue("Claude 창만 바뀜(은행 창 같음)", before.matches(keyOf(wins, mapOf(20 to p(100), 10 to p(555)))))
        // 두 대상 앱으로 분할: 둘 다 들어간다
        val two = listOf(bankWin(20, "com.q.bank"), bankWin(21, "com.q.shop"))
        val k = keyOf(two, mapOf(20 to p(1), 21 to p(2)))
        assertTrue(k.matches(keyOf(two, mapOf(20 to p(1), 21 to p(2)))))
        assertFalse("둘째 대상 창만 바뀜", k.matches(keyOf(two, mapOf(20 to p(1), 21 to p(3)))))
        assertEquals(listOf(20, 21), ShadeSceneKey.fingerprintWindows(listOf(bankWin(21, "x.y"), claudeWin, bankWin(20))).map { it.id })
    }

    @Test fun `H-3 못 읽음끼리는 일치하지 않는다 - 대상 창 하나라도 못 읽으면 모름`() {
        val wins = listOf(bankWin())
        val a = keyOf(wins, mapOf(20 to null)); val b = keyOf(wins, mapOf(20 to null))
        assertNull(a.fingerprint); assertNull(b.fingerprint); assertFalse(a.matches(b))
        val two = listOf(bankWin(20), bankWin(21, "com.q.shop"))
        assertNull("하나라도 못 읽음", keyOf(two, mapOf(20 to p(1), 21 to null)).fingerprint)
        // 모양만 비교하는 가벼운 비교는 영향 없다
        assertTrue(a.matchesShape(b))
    }

    @Test fun `H-3 글자 노드가 0개인 화면은 일치하지 않는다 - 빈 지문끼리도`() {
        val wins = listOf(bankWin())
        val a = keyOf(wins, mapOf(20 to p(1, 0))); val b = keyOf(wins, mapOf(20 to p(1, 0)))
        assertNull(a.fingerprint); assertFalse(a.matches(b))
        assertNull("대상 창이 하나도 없음", keyOf(listOf(claudeWin), emptyMap()).fingerprint)
        assertFalse(keyOf(listOf(claudeWin), emptyMap()).matches(keyOf(listOf(claudeWin), emptyMap())))
        assertEquals("글자가 있으면 알려진 지문", true, keyOf(wins, mapOf(20 to p(1, 3))).fingerprint != null)
    }

    @Test fun `H-3 같은 창에서 내용만 바뀌면 불일치 - 같으면 일치`() {
        val wins = listOf(bankWin())
        val before = keyOf(wins, mapOf(20 to p(7)))
        assertTrue(before.matches(keyOf(wins, mapOf(20 to p(7)))))
        assertFalse(before.matches(keyOf(wins, mapOf(20 to p(8)))))
        assertFalse("한쪽만 모름", before.matches(keyOf(wins, mapOf(20 to null))))
        // 가짜 장면(창을 모름)에서 지문을 요구하면 모름이라 불일치
        assertNull(object : SceneFacts { override val visiblePackages = listOf("a"); override val unknownApp = false; override val protectedHit = false
            override val primaryPackage: String? = "a"; override val noticePanelOpen = false }.shadeKey(true).fingerprint)
    }
}
