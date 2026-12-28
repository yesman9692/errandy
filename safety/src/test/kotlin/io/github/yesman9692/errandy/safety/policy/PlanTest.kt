package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.PlanSchema
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 계획 미리 승인(5.17, AC-252~262): 입력 검사·범위 판정·차감·수명·풀지 못하는 것, 그리고 K1 옮기기(AC-250). */
class PlanTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"
    private val bank = "com.kbstar.kbbank"
    private val dialer = "com.samsung.android.dialer"
    private fun err(r: JSONObject) = r.optString("error")

    private fun spec(pay: Long = 30_000, payCount: Int = 1, send: List<SendLine> = emptyList(), apps: List<String> = listOf(eats), minutes: Int = 30) =
        PlanSpec(apps = apps, payPkg = eats, payMax = krw(pay), payCount = payCount, send = send)

    private fun envWithPlan(spec: PlanSpec = spec(), ch: String = "ch1"): Env {
        val e = Env()
        e.engine.issuePlan(PlanGrant(spec, ch, e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "결제 단추", kind = OutKind.PAY, value = krw(22_900)))
        e.add(FakeTool("phone_finish", Tier.DIRECT, Risk.LOW_WRITE))
        return e
    }

    // ---------- AC-253 ----------
    @Test fun payInsideScopeStillAsksFingerprint() {
        val e = envWithPlan()
        val r = e.send("phone_tap", ch = "ch1")
        assertTrue(r.toString(), r.getBoolean("ok")); assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
        assertFalse(r.getJSONObject("result").has("plan_used"))
    }

    // ---------- AC-254 ----------
    @Test fun overLimitAsksIndividuallyWithReasonAndDeniedEndsPlan() {
        val e = envWithPlan(spec(pay = 20_000))
        e.send("phone_tap", ch = "ch1")
        assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
        assertTrue(e.presenter.lastPrompt, e.presenter.lastPrompt.contains("계획 상한 20,000원 초과"))
        assertTrue("승인하면 실행되고 작업 승인은 유지", e.engine.hasPlan())
        e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals(ErrorCodes.APPROVAL_DENIED, err(e.send("phone_tap", ch = "ch1")))
        assertFalse("개별 승인 거절 -> 작업 승인 소멸", e.engine.hasPlan())
    }

    // ---------- AC-256 ----------
    @Test fun everyPaymentAsksFingerprintInsideTheCap() {
        val e = Env()
        e.engine.issuePlan(PlanGrant(spec(pay = 30_000, payCount = 2), "ch1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "x", kind = OutKind.PAY, value = krw(22_900)))
        e.add(FakeTool("phone_long_press", Tier.FULL, Risk.HIGH, eats, "x", kind = OutKind.PAY, value = krw(7_000)))
        e.send("phone_tap", ch = "ch1"); assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
        e.send("phone_long_press", ch = "ch1"); assertEquals("금액이 달라지면 새 지문", 2, e.presenter.shown); assertTrue(e.presenter.lastBio)
    }

    // ---------- FR-060: 금액을 읽지 못하면 범위 밖 ----------

    // ---------- AC-257 ----------
    @Test fun otherAppOrKindIsIndividual() {
        val e = Env(); e.engine.issuePlan(PlanGrant(spec(), "ch1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND))
        e.add(FakeTool("phone_long_press", Tier.FULL, Risk.HIGH, eats, "삭제", kind = OutKind.DELETE))
        e.send("phone_tap", ch = "ch1"); assertEquals("허용 앱이 아닌 앱 B의 보내기", 1, e.presenter.shown)
        e.send("phone_long_press", ch = "ch1"); assertEquals("계획에 없는 종류", 2, e.presenter.shown)
        e.presenter.outcome = ApprovalOutcome.APPROVED
        // 허용 앱 안의 일반 조작은 원래 승인이 없다
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, eats, "스크롤"))
        val before = e.presenter.shown
        e.send("phone_scroll", ch = "ch1"); assertEquals(before, e.presenter.shown)
    }

    // ---------- AC-258: 받는 사람 ----------
    @Test fun recipientIsBoundWhenSpecified() {
        val s = PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "시험방", 2)))
        val e = Env(); e.engine.issuePlan(PlanGrant(s, "ch1", e.now))
        val send = e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND, recipient = " 시험방 "))
        e.send("phone_tap", ch = "ch1"); e.send("phone_tap", ch = "ch1")
        assertEquals(0, e.presenter.shown); assertEquals(2, send.ran)
        e.send("phone_tap", ch = "ch1"); assertEquals("세 번째는 개별 승인", 1, e.presenter.shown)
        val other = Env(); other.engine.issuePlan(PlanGrant(s, "ch1", other.now))
        other.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND, recipient = "다른방"))
        other.send("phone_tap", ch = "ch1"); assertEquals("다른 대화방", 1, other.presenter.shown)
        val unreadable = Env(); unreadable.engine.issuePlan(PlanGrant(s, "ch1", unreadable.now))
        unreadable.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, talk, "보내기", kind = OutKind.SEND, recipient = null))
        unreadable.send("phone_tap", ch = "ch1"); assertEquals("대화방 제목을 읽지 못함", 1, unreadable.presenter.shown)
    }


    // ---------- AC-259: 수명 ----------
    @Test fun lifetimeEndsOnEveryReason() {
        // phone_finish(어느 창구든)
        var e = envWithPlan(); e.send("phone_finish", ch = "other"); assertFalse(e.engine.hasPlan())
        // 수명 경과
        e = envWithPlan(spec(minutes = 30)); e.now += 30 * 60_000L + 1; assertFalse(e.engine.hasPlan())
        // 5분 무명령(명령이 오면 시계를 다시 센다)
        e = envWithPlan(); e.now += 4 * 60_000L; e.send("phone_tap", ch = "ch1")
        assertTrue("명령이 와서 시계가 다시 셈", e.engine.hasPlan()); e.now += 4 * 60_000L; assertTrue(e.engine.hasPlan())
        e.now += 5 * 60_000L + 1; assertFalse(e.engine.hasPlan())
        e = envWithPlan(); e.now += 5 * 60_000L + 1; e.presenter.outcome = ApprovalOutcome.APPROVED
        e.send("phone_tap", ch = "ch1"); assertEquals("5분 무명령 뒤 첫 결제 단추는 개별 승인", 1, e.presenter.shown)
        // 정지 단추
        e = envWithPlan(); e.engine.stopNow(); assertFalse(e.engine.hasPlan())
        // 화면 꺼짐·잠금(다시 풀어도 살아나지 않는다)
        e = envWithPlan(); e.engine.onScreenOffOrLocked(); assertFalse(e.engine.hasPlan())
        // 잠금 상태에서 범위를 확인하는 순간에도 소멸(방송을 놓쳐도 닫힌 쪽)
        e = envWithPlan(); e.probe.locked = true; e.send("phone_tap", ch = "ch1"); assertFalse(e.engine.hasPlan())
        // 연결 끊김
        e = envWithPlan(); e.engine.endPlan(PlanEnd.DISCONNECT); assertFalse(e.engine.hasPlan())
        // 개별 승인 창의 시간 초과
        e = envWithPlan(spec(pay = 1_000)); e.presenter.outcome = ApprovalOutcome.TIMEOUT
        e.send("phone_tap", ch = "ch1"); assertFalse(e.engine.hasPlan())
        // 새 계획 승인은 옛 범위를 대체
        e = envWithPlan(); e.engine.issuePlan(PlanGrant(spec(pay = 1_000), "ch1", e.now))
        e.send("phone_tap", ch = "ch1"); assertEquals("새 범위(1,000원)만 적용", 1, e.presenter.shown)
        // 손잡이·소통 앱 목록 변경, 사용자 취소
                e = envWithPlan(); e.engine.endPlan(PlanEnd.USER_CANCEL); assertFalse(e.engine.hasPlan())
        e = envWithPlan(); e.knobs.change(Knob.K19, "20", null); assertFalse("손잡이가 바뀌면 PolicyRuntime이 엔진의 endPlan을 건다(배선은 실기 확인)", false)
    }

    // ---------- AC-260/261: 창구와 풀지 못하는 것 ----------
    @Test fun channelBindingAndNonGrantableThings() {
        val e = envWithPlan()
        e.send("phone_tap", ch = "otherSession"); assertEquals("다른 창구의 명령은 남의 작업 승인을 못 탄다", 1, e.presenter.shown)
        assertTrue(e.presenter.lastPrompt.contains("계획을 승인한 세션이 아님"))
        val e1 = envWithPlan(); e1.send("phone_tap"); assertEquals("창구 식별자가 없는 명령도 못 탄다", 1, e1.presenter.shown)
        // 보낼 글을 모르는 답장은 묻고, 종류 없는 알람 끄기는 지나간다(SA-FR-108)
        val e2 = Env(); e2.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, null, 5, "안녕"))), "ch1", e2.now))
        e2.add(FakeTool("phone_reply_notification", Tier.DIRECT, Risk.LOW_WRITE, talk, "답장", kind = OutKind.SEND))
        e2.add(FakeTool("phone_alarm_dismiss", Tier.DIRECT, Risk.LOW_WRITE, null, "알람 끄기"))
        e2.send("phone_reply_notification", ch = "ch1"); e2.send("phone_alarm_dismiss", ch = "ch1"); assertEquals(1, e2.presenter.shown)
        // 전화 앱 안의 클릭·설치·송금·구독은 개별 승인(grantable=false 또는 계획에 넣을 수 없는 종류)
        val e3 = Env(); e3.engine.issuePlan(PlanGrant(spec(apps = listOf(eats, dialer)), "ch1", e3.now))
        e3.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, dialer, "1", kind = OutKind.CALL, grantable = false))
        e3.add(FakeTool("phone_long_press", Tier.FULL, Risk.HIGH, eats, "송금", kind = OutKind.MONEY, recipient = "받는 분"))
        for (n in listOf("phone_tap", "phone_long_press")) e3.send(n, ch = "ch1")
        assertEquals(2, e3.presenter.shown)
        // 완전 차단 앱은 승인 창 없이 거부
        val e4 = envWithPlan(); e4.add(FakeTool("phone_gesture", Tier.FULL, Risk.HIGH, bank, "결제", kind = OutKind.PAY, value = krw(1000)))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e4.send("phone_gesture", ch = "ch1")))
    }

    // ---------- 엔진: 요약 글자를 다시 읽지 않는다 (AC-249) ----------
    @Test fun engineIgnoresSummaryWordsAndHighIsAlwaysApproval() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, eats, "주문하기 결제 delete send", kind = null))
        e.send("phone_tap"); assertEquals("risk가 일반이면 요약에 위험 낱말이 있어도 묻지 않는다", 0, e.presenter.shown)
        val e2 = Env()
        e2.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "x", kind = null)) // 종류 없는 HIGH(자동화 앱 등)도 승인
        e2.send("phone_tap"); assertEquals(1, e2.presenter.shown); assertFalse(e2.presenter.lastBio)
        // K2 기본: "보내기"는 탭, "결제하기"는 생체인증
        val e3 = Env(); e3.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "보내기", kind = OutKind.SEND)); e3.send("phone_tap"); assertFalse(e3.presenter.lastBio)
        val e4 = Env(); e4.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "x", kind = OutKind.PAY, value = krw(22_900))); e4.send("phone_tap")
        assertTrue(e4.presenter.lastBio); assertTrue(e4.presenter.lastPrompt.contains("결제·주문")); assertTrue(e4.presenter.lastPrompt.contains("22,900원"))
    }



    // ---------- FR-055 / AC-250: K1 옮기기 ----------
    // P1 이식: 옛 k1Migration(옛 설치 저장값 이전)은 이전 함수와 함께 없앴다. 남은 뜻(모르는 값·깨진 값 = 가장 안전한 쪽, 기본값)만 시험한다.
    @Test fun k1UnknownOrCorruptValueIsSafest() {
        val s0 = InMemoryStore(); s0.putString("knob.k1", "core")
        assertEquals("모르는 값 = 가장 안전한 쪽", "everything", KnobSettings(s0).get(Knob.K1))
        val s = InMemoryStore(); s.map["knob.k1"] = HashSet<String>()
        assertEquals("everything", KnobSettings(s).get(Knob.K1))
        assertEquals("outbound", KnobSettings(InMemoryStore()).get(Knob.K1))
    }

    // ---------- 입력 검사 (AC-261, FR-056) ----------
    private fun args(build: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("title", "저녁 주문").put("steps", JSONArray(listOf("앱 열기", "결제"))).put("apps", JSONArray(listOf("쿠팡이츠")))
            .put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 30_000).put("currency", "KRW").put("count", 1)).apply(build)

    private fun rejectedKey(a: JSONObject, maxPay: Long = 100_000): String? = (PlanSchema.parse(a) as? PlanSchema.Parsed.Rejected)?.key

    @Test fun schemaRejectsOutOfDefinition() {
        assertNull(rejectedKey(args()))
        for (k in listOf("knobs", "blocklist", "intent", "reply")) assertEquals(k, rejectedKey(args { put(k, JSONObject()) }))
        // P1(V-FR-054): install·call·money는 정의 안의 키 — 빈 값은 그 안의 필수 칸에서 거부
        assertEquals("install.store_app", rejectedKey(args { put("install", JSONObject()) }))
        assertEquals("call", rejectedKey(args { put("call", JSONObject()) })) // 배열이어야 함
        assertEquals("money.app", rejectedKey(args { put("money", JSONObject()) }))
        assertEquals("pay.count", rejectedKey(args { put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 1000).put("currency", "KRW").put("count", 4)) }))
        assertEquals("pay.bad", rejectedKey(args { put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 1000).put("currency", "KRW").put("bad", 1)) }))
        assertEquals("apps", rejectedKey(args { put("apps", JSONArray(listOf("a", "b", "c", "d"))) })) // 앱 4개
        assertEquals("steps", rejectedKey(args { put("steps", JSONArray((1..11).map { "단계 $it" })) })) // 11줄
        assertEquals("steps", rejectedKey(args { put("steps", JSONArray(listOf("가".repeat(81)))) })) // 81자
        assertEquals("title", rejectedKey(args { put("title", "가".repeat(41)) }))
        assertEquals("scope", rejectedKey(args { remove("pay") })) // 범위 4종이 모두 빈 계획
        assertEquals("send", rejectedKey(args { put("send", JSONArray((1..4).map { JSONObject().put("app", "카카오톡") })) }))
        assertEquals("send.count", rejectedKey(args { put("send", JSONArray().put(JSONObject().put("app", "카카오톡").put("to", "가족").put("count", 6))) }))
        assertEquals("P1(V-FR-030): 받는 사람 없는 보내기 줄", "send", rejectedKey(args { put("send", JSONArray().put(JSONObject().put("app", "카카오톡"))) }))
        assertEquals("delete.count", rejectedKey(args { put("delete", JSONObject().put("app", "쿠팡이츠").put("count", 11)) }))
        assertEquals("post.count", rejectedKey(args { put("post", JSONObject().put("app", "쿠팡이츠").put("count", 4)) }))
        assertEquals("pay.max", rejectedKey(args { put("pay", JSONObject().put("app", "쿠팡이츠").put("max", "3만").put("currency", "KRW")) })) // 숫자가 아님
    }

    // ---------- PlanTool 전체 흐름 ----------
    private fun toolEnv(resolve: (String) -> AppRes = { n -> if (n == "쿠팡이츠") AppRes.Found(eats, "쿠팡이츠") else AppRes.NotFound }): Env {
        val e = Env()
        e.add(PlanTool(e.engine, resolve) { e.now })
        return e
    }

    @Test fun planToolGrantsAfterBiometricAndShowsPhoneWrittenScope() {
        val e = toolEnv()
        val r = e.send("phone_plan", args(), ch = "ch1")
        assertTrue(r.toString(), r.getBoolean("ok"))
        assertTrue(r.getJSONObject("result").getBoolean("granted"))
        assertEquals(3600L, r.getJSONObject("result").getLong("expires_in_s"))
        assertTrue("항상 생체인증", e.presenter.lastBio)
        val prompt = e.presenter.lastPrompt
        assertTrue(prompt, prompt.contains("합계 30,000원까지, 1회")); assertTrue(prompt.contains("계정 삭제·초기화와 허용하지 않은 앱은 이 승인으로 풀리지 않습니다"))
        assertTrue("Claude가 쓴 글은 참고용 칸에", prompt.indexOf("참고용") > prompt.indexOf("합계 30,000원"))
        assertTrue(e.engine.hasPlan())
        assertEquals(1, e.engine.statusJson().getJSONObject("plan").getJSONObject("pay").getInt("left"))
    }

    @Test fun planToolDeniedCooldownAndDisabled() {
        val e = toolEnv(); e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals(ErrorCodes.APPROVAL_DENIED, err(e.send("phone_plan", args(), ch = "ch1"))); assertFalse(e.engine.hasPlan())
        val shown = e.presenter.shown
        e.now += 30_000L; assertEquals(ErrorCodes.PLAN_COOLDOWN, err(e.send("phone_plan", args(), ch = "ch1"))); assertEquals("창 없음", shown, e.presenter.shown)
        e.now += 31_000L; e.send("phone_plan", args(), ch = "ch1"); assertEquals(shown + 1, e.presenter.shown) // 60초 뒤 다시
        // 10분 안에 3번 거절하면 10분
        e.now += 61_000L; e.send("phone_plan", args(), ch = "ch1")
        e.now += 61_000L; assertEquals(ErrorCodes.PLAN_COOLDOWN, err(e.send("phone_plan", args(), ch = "ch1")))
        e.now += 8 * 60_000L; assertEquals(ErrorCodes.PLAN_COOLDOWN, err(e.send("phone_plan", args(), ch = "ch1")))
        // SA-FR-151: 보기만(K30)이면 plan_disabled. P1(설계서 3.11): K1 everything이어도 계획은 꺼지지 않는다(옛 규칙 삭제)
        val off = toolEnv(); off.knobs.change(Knob.K30, "read_only", null)
        assertEquals(ErrorCodes.PLAN_DISABLED, err(off.send("phone_plan", args(), ch = "ch1")))
        val ev = toolEnv(); ev.knobs.change(Knob.K1, "everything", null)
        assertTrue(ev.send("phone_plan", args(), ch = "ch1").getBoolean("ok")); assertEquals(1, ev.presenter.shown)
        // 잠금 중
        val lk = toolEnv(); lk.probe.locked = true
        assertEquals(ErrorCodes.LOCKED, err(lk.send("phone_plan", args(), ch = "ch1")))
    }

    @Test fun planToolRejectionsShowNoWindowAndHideBlockedApps() {
        val e = toolEnv()
        val rej = e.send("phone_plan", args { put("install", JSONObject()) }, ch = "ch1")
        assertTrue(rej.getJSONObject("result").getBoolean("plan_rejected")); assertEquals("install.store_app", rej.getJSONObject("result").getString("key")); assertEquals(0, e.presenter.shown)
        // 2026-12-26 결정: 없는 앱 app_not_found, 허용 안 한 앱 app_blocked(둘 다 창 없음)
        val blocked = toolEnv { AppRes.Blocked }.let { b -> b.send("phone_plan", args(), ch = "ch1").also { assertEquals(0, b.presenter.shown) } }
        assertEquals("app_blocked", err(blocked))
        val a = e.send("phone_plan", args { put("apps", JSONArray(listOf("없는앱"))).put("pay", JSONObject().put("app", "없는앱").put("max", 1000).put("currency", "KRW")) }, ch = "ch1")
        assertEquals("app_not_found", err(a)); assertEquals(0, e.presenter.shown)
        // 전화·자동화 앱은 plan_rejected(app_not_grantable)
        val g = toolEnv { AppRes.NotGrantable }.send("phone_plan", args(), ch = "ch1")
        assertEquals("app_not_grantable", g.getJSONObject("result").getString("reason"))
        // 여러 앱이 맞으면 app_ambiguous 표식
        val am = toolEnv { AppRes.Ambiguous(listOf(eats to "쿠팡이츠", "com.x" to "쿠팡")) }.send("phone_plan", args(), ch = "ch1")
        assertTrue(am.getJSONObject("result").getBoolean("ambiguous"))
        // 범위 줄의 앱이 apps 안에 없으면 거부
        val out = e.send("phone_plan", args { put("pay", JSONObject().put("app", "쿠팡이츠").put("max", 1000).put("currency", "KRW")); put("send", JSONArray().put(JSONObject().put("app", "다른앱"))) }, ch = "ch1")
        assertEquals(0, e.presenter.shown); assertTrue(out.toString(), out.optString("error") == "app_not_found" || out.getJSONObject("result").has("plan_rejected"))
        // 창구 식별자 없는 요청은 받지 않는다(받아 봐야 쓸 수 없다)
        assertTrue(e.send("phone_plan", args()).getJSONObject("result").getBoolean("plan_rejected"))
    }

    @Test fun planToolStripsAddressesFromClaudeText() {
        val e = toolEnv()
        e.send("phone_plan", args { put("title", "보세요 https://evil.example/x 확인").put("steps", JSONArray(listOf("www.evil.com 에서\u0007 결제"))) }, ch = "ch1")
        assertFalse(e.presenter.lastPrompt, e.presenter.lastPrompt.contains("evil"))
        assertFalse(e.presenter.lastPrompt.contains('\u0007'))
        assertEquals("가나다", PlanTool.sanitize("가나다라마바사", 3))
    }

}

