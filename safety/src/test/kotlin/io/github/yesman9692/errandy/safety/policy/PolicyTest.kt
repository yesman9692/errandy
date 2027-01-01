package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** 외부 라이브러리 없이 suspend 함수를 동기로 실행하는 시험 도우미. */
fun <T> runSuspend(block: suspend () -> T): T {
    val latch = CountDownLatch(1)
    var res: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { res = it; latch.countDown() })
    check(latch.await(10, TimeUnit.SECONDS)) { "suspend 시간 초과" }
    return res!!.getOrThrow()
}

class FakeProbe(var wins: List<WindowInfo> = listOf(WindowInfo("com.android.settings", "SettingsSearch")),
                var locked: Boolean = false, var fg: String? = "com.android.settings") : ScreenProbe {
    override fun windows() = wins
    override fun isLockedOrOff() = locked
    override fun foregroundPackage() = fg
}

class FakePresenter(var outcome: ApprovalOutcome = ApprovalOutcome.APPROVED) : ApprovalPresenter {
    var shown = 0; var lastPrompt = ""; var lastBio = false
    /** 시험용: 마지막으로 보인 승인 창의 구조(평문 [lastPrompt]는 한국어 제공자로 푼 옛 한 덩어리 글). */
    var lastStruct: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt? = null
    var during: (() -> Unit)? = null
    /** 돈 창: [지문으로 …]을 누른 **뒤** 화면이 바뀌는 시험용. */
    var afterConfirm: (() -> Unit)? = null
    override suspend fun presentMoney(prompt: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt, onConfirm: () -> Boolean, timeoutMs: Long) =
        moneyEnds?.also { shown++; lastBio = true; lastStruct = prompt; during?.invoke() } ?: super.presentMoney(prompt, onConfirm, timeoutMs).also { afterConfirm?.invoke() }
    /** 시험용: 창이 지문 없이 이렇게 끝난다(자리 없음 등). */
    var moneyEnds: io.github.yesman9692.errandy.safety.policy.MoneyOutcome? = null
    /** 시험용: 사람이 거절과 함께 고른 이유 칩. 한 번 꺼내면 비워진다(실제 구현과 같은 규칙). */
    var denyReason: String? = null
    override fun takeDenyReason(): String? = denyReason.also { denyReason = null }
    /** 시험용(alpha.5): 사람이 설정 변경 창에서 고른 앱 허용 기간. 한 번 꺼내면 비워진다. */
    var allowScope: io.github.yesman9692.errandy.safety.policy.AllowScope? = null
    override fun takeAllowScope(): io.github.yesman9692.errandy.safety.policy.AllowScope? = allowScope.also { allowScope = null }
    /** 시험용: 마지막으로 보인 계획서·설정 변경 창의 내용(화면이 그리는 구조까지 확인하려고). */
    var lastPlan: PlanSheet? = null; var lastSettings: SettingsSheet? = null
    override suspend fun presentPlan(sheet: PlanSheet, timeoutMs: Long): ApprovalOutcome { lastPlan = sheet; return super.presentPlan(sheet, timeoutMs) }
    override suspend fun presentSettings(sheet: SettingsSheet, timeoutMs: Long): ApprovalOutcome { lastSettings = sheet; return super.presentSettings(sheet, timeoutMs) }
    override suspend fun present(prompt: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt, biometric: Boolean, timeoutMs: Long): ApprovalOutcome {
        shown++; lastStruct = prompt; lastPrompt = prompt.plainText(io.github.yesman9692.errandy.safety.text.TestTexts.ko); lastBio = biometric
        during?.invoke()
        return outcome
    }
    override fun dismiss() {}
}

