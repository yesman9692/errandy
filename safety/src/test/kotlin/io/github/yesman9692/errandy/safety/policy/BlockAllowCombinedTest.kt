package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.FixedErrorDetail
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ShadeEnv
import io.github.yesman9692.errandy.safety.tools.ShadeSceneKey
import io.github.yesman9692.errandy.safety.tools.ShadeWait
import io.github.yesman9692.errandy.safety.tools.ShadeWaiter
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 알림창 기다림, 최근 앱 표시, 읽기 줄 세우기, 막힌 자리의 여쭤보는 창이 **서로 겹칠 때**. 각각은 따로 시험한다. */
class BlockAllowCombinedTest {
    @Before @After fun reset() { ShadeWait.resetForTest() }

    private val talk = "com.kakao.talk"
    private val memo = "com.q.memo"
    private val bank = "com.kbstar.kbbank"

    private class Window : ApprovalPresenter {
        @Volatile var shown = 0
        @Volatile var answer = CompletableDeferred<ApprovalOutcome>()
        @Volatile var opened = CompletableDeferred<Unit>()
        override suspend fun present(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long): ApprovalOutcome { shown++; opened.complete(Unit); return answer.await() }
        override fun takeAllowScope() = AllowScope.ALWAYS
        override fun dismiss() { answer.complete(ApprovalOutcome.DENIED) }
        fun reset() { answer = CompletableDeferred(); opened = CompletableDeferred() }
    }

    /** 시험이 걷어 줄 때까지 내려와 있는 알림창. 시계는 가짜라 30초가 지나지 않는다. */
    private inner class Shade : ShadeEnv {
        @Volatile var up = true
        @Volatile var key = ShadeSceneKey(setOf(talk), setOf(11), 11)
        val waiting = CompletableDeferred<Unit>()
        override fun now() = 0L
        override fun sleep(ms: Long) { Thread.sleep(5) }
        override fun stillBlocked() = up
        override fun sceneKey() = key
        override fun interrupted(): ShadeWaiter.Interrupt? = null
        override fun showWait() { waiting.complete(Unit) }
        override fun showClosing() {}
        override fun showStill() {}
        override fun takeDismiss() = false
        override fun dismiss() = false
        override fun finished() {}
    }

    private inner class Rig {
        val store = InMemoryStore()
        val knobs = KnobSettings(store) { 1_000_000L }
        val bl = BlockListStore(store, TempAllowStore(store, bootCount = { 1 }))
        val win = Window()
        val probe = FakeProbe()
        val shade = Shade()
        val tools = HashMap<String, PhoneTool>()
        val engine = PolicyEngine(store, knobs, bl, win, probe, { 1_000_000L }, { tools[it] ?: tools["phone_" + ToolNames.canonical(it)] })
        val disp = Dispatcher(engine, { tools[it] }, shade = shade)
        init {
            bl.confirmForTest(); store.putString("knob.k36", "errandy"); bl.onChanged = { engine.onAllowListChanged(it) }
            engine.appLabel = { if (it == memo) "비밀메모" else it }
            engine.tasks.taskStarted(); show(talk)
        }
        fun show(vararg p: String) { probe.wins = p.map { WindowInfo(it, "Main") }; probe.fg = p.first() }
        fun tool(name: String) = FakeTool(name, Tier.FULL, Risk.READ).also { tools[name] = it }
        suspend fun call(cmd: String): JSONObject = disp.handle(JSONObject().put("id", 1).put("cmd", cmd).put("args", JSONObject()))
        val press = Press(shade).also { tools["phone_tap"] = it }
    }

