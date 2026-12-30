package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.testing.Golden
import io.github.yesman9692.errandy.safety.tools.SettingsGetTool
import io.github.yesman9692.errandy.safety.tools.SettingsRequestTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1 설정 변경 시험: `settings_get`·`settings_request`(V-FR-052, V-AC-069), 바닥(V-AC-068), 남용 대책(설계서 3.12 표). */
class P1SettingsTest {
    private class Rig(startLevel: Int = 2) {
        val e = Env()
        val levels = LevelStore(e.knobs)
        val limiter = SettingsRequestLimiter { e.now }
        val apps = mapOf(
            "예시 쇼핑" to AppRef("com.q.shop", "예시 쇼핑", financial = false, suspicious = false),
            "KB스타뱅킹" to AppRef("com.kbstar.kbbank", "KB스타뱅킹", financial = true, suspicious = false),
            "페이워치" to AppRef("com.q.paywatch", "페이워치", financial = false, suspicious = true),
        )
        init {
            LevelPresets.apply(startLevel).forEach { (k, v) -> e.knobs.setVerified(k, v) }
            e.add(SettingsGetTool(e.engine, levels))
            e.add(SettingsRequestTool(e.engine, levels, SettingsApplier(e.knobs, e.bl), limiter) { apps[it] })
        }
        fun req(vararg ch: Pair<String, Any>, reason: String? = "사용자가 요청"): JSONObject {
            val a = JSONArray(); ch.forEach { (k, v) -> a.put(JSONObject().put("key", k).put("value", v)) }
            val o = JSONObject().put("changes", a); reason?.let { o.put("reason", it) }
            return e.send("phone_settings_request", o, ch = "dev1")
        }
    }
    private fun err(r: JSONObject) = r.optString("error")

    @Test fun settingsGetHasGoldenShape() {
        val r = Rig()
        val got = r.e.send("phone_settings_get").getJSONObject("result")
        val want = JSONObject((Golden.load("settings_get", "ok").result as CoreResult.Ok).json)
        assertEquals(want.keyz(), got.keyz())
        assertEquals(want.getJSONObject("settings").keyz(), got.getJSONObject("settings").keyz())
        for (k in listOf("K1", "K2", "K7", "K8", "K31", "K33", "K34", "K35", "K36", "K22"))
            assertEquals(k, want.getJSONObject("settings").getString(k), got.getJSONObject("settings").getString(k))
        assertEquals("together", got.getString("level")); assertEquals(0, got.getJSONArray("customized").length())
        assertEquals("허용 앱은 이름 없이 수만", r.e.bl.allowed().size, got.getInt("allowed_app_count"))
    }

    @Test fun tighteningAppliesImmediatelyWithoutWindow() {
        val r = Rig()
        val res = r.req(RequestableSettings.LEVEL to "view").getJSONObject("result")
        assertEquals("none", res.getString("approval")); assertEquals(0, r.e.presenter.shown)
        assertEquals(Golden.load("settings_request", "ok_tighten_applied").let { JSONObject((it.result as CoreResult.Ok).json).keyz() }, res.keyz())
        assertTrue(r.e.knobs.readOnly)
        assertEquals("level", res.getJSONArray("applied").getJSONObject(0).getString("key"))
    }

    @Test fun looseningShowsBiometricWindowWithRequesterAndBeforeAfter() {
        val r = Rig()
        val res = r.req(RequestableSettings.SEND_NO_RECIPIENT to "on", RequestableSettings.FINAL_TAP to "errandy", reason = "덜 묻게").getJSONObject("result")
        assertEquals(1, r.e.presenter.shown); assertTrue("항상 생체", r.e.presenter.lastBio)
        val w = r.e.presenter.lastPrompt
        assertTrue(w, w.contains("Claude의 요청 — 연결 기기") && w.contains("K31") && w.contains("→") && w.contains("참고용") && w.contains("덜 묻게"))
        assertEquals("biometric", res.getString("approval"))
        val want = JSONObject((Golden.load("settings_request", "ok_loosen_approved").result as CoreResult.Ok).json)
        assertEquals(want.keyz(), res.keyz())
        assertEquals("on", r.e.knobs.get(Knob.K31)); assertEquals("errandy", r.e.knobs.get(Knob.K36))
        assertEquals("K36은 단계가 정하므로 따로 고친 값이 아니다", setOf("K31"), r.levels.customized())
        assertEquals(2, res.getInt("loosen_requests_left_1h"))
    }

