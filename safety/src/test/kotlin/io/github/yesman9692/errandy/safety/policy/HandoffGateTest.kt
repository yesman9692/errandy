package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.InMemoryActivityLog
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.tools.HandoffTool
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

/**
 * 넘겨주기 관문(안전 핵심): 사람 차례 동안 조작·읽기가 전부 거부되고, [다 했어요]는 승인이 아니다.
 * H-AC-001~008·011~019·022·026·028~031 (화면 없이 JVM)
 */
class HandoffGateTest {
    private val eats = "com.coupang.eats"
    private fun p(id: String) = Principal(ClientId(id), "기기 $id", ClientKind.BEARER, Scope.values().toSet())
    private val A = p("clientA")
    private val B = p("clientB")

    private class Rig {
        val e = Env()
        val handoff = e.add(HandoffTool(e.engine))
        val tap = e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE))
        val read = e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        val log = InMemoryActivityLog()
        val core = SafetyCoreImpl(e.engine, e.disp, LevelStore(e.knobs), log, { e.now })
        fun call(pr: Principal, cmd: String, args: JSONObject = JSONObject()): CoreResult = runSuspend { core.call(CoreCall(pr, cmd, args.toString())) }
        fun start(pr: Principal = Principal(ClientId("clientA"), "기기 clientA", ClientKind.BEARER, Scope.values().toSet()), reason: String = "blocked_app", ask: String? = null, waitS: Int = 1) =
            call(pr, InternalCommands.HANDOFF, JSONObject().put("action", "start").put("reason", reason).also { o -> ask?.let { o.put("ask", it) } }.put("wait_s", waitS))
        fun wait(pr: Principal, waitS: Int = 1) = call(pr, InternalCommands.HANDOFF, JSONObject().put("action", "wait").put("wait_s", waitS))
    }

    private fun ok(r: CoreResult) = JSONObject((r as CoreResult.Ok).json)
    private fun err(r: CoreResult) = (r as CoreResult.Err).code

    // ---------- H-AC-001 ----------
    @Test fun startMakesStateAndAnswersWaitingAfterWaitSeconds() {
        val g = Rig()
        val t0 = System.nanoTime()
        val r = ok(g.start(waitS = 1))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals("waiting", r.getString("handoff")); assertEquals(900, r.getInt("left_s"))
        assertTrue("wait_s(1초)만 기다린다: $ms", ms in 800..2500)
        assertTrue(g.e.engine.handoff.isActive)
    }

    @Test fun startAnswersImmediatelyWhenDoneBeforeWaitEnds() {
        val g = Rig()
        val t = Thread { Thread.sleep(300); g.e.engine.handoff.done() }.also { it.start() }
        val t0 = System.nanoTime()
        val r = ok(g.start(waitS = 10))
        assertEquals("done", r.getString("handoff")); assertEquals("user", r.getString("by"))
        assertTrue("[다 했어요] 뒤 1초 안에 답한다", (System.nanoTime() - t0) / 1_000_000 < 1500)
        t.join()
    }

    // ---------- H-AC-002·014 ----------
    @Test fun everyOtherToolIsPendingWhileHandoffIsActiveReadsIncluded() {
        val g = Rig()
        val names = listOf("phone_read_screen", "phone_screenshot", "phone_wait", "phone_tap", "phone_long_press", "phone_gesture", "phone_type", "phone_scroll", "phone_global",
            "phone_open_app", "phone_notifications", "phone_active_notifications", "phone_reply_notification", "phone_plan", "phone_alarm_set", "phone_alarm_dismiss", "phone_timer_set",
            "phone_calendar_list", "phone_calendar_add", "phone_contacts_search", "phone_media", "phone_volume", "phone_flashlight", "phone_dnd", "phone_intent", "phone_intent_list",
            "phone_settings_get", "phone_settings_request")
        val fakes = names.map { n -> g.e.add(FakeTool(n, if (n in setOf("phone_alarm_set", "phone_plan", "phone_notifications", "phone_intent", "phone_calendar_list", "phone_contacts_search", "phone_settings_get")) Tier.DIRECT else Tier.FULL, Risk.READ)) }
        g.start(waitS = 1)
        for (n in names) assertEquals(n, ErrorCodes.HANDOFF_PENDING, g.e.send(n, ch = "clientA").optString("error"))
        for (n in names) assertEquals("다른 기기도: $n", ErrorCodes.HANDOFF_PENDING, g.e.send(n, ch = "clientB").optString("error"))
        assertEquals("아무 도구도 실행되지 않았다", 0, fakes.sumOf { it.ran })
        assertTrue("어떤 호출로도 끝나지 않았다(H-AC-014)", g.e.engine.handoff.isActive)
        // phone_handoff wait는 답한다
        assertEquals("waiting", ok(g.wait(A)).getString("handoff"))
        // 이미 진행 중인데 start
        assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.start()))
    }

    @Test fun statusAndFinishStillWorkWhilePending() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(waitS = 1)
        assertEquals("넘겨주기 전에는 none", "none", JSONObject(Rig().core.status(A)).getJSONObject("handoff").getString("state"))
        val st = JSONObject(g.core.status(A)).getJSONObject("handoff")
        assertEquals("waiting", st.getString("state")); assertTrue(st.getInt("left_s") in 1..900)
        assertEquals("남의 기기에도 waiting만", "waiting", JSONObject(g.core.status(B)).getJSONObject("handoff").getString("state"))
        assertTrue(g.e.send("phone_finish", ch = "clientA").getBoolean("ok"))
        assertFalse("owner의 finish는 넘겨주기를 거둔다", g.e.engine.handoff.isActive)
    }

    @Test fun otherClientsFinishLeavesHandoffAlone() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(waitS = 1)
        g.e.send("phone_finish", ch = "clientB")
        assertTrue("H-AC-019: 다른 기기의 finish는 넘겨주기를 그대로 둔다", g.e.engine.handoff.isActive)
    }

    @Test fun otherClientsFinishDoesNotTouchTheScreenButOwnersFinishDoes() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(waitS = 1)
        g.e.send("phone_finish", ch = "clientB")
        assertFalse("개정 1 M-5: 다른 기기의 finish는 카드·작은 창·Claude 앱 복귀를 건드리지 않는다",
            io.github.yesman9692.errandy.safety.overlay.HandoffFinishRules.touchesScreen(g.e.engine.handoff.isRunning))
        g.e.send("phone_finish", ch = "clientA")
        assertTrue("소유 기기의 finish는 넘겨주기를 거둔 뒤 평소처럼 화면을 정리한다",
            io.github.yesman9692.errandy.safety.overlay.HandoffFinishRules.touchesScreen(g.e.engine.handoff.isRunning))
    }

    @Test fun startFinishRepeatIsHeldByAMinuteCooldownButDoneDoesNotCooldown() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(waitS = 1)
        g.e.send("phone_finish", ch = "clientA")
        assertEquals("개정 1 M-4: Claude가 거둔 직후 start는 쿨다운", ErrorCodes.HANDOFF_COOLDOWN, err(g.start(waitS = 1)))
        g.e.now += 59_999
        assertEquals(ErrorCodes.HANDOFF_COOLDOWN, err(g.start(waitS = 1)))
        g.e.now += 1
        assertEquals("waiting", ok(g.start(waitS = 1)).getString("handoff"))
        g.e.engine.handoff.done()
        assertEquals("사람이 [다 했어요]로 끝낸 뒤에는 쿨다운이 없다(다음 막힘을 바로 넘길 수 있다)", "waiting", ok(g.start(waitS = 1)).getString("handoff"))
    }

    @Test fun anotherClientsNewStartKeepsTheOwnersUndeliveredResult() {
        val g = Rig()
        g.start(waitS = 1); g.e.engine.handoff.done()
        val b = Principal(ClientId("clientB"), "기기 clientB", ClientKind.BEARER, Scope.values().toSet())
        g.start(b, waitS = 1)
        g.e.engine.handoff.onFinished("clientB") // B가 스스로 거둠(결과 없음)
        assertTrue("개정 1 L-7: 다른 기기의 start는 A의 전달 못 한 done을 지우지 않는다", g.e.engine.handoff.view("clientA") is io.github.yesman9692.errandy.safety.policy.HandoffState.View.Result)
    }

    // ---------- H-AC-003: 기다리는 동안 잠금을 쥐지 않는다 ----------
    @Test fun otherCallsDuringWaitGetPendingNotBusy() {
        val g = Rig()
        g.start(waitS = 1)
        val res = AtomicReference<CoreResult>()
        val waiter = Thread { res.set(g.wait(A, waitS = 5)) }.also { it.start() }
        Thread.sleep(400)
        val t0 = System.nanoTime()
        val other = g.call(A, InternalCommands.TAP, JSONObject().put("index", 1))
        assertEquals("busy가 아니라 handoff_pending", ErrorCodes.HANDOFF_PENDING, err(other))
        assertTrue("1초 안에", (System.nanoTime() - t0) / 1_000_000 < 1000)
        // H-AC-005: 눌리면 기다리던 wait가 1초 안에 done
        val pressed = System.nanoTime()
        g.e.engine.handoff.done()
        waiter.join(3000)
        assertTrue((System.nanoTime() - pressed) / 1_000_000 < 1000)
        assertEquals("done", ok(res.get()).getString("handoff"))
        // 바로 다음 읽기는 handoff_pending 없이 실행
        assertTrue(g.call(A, InternalCommands.READ_SCREEN) is CoreResult.Ok)
        assertEquals(1, g.read.ran)
    }

    @Test fun cancelledWaitKeepsTheHandoff() {
        val g = Rig()
        g.start(waitS = 1)
        kotlinx.coroutines.runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Default) { g.core.call(CoreCall(A, InternalCommands.HANDOFF, JSONObject().put("action", "wait").put("wait_s", 20).toString())) }
            kotlinx.coroutines.delay(300)
            job.cancel(); job.join()
        }
        assertTrue("H-FR-011: 호출이 끊겨도 상태는 유지", g.e.engine.handoff.isActive)
        assertEquals("취소된 wait는 기다림을 반납했다(바로 이어 부른 wait가 정상)", "waiting", ok(g.wait(A)).getString("handoff"))
        g.e.engine.handoff.done()
        assertEquals("done", ok(g.wait(A)).getString("handoff"))
    }

    // ---------- H-AC-006: 아무도 기다리지 않을 때 [다 했어요] ----------
    @Test fun doneWithNoWaiterRidesTheNextOkResultExactlyOnce() {
        val g = Rig()
        g.start(waitS = 1)
        g.e.engine.handoff.done()
        assertEquals("done", JSONObject(g.core.status(A)).getJSONObject("handoff").getString("state"))
        assertEquals("status는 소비하지 않는다", "done", JSONObject(g.core.status(A)).getJSONObject("handoff").getString("state"))
        assertEquals("남의 기기에는 결과가 안 보인다", "none", JSONObject(g.core.status(B)).getJSONObject("handoff").getString("state"))
        val first = ok(g.call(B, InternalCommands.READ_SCREEN))
        assertFalse("남의 기기 호출에는 안 실린다", first.has("handoff_result"))
        val a1 = ok(g.call(A, InternalCommands.READ_SCREEN))
        assertEquals("done", a1.getString("handoff_result"))
        assertFalse("한 번만", ok(g.call(A, InternalCommands.READ_SCREEN)).has("handoff_result"))
        assertEquals("none", JSONObject(g.core.status(A)).getJSONObject("handoff").getString("state"))
    }

    // ---------- H-AC-007·031 ----------
    @Test fun cancelDeliversToWaitOrNextCallAndNextCallIsNotExecuted() {
        val g = Rig()
        g.e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(50_000), payCount = 1), "clientA", g.e.now))
        g.start(waitS = 1)
        g.e.engine.handoff.cancel()
        assertFalse("그만할래요 -> 작업 승인 소멸", g.e.engine.hasPlan())
        // 아무도 기다리지 않았으니 다음 호출이 그 오류를 한 번 받고 실행되지 않는다(H-AC-031)
        assertEquals(ErrorCodes.HANDOFF_CANCELLED, err(g.call(A, InternalCommands.TAP, JSONObject().put("index", 1))))
        assertEquals("눌리지 않았다", 0, g.tap.ran)
        assertTrue("그다음부터 평소대로", g.call(A, InternalCommands.TAP, JSONObject().put("index", 1)) is CoreResult.Ok)
        assertEquals(1, g.tap.ran)
        // 60초 쿨다운
        assertEquals(ErrorCodes.HANDOFF_COOLDOWN, err(g.start()))
        g.e.now += 60_000
        assertEquals("waiting", ok(g.start()).getString("handoff"))
    }

    @Test fun cancelReachesAnAwaitingWaitImmediately() {
        val g = Rig()
        g.start(waitS = 1)
        val res = AtomicReference<CoreResult>()
        val waiter = Thread { res.set(g.wait(A, waitS = 10)) }.also { it.start() }
        Thread.sleep(300); g.e.engine.handoff.cancel(); waiter.join(3000)
        assertEquals(ErrorCodes.HANDOFF_CANCELLED, err(res.get()))
        assertNull("wait가 받았으니 다음 호출에 또 실리지 않는다", g.e.engine.handoff.takeFailure("clientA"))
    }

    @Test fun statusAndFinishDoNotConsumeAFailure() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(waitS = 1); g.e.engine.handoff.cancel()
        assertEquals("cancelled", JSONObject(g.core.status(A)).getJSONObject("handoff").getString("state"))
        assertEquals("cancelled", JSONObject(g.core.status(A)).getJSONObject("handoff").getString("state"))
        assertTrue(g.e.send("phone_finish", ch = "clientA").getBoolean("ok")) // 평소대로 답한다
    }

    // ---------- H-AC-008 ----------
    @Test fun timeoutAtFifteenMinutesDeliversOnceAndEndsPlan() {
        val g = Rig()
        g.e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(50_000), payCount = 1), "clientA", g.e.now))
        g.start(waitS = 1)
        g.e.now += HandoffState.TIMEOUT_MS - 1_000
        assertEquals("waiting", ok(g.wait(A)).getString("handoff"))
        assertTrue(g.e.engine.hasPlan())
        g.e.now += 1_000
        assertEquals(ErrorCodes.HANDOFF_TIMEOUT, err(g.wait(A)))
        assertFalse(g.e.engine.hasPlan())
        assertEquals("한 번만", "none", ok(g.wait(A)).getString("handoff"))
    }

    // ---------- H-AC-011·012·013 ----------
    private fun planEnv(minutes: Int = 30): Rig {
        val g = Rig()
        g.e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(50_000), payCount = 2), "clientA", g.e.now))
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "결제 단추", kind = OutKind.PAY, value = krw(22_900)))
        return g
    }

    @Test fun planSurvivesFourteenMinutesOfHandoffAndPayStillPassesAsPlan() {
        val g = planEnv(minutes = 30)
        g.start(waitS = 1)
        g.e.now += 14 * 60_000L // 5분 무명령 시계가 도는 상태였다면 이미 끝났을 시간
        assertTrue(g.e.engine.hasPlan())
        g.e.engine.handoff.done()
        assertTrue("절대 만료 전 [다 했어요] -> 승인 살아 있음", g.e.engine.hasPlan())
        val r = g.e.send("phone_gesture", ch = "clientA")
        assertTrue(r.toString(), r.getBoolean("ok"))
        assertEquals("individual", r.getJSONObject("result").getString("approval"))
        assertEquals("결제는 승인이 살아 있어도 지문(SA-FR-113)", 1, g.e.presenter.shown)
    }

    @Test fun planIdleClockRestartsFromDoneNotFromBefore() {
        val g = planEnv(minutes = 60)
        g.start(waitS = 1)
        g.e.now += 14 * 60_000L
        g.e.engine.handoff.done()
        g.e.now += 4 * 60_000L; assertTrue("끝난 뒤 4분", g.e.engine.hasPlan())
        g.e.now += 61_000L; assertFalse("끝난 시각부터 5분 무명령이면 끝", g.e.engine.hasPlan())
    }

    @Test fun planAbsoluteExpiryStillEndsInsideHandoff() {
        val g = planEnv()
        g.start(waitS = 1)
        g.e.now += 61 * 60_000L
        assertFalse("절대 만료는 넘겨주기 중에도 지난다", g.e.engine.hasPlan())
        g.e.engine.handoff.done()
        g.e.send("phone_gesture", ch = "clientA")
        assertEquals("개별 승인 창이 뜬다", 1, g.e.presenter.shown)
    }

    @Test fun screenOffDuringHandoffEndsPlan() {
        val g = planEnv()
        g.start(waitS = 1)
        g.e.engine.onScreenOffOrLocked()
        assertFalse(g.e.engine.hasPlan())
        g.e.engine.handoff.done()
        g.e.send("phone_gesture", ch = "clientA")
        assertEquals(1, g.e.presenter.shown)
    }

    @Test fun doneIsNotAnApprovalOutboundStillAsksIndividually() {
        val g = Rig() // 작업 승인 없음
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "결제 단추", kind = OutKind.PAY, value = krw(22_900)))
        g.start(waitS = 1); g.e.engine.handoff.done()
        val r = g.e.send("phone_gesture", ch = "clientA")
        assertEquals("[다 했어요] 뒤 첫 결제도 넘겨주기 전과 똑같이 개별 승인 창", 1, g.e.presenter.shown)
        assertTrue(g.e.presenter.lastBio)
        assertEquals("individual", r.getJSONObject("result").getString("approval"))
    }

    // ---------- H-AC-018·030·H-FR-021 ----------
    @Test fun startIsRefusedByStopPauseAndApprovalWindowAndLeavesNoCard() {
        var g = Rig(); g.e.engine.stopNow()
        assertEquals(ErrorCodes.STOPPED_BY_USER, err(g.start())); assertFalse(g.e.engine.handoff.isActive)
        g = Rig(); g.e.engine.pauseNow("user")
        assertEquals(ErrorCodes.PAUSED_BY_USER, err(g.start())); assertFalse(g.e.engine.handoff.isActive)
        g = Rig(); g.e.presenter.during = { assertEquals(ErrorCodes.APPROVAL_PENDING, g.e.send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"), ch = "clientA").optString("error")) }
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "결제", kind = OutKind.PAY, value = krw(1000))); g.e.send("phone_gesture", ch = "clientA")
        assertFalse(g.e.engine.handoff.isActive)
    }

    @Test fun pauseDuringHandoffKeepsWaitAnsweringAndPendingForOthers() {
        val g = Rig()
        g.start(waitS = 1)
        g.e.engine.pauseNow("user")
        assertEquals("paused_by_user가 아니라 waiting", "waiting", ok(g.wait(A)).getString("handoff"))
        assertEquals("다른 도구는 handoff_pending", ErrorCodes.HANDOFF_PENDING, err(g.call(A, InternalCommands.TAP, JSONObject().put("index", 1))))
        g.e.engine.handoff.done()
        assertEquals("done", ok(g.wait(A)).getString("handoff"))
    }

    @Test fun stopDuringHandoffGivesStoppedByUserAndEndsIt() {
        val g = Rig()
        g.start(waitS = 1)
        val res = AtomicReference<CoreResult>()
        val waiter = Thread { res.set(g.wait(A, waitS = 5)) }.also { it.start() }
        Thread.sleep(300); g.e.engine.stopNow(); waiter.join(3000)
        assertFalse(g.e.engine.handoff.isActive)
        assertEquals("H-AC-016: 기다리던 wait는 none이 아니라 stopped_by_user", ErrorCodes.STOPPED_BY_USER, err(res.get()))
        assertEquals("정지 뒤 wait는 stopped_by_user", ErrorCodes.STOPPED_BY_USER, err(g.wait(A)))
    }

    // ---------- H-AC-019 ----------
    @Test fun otherClientCannotWaitForOwnersResultAndDisconnectEndsIt() {
        val g = Rig()
        g.start(waitS = 1)
        assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.wait(B)))
        g.e.engine.onClientRevoked("clientB"); assertTrue(g.e.engine.handoff.isActive)
        g.e.engine.onClientRevoked("clientA"); assertFalse("소유 기기 연결이 끊기면 끝", g.e.engine.handoff.isActive)
        g.start(waitS = 1); g.e.engine.onServerStopped(); assertFalse("서버 끄기도", g.e.engine.handoff.isActive)
    }

    // ---------- H-AC-022 ----------
    @Test fun lockedHandoffEndsByUnlockWithoutButton() {
        val g = Rig()
        g.start(reason = "locked", waitS = 1)
        g.e.engine.handoff.onUnlocked()
        val r = ok(g.wait(A))
        assertEquals("done", r.getString("handoff")); assertEquals("unlock", r.getString("by"))
    }

    // ---------- H-AC-028: 잠김·차단 앱·보호 화면에서도 start·wait ----------
    @Test fun startWorksOnLockedBlockedAndProtectedScreens() {
        val screens = listOf<Pair<(Rig) -> Unit, String>>(
            { r: Rig -> r.e.probe.locked = true } to ErrorCodes.LOCKED,
            { r: Rig -> r.e.probe.wins = listOf(WindowInfo("com.kbstar.kbbank", "Main")); r.e.handledByHand() } to ErrorCodes.DENIED_BY_POLICY,
            { r: Rig -> r.e.probe.wins = listOf(WindowInfo("com.android.settings", "DevelopmentSettingsDashboardFragment")) } to ErrorCodes.DENIED_BY_POLICY,
        )
        for ((setup, normalCode) in screens) {
            val g = Rig(); setup(g)
            assertEquals("넘겨주기 없이는 이 화면에서 조작이 막힌다", normalCode, g.e.send("phone_tap", ch = "clientA").optString("error"))
            val r = ok(g.start(waitS = 1))
            assertEquals("waiting", r.getString("handoff"))
            assertEquals("waiting", ok(g.wait(A)).getString("handoff"))
            // 같은 화면에서 다른 도구는 locked·denied_by_policy가 아니라 handoff_pending
            assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.call(A, InternalCommands.TAP, JSONObject().put("index", 1))))
        }
    }

    @Test fun readOnlyModeAndNoRateLimitCount() {
        val g = Rig(); g.e.store.putString("knob.k30", "read_only")
        assertEquals("읽기 전용 모드에서도 start", "waiting", ok(g.start(waitS = 1)).getString("handoff"))
        // K19(분당 20회)에 세지 않는다: 25번 시작·끝낸 뒤에도 평소 도구가 속도 제한에 안 걸린다
        val h = Rig()
        repeat(25) {
            assertTrue(h.e.send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"), ch = "clientA").getBoolean("ok"))
            h.e.engine.handoff.done(); h.e.engine.handoff.consume("clientA")
        }
        assertTrue(h.call(A, InternalCommands.READ_SCREEN) is CoreResult.Ok)
    }

    // ---------- 인자 검사(폰이 최종 판정) ----------
    @Test fun badArgsAreRejectedByThePhoneToo() {
        val g = Rig()
        fun bad(o: JSONObject) { val r = g.call(A, InternalCommands.HANDOFF, o); assertEquals(o.toString(), ErrorCodes.BAD_ARGS, err(r)) }
        bad(JSONObject().put("action", "start"))
        bad(JSONObject().put("action", "start").put("reason", "nope"))
        bad(JSONObject().put("action", "wait").put("reason", "auth"))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("wait_s", 31))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("wait_s", 0))
        bad(JSONObject().put("action", "cancel"))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("ask", "x".repeat(61)))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("ask", "https://x.example 로 가세요"))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("ask", "코드 1234 입력"))
        bad(JSONObject().put("action", "start").put("reason", "auth").put("extra", 1))
        assertFalse("거부된 start는 카드를 만들지 않는다", g.e.engine.handoff.isActive)
    }

    // ---------- H-AC-009·010·026: ask는 카드에만, 기록·응답에 없다 ----------
    @Test fun askNeverLeavesTheCardAndLogHasStartAndEndOnly() {
        val g = Rig()
        val ask = "받는 사람 이름을 확인해 주세요"
        val started = g.start(ask = ask, waitS = 1)
        assertFalse("도구 응답에 ask 글이 없다", (started as CoreResult.Ok).json.contains("받는 사람"))
        assertEquals(ask, g.e.engine.handoff.current()!!.ask)
        g.e.engine.handoff.done()
        val done = g.wait(A)
        assertFalse((done as CoreResult.Ok).json.contains("받는 사람"))
        val lines = g.log.all()
        assertEquals("작업 기록은 시작 한 줄·끝 한 줄", 2, lines.size)
        assertEquals("start:blocked_app", lines[0].outcome)
        assertTrue(lines[1].outcome.startsWith("end:done:"))
        assertTrue(lines.none { it.toString().contains("받는 사람") })
        assertTrue("폰 기록(audit)에도 ask 글이 없다", g.e.audit.none { it.contains("받는 사람") })
    }

    @Test fun waitingCallsDoNotLogEachTime() {
        val g = Rig()
        g.start(waitS = 1)
        repeat(3) { g.wait(A, waitS = 1) }
        assertEquals("start 한 줄뿐(wait 되풀이는 줄을 만들지 않는다)", 1, g.log.all().size)
    }

    // ---------- 시계: 사람 차례 동안 거부되는 호출이 '마지막 명령'을 갱신하지 않는다 ----------
    @Test fun rejectedAndWaitCallsDoNotTouchActivityClocks() {
        val g = Rig()
        var activity = 0
        val disp = io.github.yesman9692.errandy.safety.tools.Dispatcher(g.e.engine, { g.e.tools[it] ?: g.e.tools["phone_" + ToolNames.canonical(it)] }, onActivity = { activity++ })
        fun send(cmd: String, a: JSONObject = JSONObject()) = runSuspend { disp.handle(JSONObject().put("id", 1).put("cmd", cmd).put("args", a).put("ch", "clientA")) }
        send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"))
        assertEquals("start는 활동", 1, activity)
        send("phone_handoff", JSONObject().put("action", "wait")); send("phone_read_screen"); send("phone_tap")
        assertEquals("wait와 거부된 호출은 활동이 아니다", 1, activity)
        g.e.engine.handoff.done()
        send("phone_handoff", JSONObject().put("action", "wait")); assertEquals("끝난 뒤의 wait도", 1, activity)
        send("phone_read_screen"); assertEquals(2, activity)
    }

    @Test fun handoffCodesNeverMakeABlockedFaceCall() {
        val g = Rig()
        val codes = ArrayList<String>()
        val disp = io.github.yesman9692.errandy.safety.tools.Dispatcher(g.e.engine, { g.e.tools[it] ?: g.e.tools["phone_" + ToolNames.canonical(it)] }, onBlocked = { codes += it })
        fun send(cmd: String, a: JSONObject = JSONObject()) = runSuspend { disp.handle(JSONObject().put("id", 1).put("cmd", cmd).put("args", a).put("ch", "clientA")) }
        send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"))
        send("phone_tap"); send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"))
        g.e.engine.handoff.cancel(); send("phone_tap"); send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"))
        assertTrue("넘겨주기 코드는 막힘 표시를 만들지 않는다: $codes", codes.none { it in ErrorCodes.HANDOFF_CODES })
    }
}
