package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.notify.NotificationStore
import io.github.yesman9692.errandy.safety.notify.NotifySettings
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.SettingsRequestTool
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.direct.StoredNotificationsTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 독립 검수(반려) 지적의 회귀 시험: C-1·H-1·M-1·M-2·L-2·L-3, 설계서 7.4 취소 규칙·onServerStopped 멱등·읽기 전용 안내. */
class P1ReviewFixTest {
    private fun err(r: JSONObject) = r.optString("error")

    private class Rig(val limiter: SettingsRequestLimiter? = null) {
        val e = Env()
        val levels = LevelStore(e.knobs)
        val lim = limiter ?: SettingsRequestLimiter { e.now }
        val apps = mapOf(
            "메모" to AppRef("com.q.memo", "메모", false, false),            // 허용됨
            "숨은앱" to AppRef("com.q.hidden", "숨은앱", false, false),      // 깔렸지만 허용 안 됨
        )
        init {
            LevelPresets.apply(2).forEach { (k, v) -> e.knobs.setVerified(k, v) }
            e.bl.allow(listOf("com.q.memo"), e.proof(), nowMs = e.now)
            e.add(SettingsRequestTool(e.engine, levels, SettingsApplier(e.knobs, e.bl), lim) { apps[it] })
        }
        fun req(vararg ch: Pair<String, Any>): JSONObject {
            val a = JSONArray(); ch.forEach { (k, v) -> a.put(JSONObject().put("key", k).put("value", v)) }
            return e.send("phone_settings_request", JSONObject().put("changes", a), ch = "dev1")
        }
    }

    // ---------- SA-FR-151: 유효 시간(K27)은 없앴다 — 요청할 수 없고, 섞인 요청은 하나도 적용하지 않는다 ----------
    @Test fun planLifeKeyIsNotRequestableAndMixedRequestAppliesNothing() {
        val r = Rig()
        for (v in listOf("off", "60")) assertEquals(v, ErrorCodes.SETTING_NOT_REQUESTABLE, err(r.req("K27" to v, RequestableSettings.FINAL_TAP to "errandy")))
        assertEquals("user", r.e.knobs.get(Knob.K36)); assertEquals(0, r.e.presenter.shown)
    }

    /** 검수 L-4: 조이는 손잡이를 먼저 적는다(요청에 적힌 순서와 무관). */
    @Test fun tighteningKnobsAreWrittenFirstWhateverTheRequestOrder() {
        val order = SettingsRules.orderedKnobSteps(listOf(SettingChange.KnobSet(Knob.K35, "on", "off"), SettingChange.KnobSet(Knob.K36, "user", "off"), SettingChange.KnobSet(Knob.K30, "full", "read_only")))
        assertEquals("조이는 둘이 먼저, 느슨한 K35가 맨 끝", Knob.K35, order.last().knob)
        assertEquals(setOf(Knob.K30, Knob.K36), order.take(2).map { it.knob }.toSet())
    }

