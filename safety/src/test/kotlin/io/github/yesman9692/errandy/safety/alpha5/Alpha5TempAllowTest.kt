package io.github.yesman9692.errandy.safety.alpha5

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.notify.NotificationStore
import io.github.yesman9692.errandy.safety.policy.AllowScope
import io.github.yesman9692.errandy.safety.policy.AppRef
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.BiometricProof
import io.github.yesman9692.errandy.safety.policy.BlockListStore
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.FakePresenter
import io.github.yesman9692.errandy.safety.policy.FakeProbe
import io.github.yesman9692.errandy.safety.policy.InMemoryStore
import io.github.yesman9692.errandy.safety.policy.KnobSettings
import io.github.yesman9692.errandy.safety.policy.LevelPresets
import io.github.yesman9692.errandy.safety.policy.LevelStore
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.SettingsApplier
import io.github.yesman9692.errandy.safety.policy.SettingsRequestLimiter
import io.github.yesman9692.errandy.safety.policy.SettingsSheet
import io.github.yesman9692.errandy.safety.policy.TaskLedger
import io.github.yesman9692.errandy.safety.policy.TempAllowStore
import io.github.yesman9692.errandy.safety.policy.confirmForTest
import io.github.yesman9692.errandy.safety.policy.makePermanent
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.SettingsRequestTool
import io.github.yesman9692.errandy.safety.tools.direct.StoredNotificationsTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * alpha.5 16번: 앱 허용 기간(A5-AC-030~036·043). 판정은 읽는 순간 하고(타이머에 기대지 않는다), 모르면 막힌 쪽이다. 만료 경합은 적대 시험으로:
 * 재시작·재부팅·시계 뒤로·기록 손상·동시 읽기·만료 알림이 다시 읽기를 부르는 재진입·경계 시각.
 */
class Alpha5TempAllowTest {
    private val bank = "com.kbstar.kbbank"
    private val shop = "com.q.shop"
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(h: Int, m: Int = 0, s: Int = 0) = LocalDateTime.of(2026, 12, 20, h, m, s).atZone(zone).toInstant().toEpochMilli()

    /** 시계·부팅 횟수·작업 장부를 주입한 허용 목록. */
    private class Rig(startWall: Long) {
        val zone = ZoneId.of("Asia/Seoul")
        var wall = startWall
        var elapsed = 50_000_000L
        var boot: Int? = 7
        val store = InMemoryStore()
        var tag = "proc1"
        var ledger = TaskLedger({ elapsed }, tag)
        var temp = TempAllowStore(store, ledger, { wall }, { elapsed }, { boot }, { zone })
        var bl = BlockListStore(store, temp)
        var changed = AtomicInteger(0)
        val expiredBatches = java.util.Collections.synchronizedList(ArrayList<List<String>>())
        init { bl.confirmForTest(); hook() }
        fun hook() { bl.onChanged = { changed.incrementAndGet() }; bl.tempExpiredAudit = { expiredBatches += it } }
        fun advance(ms: Long) { wall += ms; elapsed += ms }
        /** 앱 프로세스가 다시 떴다(같은 저장소, 새 장부·새 번호 태그). */
        fun restart(newTag: String = "proc2") { tag = newTag; ledger = TaskLedger({ elapsed }, tag); temp = TempAllowStore(store, ledger, { wall }, { elapsed }, { boot }, { zone }); bl = BlockListStore(store, temp); changed = AtomicInteger(0); hook() }
        fun ref(pkg: String, fin: Boolean = false, susp: Boolean = false) = AppRef(pkg, pkg, fin, susp)
        fun allow(vararg pkgs: String, scope: AllowScope) = bl.allowVerified(pkgs.map { ref(it, fin = it == "com.kbstar.kbbank") }, scope)
    }