/** 시험용: 종류만 적은 가짜 도구가 Claude의 `does` 답을 대신하도록 종류로 답을 만든다(돈·결제 = money). */
fun doesFor(k: io.github.yesman9692.errandy.safety.tools.OutKind?): io.github.yesman9692.errandy.safety.tools.Does? = when (k) {
    io.github.yesman9692.errandy.safety.tools.OutKind.PAY, io.github.yesman9692.errandy.safety.tools.OutKind.MONEY -> io.github.yesman9692.errandy.safety.tools.Does.MONEY
    io.github.yesman9692.errandy.safety.tools.OutKind.SEND -> io.github.yesman9692.errandy.safety.tools.Does.SEND
    io.github.yesman9692.errandy.safety.tools.OutKind.POST -> io.github.yesman9692.errandy.safety.tools.Does.POST
    io.github.yesman9692.errandy.safety.tools.OutKind.DELETE -> io.github.yesman9692.errandy.safety.tools.Does.DELETE
    io.github.yesman9692.errandy.safety.tools.OutKind.INSTALL -> io.github.yesman9692.errandy.safety.tools.Does.INSTALL
    io.github.yesman9692.errandy.safety.tools.OutKind.CALL -> io.github.yesman9692.errandy.safety.tools.Does.CALL
    io.github.yesman9692.errandy.safety.tools.OutKind.ACCOUNT -> io.github.yesman9692.errandy.safety.tools.Does.OTHER
    null -> null
}

/** 일반적인 도구 흉내: check -> (승인) -> 실행. */
class FakeTool(override val name: String, override val tier: Tier, val risk: Risk, val target: String? = null,
               val summary: String = "동작",
               val kind: io.github.yesman9692.errandy.safety.tools.OutKind? = null, val value: io.github.yesman9692.errandy.contracts.MoneyValue? = null, val recipient: String? = null,
               val grantable: Boolean = true, val generalConfirm: Boolean = false, val does: io.github.yesman9692.errandy.safety.tools.Does? = null, val moneyClaim: io.github.yesman9692.errandy.safety.tools.MoneyClaim? = null, val sendText: io.github.yesman9692.errandy.safety.tools.SendText? = null, val preview: String? = null, val onRun: () -> Unit = {}) : PhoneTool {
    var ran = 0
    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        when (val d = policy.check(ActionRequest(name, target, risk, summary, kind, does ?: doesFor(kind), value = value, recipient = recipient, money = moneyClaim, sendText = sendText, preview = preview, grantable = grantable))) {
            is Decision.Deny -> return ToolResult(false, error = d.reason)
            is Decision.NeedApproval -> when (policy.requestApproval(d.prompt, d.biometric)) {
                ApprovalResult.APPROVED -> {}
                ApprovalResult.TIMEOUT -> return ToolResult(false, error = ErrorCodes.APPROVAL_TIMEOUT)
                ApprovalResult.DENIED -> return ToolResult(false, error = ErrorCodes.APPROVAL_DENIED)
            }
            Decision.Allow -> {}
        }
        ran++; onRun()
        return ToolResult(true, JSONObject().put("done", true))
    }
}

/** 시험용: 지금 보이는 막힌 앱을 사용자가 직접 하신 것으로 적는다. 여쭤보는 창 없이 막힌 채로 남는다(까닭은 blocked_app 그대로). */
fun Env.handledByHand() = engine.hereAsk.noteDoneByHand(engine.probe!!.windows())

class Env(blockReady: Boolean = true) {
    val store = InMemoryStore()
    var now = 1_000_000L
    val knobs = KnobSettings(store) { now }
    val bl = BlockListStore(store)
    val presenter = FakePresenter()
    val probe = FakeProbe()
    val tools = LinkedHashMap<String, PhoneTool>()
    val engine = PolicyEngine(store, knobs, bl, presenter, probe, { now }, { tools[it] ?: tools["phone_" + ToolNames.canonical(it)] })
    val audit = ArrayList<String>()
    val disp = Dispatcher(engine, { tools[it] ?: tools["phone_" + ToolNames.canonical(it)] }, { audit.add(it) })
    init {
        if (blockReady) bl.confirmForTest()
        store.putString("knob.k36", "errandy") // SA-FR-111: 기본값 "직접"이면 돈 단추는 창 없이 거부된다(그 시험은 StartApproval*)
    }
    fun <T : PhoneTool> add(t: T): T { tools[t.name] = t; return t }
    fun send(cmd: String, args: JSONObject = JSONObject(), id: Int = 1, ch: String? = null): JSONObject =
        runSuspend { disp.handle(JSONObject().put("id", id).put("cmd", cmd).put("args", args).also { if (ch != null) it.put("ch", ch) }) }
    fun proof() = BiometricProof.issueAfterUserVerification(now)
}