    @Test fun denialStartsCooldownAndThreeDenialsInAnHourMeanOneHour() {
        val r = Rig(); r.e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals(ErrorCodes.APPROVAL_DENIED, err(r.req(RequestableSettings.SELF_UI to "on", RequestableSettings.FINAL_TAP to "errandy")))
        assertEquals("user", r.e.knobs.get(Knob.K36))
        val shown = r.e.presenter.shown
        assertEquals(ErrorCodes.SETTINGS_COOLDOWN, err(r.req(RequestableSettings.FINAL_TAP to "errandy"))); assertEquals("창 없음", shown, r.e.presenter.shown)
        assertEquals("조이는 요청은 대기 중에도 된다", "none", r.req(RequestableSettings.FINAL_TAP to "off").getJSONObject("result").getString("approval"))
        r.e.now += 10 * 60_000L + 1
        r.req(RequestableSettings.FINAL_TAP to "errandy"); r.e.now += 10 * 60_000L + 1
        r.req(RequestableSettings.FINAL_TAP to "errandy") // 3번째 거절(그러나 1시간 3번 요청 한도에도 걸림)
        r.e.now += 30 * 60_000L
        assertEquals(ErrorCodes.SETTINGS_COOLDOWN, err(r.req(RequestableSettings.FINAL_TAP to "errandy")))
    }

    @Test fun atMostThreeLooseningRequestsPerHour() {
        val r = Rig()
        r.req(RequestableSettings.NEW_APP_BLOCK to "off"); r.req(RequestableSettings.FINAL_TAP to "errandy"); r.req(RequestableSettings.SEND_NO_RECIPIENT to "on")
        assertEquals(3, r.e.presenter.shown)
        r.e.now += 37 * 60_000L
        val over = r.req(RequestableSettings.SELF_UI to "on")
        assertEquals("거절이 아니라 한도(S2)", ErrorCodes.SETTINGS_LIMIT, err(over)); assertEquals("limit reached; try again in 23 minutes", over.optString("detail"))
        assertEquals(3, r.e.presenter.shown)
        r.e.now += 22 * 60_000L + 30_000L
        assertEquals("limit reached; try again in 1 minute", r.req(RequestableSettings.SELF_UI to "on").optString("detail"))
        r.e.now += 30_000L
        assertTrue(r.req(RequestableSettings.SELF_UI to "on").getBoolean("ok"))
    }

    @Test fun floorAndUnknownKeysAreNotRequestableWithoutWindow() {
        val r = Rig()
        for (k in listOf("emergency_stop", "pause", "K18", "K5", "biometric_for_payment", "plan_feature", "K27", "K28", "K4", "K30", "MODE"))
            assertEquals(k, ErrorCodes.SETTING_NOT_REQUESTABLE, err(r.req(k to "off")))
        assertEquals(0, r.e.presenter.shown)
    }

    @Test fun malformedRequestsAreInvalidArgsWithFixedDetail() {
        val r = Rig()
        val g = Golden.load("settings_request", "err_invalid_args_too_many")
        val res = r.e.send("phone_settings_request", JSONObject(g.argsJson), ch = "dev1")
        assertEquals(ErrorCodes.INVALID_ARGS, err(res)); assertEquals((g.result as CoreResult.Err).detail, res.optString("detail"))
        assertEquals(ErrorCodes.INVALID_ARGS, err(r.req(RequestableSettings.FINAL_TAP to "2h")))
        assertEquals(ErrorCodes.INVALID_ARGS, err(r.req(RequestableSettings.ALLOW_APPS to JSONArray(listOf("a", "b", "c", "d")))))
        assertEquals(ErrorCodes.INVALID_ARGS, err(r.req(RequestableSettings.OTP_MASK to "all6"))) // 사람 전용 값
        assertEquals("숫자 단계는 받지 않는다(기획서 6.4)", ErrorCodes.INVALID_ARGS, err(r.req(RequestableSettings.LEVEL to 3)))
        assertEquals(ErrorCodes.INVALID_ARGS, err(r.req(RequestableSettings.SCOPE to "risky")))
        assertEquals(0, r.e.presenter.shown)
    }

