package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.OwnUiCatalog
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.OwnRules
import io.github.yesman9692.errandy.safety.tools.screen.OwnUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1 안전 규칙 시험: V-FR-030·031·032·033·035·047·048·051·054 (V-AC-052·053·054·056·057·058·066·067·068·071). */
class P1RulesTest {
    private val eats = "com.coupang.eats"
    private val dialer = "com.samsung.android.dialer"
    private fun err(r: JSONObject) = r.optString("error")

    @After fun reset() = OwnIdentity.resetForTest()

    // ---------- V-FR-031 / V-AC-053: 허용 목록 ----------
    @Test fun beforeFirstSaveEverythingIsUnconfirmed() {
        val e = Env(blockReady = false)
        e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ)); e.add(FakeTool("phone_alarm_set", Tier.DIRECT, Risk.LOW_WRITE))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, err(e.send("phone_read_screen")))
        assertEquals(ErrorCodes.BLOCKLIST_UNCONFIRMED, err(e.send("phone_alarm_set")))
        assertEquals(BlockReasons.BLOCKLIST_UNCONFIRMED, e.engine.statusJson().getString("block_reason"))
    }

    @Test fun notAllowedAppIsTreatedExactlyLikeFullyBlockedApp() {
        val e = Env(blockReady = false)
        e.bl.confirmAllowList(listOf("com.android.settings"), e.proof(), e.now)
        e.probe.wins = listOf(WindowInfo("com.q.unchecked", "Main")); e.probe.fg = "com.q.unchecked"
        assertTrue(e.engine.isBlockedPackage("com.q.unchecked"))
        assertEquals(BlockReasons.BLOCKED_APP, e.engine.assessScreen().reason)
        assertTrue("읽기는 hidden_screen", e.engine.statusJson().getBoolean("hidden_screen"))
        val tap = FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.q.unchecked"); e.add(tap)
        e.presenter.outcome = ApprovalOutcome.DENIED // 작업 밖에서도 그 자리에서 여쭤본다. 허용하지 않으면 막힌 채다
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap"))); assertEquals(1, e.presenter.shown); assertEquals(0, tap.ran)
        // 알림도 버린다
        assertFalse(NotificationPolicy(e.store, e.knobs, e.bl).shouldForward("com.q.unchecked", false))
        assertTrue(NotificationPolicy(e.store, e.knobs, e.bl).shouldForward("com.android.settings", false))
        // 계획서의 앱 검사도 같은 판정
        assertFalse(e.engine.isOperable("com.q.unchecked")); assertTrue(e.engine.isOperable("com.android.settings"))
    }

    @Test fun newlyInstalledAppIsBlockedUntilAllowedAndK34OffAllowsNonFinancial() {
        val e = Env()
        assertTrue("K34 켬: 확인 대기(알림)", e.bl.onNewApp("com.q.fresh", "새 앱"))
        assertTrue(e.engine.isBlockedPackage("com.q.fresh")); assertTrue("com.q.fresh" in e.bl.pending())
        assertEquals(ChangeResult.Ok, e.bl.resolvePending("com.q.fresh", block = false, proof = e.proof(), nowMs = e.now))
        assertFalse(e.engine.isBlockedPackage("com.q.fresh"))
        // K34 끔(생체로만): 금융·의심 앱이 아니면 바로 허용, 의심 앱은 여전히 대기
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K34, "off", null))
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K34, "off", e.proof()))
        assertFalse(e.bl.onNewApp("com.q.memo2", "메모")); assertFalse(e.engine.isBlockedPackage("com.q.memo2"))
        assertTrue(e.bl.onNewApp("com.q.paywallet", "페이 월렛")); assertTrue(e.engine.isBlockedPackage("com.q.paywallet"))
    }

    @Test fun appsShownAtFirstSaveAreNotNewLaterEvenWithK34Off() {
        val e = Env(blockReady = false)
        val installed = listOf("com.q.kept" to "고른 앱", "com.q.skipped" to "안 고른 앱")
        e.bl.confirmAllowList(listOf("com.q.kept"), e.proof(), e.now, shown = installed.map { it.first })
        e.knobs.change(Knob.K34, "off", e.proof())
        assertTrue("저장 때 본 앱은 새 앱이 아니다", e.bl.reconcileInstalled(installed).isEmpty())
        assertTrue("체크하지 않은 앱이 K34 끔으로 저절로 허용되지 않는다", e.engine.isBlockedPackage("com.q.skipped"))
        assertTrue(e.bl.reconcileInstalled(installed + ("com.q.later" to "나중 앱")).isEmpty()) // K34 끔: 새 앱은 바로 허용(알림 없음)
        assertFalse(e.engine.isBlockedPackage("com.q.later"))
    }

    @Test fun callIntentIsCallKindSoItIsBiometricAndBlockedByK35() {
        val call = io.github.yesman9692.errandy.safety.direct.IntentEntry::class.java // 존재 확인용(항목은 아래 순수 함수로)
        assertTrue(call.name.isNotEmpty())
        fun entry(action: String) = io.github.yesman9692.errandy.safety.direct.IntentDefinitions.parse(
            """{"name":"x","description":"d","action":"$action","targets":["com.samsung.android.dialer"],"risk":"HIGH","schemes":["tel"]}""")
        val ok = entry("android.intent.action.CALL") as io.github.yesman9692.errandy.safety.direct.DefinitionResult.Ok
        assertEquals(OutKind.CALL, io.github.yesman9692.errandy.safety.direct.IntentOutKind.of(ok.entry, "tel:01000000000"))
        val dial = entry("android.intent.action.DIAL") as io.github.yesman9692.errandy.safety.direct.DefinitionResult.Ok
        assertNull("다이얼 화면만 여는 것은 통화가 아니다", io.github.yesman9692.errandy.safety.direct.IntentOutKind.of(dial.entry, "tel:010"))
        val e = Env()
        assertTrue(e.engine.biometricFor(OutKind.CALL))
        e.knobs.setVerified(Knob.K35, "on")
        e.add(FakeTool("phone_intent", Tier.DIRECT, Risk.HIGH, "com.samsung.android.dialer", "인텐트", kind = OutKind.CALL))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_intent"))); assertEquals(0, e.presenter.shown)
    }

    @Test fun accountDeletionAsksEveryTime() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.android.settings", "계정 삭제", kind = OutKind.ACCOUNT))
        e.send("phone_tap"); e.send("phone_tap")
        assertEquals("매번", 2, e.presenter.shown)
    }

    @Test fun financialDefaultListStaysBlockedUnlessPerAppExceptionOrK8Off() {
        val e = Env()
        val bank = "com.kbstar.kbbank"
        assertEquals(ChangeResult.Ok, e.bl.allow(listOf(bank), e.proof(), nowMs = e.now))
        assertTrue("허용 목록에 넣어도 금융 기본 목록은 차단", e.engine.isBlockedPackage(bank))
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K8, "off", null))
        e.knobs.change(Knob.K8, "off", e.proof())
        assertFalse("K8 끄면 허용 목록에 있는 금융 앱은 다룬다", e.engine.isBlockedPackage(bank))
        assertTrue("허용 목록에 없는 금융 앱은 여전히 차단", e.engine.isBlockedPackage("com.shinhan.sbanking"))
        e.knobs.change(Knob.K8, "on", null)
        assertTrue(e.engine.isBlockedPackage(bank))
        e.bl.allowFinancial(bank, e.proof(), nowMs = e.now)
        assertFalse(e.engine.isBlockedPackage(bank))
        e.bl.disallow(listOf(bank)); assertTrue("빼면 금융 예외도 함께 닫힌다", e.engine.isBlockedPackage(bank))
    }

    @Test fun systemComponentsAreOutsideTheAllowList() {
        val e = Env(blockReady = false)
        e.bl.confirmAllowList(emptyList(), null, e.now)
        for (p in listOf("com.android.systemui", "com.sec.android.app.launcher", "com.samsung.android.honeyboard", "com.anthropic.claude",
            OwnIdentity.packageName, "com.android.permissioncontroller", "android"))
            assertFalse(p, e.engine.isBlockedPackage(p))
        SystemComponents.runtimeExtra = { setOf("com.q.mykeyboard") }
        try { assertFalse(e.engine.isBlockedPackage("com.q.mykeyboard")) } finally { SystemComponents.runtimeExtra = { emptySet() } }
        assertTrue("설정 앱은 보통 앱(허용 목록 대상)", e.engine.isBlockedPackage("com.android.settings"))
        assertTrue("자기 앱 창은 차단이 아니라 보호 화면", ProtectedScreens.isProtected(WindowInfo(OwnIdentity.packageName, "Home")))
    }

    @Test fun initialChecksFollowLevel() {
        val installed = listOf("com.android.settings" to "설정", "com.kakao.talk" to "카카오톡", "com.kbstar.kbbank" to "KB스타뱅킹", "com.q.paybox" to "페이박스", "com.android.chrome" to "Chrome", "com.google.android.apps.maps" to "지도")
        // 6.1: 맡길 정도와 상관없이 같다. 앱 서랍에 없는 것은 고르지 않는다
        assertEquals(setOf("com.android.settings", "com.google.android.apps.maps"), InitialAllowList.preset(installed, installed.map { it.first }.toSet()))
        assertEquals(setOf("com.google.android.apps.maps"), InitialAllowList.preset(installed, setOf("com.google.android.apps.maps", "com.android.chrome", "com.kakao.talk")))
    }

    // ---------- V-FR-032 / V-AC-054: 읽기 전용 ----------
    @Test fun readOnlyRejectsWritesAtGlobalGateButAllowsViewing() {
        val e = Env()
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.android.settings"))
        val alarm = e.add(FakeTool("phone_alarm_set", Tier.DIRECT, Risk.LOW_WRITE))
        val read = e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        val open = e.add(FakeTool("phone_open_app", Tier.SIDE, Risk.READ))
        e.add(FakeTool("phone_plan", Tier.DIRECT, Risk.LOW_WRITE)); e.add(FakeTool("phone_reply_notification", Tier.DIRECT, Risk.HIGH))
        e.add(FakeTool("phone_mystery", Tier.FULL, Risk.READ))
        e.knobs.change(Knob.K30, "read_only", null) // 내리기는 바로
        for (t in listOf("phone_tap", "phone_alarm_set", "phone_reply_notification", "phone_mystery")) assertEquals(t, ErrorCodes.READ_ONLY_MODE, err(e.send(t)))
        assertEquals("SA-FR-151", ErrorCodes.PLAN_DISABLED, err(e.send("phone_plan")))
        assertEquals(0, tap.ran + alarm.ran); assertEquals("창 없음", 0, e.presenter.shown)
        assertTrue(e.send("phone_read_screen").getBoolean("ok")); assertTrue(e.send("phone_open_app").getBoolean("ok"))
        assertEquals(2, read.ran + open.ran)
        assertEquals("올리기는 생체", ChangeResult.NeedBiometric, e.knobs.change(Knob.K30, "full", null))
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K30, "full", e.proof()))
        assertTrue(e.send("phone_tap").getBoolean("ok"))
        e.store.putString("knob.k30", "garbage"); assertTrue("깨진 값 = 읽기 전용", e.knobs.readOnly)
    }

    // ---------- 기획서 6.1: 3단계 표(K30·K36 두 값만) ----------
    @Test fun levelTableMatchesSpec() {
        val t = (1..3).associateWith { LevelPresets.apply(it) }
        assertEquals(listOf("read_only", "full", "full"), (1..3).map { t[it]!![Knob.K30] })
        assertEquals(listOf(null, "user", "errandy"), (1..3).map { t[it]!![Knob.K36] })
        for (lv in 1..3) {
            assertTrue("단계는 K30·K36만 건드린다", t[lv]!!.keys.all { it == Knob.K30 || it == Knob.K36 })
        }
        assertEquals(listOf(1, 2, 3, 2), listOf(("read_only" to "errandy"), ("full" to "user"), ("full" to "errandy"), ("full" to "off")).map { LevelPresets.levelOf(it.first, it.second) })
    }



    @Test fun payMoneyInstallCallAreAlwaysBiometricWhateverK2() {
        val e = Env()
        for (v in listOf("all_bio", "default")) {
            e.knobs.setVerified(Knob.K2, v)
            for (kind in listOf(OutKind.PAY, OutKind.MONEY, OutKind.INSTALL, OutKind.CALL)) assertTrue("$v $kind", e.engine.biometricFor(kind))
            assertEquals("$v SEND", v == "all_bio", e.engine.biometricFor(OutKind.SEND))
        }
        e.knobs.setVerified(Knob.K2, "default"); assertTrue(e.engine.biometricFor(OutKind.ACCOUNT))
        assertEquals("minimum 값은 없어졌다(SA-FR-103)", ChangeResult.Rejected("unknown_value"), e.knobs.change(Knob.K2, "minimum", e.proof()))
        assertEquals("옛 all_tap 값은 없다", ChangeResult.Rejected("unknown_value"), e.knobs.change(Knob.K2, "all_tap", e.proof()))
    }

    // ---------- V-FR-030 / V-AC-052: 받는 사람 필수 ----------
    private fun planEnv(resolve: (String) -> AppRes): Env { val e = Env(); e.add(PlanTool(e.engine, resolve) { e.now }); return e }
    private fun base(apps: List<String>) = JSONObject().put("title", "t").put("steps", JSONArray(listOf("s"))).put("apps", JSONArray(apps))

    @Test fun sendWithoutRecipientNeedsK31() {
        val e = planEnv { AppRes.Found("com.kakao.talk", "카카오톡") }
        val a = base(listOf("카카오톡")).put("send", JSONArray().put(JSONObject().put("app", "카카오톡").put("count", 2)))
        val r = e.send("phone_plan", a, ch = "c").getJSONObject("result")
        assertTrue(r.getBoolean("plan_rejected")); assertEquals("send", r.getString("key")); assertEquals("to_required", r.getString("reason"))
        assertEquals(0, e.presenter.shown)
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K31, "on", null))
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K31, "on", e.proof()))
        val ok = e.send("phone_plan", a, ch = "c").getJSONObject("result")
        assertTrue(ok.toString(), ok.getBoolean("granted")); assertTrue(e.presenter.lastPrompt.contains("받는 사람 제한 없음"))
        assertFalse(ok.getJSONObject("scope").getJSONArray("send").getJSONObject(0).getBoolean("to_limited"))
    }

    // ---------- V-FR-054 / V-AC-071: 돈·설치·통화 범위 ----------
    private val resolver: (String) -> AppRes = { n ->
        when (n) {
            "예시 송금" -> AppRes.Found("com.q.remit", "예시 송금")
            "전화" -> AppRes.Found(dialer, "전화")
            "Play 스토어" -> AppRes.Found("com.android.vending", "Play 스토어")
            else -> AppRes.NotFound
        }
    }

    @Test fun moneyAndCallPlanMatchesGoldenAndRunsWithoutWindowInsideScope() {
        val e = planEnv(resolver)
        e.bl.allow(listOf("com.q.remit", dialer), e.proof(), nowMs = e.now)
        val g = io.github.yesman9692.errandy.contracts.testing.Golden.load("plan", "ok_granted_money_call")
        val r = e.send("phone_plan", JSONObject(g.argsJson), ch = "c")
        assertTrue(r.toString(), r.getBoolean("ok"))
        val want = JSONObject((g.result as io.github.yesman9692.errandy.contracts.CoreResult.Ok).json)
        assertEquals(want.getJSONObject("scope").toString(), r.getJSONObject("result").getJSONObject("scope").toString())
        assertTrue("경고 색 줄", e.presenter.lastPrompt.contains("[경고] 송금") && e.presenter.lastPrompt.contains("[경고] 전화"))
        val shown = e.presenter.shown
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.q.remit", "보내기", kind = OutKind.MONEY, value = krw(20_000), recipient = "예시 받는 분"))
        val t = e.send("phone_tap", ch = "c")
        // SA-FR-113: 돈이 나가는 일은 계획에 들어 있어도 지문을 묻는다
        assertTrue(t.toString(), t.getBoolean("ok")); assertEquals(shown + 1, e.presenter.shown); assertTrue(e.presenter.lastBio)
        val afterMoney = e.presenter.shown
        e.tools.remove("phone_tap"); e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, dialer, "통화", kind = OutKind.CALL, recipient = "예시 연락처"))
        assertTrue(e.send("phone_tap", ch = "c").getJSONObject("result").has("plan_used")); assertEquals(afterMoney, e.presenter.shown)
        // 계획 없이(다른 기기) 하면 개별 생체
        e.send("phone_tap", ch = "other"); assertEquals(afterMoney + 1, e.presenter.shown); assertTrue(e.presenter.lastBio)
    }

    @Test fun callNeedsToAndDialerOnlyInCallScope() {
        val e = planEnv(resolver)
        e.bl.allow(listOf("com.q.remit", dialer), e.proof(), nowMs = e.now)
        val g = io.github.yesman9692.errandy.contracts.testing.Golden.load("plan", "marker_plan_rejected_call_no_to")
        val r = e.send("phone_plan", JSONObject(g.argsJson), ch = "c").getJSONObject("result")
        assertEquals("call", r.getString("key")); assertEquals("to_required", r.getString("reason"))
        // K35(설치·전화 안 하기) 켬이면 설치·전화는 계획에도 못 넣는다
        e.knobs.setVerified(Knob.K35, "on")
        val m = base(listOf("전화")).put("call", JSONArray().put(JSONObject().put("to", "엄마").put("count", 1)))
        assertEquals("turned_off", e.send("phone_plan", m, ch = "c").getJSONObject("result").getString("reason"))
    }

    @Test fun installScopeUsesStoreApp() {
        val e = planEnv(resolver)
        e.bl.allow(listOf("com.android.vending"), e.proof(), nowMs = e.now)
        val a = base(listOf("Play 스토어")).put("install", JSONObject().put("store_app", "Play 스토어").put("count", 1))
        val r = e.send("phone_plan", a, ch = "c")
        assertEquals(1, r.getJSONObject("result").getJSONObject("scope").getInt("install"))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.android.vending", "설치", kind = OutKind.INSTALL))
        val shown = e.presenter.shown
        assertEquals("install", e.send("phone_tap", ch = "c").getJSONObject("result").getJSONObject("plan_used").getString("kind"))
        assertEquals(shown, e.presenter.shown)
        e.send("phone_tap", ch = "c"); assertEquals("횟수 소진 뒤 개별 승인", shown + 1, e.presenter.shown)
    }

    // ---------- V-FR-033·047·048 / V-AC-057·066·067: 자기 앱 화면 ----------
    @Test fun k33OffProtectsAllOwnWindowsEvenWithMarker() {
        assertFalse(OwnRules.allowed(flagActive = false, hasMarker = true, parentAllowed = false, selfUi = false))
        assertTrue(OwnRules.allowed(flagActive = false, hasMarker = true, parentAllowed = false, selfUi = true))
        assertFalse("깃발이 서 있으면 K33 켬이어도 보호", OwnRules.allowed(flagActive = true, hasMarker = true, parentAllowed = false, selfUi = true))
        assertTrue("표식 없는 창(연결 승인·온보딩·토큰)은 보호", ProtectedScreens.isProtected(WindowInfo(OwnIdentity.packageName, "Consent", ownAllowed = false)))
        val e = Env()
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K33, "on", null))
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K33, "on", e.proof()))
        assertEquals("끄기는 바로", ChangeResult.Ok, e.knobs.change(Knob.K33, "off", null))
    }

    @Test fun homeScreenOnlyAgentOkElementsAreOperable() {
        val pre = OwnIdentity.resourcePackage + ":id/"
        for (id in OwnUiCatalog.AGENT_OK) assertNull(id, OwnRules.elementDenial(listOf(pre + id), safetyScreen = false))
        for (id in OwnUiCatalog.SENSITIVE) assertEquals(id, OwnUi.SENSITIVE_REASON, OwnRules.elementDenial(listOf(pre + id), safetyScreen = false))
        assertEquals("미등록 요소 거부", OwnUi.UNREGISTERED_REASON, OwnRules.elementDenial(listOf(pre + "home_secret_new_button", null), safetyScreen = false))
        assertEquals(OwnUi.UNREGISTERED_REASON, OwnRules.elementDenial(listOf(null, null), safetyScreen = false))
        assertNull("등록 요소 안의 글자 노드도 됨", OwnRules.elementDenial(listOf(null, pre + "home_emergency_stop"), safetyScreen = false))
        assertEquals("사람 전용 표식이 먼저", OwnUi.SENSITIVE_REASON, OwnRules.elementDenial(listOf(pre + "own_sensitive", pre + "home_refresh"), safetyScreen = false))
        // 안전 설정 화면은 개정 7(표식만)
        assertNull(OwnRules.elementDenial(listOf(null, pre + "whatever"), safetyScreen = true))
        assertEquals(OwnUi.MASKED_REASON, OwnRules.elementDenial(listOf(pre + "own_masked"), safetyScreen = true))
    }

    // ---------- V-FR-035 / V-AC-058: 옛 폰비서 공존 보호(개발판) ----------
    @Test fun coexistingOldAgentWindowsAreProtectedInDebugBuild() {
        val set = io.github.yesman9692.errandy.safety.CoexistDefaults.packages()
        if (set.isEmpty()) return // 릴리스 묶음(U-14) 또는 로컬 목록 파일이 없는 빌드: 공존 보호 없음
        OwnIdentity.setCoexistProtected(set)
        val old = set.first()
        assertTrue(ProtectedScreens.isProtected(WindowInfo(old, "ApprovalActivity")))
        assertTrue(io.github.yesman9692.errandy.safety.tools.screen.SystemProtection.isProtectedPackage(old))
        OwnIdentity.setCoexistProtected(emptySet())
        assertFalse(ProtectedScreens.isProtectedPackage(old))
    }
}