    @Test fun mixedRequestAppliesNothingUnlessWindowApproves() {
        for (outcome in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT)) {
            val r = Rig(); r.e.presenter.outcome = outcome
            assertFalse(r.req(RequestableSettings.FINAL_TAP to "off", RequestableSettings.SEND_NO_RECIPIENT to "on").getBoolean("ok"))
            assertEquals("조이는 부분도 먼저 적용되지 않는다", "user", r.e.knobs.get(Knob.K36)); assertEquals("off", r.e.knobs.get(Knob.K31))
        }
        val r = Rig()
        val ok = r.req(RequestableSettings.FINAL_TAP to "off", RequestableSettings.SEND_NO_RECIPIENT to "on").getJSONObject("result")
        assertEquals("biometric", ok.getString("approval")); assertEquals(2, ok.getJSONArray("applied").length())
        assertEquals("off", r.e.knobs.get(Knob.K36)); assertEquals("on", r.e.knobs.get(Knob.K31))
        assertTrue("창에는 조이는 줄도 함께 보인다", r.e.presenter.lastPrompt.contains("K36"))
    }

    // ---------- H-1: deny_apps로 설치 앱 캐내기 ----------
    @Test fun denyAppsGivesSameAnswerForUnknownAndNotAllowedApps() {
        val r = Rig()
        for (name in listOf("숨은앱", "없는앱")) {
            val res = r.req(RequestableSettings.DENY_APPS to JSONArray(listOf(name))).getJSONObject("result")
            assertEquals(name, "none", res.getString("approval")); assertEquals(name, 0, res.getJSONArray("applied").length())
        }
        val res = r.req(RequestableSettings.DENY_APPS to JSONArray(listOf("메모", "없는앱"))).getJSONObject("result")
        assertEquals(1, res.getJSONArray("applied").getJSONObject(0).getInt("removed"))
        assertTrue(r.e.engine.isBlockedPackage("com.q.memo"))
        assertEquals("빼기 시도는 느슨한 요청 횟수를 쓰지 않는다", 3, r.lim.loosenLeft())
    }

    // ---------- M-1: 알림 보관함은 꺼낼 때도 거른다 ----------
    @Test fun storedNotificationsAreRefilteredAndRemaskedOnRead() {
        val e = Env()
        val store = NotificationStore { e.now }
        var k7 = NotifySettings(redactOtp = false)
        e.add(StoredNotificationsTool({ store }, { k7 }))
        store.add(JSONObject().put("id", "n1").put("package", "com.kakao.talk").put("text", "인증번호 482913").put("time", 1L))
        store.add(JSONObject().put("id", "n2").put("package", "com.android.settings").put("text", "업데이트").put("time", 2L))
        assertEquals(2, e.send("phone_notifications").getJSONObject("result").getInt("count"))
        e.bl.disallow(listOf("com.android.settings"))
        k7 = NotifySettings(redactOtp = true)
        val list = e.send("phone_notifications").getJSONObject("result").getJSONArray("notifications")
        assertEquals("허용 목록에서 빠진 앱의 알림은 안 나간다", 1, list.length())
        assertFalse("가림을 다시 켜면 꺼낼 때 가린다", list.getJSONObject(0).getString("text").contains("482913"))
    }

    // ---------- M-2: 작업 기록은 덧붙이기, 가끔 정리, 다시 열어도 사슬 유지 ----------
    @Test fun activityLogAppendsAndCompactsAtomically() {
        val f = File.createTempFile("act", ".log"); f.delete()
        var now = 5_000_000_000L
        fun log() = FileActivityLog(f, keep = 8, maxAgeMs = 10_000_000L) { now }
        val a = log()
        repeat(10) { a.append(io.github.yesman9692.errandy.contracts.ActivityEntry(now++, "c", "phone_screen", "ok", null, null)) }
        assertEquals("1.25배 전까지는 지우지 않는다", 10, f.readLines().count { it.isNotBlank() })
        a.append(io.github.yesman9692.errandy.contracts.ActivityEntry(now++, "c", "phone_tap", "ok", "send", null))
        assertEquals("넘으면 한도로 정리", 8, f.readLines().count { it.isNotBlank() })
        assertTrue(a.verifyChain())
        val b = log() // 다시 연다(프로세스 재시작)
        b.append(io.github.yesman9692.errandy.contracts.ActivityEntry(now++, "c", "phone_finish", "ok", null, null))
        assertTrue("다시 열어도 사슬이 이어진다", b.verifyChain())
        assertEquals("phone_finish", b.recent(1)[0].action)
        assertFalse(File(f.parentFile, f.name + ".tmp").exists())
    }

    // ---------- 설계서 7.4 취소 규칙 + L-2 + L-3 ----------
    /** 사람이 답하지 않는 창 — 취소를 기다린다. */
    private class HangingPresenter : ApprovalPresenter {
        val opened = CompletableDeferred<Unit>(); var dismissedByCancel = false
        override suspend fun present(prompt: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt, biometric: Boolean, timeoutMs: Long): ApprovalOutcome =
            suspendCancellableCoroutine { c -> opened.complete(Unit); c.invokeOnCancellation { dismissedByCancel = true } }
        override fun dismiss() {}
    }

    @Test fun cancelledCallClosesWindowRunsNothingAndIsNotADenial() = runBlocking {
        val e = Env()
        val hp = HangingPresenter()
        val engine = PolicyEngine(e.store, e.knobs, e.bl, hp, e.probe, { e.now }, { e.tools[it] ?: e.tools["phone_" + ToolNames.canonical(it)] })
        val disp = io.github.yesman9692.errandy.safety.tools.Dispatcher(engine, { e.tools[it] ?: e.tools["phone_" + ToolNames.canonical(it)] })
        val f = File.createTempFile("act", ".log"); f.delete()
        val log = FileActivityLog(f) { e.now }
        val core = SafetyCoreImpl(engine, disp, LevelStore(e.knobs), log, { e.now })
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.coupang.eats", "결제", kind = OutKind.PAY, value = krw(1000)))
        val p = Principal(ClientId("dev1"), "기기", ClientKind.BEARER, Scope.values().toSet())
        engine.issuePlan(PlanGrant(PlanSpec(apps = listOf("com.kakao.talk"), send = listOf(SendLine("com.kakao.talk", "가족", 1))), "dev1", e.now))
        val job = launch { core.call(CoreCall(p, InternalCommands.TAP, "{}")) }
        withTimeout(5000) { hp.opened.await() }
        job.cancel(); job.join()
        assertTrue("창이 닫혔다", hp.dismissedByCancel)
        assertEquals("실행하지 않는다", 0, tap.ran)
        assertFalse("승인 중 잠금이 풀린다", engine.isApprovalPending)
        assertTrue("거절로 세지 않는다 — 작업 승인 유지", engine.hasPlan())
        assertFalse("계획 재요청 대기도 안 걸린다", engine.planCooldownActive())
        assertEquals("cancelled", log.recent(1)[0].outcome)
        // 다음 호출은 정상(실행 잠금이 풀렸다)
        e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        assertTrue(core.call(CoreCall(p, InternalCommands.READ_SCREEN, "{}")) is io.github.yesman9692.errandy.contracts.CoreResult.Ok)
    }

    @Test fun cancelledSettingsRequestDoesNotStickTheWindowOrCountAsDenial() = runBlocking {
        val e = Env()
        val hp = HangingPresenter()
        val engine = PolicyEngine(e.store, e.knobs, e.bl, hp, e.probe, { e.now }, { e.tools[it] ?: e.tools["phone_" + ToolNames.canonical(it)] })
        val disp = io.github.yesman9692.errandy.safety.tools.Dispatcher(engine, { e.tools[it] ?: e.tools["phone_" + ToolNames.canonical(it)] })
        val levels = LevelStore(e.knobs); LevelPresets.apply(2).forEach { (k, v) -> e.knobs.setVerified(k, v) }
        val lim = SettingsRequestLimiter { e.now }
        e.add(SettingsRequestTool(engine, levels, SettingsApplier(e.knobs, e.bl), lim) { null })
        val core = SafetyCoreImpl(engine, disp, levels, null, { e.now })
        val p = Principal(ClientId("dev1"), "기기", ClientKind.BEARER, Scope.values().toSet())
        val audit = java.util.Collections.synchronizedList(ArrayList<String>())
        val previousSink = LooseningAudit.sink
        LooseningAudit.sink = { audit.add(it.resolve(TestTexts.ko)) }
        try { // 검수 L-8: 실패해도 전역 sink를 되돌린다
            val args = JSONObject().put("changes", JSONArray().put(JSONObject().put("key", "K36").put("value", "errandy"))).toString()
            val job = launch { core.call(CoreCall(p, InternalCommands.SETTINGS_REQUEST, args)) }
            withTimeout(5000) { hp.opened.await() }
            job.cancel(); job.join()
            assertFalse("창 열림 표시가 남지 않는다(L-2)", lim.windowOpen)
            assertTrue("기록·알림에는 거절이 아니라 취소(L-5): $audit", audit.any { it.endsWith("— 취소") } && audit.none { it.endsWith("— 거절") })
            assertFalse("거절로 세지 않는다", lim.cooldownActive())
            assertEquals("user", e.knobs.get(Knob.K36))
        } finally { LooseningAudit.sink = previousSink }
    }

    /** 검수 L-7: level이 정하는 손잡이를 따로 또 적으면 거절 — 적은 순서·지금 값과 무관. */
    @Test fun levelAndItsOwnKnobCannotBeRequestedTogether() {
        val now = Knob.values().associateWith { it.default } + LevelPresets.apply(2) + (Knob.K21 to "on")
        fun parse(vararg changes: Pair<String, Any>): PlanParse {
            val arr = JSONArray(); changes.forEach { (k, v) -> arr.put(JSONObject().put("key", k).put("value", v)) }
            return SettingsRules.parseRequest(JSONObject().put("changes", arr), 2, { now[it] ?: it.levels.first().first }, { null }, { false })
        }
        fun code(p: PlanParse) = (p as? PlanParse.Err)?.code
        val level = io.github.yesman9692.errandy.contracts.RequestableSettings.LEVEL
        val cap = io.github.yesman9692.errandy.contracts.RequestableSettings.FINAL_TAP
        val otp = io.github.yesman9692.errandy.contracts.RequestableSettings.OTP_MASK
        assertEquals("invalid_args", code(parse(level to "handle", cap to "errandy")))
        assertEquals("invalid_args", code(parse(cap to "errandy", level to "handle")))
        assertEquals("지금 값과 같아도 거절", "invalid_args", code(parse(level to "together", cap to "user")))
        assertTrue("단계 밖 손잡이(K7)는 같이 적을 수 있다", parse(level to "handle", otp to "off") is PlanParse.Ok)
    }

    /** 검수 M-1: 360dp·320dp 화면과 큰 글꼴(2.0배)에서도 x + 얼굴 + 글 + 단추가 화면 안 — 정지 단추 전체가 보인다. */
    @Test fun overlayTextYieldsSoTheStopButtonStaysOnScreen() {
        val w = io.github.yesman9692.errandy.safety.overlay.OverlayWidth
        for (density in listOf(2.0f, 2.625f, 3.0f)) for (screenDp in listOf(320, 360, 412)) for (font in listOf(1.0f, 1.3f, 2.0f)) {
            fun px(dp: Float) = (dp * density).toInt()
            val screen = px(screenDp.toFloat()); val x = px(12f); val face = px(30f) + px(10f); val cap = px(200f)
            // 단추 폭 어림(넉넉하게): 한글 한 자 = 12sp 정사각 + 좌우 여백. 실제 창은 measure()로 잰 값을 쓴다
            val buttons = px(12f * font * 4 + 16) + px(maxOf(12f * font * 2 + 20, 48f))
            val text = w.textMaxPx(screen, x, face, buttons, cap)
            val label = "density=$density screen=${screenDp}dp font=$font text=$text"
            assertTrue(label, x + face + text + buttons <= screen)
            assertTrue(label, text in 0..cap)
            if (screenDp >= 360) assertTrue("글 칸도 남는다: $label", text >= px(48f))
        }
        assertEquals("넓은 화면은 200dp 그대로", 600, w.textMaxPx(2400, 36, 120, 400, 600))
        assertEquals("남는 곳이 없으면 글을 접는다(단추가 먼저)", 0, w.textMaxPx(400, 36, 120, 400, 600))
    }

    /** 단계를 올려 손잡이가 여럿 느슨해져도 알림은 하나, 기록은 손잡이마다(M6). */
    @Test fun oneApplyMakesOneNoticeButKeepsEveryAuditLine() {
        val e = Env()
        val levels = LevelStore(e.knobs); LevelPresets.apply(1).forEach { (k, v) -> e.knobs.setVerified(k, v) }
        e.knobs.onLoosened = { k, from, to -> LooseningAudit.report(LooseningAudit.knobChange(k, from, to)) }
        val records = ArrayList<String>(); val notices = ArrayList<List<LooseningAudit.Line>>()
        val previousSink = LooseningAudit.sink; val previousNotice = LooseningAudit.notice
        LooseningAudit.sink = { records.add(it.resolve(TestTexts.ko)) }; LooseningAudit.notice = { notices.add(it) }
        try {
            val applier = SettingsApplier(e.knobs, e.bl)
            val change = SettingsRules.levelChange(1, 3, { e.knobs.get(it) })
            LooseningAudit.batch { applier.apply(listOf(change, SettingChange.KnobSet(Knob.K31, "off", "on"), SettingChange.KnobSet(Knob.K33, "off", "on"))); LooseningAudit.report(io.github.yesman9692.errandy.safety.text.Raw("설정 변경 — 사람 — 시험"), lead = true) }
            assertTrue("손잡이 여럿: $records", records.size > 3)
            assertEquals(1, notices.size)
            assertEquals(records, notices[0].map { it.text.resolve(TestTexts.ko) })
            val (short, full) = LooseningAudit.noticeText(TestTexts.ko, notices[0])
            assertEquals("${records.size}건 — 설정 변경 — 사람 — 시험", short)
            assertEquals(records.size, full.lines().size)
            LooseningAudit.report(io.github.yesman9692.errandy.safety.text.Raw("금융 앱 허용: 시험"))
            assertEquals("묶음 밖은 바로 하나", 2, notices.size)
        } finally { LooseningAudit.sink = previousSink; LooseningAudit.notice = previousNotice }
    }

    /** 거절·취소·시간 초과처럼 아무것도 안 바뀐 알림은 "넓어졌어요"라고 하지 않는다. */
    @Test fun refusedRequestNoticeDoesNotSayWidened() {
        val refused = LooseningAudit.Line(io.github.yesman9692.errandy.safety.text.Raw("거절"), lead = true, applied = false)
        val applied = LooseningAudit.Line(io.github.yesman9692.errandy.safety.text.Raw("허용"))
        assertEquals("설정은 바뀌지 않았어요", TestTexts.ko.get(LooseningAudit.noticeTitle(listOf(refused))))
        assertEquals("설정이 넓어졌어요", TestTexts.ko.get(LooseningAudit.noticeTitle(listOf(applied))))
        assertEquals("설정이 넓어졌어요", TestTexts.ko.get(LooseningAudit.noticeTitle(listOf(refused, applied))))
    }

    /** 고른 단계를 저장하는 길: 올리면 생체인증, 같은 단계면 바꿀 손잡이 없음. */
    @Test fun everyLevelMoveCanBeSavedAndRaisingNeedsBiometric() {
        for (from in 1..3) for (to in 1..3) {
            val now = Knob.values().associateWith { it.default } + LevelPresets.apply(from)
            val current: (Knob) -> String = { now[it] ?: it.levels.first().first }
            val plan = ChangePlan(listOf(SettingsRules.levelChange(from, to, current)))
            if (to > from) assertTrue("$from→$to", plan.needsBiometric)
            if (to == from) assertTrue("$from→$to", (plan.changes[0] as SettingChange.Level).knobs.isEmpty())
        }
    }

    /** 온보딩이 고른 단계는 화면의 처음 칸일 뿐 — 범위 밖·없음이면 지금 단계. */
    @Test fun preselectedLevelOnlyMovesTheSlider() {
        assertEquals(1, LevelPresets.initialChoice(null, null, 1))
        assertEquals(3, LevelPresets.initialChoice(null, 3, 1))
        assertEquals(1, LevelPresets.initialChoice(null, 1, 3))
        for (bad in listOf(0, 4, -1, Int.MAX_VALUE, Int.MIN_VALUE)) assertEquals("$bad", 2, LevelPresets.initialChoice(null, bad, 2))
        assertEquals("화면을 다시 만들면 고르던 값", 3, LevelPresets.initialChoice(3, 2, 1))
        assertEquals("저장값이 이상하면 미리 고른 값", 3, LevelPresets.initialChoice(0, 3, 1))
        assertEquals("io.github.yesman9692.errandy.extra.PRESELECT_LEVEL", io.github.yesman9692.errandy.safety.ui.policy.LevelActivity.EXTRA_PRESELECT_LEVEL)
    }

    /** P3 검수: :auth는 ASCII 바이트로 비교한다 — 다른 문자권 숫자는 입력칸에서 ASCII로 바꾸고, 판정은 ASCII만. */
    @Test fun consentCodeIsAsciiDigitsOnly() {
        val f = io.github.yesman9692.errandy.safety.core.ConsentFlow
        assertEquals("1234", f.toAsciiDigits("\u0661\u0662\u0663\u0664"))
        assertEquals("123", f.toAsciiDigits("\uFF11\uFF12a -3"))
        assertEquals("0987", f.toAsciiDigits("0987"))
        val seen = ArrayList<String>()
        val req = io.github.yesman9692.errandy.contracts.ConsentRequest("r1", "claude.ai", "이름", Scope.values().toSet()) { seen += it; it == "1234" }
        val flow = io.github.yesman9692.errandy.safety.core.ConsentFlow(req, { 0L })
        assertFalse(flow.submitCode("\u0661\u0662\u0663\u0664"))
        assertTrue("ASCII가 아닌 숫자는 :auth에 넘기지 않는다", seen.isEmpty())
        assertTrue(flow.submitCode("1234"))
    }

    @Test fun overlayFaceFollowsTheStrongestState() {
        val f = io.github.yesman9692.errandy.safety.overlay.OverlayFace.Companion
        val s = io.github.yesman9692.errandy.safety.overlay.OverlayFace.values().associateBy { it.name }
        assertEquals(s.getValue("WORKING"), f.pick(stopped = false, paused = false, blocked = false, done = false, waiting = false))
        assertEquals(s.getValue("WAITING"), f.pick(stopped = false, paused = false, blocked = false, done = false, waiting = true))
        assertEquals(s.getValue("DONE"), f.pick(stopped = false, paused = false, blocked = false, done = true, waiting = false))
        assertEquals(s.getValue("BLOCKED"), f.pick(stopped = false, paused = false, blocked = true, done = true, waiting = false))
        assertEquals(s.getValue("PAUSED"), f.pick(stopped = false, paused = true, blocked = true, done = false, waiting = false))
        assertEquals(s.getValue("STOPPED"), f.pick(stopped = true, paused = true, blocked = true, done = true, waiting = true))
    }

    @Test fun outboundKindTravelsWithTheResponseFrame() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기", kind = OutKind.SEND))
        val frame = e.send("phone_tap")
        assertEquals("send", frame.getString(io.github.yesman9692.errandy.safety.tools.Dispatcher.OUT_KIND))
        assertFalse("결과(Claude에게 가는 것)에는 없다", frame.getJSONObject("result").has(io.github.yesman9692.errandy.safety.tools.Dispatcher.OUT_KIND))
    }

    // ---------- onServerStopped 멱등·읽기 전용 안내 ----------
    @Test fun serverStoppedIsIdempotentAndReadOnlyRejectionExplainsHowToRaise() {
        val e = Env()
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf("com.kakao.talk"), send = listOf(SendLine("com.kakao.talk", "가족", 1))), "dev1", e.now))
        e.engine.onServerStopped(); e.engine.onServerStopped(); e.engine.onServerStopped()
        assertFalse(e.engine.hasPlan())
        e.knobs.setVerified(Knob.K30, "read_only")
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk"))
        val r = e.send("phone_tap")
        assertEquals(ErrorCodes.READ_ONLY_MODE, err(r)); assertTrue(r.getString("detail").contains("raises the trust level"))
        assertTrue(r.getString("detail").length <= 300)
    }

    // ---------- 설계서 eb47774: K28 = 결제 + 송금 합계 상한 ----------

    // ---------- 길게 누르기 꼴(설계서 4.2.1 — gesture {kind:"tap", x, y, duration_ms}) ----------
    @Test fun longPressGestureIsTapLike() {
        assertTrue("제자리 획 = 누르기 판정", io.github.yesman9692.errandy.safety.tools.screen.GestureShape.isTapLike(500, 800, 500, 800, 3f))
    }
}