    /** 알림창이 내려와 있으면 기다려 달라고 하고, 걷혔으면 누른다. */
    private class Press(private val shade: Shade) : PhoneTool, FixedErrorDetail {
        override val name = "phone_tap"; override val tier = Tier.FULL
        @Volatile var done = 0
        override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
            if (shade.up && policy.shadeWaitArmed()) { policy.noteShadeScene(shade.key); return ToolResult(false, error = ShadeWait.SIGNAL_CODE) }
            done++
            return ToolResult(true, JSONObject().put("done", true))
        }
    }

    private fun run(block: suspend CoroutineScope.(Rig) -> Unit) = runBlocking { withTimeout(15_000) { block(Rig()) } }
    private fun JSONObject.hidden() = getJSONObject("result").also { assertTrue(it.getBoolean(ErrorCodes.HIDDEN_SCREEN)) }.getString("reason")
    /** 막힌 앱의 이름은 `blocked_apps` 칸에만 있다(고정 글·앞 앱·마지막 거부에는 없다). */
    private fun namedOnlyApart(o: JSONObject) {
        val at = o.optJSONObject("result") ?: o
        assertEquals(o.toString(), listOf("비밀메모"), at.getJSONArray("blocked_apps").strings())
        at.remove("blocked_apps"); assertFalse(o.toString(), o.toString().contains(memo) || o.toString().contains("비밀메모"))
    }

    // ───────── 알림창 기다림 + 여쭤보기 ─────────
    @Test fun `a blocked app that arrives while waiting for the shade is never pressed through, and the next read asks`() = run { r ->
        val tap = async(Dispatchers.IO) { r.call("phone_tap") }
        r.shade.waiting.await(); r.show(memo); r.shade.key = ShadeSceneKey(setOf(memo), setOf(22), 22); r.shade.up = false
        val out = tap.await()
        assertEquals(ErrorCodes.DENIED_BY_POLICY, out.getString("error")); assertEquals("reason=blocked_app", out.getString("detail")); namedOnlyApart(out)
        assertEquals(0, r.press.done); assertEquals("기다린 누르기는 창을 띄우지 않는다", 0, r.win.shown)
        r.tool("phone_read_screen"); r.win.answer.complete(ApprovalOutcome.APPROVED)
        assertTrue(r.call("phone_read_screen").getBoolean("ok")); assertEquals("다음 명령에서 여쭤본다", 1, r.win.shown)
    }

    @Test fun `a press waiting for the shade is not made when the ask window opens and is allowed meanwhile`() = run { r ->
        val tap = async(Dispatchers.IO) { r.call("phone_tap") }
        r.shade.waiting.await(); r.show(memo)
        assertTrue(LaunchWatch.askInstead(r.engine)); r.win.opened.await() // 창 변화 감시가 여쭤본다
        val read = r.tool("phone_read_screen")
        val waiting = async(Dispatchers.IO) { r.call("phone_read_screen") }
        delay(150); assertFalse(waiting.isCompleted)
        r.shade.key = ShadeSceneKey(setOf(memo), setOf(22), 22)
        r.win.answer.complete(ApprovalOutcome.APPROVED)
        while (r.engine.isApprovalPending) delay(5)
        assertFalse("누르기가 아직 도는 동안 읽기는 끼어들지 않는다", waiting.isCompleted)
        r.shade.up = false
        assertEquals(ErrorCodes.STALE_SCREEN, tap.await().getString("error")); assertEquals(0, r.press.done)
        assertTrue(waiting.await().getBoolean("ok")); assertEquals(1, read.ran); assertEquals(1, r.win.shown)
    }

    @Test fun `the shade clearing while the ask window is still open refuses the press`() = run { r ->
        val tap = async(Dispatchers.IO) { r.call("phone_tap") }
        r.shade.waiting.await(); r.show(memo); LaunchWatch.askInstead(r.engine); r.win.opened.await()
        r.shade.up = false
        assertEquals(ErrorCodes.APPROVAL_PENDING, tap.await().getString("error"))
        r.win.answer.complete(ApprovalOutcome.APPROVED); delay(100)
        assertEquals("창이 닫힌 뒤에도 실행되지 않는다", 0, r.press.done)
    }

    // ───────── 최근 앱 화면 + 여쭤보기 ─────────
    private val recents = WindowInfo("com.sec.android.app.launcher", "com.android.quickstep.RecentsActivity")

    @Test fun `the recents screen reads without asking, and a blocked app window beside it still blocks`() = run { r ->
        val read = r.tool("phone_read_screen")
        r.probe.wins = listOf(recents); r.probe.fg = recents.pkg
        assertTrue(r.call("phone_read_screen").getBoolean("ok")); assertEquals(0, r.win.shown)
        r.probe.wins = listOf(WindowInfo(bank, "Main"), recents)
        assertFalse("은행 앱은 홈으로", LaunchWatch.askInstead(r.engine))
        assertEquals(DenyCauses.BLOCKED_APP, r.call("phone_read_screen").hidden()); assertEquals(0, r.win.shown); assertEquals(1, read.ran)
    }

    @Test fun `the recents screen reads after allowing the app behind it`() = run { r ->
        r.tool("phone_read_screen"); r.show(memo); r.win.answer.complete(ApprovalOutcome.APPROVED)
        assertEquals(HereResult.ALLOWED, r.engine.askHere())
        r.probe.wins = listOf(WindowInfo(memo, "Main"), recents)
        assertTrue(r.call("phone_read_screen").getBoolean("ok")); assertEquals(1, r.win.shown)
    }

    // ───────── 읽기 줄 세우기 + 승인 창 ─────────
    @Test fun `a queued read gives way to a payment or plan window but keeps waiting for the ask window`() = run { r ->
        for (askWindow in listOf(false, true)) {
            r.win.reset(); r.show(talk)
            val hold = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
            r.tools["phone_wait"] = object : PhoneTool {
                override val name = "phone_wait"; override val tier = Tier.FULL
                override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult { started.complete(Unit); hold.await(); return ToolResult(true, JSONObject()) }
            }
            val read = r.tool("phone_read_screen")
            val first = async(Dispatchers.IO) { r.call("phone_wait") }; started.await()
            val queued = async(Dispatchers.IO) { r.call("phone_read_screen") }; delay(100)
            if (askWindow) r.show(memo)
            val window = async(Dispatchers.IO) { if (askWindow) r.engine.askHere() else r.engine.requestSettingsApproval(SettingsSheet.here(emptyList(), false)) }
            r.win.opened.await(); delay(150)
            if (askWindow) assertFalse(queued.isCompleted) else assertEquals(ErrorCodes.APPROVAL_PENDING, queued.await().getString("error"))
            r.win.answer.complete(ApprovalOutcome.APPROVED); window.await(); hold.complete(Unit); first.await()
            if (askWindow) assertTrue(queued.await().getBoolean("ok"))
            assertEquals(if (askWindow) 1 else 0, read.ran)
        }
    }

    @Test fun `a cancelled read closes its question and does not lock the next one out`() = run { r ->
        r.tool("phone_read_screen"); r.show(memo)
        val asking = async(Dispatchers.IO) { r.call("phone_read_screen") }; r.win.opened.await()
        val queued = async(Dispatchers.IO) { r.call("phone_read_screen") }; delay(100)
        asking.cancelAndJoin()
        r.win.reset(); r.win.answer.complete(ApprovalOutcome.APPROVED)
        assertTrue(queued.await().getBoolean("ok")); assertFalse(r.engine.isApprovalPending); assertEquals(2, r.win.shown)
    }

    // ───────── 허용한 뒤에 다른 막힌 앱 ─────────
    @Test fun `a bank app that arrives while the window is open stays blocked after allowing`() = run { r ->
        val read = r.tool("phone_read_screen"); r.show(memo)
        val out = async(Dispatchers.IO) { r.call("phone_read_screen") }; r.win.opened.await()
        r.show(bank, memo); r.win.answer.complete(ApprovalOutcome.APPROVED)
        assertEquals(DenyCauses.BLOCKED_APP, out.await().hidden()); assertTrue(r.bl.isBlocked(bank)); assertFalse(r.bl.isBlocked(memo))
        assertEquals(0, read.ran); assertEquals(1, r.win.shown)
    }

    @Test fun `F1 the name goes in its own field for reads, presses and status until the app is allowed`() = run {
        for (o in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT, ApprovalOutcome.APPROVED)) for (cmd in listOf("phone_read_screen", "phone_tap")) {
            val x = Rig(); x.shade.up = false; x.tool("phone_read_screen"); x.show(memo)
            namedOnlyApart(x.engine.statusJson()) // 여쭤보기 전
            x.win.answer.complete(o); val out = x.call(cmd); assertEquals("$o $cmd", 1, x.win.shown)
            if (o != ApprovalOutcome.APPROVED) { namedOnlyApart(out); namedOnlyApart(x.engine.statusJson()) }
            else { assertFalse(out.toString(), out.toString().contains("blocked_apps")); assertFalse(x.engine.statusJson().has("blocked_apps")) }
        }
    }

    @Test fun `B9 sending or paying in an app allowed on the spot is asked again even inside a plan`() = run {
        for (kind in listOf(OutKind.SEND, OutKind.PAY)) {
            val r = Rig() // 거절하면 60초 동안 창을 다시 띄우지 않으므로 종류마다 새로
            r.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 1))), "", 1_000_000L))
            r.show(memo); r.win.answer.complete(ApprovalOutcome.APPROVED)
            assertEquals(HereResult.ALLOWED, r.engine.askHere()); assertTrue(r.engine.hasPlan())
            val t = FakeTool("phone_tap", Tier.FULL, Risk.HIGH, target = memo, kind = kind, recipient = if (kind == OutKind.SEND) "엄마" else null, value = if (kind == OutKind.PAY) krw(1_000) else null)
            r.tools["phone_tap"] = t; r.win.reset(); r.win.answer.complete(ApprovalOutcome.DENIED)
            assertFalse(r.call("phone_tap").getBoolean("ok")); assertEquals("$kind", 0, t.ran); assertEquals("$kind", 2, r.win.shown)
        }
    }
}