    @Test fun allowingFinancialOrSuspiciousAppCarriesBiggestWarningAndSecondConfirm() {
        val r = Rig()
        r.e.presenter.allowScope = io.github.yesman9692.errandy.safety.policy.AllowScope.ALWAYS // 사람이 "계속"을 고른 경우(값이 비면 이번 작업만 - 리뷰 M-1)
        val res = r.req(RequestableSettings.ALLOW_APPS to JSONArray(listOf("KB스타뱅킹", "페이워치", "예시 쇼핑"))).getJSONObject("result")
        val w = r.e.presenter.lastPrompt
        assertTrue(w, w.contains("[가장 큰 경고] 금융·결제·인증 앱 'KB스타뱅킹'") && w.contains("[따로 확인] 'KB스타뱅킹'"))
        assertTrue(w.contains("'페이워치'은(는) 금융 앱으로 보입니다"))
        assertEquals(3, res.getJSONArray("applied").getJSONObject(0).getInt("added"))
        assertFalse("금융 예외까지 열림", r.e.engine.isBlockedPackage("com.kbstar.kbbank"))
        assertFalse(r.e.engine.isBlockedPackage("com.q.shop"))
        // 빼기는 조이기 = 바로
        assertEquals("none", r.req(RequestableSettings.DENY_APPS to JSONArray(listOf("KB스타뱅킹"))).getJSONObject("result").getString("approval"))
        assertTrue(r.e.engine.isBlockedPackage("com.kbstar.kbbank"))
        // K7·K8·K34 끄기도 가장 큰 경고
        r.req(RequestableSettings.FIN_BLOCK to "off"); assertTrue(r.e.presenter.lastPrompt.contains("[가장 큰 경고] 금융·결제·인증 앱 차단을 끕니다"))
    }

    private fun Rig.allow(vararg names: String) = req(RequestableSettings.ALLOW_APPS to JSONArray(names.toList()))

    /** S1: 못 찾은 것은 느슨한 요청 3번에 세지 않는다. */
    @Test fun unknownAppNamesDoNotUseUpTheThreeRequests() {
        val r = Rig()
        repeat(2) { assertEquals(ErrorCodes.APP_NOT_FOUND, err(r.allow("없는 앱 $it"))) }
        assertTrue(r.req(RequestableSettings.SEND_NO_RECIPIENT to "on").getBoolean("ok")); assertEquals(1, r.e.presenter.shown)
        val res = r.allow("예시 쇼핑")
        assertTrue(res.toString(), res.getBoolean("ok")); assertEquals("네 번째 요청이 창을 띄운다", 2, r.e.presenter.shown)
        assertEquals(1, res.getJSONObject("result").getInt("loosen_requests_left_1h"))
    }

    @Test fun unknownAppNamesHaveTheirOwnLimitOfTenPerHour() {
        val r = Rig()
        repeat(10) { assertEquals(ErrorCodes.APP_NOT_FOUND, err(r.allow("없는 은행 $it"))) }
        val over = r.allow("또 없는 앱")
        assertEquals(ErrorCodes.SETTINGS_LIMIT, err(over)); assertEquals("limit reached; try again in 60 minutes", over.optString("detail"))
        assertTrue("바른 요청은 막히지 않는다", r.allow("예시 쇼핑").getBoolean("ok"))
        r.e.now += 60 * 60_000L
        assertEquals(ErrorCodes.APP_NOT_FOUND, err(r.allow("또 없는 앱")))
    }

    /** S4·S6: 몇 번째를 못 찾았는지만 알리고, 하나라도 없으면 아무것도 바꾸지 않는다. */
    @Test fun notFoundDetailGivesPositionsOnlyAndChangesNothing() {
        val r = Rig(); val before = r.e.bl.allowed()
        val one = r.allow("예시 쇼핑", "없는 앱", "페이워치")
        assertEquals(ErrorCodes.APP_NOT_FOUND, err(one)); assertEquals("allow_apps: not found: 2", one.optString("detail"))
        val two = r.allow("예시 쇼핑", "없는 앱", "또 없는 앱")
        assertEquals("allow_apps: not found: 2, 3", two.optString("detail"))
        assertEquals(before, r.e.bl.allowed()); assertEquals(0, r.e.presenter.shown)
        for (x in listOf(one, two)) assertNoAppNames(r, x)
    }

    /** S5·S6: 이미 허용된 앱은 적힌 순서로 알린다. 모두 허용돼 있으면 창이 없다. */
    @Test fun alreadyAllowedAppsAreReportedByPosition() {
        val r = Rig(); r.e.presenter.allowScope = AllowScope.ALWAYS
        val first = r.allow("예시 쇼핑")
        assertFalse("새로 허용한 것뿐이면 싣지 않는다", first.getJSONObject("result").has("already_allowed"))
        val shown = r.e.presenter.shown
        val all = r.allow("예시 쇼핑")
        assertEquals("none", all.getJSONObject("result").getString("approval")); assertEquals("창 없음", shown, r.e.presenter.shown)
        assertEquals("[1]", all.getJSONObject("result").getJSONArray("already_allowed").toString())
        val mixed = r.allow("페이워치", "예시 쇼핑")
        assertEquals("[2]", mixed.getJSONObject("result").getJSONArray("already_allowed").toString())
        assertEquals(1, mixed.getJSONObject("result").getJSONArray("applied").getJSONObject(0).getInt("added"))
        for (x in listOf(first, all, mixed)) assertNoAppNames(r, x)
    }

