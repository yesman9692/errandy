package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.Golden
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import io.github.yesman9692.errandy.safety.core.PublicTools
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P1 계약 구현 시험: [SafetyCoreImpl](V-FR-012·014·034, V-AC-051), 작업 기록(V-FR-040·044, V-AC-060), 결과 변환(기준 예시 꼴).
 */
class P1CoreTest {
    private val eats = "com.coupang.eats"
    private fun p(id: String, scopes: Set<Scope> = Scope.values().toSet()) = Principal(ClientId(id), "기기 $id", ClientKind.BEARER, scopes)
    private val A = p("clientA")
    private val B = p("clientB")

    private class Rig(val e: Env = Env(), val file: File = File.createTempFile("activity", ".log").also { it.delete() }) {
        val log = FileActivityLog(file, clock = { e.now })
        val core = SafetyCoreImpl(e.engine, e.disp, LevelStore(e.knobs), log, { e.now })
        fun call(pr: Principal, cmd: String, args: JSONObject = JSONObject()): CoreResult = runSuspend { core.call(CoreCall(pr, cmd, args.toString())) }
    }

    private fun planArgs() = JSONObject().put("title", "주문").put("steps", JSONArray(listOf("주문하기"))).put("apps", JSONArray(listOf("쿠팡이츠")))
        .put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 30_000).put("currency", "KRW"))

    private fun rigWithPlanTools(): Rig {
        val r = Rig()
        r.e.add(PlanTool(r.e.engine, { if (it == "쿠팡이츠") AppRes.Found(eats, "쿠팡이츠") else AppRes.NotFound }) { r.e.now })
        r.e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "결제 단추", kind = OutKind.PAY, value = krw(12_000)))
        r.e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        return r
    }

    // ---------- V-FR-014 / V-AC-051: 작업 승인은 주체에 묶인다 ----------
    @Test fun planGrantedToAIsNotUsableByB() {
        val r = rigWithPlanTools()
        val g = r.call(A, InternalCommands.PLAN, planArgs())
        assertTrue(g.toString(), g is CoreResult.Ok && JSONObject(g.json).getBoolean("granted"))
        val shownAfterPlan = r.e.presenter.shown
        // B가 같은 결제를 하면 계획으로 안 풀리고 개별 승인(범위 밖 사유: 다른 세션)
        assertTrue(r.call(B, InternalCommands.TAP) is CoreResult.Ok)
        assertEquals(shownAfterPlan + 1, r.e.presenter.shown)
        assertTrue(r.e.presenter.lastPrompt, r.e.presenter.lastPrompt.contains("계획을 승인한 세션이 아님"))
        // A는 창 없이
        val a = r.call(A, InternalCommands.TAP)
        // A의 결제도 지문이다(SA-FR-113). 다른 점은 "다른 세션" 사유가 없다는 것
        assertTrue(a is CoreResult.Ok); assertEquals(shownAfterPlan + 2, r.e.presenter.shown); assertFalse(r.e.presenter.lastPrompt.contains("계획을 승인한 세션이 아님"))
    }

    @Test fun argumentChannelIsIgnored() {
        val r = rigWithPlanTools()
        r.call(A, InternalCommands.PLAN, planArgs())
        val before = r.e.presenter.shown
        // B가 인자로 A의 창구 식별자를 흉내 내도 소용없다
        r.call(B, InternalCommands.TAP, JSONObject().put("ch", "clientA"))
        assertEquals(before + 1, r.e.presenter.shown)
    }

    // ---------- V-FR-012 / V-FR-034: 끊기·서버 끄기로 즉시 소멸 ----------
    @Test fun revokingAEndsOnlyAsPlanAndServerStopEndsAll() {
        val r = rigWithPlanTools()
        r.call(A, InternalCommands.PLAN, planArgs())
        r.core.onClientRevoked(B.clientId); assertTrue("다른 기기를 끊어도 그대로", r.e.engine.hasPlan())
        r.core.onClientRevoked(A.clientId); assertFalse(r.e.engine.hasPlan())
        r.call(A, InternalCommands.PLAN, planArgs()); assertTrue(r.e.engine.hasPlan())
        r.core.onServerStopped(); assertFalse(r.e.engine.hasPlan())
    }

    // ---------- 계약: 모르는 명령·status·운영 모드 ----------
    @Test fun unknownCommandStatusAndMode() {
        val r = Rig()
        assertEquals(ErrorCodes.UNKNOWN_COMMAND, (r.call(A, "status") as CoreResult.Err).code) // status는 명령이 아니다(SafetyCore.status로만)
        assertEquals(ErrorCodes.BAD_ARGS, (runSuspend { r.core.call(CoreCall(A, InternalCommands.READ_SCREEN, "[1]")) } as CoreResult.Err).code)
        r.e.engine.stopNow()
        val s = JSONObject(r.core.status(A))
        assertTrue("정지 중에도 답한다", s.getBoolean("stopped"))
        for (k in listOf("paused", "blocklist_confirmed", "locked", "approval_pending", "knobs", "mode", "level")) assertTrue(k, s.has(k))
        assertEquals(OperatingMode.FULL, r.core.operatingMode())
        r.e.store.putString("knob.k30", "read_only"); assertEquals(OperatingMode.READ_ONLY, r.core.operatingMode())
        assertEquals("read_only", JSONObject(r.core.status(A)).getString("mode"))
    }

    // ---------- 결과 변환(기준 예시 꼴) ----------
    @Test fun screenshotFrameBecomesImageBlobAndDirectErrorIsSplit() {
        val jpeg = Golden.fakeJpeg()
        val frame = JSONObject().put("ok", true).put("result", JSONObject().put("data_b64", java.util.Base64.getEncoder().encodeToString(jpeg))
            .put("width", 1080).put("height", 2340).put("masked", false))
        val ok = SafetyCoreImpl.toCoreResult(InternalCommands.SCREENSHOT, frame) as CoreResult.Ok
        assertArrayEquals(jpeg, ok.image!!.jpeg); assertEquals(1080, ok.image!!.width)
        assertFalse("바이트는 JSON에 남지 않는다", JSONObject(ok.json).has("data_b64")); assertEquals(false, JSONObject(ok.json).getBoolean("masked"))
        // 옛 직행 도구의 "코드: 설명" → code/detail (기준 예시 alarm_set/err_invalid_args_hour)
        val g = Golden.load("alarm_set", "err_invalid_args_hour").result as CoreResult.Err
        val err = SafetyCoreImpl.toCoreResult(InternalCommands.ALARM_SET, JSONObject().put("ok", false).put("error", "invalid_args: hour must be in 0..23")) as CoreResult.Err
        assertEquals(g.code, err.code); assertEquals(g.detail, err.detail)
        // 알 수 없는 코드는 내보내지 않는다
        assertEquals(ErrorCodes.INTERNAL_ERROR, (SafetyCoreImpl.toCoreResult("tap", JSONObject().put("ok", false).put("error", "weird")) as CoreResult.Err).code)
        // 고정 문장 detail(화면 도구)은 그대로
        val pr = SafetyCoreImpl.toCoreResult("tap", JSONObject().put("ok", false).put("error", ErrorCodes.DENIED_BY_POLICY).put("detail", io.github.yesman9692.errandy.contracts.DenyCauses.detail(io.github.yesman9692.errandy.contracts.DenyCauses.PROTECTED_SCREEN))) as CoreResult.Err
        assertEquals(Golden.load("_common", "err_denied_by_policy_protected_screen").result, pr)
    }

    @Test fun publicToolNamesCoverAllInternalCommands() {
        for (c in InternalCommands.ALL) assertTrue(c, PublicTools.of(c).startsWith("phone_"))
        assertEquals("phone_swipe", PublicTools.of(InternalCommands.GESTURE, JSONObject().put("kind", "swipe")))
        assertEquals("phone_tap", PublicTools.of(InternalCommands.GESTURE, JSONObject().put("kind", "tap")))
    }

    // ---------- V-FR-040 / V-FR-044 / V-AC-060: 작업 기록 ----------
    @Test fun activityLogHasOnlyToolOutcomeKindAmountAndIsChained() {
        val r = rigWithPlanTools()
        r.call(A, InternalCommands.PLAN, planArgs())
        r.call(A, InternalCommands.TAP, JSONObject().put("text", "결제하기 — 비밀 메모 010-1234"))
        val rec = r.log.recent(10)
        assertEquals("최근 순", "phone_tap", rec[0].action)
        assertEquals("ok", rec[0].outcome); assertEquals("pay", rec[0].outKind); assertEquals(krw(12_000L), rec[0].money)
        assertEquals("기기 clientA", rec[0].clientName)
        assertEquals("phone_plan", rec[1].action)
        val raw = r.file.readText()
        assertFalse("인자 글(받는 사람·화면 글)은 남지 않는다", raw.contains("비밀") || raw.contains("010-1234"))
        assertTrue(r.log.verifyChain())
    }

    @Test fun activityLogPrunesAndDetectsTampering() {
        val f = File.createTempFile("act", ".log"); f.delete()
        var now = 1_000_000_000L
        val log = FileActivityLog(f, keep = 5, maxAgeMs = 1000L) { now }
        repeat(8) { log.append(io.github.yesman9692.errandy.contracts.ActivityEntry(now, "c", "phone_screen", "ok", null, null)) }
        assertTrue("정리는 가끔(한도의 1.25배를 넘을 때) — 검수 M-2", log.recent(100).size in 5..6); assertTrue(log.verifyChain())
        now += 2000L
        log.append(io.github.yesman9692.errandy.contracts.ActivityEntry(now, "c", "phone_tap", "ok", "send", null))
        assertEquals("30일(여기서는 1초)이 지난 줄은 지운다", 1, log.recent(100).size)
        f.writeText(f.readText().replace("phone_tap", "phone_tAp"))
        assertFalse("고친 줄은 사슬 검사에 걸린다", log.verifyChain())
        assertNull(log.recent(1).first().money)
    }
}
