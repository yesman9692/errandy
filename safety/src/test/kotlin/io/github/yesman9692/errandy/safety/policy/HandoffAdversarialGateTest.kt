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
import io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * tester 보강: 사람 차례(넘겨주기) 안전 핵심의 적대적·경계 시험.
 * H-AC-002·014(모든 도구 거부), H-AC-013(다 했어요는 승인이 아님), H-AC-004·015(감시 꺼짐과 복귀), H-AC-009(인자 형식), H-AC-018·019.
 * 기대값의 출처는 spec-handoff.md의 AC이며, 구현이 내는 값을 베끼지 않았다.
 */
class HandoffAdversarialGateTest {
    private val eats = "com.coupang.eats"
    private fun p(id: String) = Principal(ClientId(id), "기기 $id", ClientKind.BEARER, Scope.values().toSet())
    private val A = p("clientA")
    private val B = p("clientB")

    private class Rig {
        val e = Env()
        val handoff = e.add(HandoffTool(e.engine))
        val log = InMemoryActivityLog()
        val core = SafetyCoreImpl(e.engine, e.disp, LevelStore(e.knobs), log, { e.now })
        fun call(pr: Principal, cmd: String, args: JSONObject = JSONObject()): CoreResult = runSuspend { core.call(CoreCall(pr, cmd, args.toString())) }
        fun start(pr: Principal, reason: String = "blocked_app", ask: String? = null, waitS: Int = 1) =
            call(pr, InternalCommands.HANDOFF, JSONObject().put("action", "start").put("reason", reason).also { o -> ask?.let { o.put("ask", it) } }.put("wait_s", waitS))
        fun wait(pr: Principal, waitS: Int = 1) = call(pr, InternalCommands.HANDOFF, JSONObject().put("action", "wait").put("wait_s", waitS))
    }

    private fun err(r: CoreResult) = (r as? CoreResult.Err)?.code ?: "OK:" + (r as CoreResult.Ok).json
    private fun ok(r: CoreResult) = JSONObject((r as CoreResult.Ok).json)

    @After fun resetLaunchWatch() { LaunchWatch.handoffActive = { false }; LaunchWatch.sessionActive = { false }; LaunchWatch.consumeUnlockCheck(); LaunchWatch.disarm() }