    // ───────── 이번 작업만(A5-AC-031) ─────────
    @Test fun `이번 작업만 - 작업 끝(finish·시간 초과·정지는 모두 장부의 taskEnded)이면 다시 막히고 알림은 한 번`() {
        val r = Rig(at(12))
        r.ledger.taskStarted()
        r.allow(bank, scope = AllowScope.TASK)
        assertFalse("작업 중에는 허용", r.bl.isBlocked(bank)); assertTrue("금융 예외(영구)에는 없다", bank !in r.bl.financialAllowed())
        r.ledger.taskEnded()
        assertTrue(r.bl.isBlocked(bank)); assertEquals("onChanged는 만료에서 한 번", 1 + 0, r.changed.get() - 1)
        assertEquals(listOf(listOf(bank)), r.expiredBatches)
        assertTrue("다음 작업은 새 번호라 옛 허용은 무효", run { r.ledger.taskStarted(); r.bl.isBlocked(bank) })
    }

    @Test fun `엔진 경로 - phone_finish(어느 연결 기기든)와 정지가 작업 번호를 지운다`() {
        for (how in listOf("finish_other_channel", "stop")) {
            val r = Rig(at(12)); val e = engineOf(r)
            r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); assertFalse(r.bl.isBlocked(shop))
            when (how) { "finish_other_channel" -> e.onCommandArrived(true, "다른기기"); else -> e.stopNow() }
            assertTrue(how, r.bl.isBlocked(shop)); assertEquals(how, listOf(listOf(shop)), r.expiredBatches)
        }
    }

    @Test fun `화면 잠금은 작업 끝이 아니다 - 허용이 유지된다`() {
        val r = Rig(at(12)); val e = engineOf(r)
        r.ledger.taskStarted(); r.allow(bank, scope = AllowScope.TASK)
        e.onScreenOffOrLocked(); e.deviceLockedNow()
        assertFalse(r.bl.isBlocked(bank))
        r.advance(15 * 60_000L) // 넘겨주기 15분 동안 작업은 이어진다(작업 번호는 시계로 끝나지 않는다)
        assertFalse(r.bl.isBlocked(bank))
    }

    @Test fun `프로세스 재시작 - 작업 번호의 무작위 태그가 달라 옛 번호가 되살아나지 않는다(번호 카운터가 겹쳐도)`() {
        val r = Rig(at(12))
        r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); assertFalse(r.bl.isBlocked(shop))
        r.restart("proc2"); r.ledger.taskStarted()      // 새 프로세스의 첫 작업 = 번호 1번(옛 번호도 1번이었다)
        assertTrue("옛 허용은 막힘", r.bl.isBlocked(shop))
        assertEquals("재시작 직후 읽는 순간 만료를 알린다", 1, r.changed.get())
    }

    @Test fun `재부팅 - 부팅 횟수가 달라지면 바로 막히고 부팅 횟수를 못 읽으면 허용이 만들어져도 유효하지 않다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); assertFalse(r.bl.isBlocked(shop))
        r.boot = 8; assertTrue(r.bl.isBlocked(shop))
        val r2 = Rig(at(12)); r2.boot = null; r2.ledger.taskStarted(); r2.allow(shop, scope = AllowScope.TASK)
        assertTrue("부팅 횟수를 모르면 닫힌 쪽", r2.bl.isBlocked(shop))
    }

    // ───────── 오늘만(A5-AC-032) ─────────
    @Test fun `오늘만 - 23시에 허용하면 23시59분59초까지 허용 00시00분00초에 막힌다 - 경계는 막힘`() {
        val r = Rig(at(23)); r.allow(bank, scope = AllowScope.TODAY)
        r.advance(59 * 60_000L + 58_000L); assertEquals(at(23, 59, 58), r.wall); assertFalse(r.bl.isBlocked(bank))
        r.advance(1_000L); assertEquals(at(23, 59, 59), r.wall); assertFalse("23:59:59까지 허용", r.bl.isBlocked(bank))
        r.advance(1_000L); assertEquals(LocalDateTime.of(2026, 12, 21, 0, 0, 0).atZone(zone).toInstant().toEpochMilli(), r.wall)
        assertTrue("00:00:00에 막힘(끝 시각과 같으면 막힌 쪽)", r.bl.isBlocked(bank)); assertEquals(1, r.changed.get() - 1 + 0)
    }

    @Test fun `오늘만 - 시계를 뒤로 돌려도 허용 순간부터 상한(최대 24시간, 자정이 더 가까우면 그만큼)을 넘으면 막힌다`() {
        val r = Rig(at(23)); r.allow(bank, scope = AllowScope.TODAY)
        r.elapsed += 61 * 60_000L; r.wall = at(23, 30) // 실제로는 1시간 1분이 지났는데 시계를 되돌림
        assertTrue("wall은 아직 이전인데 elapsed 상한(1시간)을 넘었다", r.bl.isBlocked(bank))
        val r2 = Rig(at(0, 30)); r2.allow(shop, scope = AllowScope.TODAY)   // 00:30 허용: 자정까지 23.5시간
        r2.elapsed += 23 * 3_600_000L + 31 * 60_000L; r2.wall = at(1)
        assertTrue(r2.bl.isBlocked(shop))
        val r3 = Rig(at(12)); r3.allow(shop, scope = AllowScope.TODAY); r3.advance(11 * 3_600_000L); assertFalse(r3.bl.isBlocked(shop))
    }

    @Test fun `오늘만 - 시계를 앞으로 돌리면 바로 막힌다`() {
        val r = Rig(at(12)); r.allow(shop, scope = AllowScope.TODAY); r.wall = at(12) + 24 * 3_600_000L
        assertTrue(r.bl.isBlocked(shop))
    }

    @Test fun `오늘만 - 재부팅하면 끝난다`() {
        val r = Rig(at(12)); r.allow(shop, scope = AllowScope.TODAY); assertFalse(r.bl.isBlocked(shop)); r.boot = 9; assertTrue(r.bl.isBlocked(shop))
    }

    // ───────── 만료 알림·손상·재진입·동시성(A5-AC-033, 적대) ─────────
    @Test fun `만료가 일어나면 onChanged는 한 번 감사 줄은 한 묶음 - 읽기를 되풀이해도 더 불리지 않는다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(bank, shop, scope = AllowScope.TASK)
        val base = r.changed.get()
        r.ledger.taskEnded()
        repeat(20) { assertTrue(r.bl.isBlocked(bank)); assertTrue(r.bl.isBlocked(shop)) }
        assertEquals("두 앱이 함께 끝나도 알림은 한 번", 1, r.changed.get() - base)
        assertEquals(1, r.expiredBatches.size); assertEquals(setOf(bank, shop), r.expiredBatches[0].toSet())
    }

    @Test fun `기록이 손상되면 그 앱은 막힘이고 어떤 임시 허용도 유효하지 않다 - 새로 허용하면 복구`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); assertFalse(r.bl.isBlocked(shop))
        r.store.putString(TempAllowStore.K_TEMP_ALLOWED, "{not json")
        assertTrue(r.bl.isBlocked(shop)); assertTrue(r.bl.isBlocked(bank))
        r.store.map[TempAllowStore.K_TEMP_ALLOWED] = HashSet<String>() // 형식이 다른 값
        assertTrue(r.bl.isBlocked(shop))
        r.store.putString(TempAllowStore.K_TEMP_ALLOWED, """{"x":{"s":"always","gw":1,"bc":7}}""") // ALWAYS 모양은 임시 기록이 될 수 없다
        assertTrue(r.bl.isBlocked(shop))
        r.allow(shop, scope = AllowScope.TASK); assertFalse("새로 허용하면 복구", r.bl.isBlocked(shop))
    }

    @Test fun `만료 알림을 받은 쪽이 isBlocked를 다시 불러도 재귀·교착이 없다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(bank, scope = AllowScope.TASK)
        val seen = ArrayList<Boolean>()
        r.bl.onChanged = { seen += r.bl.isBlocked(bank); r.changed.incrementAndGet() }
        r.ledger.taskEnded()
        assertEquals(listOf(true), seen); assertEquals(1, r.changed.get() - 1 + 0)
    }

    @Test fun `여러 스레드가 만료 순간에 동시에 읽어도 만료 알림은 한 번 - 모두 막힘으로 본다`() {
        val r = Rig(at(23)); r.allow(bank, scope = AllowScope.TODAY)
        r.advance(60 * 60_000L)
        val base = r.changed.get()
        val pool = Executors.newFixedThreadPool(8); val go = CountDownLatch(1); val results = java.util.Collections.synchronizedList(ArrayList<Boolean>())
        repeat(8) { pool.execute { go.await(); repeat(50) { results += r.bl.isBlocked(bank) } } }
        go.countDown(); pool.shutdown(); assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(400, results.size); assertTrue(results.all { it })
        assertEquals(1, r.changed.get() - base)
    }

    @Test fun `허용·읽기·작업 끝이 뒤섞여도 예외가 없고 끝나면 모두 막힌다`() {
        val r = Rig(at(12)); r.ledger.taskStarted()
        val pool = Executors.newFixedThreadPool(4); val err = AtomicInteger(0)
        repeat(4) { i -> pool.execute { try { repeat(200) { n ->
            when ((n + i) % 4) { 0 -> r.allow(shop, scope = AllowScope.TASK); 1 -> r.bl.isBlocked(shop); 2 -> r.bl.valid(); else -> if (n % 50 == 0) r.ledger.taskEnded() else r.temp.sweep() }
        } } catch (t: Throwable) { err.incrementAndGet() } } }
        pool.shutdown(); assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS)); assertEquals(0, err.get())
        r.ledger.taskEnded(); assertTrue(r.bl.isBlocked(shop))
    }
    private fun BlockListStore.valid() = temp.valid()

    // ───────── 작업 밖에서 허용(A5-AC-043) ─────────
    @Test fun `작업 밖에서 이번 작업만으로 허용하고 2분 뒤 첫 작업이 시작되면 그 허용을 이어받는다`() {
        val r = Rig(at(12)); r.allow(bank, scope = AllowScope.TASK)
        assertFalse("허용 직후(작업 밖)에도 대기 번호 안이라 유효", r.bl.isBlocked(bank))
        r.advance(2 * 60_000L); r.ledger.taskStarted()
        assertFalse("open_app이 시작한 작업이 대기 번호를 이어받는다", r.bl.isBlocked(bank))
        r.advance(30 * 60_000L); assertFalse("이어지는 조작도 허용", r.bl.isBlocked(bank))
        r.ledger.taskEnded(); assertTrue(r.bl.isBlocked(bank))
    }

    @Test fun `허용 뒤 5분 넘게 조작이 없으면 막힘 - 늦게 시작한 작업은 이어받지 못한다`() {
        val r = Rig(at(12)); r.allow(bank, scope = AllowScope.TASK)
        r.advance(5 * 60_000L + 1); assertTrue(r.bl.isBlocked(bank)); assertEquals(1, r.expiredBatches.size)
        val r2 = Rig(at(12)); r2.allow(shop, scope = AllowScope.TASK); r2.advance(6 * 60_000L); r2.ledger.taskStarted()
        assertTrue("5분이 지난 뒤 시작한 작업은 새 번호", r2.bl.isBlocked(shop))
    }

    @Test fun `대기 중 두 번 허용하면 같은 번호를 쓰고 작업 안에서의 허용은 지금 번호에 묶인다`() {
        val r = Rig(at(12)); r.allow(bank, scope = AllowScope.TASK); r.advance(60_000L); r.allow(shop, scope = AllowScope.TASK); r.ledger.taskStarted()
        assertFalse(r.bl.isBlocked(bank)); assertFalse(r.bl.isBlocked(shop))
        r.allow("com.q.third", scope = AllowScope.TASK); r.ledger.taskEnded()
        for (p in listOf(bank, shop, "com.q.third")) assertTrue(p, r.bl.isBlocked(p))
    }

    // ───────── 영구 허용·끄기·deny_apps(A5-AC-035, 068) ─────────
    @Test fun `계속 허용하기는 생체 증표가 있어야 하고 임시 기록을 지우고 영구로 넣는다 - 금융 앱은 예외도 연다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(bank, shop, scope = AllowScope.TASK)
        assertEquals(ChangeResult.NeedBiometric, r.bl.makePermanent(shop, null))
        assertEquals(ChangeResult.Ok, r.bl.makePermanent(shop, BiometricProof.issueAfterUserVerification(System.currentTimeMillis())))
        assertEquals(ChangeResult.Ok, r.bl.makePermanent(bank, BiometricProof.issueAfterUserVerification(System.currentTimeMillis())))
        assertTrue(shop in r.bl.allowed() && bank in r.bl.financialAllowed())
        r.ledger.taskEnded(); assertFalse("영구로 바꿨으니 작업이 끝나도 허용", r.bl.isBlocked(shop)); assertFalse(r.bl.isBlocked(bank))
        assertTrue(r.expiredBatches.isEmpty())
    }

    @Test fun `끄기(disallow)는 인증 없이 바로 적용되고 임시 기록을 지운다 - 만료 알림 없이`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); assertFalse(r.bl.isBlocked(shop))
        r.bl.disallow(listOf(shop)); assertTrue(r.bl.isBlocked(shop)); assertTrue(r.bl.temp.valid().isEmpty())
        r.ledger.taskEnded(); assertTrue("이미 지워졌으니 만료 알림도 없다", r.expiredBatches.isEmpty())
    }

    @Test fun `영구 허용으로 넓히면 같은 앱의 옛 임시 기록이 지워진다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); r.bl.allowVerified(listOf(r.ref(shop)), AllowScope.ALWAYS)
        r.ledger.taskEnded(); assertFalse(r.bl.isBlocked(shop))
    }

    @Test fun `앱 목록 화면 저장 - 금융·의심 앱만 임시로 두고 나머지는 영구 허용`() {
        val r = Rig(at(12)); r.ledger.taskStarted()
        assertEquals(ChangeResult.Ok, r.bl.allow(listOf("com.q.memo", shop), BiometricProof.issueAfterUserVerification(System.currentTimeMillis()), scope = AllowScope.TASK, tempFor = listOf(shop)))
        assertTrue("com.q.memo" in r.bl.allowed()); assertTrue(shop !in r.bl.allowed())
        r.ledger.taskEnded(); assertFalse(r.bl.isBlocked("com.q.memo")); assertTrue(r.bl.isBlocked(shop))
    }

    // ───────── 요청 경로: 기본값 Q-1·기간 적용·생체 없이는 아무것도(A5-AC-030·034) ─────────
    private class ToolRig(r: Rig) {
        val presenter = FakePresenter()
        val knobs = KnobSettings(r.store) { r.wall }
        val levels = LevelStore(knobs)
        val limiter = SettingsRequestLimiter { r.wall }
        val engine = PolicyEngine(r.store, knobs, r.bl, presenter, FakeProbe(), { r.wall })
        val apps = mapOf("예시 쇼핑" to AppRef(r.let { "com.q.shop" }, "예시 쇼핑", false, false), "KB스타뱅킹" to AppRef("com.kbstar.kbbank", "KB스타뱅킹", true, false),
            "페이워치" to AppRef("com.q.paywatch", "페이워치", false, true))
        var dev: Boolean? = null
        val tool = SettingsRequestTool(engine, levels, SettingsApplier(knobs, r.bl), limiter, { dev }) { apps[it] }
        init { LevelPresets.apply(3).forEach { (k, v) -> knobs.setVerified(k, v) }; engine.beginCommand("ch1", "내 비서") }
        fun allow(vararg names: String): JSONObject {
            val ch = JSONArray().put(JSONObject().put("key", "allow_apps").put("value", JSONArray(names.toList())))
            return runSuspend { tool.run(JSONObject().put("changes", ch).put("reason", "열어 줘"), engine) }.let { if (it.ok) it.data!! else JSONObject().put("error", it.error) }
        }
    }
    private fun engineOf(r: Rig) = PolicyEngine(r.store, KnobSettings(r.store) { r.wall }, r.bl, FakePresenter(), FakeProbe(), { r.wall })

    @Test fun `Q-1 승인 창의 기본 기간 - 금융·의심 앱이 하나라도 있으면 이번 작업만, 그 밖은 계속, 앱 허용이 없으면 고르기 없음`() {
        for ((names, want) in listOf(listOf("KB스타뱅킹") to AllowScope.TASK, listOf("페이워치") to AllowScope.TASK, listOf("예시 쇼핑") to AllowScope.ALWAYS, listOf("예시 쇼핑", "KB스타뱅킹") to AllowScope.TASK)) {
            val r = Rig(at(12)); r.bl.disallow(listOf(shop)); val t = ToolRig(r)
            t.presenter.outcome = ApprovalOutcome.DENIED; t.allow(*names.toTypedArray())
            assertEquals(names.toString(), want, t.presenter.lastSettings!!.allowDefault)
        }
        val r = Rig(at(12)); val t = ToolRig(r); t.presenter.outcome = ApprovalOutcome.APPROVED
        val ch = JSONArray().put(JSONObject().put("key", "K7").put("value", "off"))
        runSuspend { t.tool.run(JSONObject().put("changes", ch), t.engine) }
        assertNull(t.presenter.lastSettings!!.allowDefault)
    }

    @Test fun `AC-034 사람이 고른 기간이 applied의 until로 나가고 영구 목록에는 들어가지 않는다 - 값이 비면 가장 좁은 task(리뷰 M-1)`() {
        for ((pick, until) in listOf(AllowScope.TASK to "task", AllowScope.TODAY to "today", null to "task", AllowScope.ALWAYS to "always")) {
            val r = Rig(at(12)); r.ledger.taskStarted(); val t = ToolRig(r); t.presenter.outcome = ApprovalOutcome.APPROVED; t.presenter.allowScope = pick
            val res = t.allow("KB스타뱅킹")
            assertEquals(pick.toString(), "biometric", res.getString("approval"))
            val line = res.getJSONArray("applied").getJSONObject(0)
            assertEquals("allow_apps", line.getString("key")); assertEquals(until, line.getString("until")); assertEquals(1, line.getInt("added"))
            assertFalse("허용된 동안 열린다", r.bl.isBlocked("com.kbstar.kbbank"))
            assertEquals("임시 허용은 영구 금융 예외에 들어가지 않는다", until == "always", "com.kbstar.kbbank" in r.bl.financialAllowed())
        }
    }

    @Test fun `M-1 금융 앱 허용에서 기간 값이 null이면 계속이 아니라 이번 작업만이다 - 영구 허용으로 새지 않는다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); val t = ToolRig(r); t.presenter.outcome = ApprovalOutcome.APPROVED; t.presenter.allowScope = null
        val res = t.allow("KB스타뱅킹")
        assertEquals("task", res.getJSONArray("applied").getJSONObject(0).getString("until"))
        assertTrue("com.kbstar.kbbank" !in r.bl.financialAllowed())
    }

    @Test fun `생체 창을 통과하지 않으면(거절·시간 초과) 어떤 기간도 적용되지 않는다`() {
        for (o in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT)) {
            val r = Rig(at(12)); val t = ToolRig(r); t.presenter.outcome = o; t.presenter.allowScope = AllowScope.ALWAYS
            val res = t.allow("KB스타뱅킹")
            assertTrue(res.toString(), res.has("error")); assertTrue(r.bl.isBlocked("com.kbstar.kbbank")); assertTrue("com.kbstar.kbbank" !in r.bl.financialAllowed()); assertTrue(r.bl.temp.valid().isEmpty())
        }
        // 창이 닫힌 뒤에 남은 선택이 다음 요청으로 새지 않는다
        val r = Rig(at(12)); val t = ToolRig(r); t.presenter.outcome = ApprovalOutcome.DENIED; t.presenter.allowScope = AllowScope.ALWAYS; t.allow("KB스타뱅킹")
        assertNull("거절된 창의 선택은 비워진다", t.engine.lastAllowScope)
        t.presenter.outcome = ApprovalOutcome.APPROVED; r.advance(11 * 60_000L) // 거절 뒤 재요청 대기(10분)가 지난 뒤
        val again = t.allow("KB스타뱅킹")
        assertEquals("선택이 없으면 가장 좁은 이번 작업만(task) - 리뷰 M-1. 생체 창은 다시 떴다", "task", again.getJSONArray("applied").getJSONObject(0).getString("until"))
    }

    @Test fun `Claude의 요청에는 기간이 없다 - 인자로 기간·until을 넣을 길이 없다`() {
        val r = Rig(at(12)); val t = ToolRig(r)
        for (extra in listOf("scope", "until", "duration", "for")) {
            val ch = JSONArray().put(JSONObject().put("key", "allow_apps").put("value", JSONArray().put("KB스타뱅킹")).put(extra, "task"))
            val res = runSuspend { t.tool.run(JSONObject().put("changes", ch), t.engine) }
            assertFalse(extra, res.ok); assertEquals(ErrorCodes.INVALID_ARGS, res.error)
        }
        assertEquals(0, t.presenter.shown)
    }

    @Test fun `deny_apps 요청도 임시 기록을 지운다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); val t = ToolRig(r)
        val ch = JSONArray().put(JSONObject().put("key", "deny_apps").put("value", JSONArray().put("예시 쇼핑")))
        val res = runSuspend { t.tool.run(JSONObject().put("changes", ch), t.engine) }
        assertTrue(res.toString(), res.ok); assertEquals("none", res.data!!.getString("approval"))
        assertTrue(r.bl.isBlocked(shop)); assertTrue(r.bl.temp.valid().isEmpty())
    }

    // ───────── 개발자 옵션 경고(A5-AC-026 모델·027 결과) ─────────
    @Test fun `금융·의심 앱 허용 창에는 개발자 옵션이 켜졌을 때만 경고 줄이 있고 일반 앱은 없다`() {
        fun warns(names: List<String>, dev: Boolean?): Boolean {
            val r = Rig(at(12)); r.bl.disallow(listOf(shop)); val t = ToolRig(r); t.dev = dev; t.presenter.outcome = ApprovalOutcome.DENIED
            t.allow(*names.toTypedArray())
            val sheet: SettingsSheet = t.presenter.lastSettings!!
            return sheet.bigWarnings.any { it.toString().contains("safety_settings_warn_devopts") || it.resolve(io.github.yesman9692.errandy.safety.text.TestTexts.ko).contains("개발자 옵션") }
        }
        assertTrue(warns(listOf("KB스타뱅킹"), true)); assertTrue(warns(listOf("페이워치"), true))
        assertFalse("꺼짐", warns(listOf("KB스타뱅킹"), false)); assertFalse("모름", warns(listOf("KB스타뱅킹"), null)); assertFalse("일반 앱", warns(listOf("예시 쇼핑"), true))
    }

    @Test fun `allow_apps 결과의 warning은 금융·의심 앱을 허용했고 켜짐일 때만`() {
        fun warning(name: String, dev: Boolean?): String? {
            val r = Rig(at(12)); r.bl.disallow(listOf(shop)); val t = ToolRig(r); t.dev = dev; t.presenter.outcome = ApprovalOutcome.APPROVED
            return t.allow(name).optString("warning").takeIf { it.isNotEmpty() }
        }
        assertEquals("developer_options_on", warning("KB스타뱅킹", true)); assertEquals("developer_options_on", warning("페이워치", true))
        assertNull(warning("KB스타뱅킹", false)); assertNull(warning("KB스타뱅킹", null)); assertNull(warning("예시 쇼핑", true))
    }

    // ───────── 알림 보관함(A5-AC-036) ─────────
    @Test fun `AC-036 임시 허용이 끝난 앱의 허용 중에 저장된 알림은 phone_notifications 결과에서 사라진다`() {
        val r = Rig(at(12)); r.ledger.taskStarted(); r.allow(shop, scope = AllowScope.TASK); val e = engineOf(r)
        val store = NotificationStore { r.wall }
        store.add(JSONObject().put("id", "n1").put("package", shop).put("app", "예시 쇼핑").put("title", "안녕").put("text", "본문").put("time", r.wall))
        val tool = StoredNotificationsTool({ store })
        fun count(): Int = runSuspend { tool.run(JSONObject(), e) }.data!!.getInt("count")
        assertEquals("허용 중에는 보인다", 1, count())
        r.ledger.taskEnded()
        assertEquals("끝난 뒤에는 읽을 때 다시 걸러진다", 0, count())
    }

    // ───────── 구조(소스 수준) ─────────
    @Test fun `작업 번호는 WorkSession의 active가 켜지고 꺼질 때와 엔진의 finish·정지가 갱신하고 새 번호는 무작위 태그를 쓴다`() {
        val ws = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/WorkSession.kt").readText()
        assertTrue(ws.contains("taskLedger()?.taskStarted()") && ws.contains("taskLedger()?.taskEnded()") && ws.contains("private set(v)"))
        val eng = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/policy/PolicyEngine.kt").readText()
        assertTrue(eng.contains("tasks.taskEnded()"))
        val code = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/policy/TempAllow.kt").readText()
        assertTrue("무작위 태그", code.contains("UUID.randomUUID()"))
        // 영구 허용 목록 화면 저장 키는 임시와 따로
        assertEquals("al.temp_allowed", TempAllowStore.K_TEMP_ALLOWED)
    }
}