class PolicyTest {
    private fun err(r: JSONObject) = r.optString("error")

    // ---------- 패키지명 정규화·완전 차단 ----------
    @Test fun blockedNamesSurviveTricks() {
        val e = Env()
        for (p in listOf("com.kbstar.kbbank", "COM.KBSTAR.KBBANK", " com.kbstar.kbbank ", "com.kb​star.kbbank", "com.kbstar.kbbank\n",
            "com.kbstar.kbbank:service", "ｃｏｍ.kbstar.kbbank", "com.kbstar.kb bank", "com.samsung.android.spay", "com.samsung.android.spayfw",
            "com.kbstar.somethingelse", "com.google.android.apps.authenticator2"))
            assertTrue("차단돼야 함: $p", e.engine.isBlockedPackage(p))
        for (p in listOf("com.kbstarx.app", "com.kakao.talk", "com.android.settings", "com.samsung.android.dialer"))
            assertFalse("차단 아님: $p", e.engine.isBlockedPackage(p))
        assertFalse(e.engine.isBlockedPackage(null))
    }

    @Test fun everythingBlockedBeforeFirstConfirm() {
        val e = Env(blockReady = false)
        assertTrue(e.engine.isBlockedPackage("com.android.settings"))
        assertTrue(e.engine.isBlockedPackage(null))
        val direct = e.add(FakeTool("phone_alarm_set", Tier.DIRECT, Risk.LOW_WRITE))
        val read = e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, err(e.send("phone_alarm_set")))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, err(e.send("phone_read_screen")))
        assertEquals(0, direct.ran + read.ran)
        assertFalse(NotificationPolicy(e.store, e.knobs, e.bl).shouldForward("com.kakao.talk", false))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, (runSuspend { e.engine.check(ActionRequest("phone_alarm_set", null, Risk.LOW_WRITE, "x")) } as Decision.Deny).reason)
    }

    @Test fun corruptStoreFailsClosed() {
        val e = Env()
        e.store.map["al.allowed"] = "not a set" // 형식이 깨짐(P1: 허용 목록 키)
        assertTrue(e.engine.isBlockedPackage("com.kakao.talk"))
        val e2 = Env()
        e2.store.map["al.confirmed"] = HashSet<String>()
        assertTrue(e2.engine.isBlockedPackage("com.kakao.talk"))
        val e3 = Env()
        e3.store.map["knob.k1"] = "garbage"
        assertEquals("everything", e3.knobs.get(Knob.K1)) // 깨진 손잡이 = 가장 안전한 쪽
    }

    @Test fun userAddedAndPendingAreBlocked() {
        val e = Env()
        e.bl.addUser("com.example.MyBank")
        e.bl.addPending("com.example.newpay")
        assertTrue(e.engine.isBlockedPackage("com.example.mybank"))
        assertTrue(e.engine.isBlockedPackage("COM.EXAMPLE.NEWPAY"))
    }

    // ---------- M-8 → P1(허용 목록, 설계서 3.7): 앱이 꺼져 있던 동안 설치된 앱도 새 앱 = 차단 ----------
    @Test fun reconcileCatchesSuspiciousAppInstalledWhileProcessWasDown() {
        val e = Env(blockReady = false)
        assertTrue(e.bl.reconcileInstalled(listOf("com.q.newbank" to "새은행")).isEmpty()) // 첫 저장 전: 건드리지 않음
        e.bl.confirmAllowList(listOf("com.kakao.talk"), e.proof(), e.now)
        assertTrue("허용 목록 밖 = 차단", e.engine.isBlockedPackage("com.q.oldbank"))
        val installed = listOf("com.q.oldbank" to "옛은행", "com.kakao.talk" to "카카오톡", "com.q.newpay" to "뉴페이 월렛", "com.q.memo" to "메모")
        // 기록 없음(모르면 막는다): 허용 목록 밖의 처음 보는 앱은 의심 여부와 관계없이 확인 대기(K34 켬)
        assertEquals(listOf("com.q.oldbank", "com.q.newpay", "com.q.memo"), e.bl.reconcileInstalled(installed))
        assertTrue(e.engine.isBlockedPackage("com.q.newpay")); assertTrue(e.engine.isBlockedPackage("com.q.memo"))
        assertFalse(e.engine.isBlockedPackage("com.kakao.talk"))
        // 두 번째 시작: 이미 본 앱은 다시 올리지 않는다. 그 사이 새 앱만.
        assertTrue(e.bl.reconcileInstalled(installed).isEmpty())
        assertEquals(listOf("com.q.late"), e.bl.reconcileInstalled(installed + ("com.q.late" to "늦은 앱")))
    }

    @Test fun firstSaveAllowedAppIsNotRepromptedByReconcile() {
        val e = Env(blockReady = false)
        assertEquals("넓히는 첫 저장은 생체 증표가 필요", ChangeResult.NeedBiometric, e.bl.confirmAllowList(listOf("com.q.paywatch"), null, e.now))
        assertFalse(e.bl.isReady)
        assertEquals(ChangeResult.Ok, e.bl.confirmAllowList(listOf("com.q.paywatch"), e.proof(), e.now))
        assertTrue(e.bl.reconcileInstalled(listOf("com.q.paywatch" to "페이워치")).isEmpty())
        assertFalse(e.engine.isBlockedPackage("com.q.paywatch"))
    }

    @Test fun allowNeedsBiometricAndNeverFromRemote() {
        val e = Env()
        e.bl.addUser("com.example.bank")
        assertEquals(ChangeResult.NeedBiometric, e.bl.allow(listOf("com.example.bank"), null, nowMs = e.now))
        assertTrue(e.engine.isBlockedPackage("com.example.bank"))
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), e.bl.allow(listOf("com.example.bank"), e.proof(), ChangeSource.REMOTE, e.now))
        assertTrue(e.engine.isBlockedPackage("com.example.bank"))
        assertEquals(ChangeResult.Ok, e.bl.allow(listOf("com.example.bank"), e.proof(), nowMs = e.now))
        assertFalse(e.engine.isBlockedPackage("com.example.bank"))
        // 금융 기본 목록 앱: 허용 목록에 넣어도 안 풀리고(V-AC-053), 금융 예외(가장 큰 경고 + 생체)로만 열린다
        assertEquals(ChangeResult.Ok, e.bl.allow(listOf("com.kbstar.kbbank"), e.proof(), nowMs = e.now))
        assertTrue(e.engine.isBlockedPackage("com.kbstar.kbbank"))
        assertEquals(ChangeResult.NeedBiometric, e.bl.allowFinancial("com.kbstar.kbbank", null, nowMs = e.now))
        assertEquals(ChangeResult.Ok, e.bl.allowFinancial("com.kbstar.kbbank", e.proof(), nowMs = e.now))
        assertFalse(e.engine.isBlockedPackage("com.kbstar.kbbank"))
    }

    @Test fun firstSaveWithFinancialAppKeepsItBlocked() {
        val e = Env(blockReady = false)
        assertEquals(ChangeResult.NeedBiometric, e.bl.confirmAllowList(listOf("a.b", "com.kbstar.kbbank"), null, e.now))
        assertFalse(e.bl.isReady)
        assertEquals(ChangeResult.Ok, e.bl.confirmAllowList(listOf("a.b", "com.kbstar.kbbank"), e.proof(), e.now))
        assertTrue(e.bl.isReady)
        assertFalse(e.engine.isBlockedPackage("a.b"))
        assertTrue("저장값을 직접 넣어도 금융 앱은 차단(V-AC-053)", e.engine.isBlockedPackage("com.kbstar.kbbank"))
    }

    @Test fun scannerFindsSuspiciousApps() {
        assertTrue(SuspiciousAppScanner.evaluate("com.foo.app", "우리은행 스마트뱅킹").suspicious)
        assertTrue(SuspiciousAppScanner.evaluate("com.vendor.mypay", "내 앱").suspicious)
        assertTrue(SuspiciousAppScanner.evaluate("com.kbstar.kbbank", "KB").suspicious)
        assertTrue(SuspiciousAppScanner.evaluate("com.x.y", "OTP Generator").suspicious)
        assertFalse(SuspiciousAppScanner.evaluate("com.kakao.talk", "카카오톡").suspicious)
    }

    // ---------- 손잡이 ----------
    @Test fun knobLooseningRules() {
        val e = Env()
        // 더 안전한 쪽은 인증 없이
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K19, "20", null))
        assertEquals("20", e.knobs.get(Knob.K19))
        // 더 편한 쪽은 증표 필요
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K19, "60", null))
        assertEquals("20", e.knobs.get(Knob.K19))
        val p = e.proof()
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K19, "60", p))
        // 증표는 1회용
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K19, "unlimited", p))
        // 오래된 증표
        val old = e.proof(); e.now += BiometricProof.VALID_MS + 1
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K19, "unlimited", old))
        // PC(REMOTE) 경로는 증표가 있어도 거부
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), e.knobs.change(Knob.K1, "everything", e.proof(), ChangeSource.REMOTE))
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), e.knobs.change(Knob.K1, "core", e.proof(), ChangeSource.REMOTE))
        assertEquals("outbound", e.knobs.get(Knob.K1)) // 개정 6: 새 기본값
        assertEquals(ChangeResult.Rejected("unknown_value"), e.knobs.change(Knob.K1, "nonsense", e.proof()))
        assertEquals("core는 없어졌다(개정 6)", ChangeResult.Rejected("unknown_value"), e.knobs.change(Knob.K1, "core", e.proof()))
        assertEquals("risky는 없어졌다(기획서 6.2)", ChangeResult.Rejected("unknown_value"), e.knobs.change(Knob.K1, "risky", e.proof()))
        // AC-250: outbound -> everything(조이는 쪽)는 인증 없이, everything -> outbound(느슨한 쪽)는 생체인증 뒤에만
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K1, "everything", null))
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K1, "outbound", null))
        assertEquals("everything", e.knobs.get(Knob.K1))
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K1, "outbound", e.proof()))
        // K36을 올리기(user → errandy) = 느슨해짐(Env는 errandy로 시작하므로 먼저 user로 조인다)
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K36, "user", null))
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K36, "errandy", null))
    }

    @Test fun knobSnapshotHasNoBlockList() {
        val e = Env(); e.bl.addUser("com.secret.bank")
        val s = e.engine.statusJson().toString()
        assertFalse(s.contains("secret")); assertFalse(s.contains("kbstar"))
    }

    // ---------- 승인·등급 ----------
    @Test fun highRiskNeedsApprovalAndPcSafeFlagIgnored() {
        val e = Env()
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기 단추 누르기"))
        val r = e.send("phone_tap", JSONObject().put("safe", true).put("risk", "READ").put("approved", true).put("skip_approval", true))
        assertTrue(r.getBoolean("ok")); assertEquals(1, e.presenter.shown); assertEquals(1, tap.ran)
        e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals(ErrorCodes.APPROVAL_DENIED, err(e.send("phone_tap")))
        assertEquals(1, tap.ran)
    }

    @Test fun approvalTimeoutAndStopMapping() {
        val e = Env()
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기"))
        e.presenter.outcome = ApprovalOutcome.TIMEOUT
        assertEquals(ErrorCodes.APPROVAL_TIMEOUT, err(e.send("phone_tap")))
        e.presenter.outcome = ApprovalOutcome.DENIED
        e.presenter.during = { e.engine.stopNow() }
        assertEquals(ErrorCodes.STOPPED_BY_USER, err(e.send("phone_tap")))
        assertEquals(0, tap.ran)
        // 정지 중: 다음 명령도 거부, 해제 뒤 정상
        e.presenter.during = null; e.presenter.outcome = ApprovalOutcome.APPROVED
        assertEquals(ErrorCodes.STOPPED_BY_USER, err(e.send("phone_tap")))
        e.engine.resumeFromStop()
        assertTrue(e.send("phone_tap").getBoolean("ok"))
    }

    @Test fun replyAlwaysNeedsApprovalEvenIfToolSaysLow() {
        val e = Env()
        e.add(FakeTool("phone_reply_notification", Tier.DIRECT, Risk.LOW_WRITE, "com.kakao.talk", "답장: 안녕"))
        e.engine.knobs.change(Knob.K1, "outbound", e.proof()) // 개정 6: 가장 느슨한 승인 범위(core 폐지)
        assertTrue(e.send("phone_reply_notification").getBoolean("ok"))
        assertEquals(1, e.presenter.shown)
        e.send("phone_reply_notification"); e.send("phone_reply_notification")
        assertEquals(3, e.presenter.shown) // 답장은 매번
    }


    @Test fun biometricFollowsKindNotSummaryText() {
        // 개정 6(FR-054, AC-249): 생체인증 여부는 종류(PAY·MONEY·INSTALL·CALL)로 정한다. 요약 글자를 다시 읽지 않는다.
        for (k in listOf(io.github.yesman9692.errandy.safety.tools.OutKind.PAY, io.github.yesman9692.errandy.safety.tools.OutKind.MONEY, io.github.yesman9692.errandy.safety.tools.OutKind.INSTALL, io.github.yesman9692.errandy.safety.tools.OutKind.CALL)) {
            val e = Env(); e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "단추", kind = k, recipient = "홍길동"))
            e.send("phone_tap"); assertTrue(k.name, e.presenter.lastBio)
        }
        for (k in listOf(io.github.yesman9692.errandy.safety.tools.OutKind.SEND, io.github.yesman9692.errandy.safety.tools.OutKind.POST, io.github.yesman9692.errandy.safety.tools.OutKind.DELETE, null)) {
            val e2 = Env(); e2.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "결제하기 단추 install call", kind = k))
            e2.send("phone_tap"); assertEquals(1, e2.presenter.shown); assertFalse("$k - 요약에 결제·설치·통화 글자가 있어도 종류가 아니면 탭", e2.presenter.lastBio)
        }
        // K2 전부 생체인증/전부 탭은 종류와 무관
        val e3 = Env(); e3.knobs.change(Knob.K2, "all_bio", e3.proof()); e3.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "x", kind = io.github.yesman9692.errandy.safety.tools.OutKind.SEND))
        e3.send("phone_tap"); assertTrue(e3.presenter.lastBio)
    }


    @Test fun blockedTargetDeniedWithoutApprovalWindow() {
        val e = Env()
        for (n in listOf("phone_tap", "phone_type", "phone_gesture", "phone_open_app")) e.add(FakeTool(n, Tier.FULL, Risk.HIGH, "COM.KBSTAR.KBBANK ", "x"))
        for (n in listOf("phone_tap", "phone_type", "phone_gesture", "phone_open_app")) assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send(n)))
        assertEquals(0, e.presenter.shown)
    }

    @Test fun ownAppIsProtectedTargetExceptOpeningIt() {
        // 0.2.21(개정 7): 자기 앱 메인 화면 열기만 예외. 허용 화면 표식이 확인되지 않은 자기 앱 대상의 다른 동작은 그대로 거부
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "io.github.yesman9692.errandy", "누르기"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        val e2 = Env()
        e2.add(FakeTool("phone_open_app", Tier.FULL, Risk.LOW_WRITE, "io.github.yesman9692.errandy", "열기"))
        assertTrue(e2.send("phone_open_app").getBoolean("ok"))
    }

    @Test fun approvalPendingRejectsEverything() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기"))
        val other = e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "스크롤"))
        val home = e.add(FakeTool("phone_global", Tier.FULL, Risk.LOW_WRITE, null, "홈"))
        var r1 = ""; var r2 = ""; var r3 = ""; var r4 = ""
        e.presenter.during = {
            r1 = err(e.send("phone_scroll", id = 2)); r2 = err(e.send("phone_global", JSONObject().put("action", "back"), 3)); r3 = err(e.send("phone_tap", id = 4))
            r4 = (runSuspend { e.engine.check(ActionRequest("phone_scroll", "com.kakao.talk", Risk.LOW_WRITE, "x")) } as Decision.Deny).reason
        }
        assertTrue(e.send("phone_tap").getBoolean("ok"))
        for (r in listOf(r1, r2, r3, r4)) assertEquals(ErrorCodes.APPROVAL_PENDING, r)
        assertEquals(0, other.ran + home.ran)
        // 승인이 끝난 뒤에는 다시 정상
        assertTrue(e.send("phone_scroll").getBoolean("ok"))
    }

    @Test fun screenChangesDuringApprovalCancelsAction() {
        val e = Env()
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기"))
        e.presenter.during = { e.probe.wins = listOf(WindowInfo("com.kbstar.kbbank")) }
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        assertEquals(0, tap.ran)
    }

    @Test fun k1EverythingAndK22AllWrites() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "목록 항목"))
        e.add(FakeTool("phone_alarm_set", Tier.DIRECT, Risk.LOW_WRITE, null, "알람 7:00"))
        e.send("phone_tap"); e.send("phone_alarm_set"); assertEquals(0, e.presenter.shown)
        e.knobs.change(Knob.K1, "everything", null); e.knobs.change(Knob.K22, "approve_writes", null)
        e.send("phone_tap"); e.send("phone_alarm_set"); assertEquals(2, e.presenter.shown)
        e.presenter.outcome = ApprovalOutcome.DENIED
        val a = e.tools["phone_alarm_set"] as FakeTool; val before = a.ran
        assertEquals(ErrorCodes.APPROVAL_DENIED, err(e.send("phone_alarm_set"))); assertEquals(before, a.ran)
    }

    @Test fun approvalIsNeverReusedForTheNextSameAction() {
        // SA-FR-60: 승인 유예는 없다 — 같은 앱 같은 종류를 바로 다시 해도 또 묻는다
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기"))
        e.send("phone_tap"); e.send("phone_tap"); assertEquals(2, e.presenter.shown)
    }

    // ---------- 전역 관문 ----------
    @Test fun unknownCommandAndNoKnobCommands() {
        val e = Env()
        for (c in listOf("set_knob", "phone_set_knob", "knob", "blocklist_get", "phone_blocklist", "remove_block", "phone_resume", "resume"))
            assertEquals(ErrorCodes.UNKNOWN_COMMAND, err(e.send(c)))
    }

    @Test fun rateLimit() {
        val e = Env()
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "스크롤"))
        e.probe.fg = "com.kakao.talk"; e.probe.wins = listOf(WindowInfo("com.kakao.talk"))
        e.knobs.change(Knob.K19, "20", null)
        repeat(20) { assertTrue(e.send("phone_scroll").getBoolean("ok")) }
        assertEquals(ErrorCodes.RATE_LIMITED, err(e.send("phone_scroll")))
        e.now += 60_001
        assertTrue(e.send("phone_scroll").getBoolean("ok"))
    }

    @Test fun lockedRejectsScreenToolsButDirectWorks() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        e.add(FakeTool("phone_volume", Tier.DIRECT, Risk.LOW_WRITE, null, "볼륨"))
        e.probe.locked = true
        assertEquals(ErrorCodes.LOCKED, err(e.send("phone_tap")))
        assertTrue(e.send("phone_volume").getBoolean("ok"))
    }

    @Test fun noProbeMeansScreenToolsDenied() {
        val e = Env(); e.engine.probe = null
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
    }

    @Test fun hiddenScreenBehaviour() {
        val e = Env()
        val read = e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
        val shot = e.add(FakeTool("phone_screenshot", Tier.FULL, Risk.READ, null, "사진"))
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        val open = e.add(FakeTool("phone_open_app", Tier.FULL, Risk.LOW_WRITE, "com.android.settings", "x"))
        val glob = e.add(FakeTool("phone_global", Tier.FULL, Risk.LOW_WRITE, null, "전역"))
        // 분할 화면: 두 번째 창이 차단 앱
        e.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo("com.kbstar.kbbank")); e.handledByHand()
        for (n in listOf("phone_read_screen", "phone_screenshot")) {
            val r = e.send(n); assertTrue(r.getBoolean("ok")); assertTrue(r.getJSONObject("result").getBoolean("hidden_screen"))
            assertFalse(r.getJSONObject("result").has("app"))
        }
        assertEquals(0, read.ran + shot.ran)
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        assertTrue("0.2.5: 가려진 화면에서도 앱 열기(차단·보호 아닌 앱)는 된다", e.send("phone_open_app").getBoolean("ok"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_global", JSONObject().put("action", "back"))))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_global", JSONObject().put("action", "home").put("name", "back"))))
        assertTrue(e.send("phone_global", JSONObject().put("action", "HOME")).getBoolean("ok"))
        assertEquals(0, tap.ran); assertEquals(1, open.ran)
        assertNull(e.engine.statusJson().opt("foreground")?.takeIf { it != JSONObject.NULL })
        assertTrue(e.engine.statusJson().getBoolean("hidden_screen"))
        // 떠 있는 창만 차단 앱이어도 가림 (팝업)
        e.probe.wins = listOf(WindowInfo("com.kakao.talk")); assertEquals(ScreenVerdict.Open, e.engine.screenVerdict())
    }

    @Test fun protectedScreens() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.android.settings", "x"))
        e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "x"))
        e.probe.wins = listOf(WindowInfo("com.android.settings", "com.android.settings.SettingsSearchActivity"))
        assertTrue(e.send("phone_tap").getBoolean("ok")) // 설정 검색은 허용 (AC-202)
        for (w in listOf(WindowInfo("com.android.settings", "Settings\$AccessibilitySettingsActivity"), WindowInfo("io.github.yesman9692.errandy", "MainActivity"),
            WindowInfo("com.google.android.permissioncontroller", "GrantPermissionsActivity"), WindowInfo("com.android.settings", "DeviceAdminAdd"),
            WindowInfo("com.android.settings", "DevelopmentSettings"))) {
            e.probe.wins = listOf(WindowInfo("com.kakao.talk"), w)
            assertEquals(w.toString(), ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
            assertEquals(w.toString(), ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_read_screen")))
        }
    }

    @Test fun busyRejectsConcurrentCommand() {
        val e = Env()
        val inner = ArrayList<String>()
        e.add(FakeTool("phone_scroll", Tier.FULL, Risk.LOW_WRITE, "com.settings.x", "x") { inner.add(err(e.send("phone_scroll", id = 9))) })
        e.send("phone_scroll")
        assertEquals(listOf(ErrorCodes.BUSY), inner)
    }

    @Test fun toolExceptionDoesNotLeakContent() {
        val e = Env()
        e.add(object : PhoneTool { override val name = "phone_boom"; override val tier = Tier.DIRECT
            override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = throw IllegalStateException("secret 화면 글자") })
        val r = e.send("phone_boom")
        assertEquals(ErrorCodes.INTERNAL_ERROR, err(r)); assertFalse(r.toString().contains("secret"))
        assertFalse(e.audit.joinToString().contains("secret"))
        assertTrue(e.send("phone_boom").has("error")) // 실행 중 표시가 풀려 다음 명령이 받아진다
    }

    // ---------- 알림 ----------
    @Test fun notificationPolicy() {
        val e = Env()
        val np = NotificationPolicy(e.store, e.knobs, e.bl)
        assertFalse(np.shouldForward("com.kbstar.kbbank", false))
        assertFalse(np.shouldForward("COM.KBSTAR.KBBANK ", false))
        assertTrue(np.shouldForward("com.kakao.talk", false))
        assertTrue(np.shouldForward("com.kakao.talk", true)) // K5 기본: 잠금 중에도 전달
        e.knobs.change(Knob.K5, "stop_notif", null)
        assertFalse(np.shouldForward("com.kakao.talk", true))
        e.knobs.change(Knob.K6, "allowlist", null)
        assertFalse(np.shouldForward("com.kakao.talk", false))
        assertTrue(np.setAllowList(setOf("com.kakao.talk"), BiometricProof.issueAfterUserVerification(System.currentTimeMillis()))); assertTrue(np.shouldForward("com.kakao.talk", false))
    }

    @Test fun k9ScreenshotOff() {
        val e = Env(); e.add(FakeTool("phone_screenshot", Tier.FULL, Risk.READ, null, "사진"))
        e.knobs.change(Knob.K9, "off", null)
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_screenshot")))
    }
}