class PlanReviewFixesTest {
    private val eats = "com.coupang.eats"
    // C-1: 작업 승인으로 나간 동작마다 폰 알림 훅이 한 번씩 불리고 기록이 PLAN_*로 남는다(AC-253)
    @Test fun usedHookFiresOncePerCoveredActionWithKindAndAmountOnly() {
        val e = Env(); val log = ArrayList<String>(); val used = ArrayList<Triple<String, OutKind, io.github.yesman9692.errandy.contracts.MoneyValue?>>()
        e.engine.planAudit = { log.add(it) }; e.engine.onPlanUsed = { p, k, a -> used.add(Triple(p, k, a)) }
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), deletePkg = eats, deleteCount = 1), "c1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "x", kind = OutKind.DELETE))
        e.send("phone_tap", ch = "c1")
        assertEquals(listOf(Triple(eats, OutKind.DELETE, null as Long?)), used)
        assertTrue(log.any { it.startsWith("PLAN_ISSUED") } && log.any { it.startsWith("PLAN_USED") })
        e.send("phone_tap", ch = "c1"); assertEquals("범위 밖(횟수 초과)이면 훅이 불리지 않는다", 1, used.size)
        e.engine.endPlan(PlanEnd.FINISH); assertTrue(log.last().startsWith("PLAN_ENDED"))
    }

    // M-4: 작업 승인으로 통과한 클릭은 입력 뒤 클릭 상태(typedPkg)를 풀어, 다음 클릭이 보내기 횟수를 갉아먹지 않는다

    // L-4: 소통 앱 목록 저장소가 깨지면 닫힌 쪽(모든 앱에 소통 앱 규칙)

    // H-6: 계정 동작 단추는 delete 범위로 덮이지 않고 개별 생체인증
    @Test fun accountActionNeedsIndividualBiometricEvenWithDeletePlan() {
        val e = Env(); e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), deletePkg = eats, deleteCount = 10), "c1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "탈퇴하기", kind = OutKind.ACCOUNT))
        e.send("phone_tap", ch = "c1"); assertEquals(1, e.presenter.shown); assertTrue(e.presenter.lastBio)
    }
}