    private fun assertNoAppNames(r: Rig, res: JSONObject) {
        for (a in r.apps.values) { assertFalse(res.toString(), res.toString().contains(a.pkg)); assertFalse(res.toString(), res.toString().contains(a.label)) }
    }

    @Test fun lockedStoppedAndBusyAndTimeout() {
        val r = Rig()
        r.e.probe.locked = true
        assertEquals(ErrorCodes.LOCKED, err(r.req(RequestableSettings.FINAL_TAP to "errandy"))); r.e.probe.locked = false
        r.e.presenter.outcome = ApprovalOutcome.TIMEOUT
        assertEquals(ErrorCodes.APPROVAL_TIMEOUT, err(r.req(RequestableSettings.FINAL_TAP to "errandy")))
        assertEquals("시간 초과도 거절로 셈", ErrorCodes.SETTINGS_COOLDOWN, err(r.req(RequestableSettings.FINAL_TAP to "errandy")))
        r.e.engine.stopNow()
        assertEquals(ErrorCodes.STOPPED_BY_USER, err(r.req(RequestableSettings.FINAL_TAP to "off")))
        val lim = SettingsRequestLimiter { 0L }
        assertEquals(null, lim.tryBeginLoosen()); assertEquals("한 번에 하나", ErrorCodes.BUSY, lim.tryBeginLoosen())
    }

    @Test fun levelRequestAppliesWholeRowAndLoweringIsImmediate() {
        val r = Rig()
        val up = r.req(RequestableSettings.LEVEL to "handle").getJSONObject("result")
        assertEquals("biometric", up.getString("approval")); assertEquals(3, r.levels.current())
        assertEquals("errandy", r.e.knobs.get(Knob.K36)); assertEquals("단계는 다른 손잡이를 건드리지 않는다", "off", r.e.knobs.get(Knob.K31))
        assertTrue(r.e.presenter.lastPrompt, r.e.presenter.lastPrompt.contains("함께하기") && r.e.presenter.lastPrompt.contains("맡기기"))
        val shown = r.e.presenter.shown
        val down = r.req(RequestableSettings.LEVEL to "view").getJSONObject("result")
        assertEquals("none", down.getString("approval")); assertEquals(shown, r.e.presenter.shown)
        assertTrue(r.e.knobs.readOnly); assertEquals("보기만에서도 돌아올 단계를 위해 K36은 그대로", "errandy", r.e.knobs.get(Knob.K36))
        assertEquals("on", r.e.knobs.get(Knob.K7))
    }

    /** 기획서 6.4·6.1: 보기만에서 올리는 것은 늘 지문 창을 거친다(옛 "Claude는 보기만을 켜기만 한다"는 K30 키가 요청에서 빠지면서 level 요청 한 길로 합쳐졌다). */
    @Test fun leavingViewOnlyByRequestAlwaysAsksForFingerprint() {
        for (target in listOf("together", "handle")) {
            val denied = Rig(1); denied.e.presenter.outcome = ApprovalOutcome.DENIED
            assertEquals(target, ErrorCodes.APPROVAL_DENIED, err(denied.req(RequestableSettings.LEVEL to target)))
            assertEquals(1, denied.e.presenter.shown); assertTrue(denied.e.presenter.lastBio); assertTrue(denied.e.knobs.readOnly)
            val ok = Rig(1)
            assertEquals("biometric", ok.req(RequestableSettings.LEVEL to target).getJSONObject("result").getString("approval"))
            assertFalse(ok.e.knobs.readOnly); assertEquals(SafetyLevels.levelOf(target), ok.levels.current())
        }
    }

    @Test fun settingsChangeEndsLivePlan() {
        val r = Rig()
        r.e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf("com.coupang.eats"), payPkg = "com.coupang.eats", payMax = krw(1000), payCount = 1), "dev1", r.e.now))
        r.e.knobs.onChanged = { r.e.engine.endPlan(PlanEnd.SETTINGS) } // 조립(PolicyRuntime)과 같게
        val res = r.req(RequestableSettings.FINAL_TAP to "errandy").getJSONObject("result")
        assertTrue(res.getBoolean("plan_ended")); assertFalse(r.e.engine.hasPlan())
    }
}