    // =====================================================================================
    // H-AC-002 / H-AC-014: 계약에서 뽑은 "모든" 내부 명령이 사람 차례 동안 거부된다(하드코딩 목록이 아니라 InternalCommands.ALL)
    // =====================================================================================
    @Test fun `AC-002 계약의 모든 내부 명령은 사람 차례 동안 handoff_pending이고 아무것도 실행되지 않는다`() {
        for (tier in listOf(Tier.FULL, Tier.DIRECT)) {
            val g = Rig()
            val cmds = InternalCommands.ALL - InternalCommands.FINISH - InternalCommands.HANDOFF
            val fakes = cmds.map { c -> g.e.add(FakeTool("phone_$c", tier, Risk.READ)) }
            assertEquals("waiting", ok(g.start(A)).getString("handoff"))
            for (c in cmds) {
                for ((who, pr) in listOf("소유 기기" to A, "다른 기기" to B))
                    assertEquals("$tier $who $c", ErrorCodes.HANDOFF_PENDING, err(g.call(pr, c)))
            }
            // 인자를 바꿔도(제스처 종류·전달된 좌표·글) 같다
            assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.call(A, InternalCommands.GESTURE, JSONObject().put("kind", "swipe").put("x1", 1).put("y1", 2).put("x2", 3).put("y2", 4))))
            assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.call(A, InternalCommands.TAP, JSONObject().put("x", 10).put("y", 10))))
            assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.call(A, InternalCommands.TYPE, JSONObject().put("text", "done"))))
            assertEquals("$tier: 아무 도구도 실행되지 않았다", 0, fakes.sumOf { it.ran })
            assertTrue("$tier: 어떤 호출로도 넘겨주기가 끝나지 않았다(H-AC-014)", g.e.engine.handoff.isActive)
        }
    }

    @Test fun `AC-002 도구 이름의 대소문자 접두 공백을 바꿔도 우회되지 않는다`() {
        val g = Rig()
        val tap = g.e.add(FakeTool("phone_tap", Tier.FULL, Risk.READ))
        val read = g.e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        g.start(A)
        for (n in listOf("phone_tap", "PHONE_TAP", " phone_tap ", "Phone_Tap", "tap", "phone_read_screen", "read_screen", "READ_SCREEN"))
            assertEquals(n, ErrorCodes.HANDOFF_PENDING, g.e.send(n, ch = "clientA").optString("error"))
        assertEquals(0, tap.ran + read.ran)
    }

    @Test fun `AC-014 두 번째 start는 카드 내용(사유 남긴 말 소유자)을 덮어쓰지 못한다`() {
        val g = Rig()
        g.start(A, reason = "auth", ask = "처음 남긴 말")
        val first = g.e.engine.handoff.current()!!
        assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.start(A, reason = "other", ask = "덮어쓰기 시도")))
        assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.start(B, reason = "login", ask = "다른 기기")))
        val now = g.e.engine.handoff.current()!!
        assertEquals(first.id, now.id); assertEquals("auth", now.reason); assertEquals("처음 남긴 말", now.ask); assertEquals("clientA", now.owner)
    }

    @Test fun `AC-014 다른 기기의 wait finish status 어떤 조합도 넘겨주기를 끝내지 못하고 소유 기기의 결과를 가로채지 못한다`() {
        val g = Rig()
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        g.start(A)
        repeat(3) {
            assertEquals(ErrorCodes.HANDOFF_PENDING, err(g.wait(B)))
            g.e.send("phone_finish", ch = "clientB")
            g.core.status(B)
        }
        assertTrue(g.e.engine.handoff.isActive)
        g.e.engine.handoff.done() // 사람이 누름
        assertEquals("다른 기기 wait는 결과를 못 받는다(none)", "none", ok(g.wait(B)).getString("handoff"))
        assertEquals("소유 기기는 아직 받는다", "done", ok(g.wait(A)).getString("handoff"))
    }

    @Test fun `AC-018 쿨다운은 기기와 상관없이 적용되고 시간 초과 뒤에는 쿨다운이 없다`() {
        val g = Rig()
        g.start(A); g.e.engine.handoff.cancel()
        assertEquals("다른 기기의 start도 쿨다운", ErrorCodes.HANDOFF_COOLDOWN, err(g.start(B)))
        g.e.now += 59_999
        assertEquals("59.999초", ErrorCodes.HANDOFF_COOLDOWN, err(g.start(B)))
        g.e.now += 1
        assertEquals("정확히 60초", "waiting", ok(g.start(B)).getString("handoff"))
        g.e.engine.handoff.cancel(); g.e.now += 61_000; g.start(A)
        g.e.now += HandoffState.TIMEOUT_MS
        g.e.engine.handoff.expireIfDue()
        assertEquals("시간 초과 직후에는 쿨다운 없이 새 start", "waiting", ok(g.start(A)).getString("handoff"))
    }

    @Test fun `AC-031 한 기기의 미전달 취소는 다른 기기의 호출을 막지 않는다`() {
        val g = Rig()
        val tap = g.e.add(FakeTool("phone_tap", Tier.FULL, Risk.READ))
        g.start(A); g.e.engine.handoff.cancel()
        assertTrue("다른 기기의 첫 조작은 평소대로 실행", g.call(B, InternalCommands.TAP) is CoreResult.Ok)
        assertEquals(1, tap.ran)
        assertEquals("소유 기기는 오류를 한 번 받는다", ErrorCodes.HANDOFF_CANCELLED, err(g.call(A, InternalCommands.TAP)))
        assertTrue(g.call(A, InternalCommands.TAP) is CoreResult.Ok)
    }

    // =====================================================================================
    // 인자 형식 퍼징: 폰이 최종 판정(mcp 검사를 건너뛴 직접 호출)
    // =====================================================================================
    @Test fun `AC-009 보조 - reason ask wait_s action의 잘못된 자료형과 값은 전부 bad_args이고 카드가 생기지 않는다`() {
        val g = Rig()
        fun start(vararg kv: Pair<String, Any?>) = JSONObject().put("action", "start").also { o -> kv.forEach { (k, v) -> o.put(k, v) } }
        val bad = listOf(
            start("reason" to 5), start("reason" to JSONArray().put("auth")), start("reason" to JSONObject().put("a", 1)), start("reason" to true),
            start("reason" to "AUTH"), start("reason" to " auth"), start("reason" to "auth "), start("reason" to "auth\u0000"), start("reason" to ""),
            start("reason" to "auth", "ask" to 1234), start("reason" to "auth", "ask" to true), start("reason" to "auth", "ask" to JSONArray()), start("reason" to "auth", "ask" to JSONObject()),
            start("reason" to "auth", "ask" to ""), start("reason" to "auth", "ask" to "\n \t"),
            start("reason" to "auth", "wait_s" to "10"), start("reason" to "auth", "wait_s" to 10.5), start("reason" to "auth", "wait_s" to true),
            start("reason" to "auth", "wait_s" to -1), start("reason" to "auth", "wait_s" to 0), start("reason" to "auth", "wait_s" to 31), start("reason" to "auth", "wait_s" to Long.MAX_VALUE), start("reason" to "auth", "wait_s" to Int.MIN_VALUE),
            JSONObject().put("action", "WAIT"), JSONObject().put("action", "Start").put("reason", "auth"), JSONObject().put("action", ""), JSONObject().put("action", 1),
            JSONObject().put("action", "wait").put("ask", "x"), JSONObject().put("action", "wait").put("wait_s", 31), JSONObject().put("action", "wait").put("wait_s", "5"),
            start("reason" to "auth", "unknown_key" to 1), start("reason" to "auth", "cancel" to true),
        )
        for (o in bad) {
            val r = g.call(A, InternalCommands.HANDOFF, o)
            assertEquals(o.toString(), ErrorCodes.BAD_ARGS, err(r))
            assertFalse("거부된 호출은 카드를 만들지 않는다: $o", g.e.engine.handoff.isActive)
        }
    }

    @Test fun `AC-001 보조 - ask null과 wait_s 경계값 1과 30은 받아들여진다`() {
        for (w in listOf(1, 30)) {
            val g = Rig()
            val o = JSONObject().put("action", "start").put("reason", "blocked_app").put("ask", JSONObject.NULL).put("wait_s", w)
            // 30초는 실제로 기다리면 느리므로 [다 했어요]로 바로 끝낸다
            val t = Thread { Thread.sleep(200); g.e.engine.handoff.done() }.also { it.start() }
            val r = g.call(A, InternalCommands.HANDOFF, o)
            t.join()
            assertEquals("wait_s=$w", "done", ok(r).getString("handoff"))
        }
    }

    // =====================================================================================
    // H-AC-013: [다 했어요]는 승인이 아니다 — 범위·금액 한도 불변
    // =====================================================================================
    private fun planRig(): Rig {
        val g = Rig()
        g.e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(50_000), payCount = 2), "clientA", g.e.now))
        return g
    }

    @Test fun `AC-013 다 했어요 뒤 첫 결제의 판정은 넘겨주기를 하지 않은 때와 똑같다(범위 밖 앱·한도 초과 차분 시험)`() {
        // 같은 작업 승인 + 같은 호출을 (가) 넘겨주기 없이 (나) 넘겨주기 14분 + [다 했어요] 뒤에 보내 결과·승인 방식·승인 창 횟수를 비교한다
        for ((pkg, amount) in listOf("com.kakao.talk" to 10_000L, eats to 50_001L, eats to 50_000L)) {
            fun run(withHandoff: Boolean): Triple<Boolean, String?, Int> {
                val g = planRig()
                g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, pkg, "결제", kind = OutKind.PAY, value = krw(amount)))
                if (withHandoff) { g.start(A); g.e.now += 14 * 60_000L; g.e.engine.handoff.done() }
                val r = g.e.send("phone_gesture", ch = "clientA")
                return Triple(r.getBoolean("ok"), r.optJSONObject("result")?.optString("approval") ?: r.optString("error"), g.e.presenter.shown)
            }
            assertEquals("$pkg $amount: [다 했어요]가 승인 결과를 바꿨다", run(false), run(true))
        }
        // 범위 밖 앱·한도 초과는 작업 승인 방식(plan)으로는 통과하지 않는다
        val g = planRig()
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "한도 초과", kind = OutKind.PAY, value = krw(50_001)))
        g.start(A); g.e.engine.handoff.done()
        val r = g.e.send("phone_gesture", ch = "clientA")
        assertTrue(r.toString(), r.getBoolean("ok")); assertEquals("individual", r.getJSONObject("result").getString("approval"))
        assertEquals(1, g.e.presenter.shown)
    }

    @Test fun `AC-013 다 했어요 뒤에도 같은 앱 같은 종류는 다시 묻는다`() {
        val g = Rig()
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "메시지 보내기", kind = OutKind.SEND, value = null))
        val r1 = g.e.send("phone_gesture", ch = "clientA")
        assertEquals("첫 보내기는 개별 승인", 1, g.e.presenter.shown); assertTrue(r1.toString(), r1.getBoolean("ok"))
        g.e.now += 60_000
        g.start(A)
        g.e.engine.handoff.done()
        g.e.send("phone_gesture", ch = "clientA")
        assertEquals("[다 했어요]는 승인이 아니다 -> 다시 개별 승인", 2, g.e.presenter.shown)
    }

    @Test fun `AC-013 다 했어요는 읽기 결과에 approval 키를 붙이지 않고 handoff_result 낱말만 싣는다`() {
        val g = Rig()
        g.e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        g.start(A); g.e.engine.handoff.done()
        val r = ok(g.call(A, InternalCommands.READ_SCREEN))
        assertEquals("done", r.getString("handoff_result"))
        assertFalse(r.toString(), r.has("approval")); assertFalse(r.has("plan_used"))
    }

    @Test fun `AC-013 승인 창이 뜬 동안 사람이 누르는 다 했어요는 존재할 수 없다 - start는 approval_pending`() {
        val g = Rig()
        g.e.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, eats, "결제", kind = OutKind.PAY, value = krw(1_000)))
        var seen: String? = null
        g.e.presenter.during = { seen = g.e.send("phone_handoff", JSONObject().put("action", "start").put("reason", "auth"), ch = "clientA").optString("error") }
        g.e.send("phone_gesture", ch = "clientA")
        assertEquals(ErrorCodes.APPROVAL_PENDING, seen)
        assertFalse(g.e.engine.handoff.isActive)
    }

    // =====================================================================================
    // H-AC-004 / H-AC-015: 감시는 "실제 상태"에 묶여 꺼지고, 어떤 끝에서든 평소로 돌아온다(SafetyWiring과 같은 연결)
    // =====================================================================================
    private fun wire(g: Rig) { LaunchWatch.handoffActive = { false }; LaunchWatch.arm(0L); LaunchWatch.handoffActive = { g.e.engine.handoff.isActive }; LaunchWatch.sessionActive = { true } }

    @Test fun `AC-004 진짜 상태와 연결하면 시작부터 끝까지 감시가 꺼지고 모든 끝 방식 뒤에 켜진다`() {
        val closers: List<Pair<String, (Rig) -> Unit>> = listOf(
            "done" to { g -> g.e.engine.handoff.done() },
            "cancel" to { g -> g.e.engine.handoff.cancel() },
            "timeout" to { g -> g.e.now += HandoffState.TIMEOUT_MS },
            "finish" to { g -> g.e.engine.handoff.onFinished("clientA") },
            "disconnect" to { g -> g.e.engine.onClientRevoked("clientA") },
            "server" to { g -> g.e.engine.onServerStopped() },
            "unlock" to { g -> g.e.engine.handoff.onUnlocked() },
        )
        for ((name, close) in closers) {
            val g = Rig(); wire(g)
            assertTrue("$name: 시작 전 감시는 켜져 있다", LaunchWatch.armed(1_000L))
            g.start(A, reason = if (name == "unlock") "locked" else "blocked_app")
            for (t in 0..900 step 5) assertFalse("$name: 넘겨주기 중 t=$t", LaunchWatch.armed(20_000L + t * 1000L))
            close(g)
            assertFalse("$name: 끝난 뒤 넘겨주기가 남지 않았다", g.e.engine.handoff.isActive)
            assertTrue("$name: 끝난 뒤 감시가 평소로 돌아왔다", LaunchWatch.armed(20_000L))
        }
        // 긴급 정지로 끝나도 상태는 남지 않는다
        val g = Rig(); wire(g); g.start(A); g.e.engine.stopNow()
        assertFalse(g.e.engine.handoff.isActive)
    }

    @Test fun `AC-004 14분 59초에는 감시가 꺼져 있고 15분이 지난 첫 판정부터 켜진다`() {
        val g = Rig(); wire(g)
        g.start(A)
        g.e.now += HandoffState.TIMEOUT_MS - 1_000
        assertFalse(LaunchWatch.armed(20_000L))
        g.e.now += 1_000
        assertTrue("15분이 되면 시간 초과로 끝나 감시가 돌아온다", LaunchWatch.armed(20_000L))
    }

    @Test fun `AC-004 start와 finish를 되풀이해도 끝나 있는 동안은 감시가 켜져 있다(감시 끄기 반복으로 얻는 것 없음)`() {
        val g = Rig(); wire(g)
        g.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        repeat(20) {
            g.start(A); assertFalse(LaunchWatch.armed(20_000L))
            g.e.send("phone_finish", ch = "clientA")
            assertTrue("finish 직후 감시 복귀 #$it", LaunchWatch.armed(20_000L))
            g.e.now += HandoffState.COOLDOWN_MS // 개정 1 M-4: finish 뒤 60초 쿨다운이 지나야 다음 start를 받는다
        }
    }

    // =====================================================================================
    // 동시성: [다 했어요]·[그만할래요](카드와 알림이 동시에 눌림)
    // =====================================================================================
    @Test fun `AC-005 보조 - 다 했어요와 그만할래요가 동시에 눌려도 끝남 사건은 정확히 한 번이고 결과가 사건과 같다`() {
        repeat(100) { iter ->
            val s = HandoffState { 5_000L }
            val ended = AtomicInteger(0); var closeSeen: HandoffClose? = null
            s.onEnded = { e -> ended.incrementAndGet(); closeSeen = e.close }
            s.start("clientA", "기기", "blocked_app", null)
            val go = CountDownLatch(1)
            val results = BooleanArray(4)
            val ts = listOf<() -> Boolean>({ s.done() }, { s.cancel() }, { s.done() }, { s.cancel() }).mapIndexed { i, f -> Thread { go.await(); results[i] = f() }.also { it.start() } }
            go.countDown(); ts.forEach { it.join() }
            assertEquals("#$iter 끝남 사건 1회", 1, ended.get())
            assertEquals("#$iter 성공한 호출 1개", 1, results.count { it })
            val f = s.view("clientA") as HandoffState.View.Result
            assertEquals("#$iter 전달될 결과는 사건과 같은 종류", closeSeen, f.finished.close)
            assertFalse(s.isActive)
        }
    }

    @Test fun `AC-008 보조 - 15분 경계에서 카드 단추 경로(활성 확인 뒤 done)는 시간 초과가 이긴다`() {
        var now = 0L
        val s = HandoffState { now }
        s.start("clientA", "기기", "other", null)
        now = HandoffState.TIMEOUT_MS - 1
        assertTrue(s.isActive)
        now = HandoffState.TIMEOUT_MS
        // HandoffUi.pressDone은 `if (!hs.isActive) return` 으로 시작한다 — 15분 정각에는 이미 끝나 있어 done이 아니다
        assertFalse(s.isActive)
        assertFalse("끝난 뒤의 done은 무시", s.done())
        val f = s.view("clientA") as HandoffState.View.Result
        assertEquals(HandoffClose.TIMEOUT, f.finished.close)
    }

    @Test fun `AC-006 보조 - 소유 기기의 결과는 30분이 지나면 사라지고 새 start가 낡은 결과를 버린다`() {
        var now = 0L
        val s = HandoffState { now }
        s.start("clientA", "기기", "other", null); s.done()
        now += HandoffState.DISCARD_MS
        assertNotNull("정확히 30분은 아직", s.consume("clientA"))
        s.start("clientA", "기기", "other", null); s.done()
        now += HandoffState.DISCARD_MS + 1
        assertEquals("30분 + 1ms는 폐기", null, s.consume("clientA"))
    }
}
