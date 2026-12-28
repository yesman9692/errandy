package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.policy.PlanGrant
import io.github.yesman9692.errandy.safety.policy.PlanSpec
import io.github.yesman9692.errandy.safety.policy.SendLine
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.ChangeSource
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.InMemoryStore
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.direct.IntentListTool
import io.github.yesman9692.errandy.safety.tools.direct.IntentTool
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** phone_intent / phone_intent_list (spec 5.15, FR-042~047, AC-230~239, T17, K26)와 0.2.4 보강(M-15, 개발자 옵션 보호 화면). */
class IntentTest {
    private class FakeBackend(var targets: List<IntentTarget>, var locked: Boolean = false) : IntentBackend {
        val launched = ArrayList<IntentTarget>()
        val launchedExtras = ArrayList<Map<String, Any>>()
        var resolves = 0
        override fun resolve(entry: IntentEntry, extras: Map<String, Any>, data: String?): List<IntentTarget> { resolves++; return targets }
        override fun launch(entry: IntentEntry, extras: Map<String, Any>, data: String?, target: IntentTarget) { launched.add(target); launchedExtras.add(extras) }
        override fun isLocked() = locked
    }

    private val settings = IntentTarget("com.android.settings", "com.android.settings.wifi.WifiSettings", "설정")
    private val log = ArrayList<DirectLogEntry>()

    private class Rig(val env: Env, val allow: IntentAllowList, val backend: FakeBackend) {
        fun define(def: String): IntentEntry {
            val r = IntentDefinitions.parse(def) as DefinitionResult.Ok
            assertEquals(ChangeResult.Ok, allow.upsert(r.entry, env.proof()))
            return r.entry
        }
        fun call(name: String, extras: String? = null, data: String? = null, raw: JSONObject? = null): JSONObject {
            val a = raw ?: JSONObject().put("name", name).apply {
                if (extras != null) put("extras", JSONObject(extras)); if (data != null) put("data", data)
            }
            return env.send("phone_intent", a)
        }
    }

    private fun rig(blockReady: Boolean = true, targets: List<IntentTarget> = listOf(settings)): Rig {
        val env = Env(blockReady)
        val allow = IntentAllowList(env.store, clock = { env.now })
        val backend = FakeBackend(targets)
        env.add(IntentTool(allow, backend, log::add, TestTexts.ko))
        env.add(IntentListTool(allow))
        return Rig(env, allow, backend)
    }

    private fun def(name: String, risk: String = "READ", extras: String = "", schemes: String = "", targets: String = """["com.android.settings"]""",
                    action: String = "android.settings.WIFI_SETTINGS", kind: String = "activity"): String =
        """{"name":"$name","description":"시험 항목","action":"$action","kind":"$kind","targets":$targets,"risk":"$risk"""" +
            (if (extras.isNotEmpty()) ""","extras":$extras""" else "") + (if (schemes.isNotEmpty()) ""","schemes":$schemes""" else "") + "}"

    private val strInt = """{"label":{"type":"string","max":20},"level":{"type":"int","min":0,"max":10}}"""

    // ---------- 기본 목록 ----------
    @Test fun defaultsAreFourSettingsScreensReadOnlyAndEnabled() {
        val a = IntentAllowList(InMemoryStore())
        val e = a.entries()
        assertEquals(listOf("settings_wifi", "settings_bluetooth", "settings_display", "settings_sound"), e.map { it.name })
        e.forEach {
            assertTrue(it.enabled); assertEquals(IntentRisk.READ, it.risk); assertEquals(setOf("com.android.settings"), it.targets)
            assertTrue(it.extras.isEmpty()); assertTrue(it.schemes.isEmpty())
        }
    }

    @Test fun defaultsAddedByLaterUpdateComeInDisabled() {
        val store = InMemoryStore()
        IntentAllowList(store).entries() // 처음: v1 기본 4개
        val newer = IntentDefaults.ALL + DefaultIntent(2, def("settings_nfc", action = "android.settings.NFC_SETTINGS"))
        val a2 = IntentAllowList(store, newer, 2)
        val nfc = a2.entries().first { it.name == "settings_nfc" }
        assertFalse(nfc.enabled)
        assertNull("꺼진 항목은 호출에서 찾아지지 않는다", a2.find("settings_nfc"))
        val env = Env()
        assertEquals(ChangeResult.NeedBiometric, a2.setEnabled("settings_nfc", true, null))
        assertEquals(ChangeResult.Ok, IntentAllowList(store, newer, 2, { env.now }).setEnabled("settings_nfc", true, env.proof()))
    }

    @Test fun corruptStoreMeansEmptyList() {
        val store = InMemoryStore().apply { putString("intent.list", "{not json") }
        val a = IntentAllowList(store)
        assertTrue(a.state().corrupt); assertTrue(a.entries().isEmpty()); assertNull(a.find("settings_wifi"))
        store.putString("intent.list", """[{"def":{"name":"x","description":"d","action":"android.settings.ACCESSIBILITY_SETTINGS","targets":["com.android.settings"],"risk":"READ"},"enabled":true}]""")
        // 저장된 글도 같은 검증을 다시 거친다: 못 넘는 항목만 버리고 나머지는 유지
        val good = """{"def":{"name":"ok_item","description":"d","action":"android.settings.WIFI_SETTINGS","targets":["com.android.settings"],"risk":"READ"},"enabled":true}"""
        store.putString("intent.list", """[{"def":{"name":"x","description":"d","action":"android.settings.ACCESSIBILITY_SETTINGS","targets":["com.android.settings"],"risk":"READ"},"enabled":true},$good]""")
        val a2 = IntentAllowList(store)
        assertFalse(a2.state().corrupt); assertEquals(listOf("ok_item"), a2.entries().map { it.name })
    }

    @Test fun corruptStateHasAWayOut() {
        val store = InMemoryStore().apply { putString("intent.list", "{not json") }
        val a = IntentAllowList(store)
        val e = (IntentDefinitions.parse(def("fresh")) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.Rejected("store_corrupt"), a.upsert(e, Env().proof()))
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), a.clearAll(ChangeSource.REMOTE))
        assertTrue(a.state().corrupt)
        assertEquals(ChangeResult.Ok, a.clearAll()) // 조이는 쪽이라 인증 없이
        assertFalse(a.state().corrupt); assertTrue("기본 항목을 다시 채우지 않는다", a.entries().isEmpty())
    }

    @Test fun nullExtraIsRejected() {
        val r = rig(); r.define(def("nullable", extras = """{"k":{"type":"string","max":5}}"""))
        assertEquals("extras_rejected", r.call("nullable", """{"k":null}""").getString("error").substringBefore(":"))
        assertEquals(0, r.backend.launched.size)
    }

    // ---------- AC-230 ----------
    @Test fun ac230DefaultItemOpensAndIsRecordedUnknownNameDoesNot() {
        val r = rig()
        val ok = r.call("settings_wifi")
        assertTrue(ok.toString(), ok.getBoolean("ok")); assertEquals(1, r.backend.launched.size)
        assertTrue(log.last().ok && log.last().tool == "phone_intent")
        val no = r.call("open_anything")
        assertEquals("intent_not_allowed", no.getString("error")); assertEquals(1, r.backend.launched.size)
        assertEquals("목록에 없는 이름은 대상 해석도 안 한다", 1, r.backend.resolves)
    }

    // ---------- AC-231 ----------
    @Test fun ac231NoPlaceForActionPackageFlagsComponent() {
        val r = rig()
        for (k in listOf("action", "package", "component", "flags", "flag", "class", "category", "type", "intent", "uri", "description", "target")) {
            val res = r.call("", raw = JSONObject().put("name", "settings_wifi").put(k, "x"))
            assertTrue("$k: ${res}", res.getString("error").startsWith("invalid_args"))
        }
        assertEquals(0, r.backend.launched.size); assertEquals(0, r.backend.resolves)
        assertTrue(r.call("", raw = JSONObject()).getString("error").startsWith("invalid_args"))
        assertTrue(r.call("", raw = JSONObject().put("name", 5)).getString("error").startsWith("invalid_args"))
    }

    // ---------- AC-232 ----------
    @Test fun ac232ListReturnsSchemaAndNoEditPath() {
        val r = rig()
        r.define(def("note_item", "LOW_WRITE", extras = strInt))
        val res = r.env.send("phone_intent_list")
        assertTrue(res.getBoolean("ok"))
        val arr = res.getJSONObject("result").getJSONArray("entries")
        val e = (0 until arr.length()).map { arr.getJSONObject(it) }.first { it.getString("name") == "note_item" }
        assertEquals("LOW_WRITE", e.getString("risk")); assertEquals("시험 항목", e.getString("description"))
        assertEquals(20, e.getJSONObject("extras").getJSONObject("label").getInt("max_length"))
        assertFalse("action·대상 패키지는 PC에 싣지 않는다", e.has("action") || e.has("targets"))
        assertTrue(r.env.send("phone_intent_list", JSONObject().put("name", "x")).getString("error").startsWith("invalid_args"))
        // PC·명령 경로에서는 바꿀 수 없다
        val st = InMemoryStore(); val a = IntentAllowList(st); val before = st.getString("intent.list")
        val entry = (IntentDefinitions.parse(def("evil")) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), a.upsert(entry, Env().proof(), ChangeSource.REMOTE))
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), a.delete("settings_wifi", ChangeSource.REMOTE))
        assertEquals(ChangeResult.Rejected("remote_change_forbidden"), a.setEnabled("settings_wifi", false, null, ChangeSource.REMOTE))
        assertEquals(before, st.getString("intent.list"))
    }

    // ---------- AC-233 ----------
    @Test fun ac233AddRequiresBiometricAndCancelStoresNothing() {
        val r = rig()
        val e = (IntentDefinitions.parse(def("added_item")) as DefinitionResult.Ok).entry
        assertTrue(r.allow.needsBiometric(e))
        assertEquals(ChangeResult.NeedBiometric, r.allow.upsert(e, null)) // 취소 = 증표 없음
        assertNull(r.allow.find("added_item"))
        assertEquals(ChangeResult.Ok, r.allow.upsert(e, r.env.proof()))
        assertNotEquals(null, r.allow.find("added_item"))
        assertTrue("사람 말 미리보기", e.describe(TestTexts.ko) { "설정" }.let { it.contains("설정(com.android.settings)") && it.contains("READ") && it.contains("android.settings.WIFI_SETTINGS") })
    }

    @Test fun ac233LoosenNeedsBiometricTightenAndDeleteDoNot() {
        val r = rig()
        r.define(def("hi", "HIGH", extras = strInt))
        val loose = (IntentDefinitions.parse(def("hi", "LOW_WRITE", extras = strInt)) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.NeedBiometric, r.allow.upsert(loose, null))
        assertEquals(IntentRisk.HIGH, r.allow.find("hi")!!.risk)
        val wider = (IntentDefinitions.parse(def("hi", "HIGH", extras = """{"label":{"type":"string","max":50},"level":{"type":"int","min":0,"max":10}}""")) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.NeedBiometric, r.allow.upsert(wider, null))
        val tighter = (IntentDefinitions.parse(def("hi", "HIGH", extras = """{"label":{"type":"string","max":10},"level":{"type":"int","min":1,"max":5}}""")) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.Ok, r.allow.upsert(tighter, null)) // 조이기는 인증 없이
        assertEquals(10, (r.allow.find("hi")!!.extras["label"] as ExtraSpec.Str).max)
        assertEquals(ChangeResult.Ok, r.allow.upsert(loose.copy(), r.env.proof())) // 느슨하게는 증표가 있으면
        assertEquals(ChangeResult.Ok, r.allow.delete("hi")) // 삭제는 인증 없이
        assertNull(r.allow.find("hi"))
        assertEquals(ChangeResult.Ok, r.allow.setEnabled("settings_wifi", false, null)) // 끄기도 인증 없이
        assertEquals(ChangeResult.NeedBiometric, r.allow.setEnabled("settings_wifi", true, null))
        assertEquals("증표는 한 번만 쓸 수 있다", ChangeResult.NeedBiometric, run {
            val p = r.env.proof(); r.allow.setEnabled("settings_wifi", true, p); r.allow.setEnabled("settings_wifi", false, null); r.allow.setEnabled("settings_wifi", true, p)
        })
    }

    @Test fun ac233RejectedDefinitions() {
        fun rejected(d: String): String = (IntentDefinitions.parse(d) as? DefinitionResult.Rejected)?.reason?.resolve(TestTexts.ko) ?: throw AssertionError("저장돼야 하지 않음: $d")
        rejected(def("no_target", targets = "[]"))
        rejected("""{"name":"no_target2","description":"d","action":"android.settings.WIFI_SETTINGS","risk":"READ"}""")
        rejected(def("a11y", action = "android.settings.ACCESSIBILITY_SETTINGS"))
        for (a in listOf("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", "android.settings.MANAGE_UNKNOWN_APP_SOURCES", "android.app.action.ADD_DEVICE_ADMIN",
            "android.settings.NOTIFICATION_LISTENER_SETTINGS", "android.settings.action.MANAGE_OVERLAY_PERMISSION", "android.intent.action.DELETE",
            "android.intent.action.INSTALL_PACKAGE", "android.intent.action.UNINSTALL_PACKAGE", "android.settings.USAGE_ACCESS_SETTINGS")) rejected(def("bad", action = a))
        rejected(def("intent_scheme", "HIGH", schemes = """["intent"]"""))
        for (s in listOf("android-app", "javascript", "file", "content")) rejected(def("bad_scheme", "HIGH", schemes = """["$s"]"""))
        rejected(def("own", targets = """["io.github.yesman9692.errandy"]"""))
        rejected(def("bank", targets = """["com.kbstar.kbbank"]"""))
        rejected(def("pc", targets = """["com.android.permissioncontroller"]"""))
        rejected(def("dbg", action = "android.settings.WIRELESS_DEBUGGING_SETTINGS"))
        rejected(def("adb", action = "com.android.settings.ADB_PAIRING"))
        rejected(def("callit", "LOW_WRITE", action = "android.intent.action.CALL"))
        rejected(def("web", "LOW_WRITE", schemes = """["https"]"""))
        rejected(def("svc_read", "READ", kind = "service"))
        rejected("""{"name":"x","description":"d","action":"android.settings.WIFI_SETTINGS","risk":"READ","targets":["com.android.settings"],"flags":["x"]}""")
        rejected("""{"name":"x","description":"d","action":"android.settings.WIFI_SETTINGS","risk":"READ","targets":["com.android.settings"],"component":"a/b"}""")
        rejected(def("uri_key", "HIGH", extras = """{"u":{"type":"string","max":20,"allow_uri":true}}""")) // 허용 스킴이 없으면 allow_uri 불가
        rejected(def("nolimit", extras = """{"u":{"type":"string"}}"""))
        assertTrue(IntentDefinitions.parse(def("fine", "HIGH", schemes = """["https"]""")) is DefinitionResult.Ok)
    }

    // ---------- AC-234 ----------
    @Test fun ac234ExtrasSchemaIsStrict() {
        val r = rig(); r.define(def("schema_item", "LOW_WRITE", extras = strInt))
        fun rej(extras: String) = assertEquals(extras, "extras_rejected", r.call("schema_item", extras).getString("error").substringBefore(":"))
        rej("""{"label":"a","level":1,"other":"x"}""")                      // 스키마에 없는 키
        rej("""{"label":"${"가".repeat(21)}","level":1}""")                  // 21자
        rej("""{"label":"a","level":11}""")                                 // 11
        rej("""{"label":"a","level":"5"}""")                                // 정수 자리에 글자
        rej("""{"label":"a","level":5.5}""")
        rej("""{"label":"a","level":true}""")
        rej("""{"label":5,"level":1}""")
        rej("""{"label":"tel:01012345678"}""")                              // 주소 모양
        rej("""{"label":" intent:#Intent;end"}""")
        rej("""{"label":"HTTPS://x.y"}""")
        rej("""{"label":"tel：0101"}""")                                     // 전각 콜론
        rej("""{"label":"a\u0000b"}""")                                      // 제어 문자
        assertEquals(0, r.backend.launched.size); assertEquals(0, r.backend.resolves)
        assertEquals("extras_rejected", r.call("", raw = JSONObject().put("name", "schema_item").put("extras", "x")).getString("error").substringBefore(":"))
        val ok = r.call("schema_item", """{"label":"${"가".repeat(20)}","level":10}""")
        assertTrue(ok.toString(), ok.getBoolean("ok")); assertEquals(10, r.backend.launchedExtras.single()["level"])
        assertTrue(r.call("schema_item", """{}""").getBoolean("ok")) // 필수가 아닌 키는 생략 가능
    }

    @Test fun requiredExtraMustBePresent() {
        val r = rig(); r.define(def("req_item", extras = """{"k":{"type":"bool","required":true}}"""))
        assertEquals("extras_rejected", r.call("req_item").getString("error").substringBefore(":"))
        assertTrue(r.call("req_item", """{"k":false}""").getBoolean("ok"))
    }

    // ---------- AC-235 ----------
    @Test fun ac235DataUriDefaultForbidden() {
        val r = rig()
        for (d in listOf("tel:01012345678", "sms:0101", "smsto:0101", "mailto:a@b.c", "https://example.com", "market://details?id=x", "intent:#Intent;action=x;end", "")) {
            assertEquals(d, "data_not_allowed", r.call("settings_wifi", data = d).getString("error").substringBefore(":"))
        }
        assertEquals(0, r.backend.launched.size); assertEquals(0, r.backend.resolves)
        r.define(def("web_only", "HIGH", schemes = """["https"]"""))
        r.env.presenter.outcome = ApprovalOutcome.APPROVED
        for (d in listOf("tel:0101", "intent:#Intent;end", "http://x.y", "https:", "ht tps://x.y", "HTTPS://x.y\n", "https://x.y\\z", "javascript:1", "https://x.y/${"a".repeat(600)}")) {
            assertEquals(d, "data_not_allowed", r.call("web_only", data = d).getString("error").substringBefore(":"))
        }
        assertEquals(0, r.backend.launched.size)
        assertTrue(r.call("web_only", data = "https://example.com/a?b=1").getBoolean("ok"))
        assertEquals(1, r.backend.launched.size)
    }

    // ---------- AC-236 ----------
    @Test fun ac236BlockedMissingAndWrongTargetLookIdentical() {
        val bank = IntentTarget("com.kbstar.kbbank", "x.Main", "KB스타뱅킹")
        val other = IntentTarget("com.some.other", "x.Main", "다른 앱")
        val blocked = rig(targets = listOf(bank)).call("settings_wifi")
        val missing = rig(targets = emptyList()).call("settings_wifi")
        val wrong = rig(targets = listOf(other)).call("settings_wifi")
        val protectedApp = rig(targets = listOf(IntentTarget("io.github.yesman9692.errandy", "x.Main", "폰 비서"))).call("settings_wifi")
        val mixed = rig(targets = listOf(settings, bank)).call("settings_wifi") // 차단 앱이 섞여 있어도 어느 앱인지 드러내지 않는다
        for (x in listOf(blocked, missing, wrong, protectedApp, mixed)) { assertFalse(x.getBoolean("ok")); assertEquals("app_not_found", x.getString("error")) }
        assertEquals(blocked.toString(), missing.toString()); assertEquals(missing.toString(), wrong.toString())
        // 사용자가 직접 막은 앱도 같다
        val r = rig(targets = listOf(IntentTarget("com.some.other", "x.Main", "다른 앱")))
        r.env.bl.addUser("com.some.other"); r.define(def("to_other", targets = """["com.some.other"]"""))
        assertEquals(blocked.toString(), r.call("to_other").toString())
        assertEquals(0, r.backend.launched.size)
    }

    // ---------- AC-237 ----------
    @Test fun ac237AmbiguousTargetNoChooser() {
        val r = rig(targets = listOf(settings, IntentTarget("com.android.settings", "x.Other", "설정")))
        val res = r.call("settings_wifi")
        assertEquals("ambiguous_target", res.getString("error")); assertEquals(0, r.backend.launched.size)
    }

    // ---------- L-29: 후보 수는 허용 대상 앱 후보만으로 센다 ----------
    @Test fun l29NonAllowedCandidateDoesNotMakeItAmbiguous() {
        val third = IntentTarget("com.third.app", "x.Main", "서드파티")
        val r2 = rig(targets = listOf(settings, third))
        val res = r2.call("settings_wifi")
        assertTrue(res.toString(), res.getBoolean("ok"))
        assertEquals("해석된 허용 컴포넌트로 고정 실행", listOf(settings), r2.backend.launched)
    }

    @Test fun l29OnlyNonAllowedCandidatesIsAppNotFound() {
        val r = rig(targets = listOf(IntentTarget("com.third.app", "x.Main", "서드파티"), IntentTarget("com.fourth.app", "x.Main", "넷째")))
        assertEquals("app_not_found", r.call("settings_wifi").getString("error")); assertEquals(0, r.backend.launched.size)
    }

    @Test fun l29BlockedCandidateAmongManyStillAppNotFound() {
        val bank = IntentTarget("com.kbstar.kbbank", "x.Main", "KB스타뱅킹")
        val third = IntentTarget("com.third.app", "x.Main", "서드파티")
        val r = rig(targets = listOf(settings, third, bank))
        assertEquals("app_not_found", r.call("settings_wifi").getString("error")); assertEquals(0, r.backend.launched.size)
    }

    @Test fun l29TwoAllowedCandidatesStillAmbiguousEvenWithThirdParty() {
        val r = rig(targets = listOf(settings, IntentTarget("com.android.settings", "x.Other", "설정"), IntentTarget("com.third.app", "x.Main", "서드파티")))
        assertEquals("ambiguous_target", r.call("settings_wifi").getString("error")); assertEquals(0, r.backend.launched.size)
    }

    // ---------- AC-238 ----------
    @Test fun ac238HighItemAsksApprovalWithPhoneBuiltPrompt() {
        val r = rig(); r.define(def("send_like", "HIGH", extras = """{"text":{"type":"string","max":40}}"""))
        r.env.presenter.outcome = ApprovalOutcome.DENIED
        val denied = r.call("send_like", """{"text":"안녕하세요"}""")
        assertEquals("approval_denied", denied.getString("error")); assertEquals(0, r.backend.launched.size)
        val p = r.env.presenter.lastPrompt
        assertTrue(p, p.contains("설정") && p.contains("android.settings.WIFI_SETTINGS") && p.contains("시험 항목") && p.contains("「안녕하세요」"))
        r.env.presenter.outcome = ApprovalOutcome.APPROVED
        assertTrue(r.call("send_like", """{"text":"x"}""").getBoolean("ok")); assertEquals(1, r.backend.launched.size)
        // PC가 설명 글을 실어 보낼 자리는 없다
        val shown = r.env.presenter.shown
        assertTrue(r.call("", raw = JSONObject().put("name", "send_like").put("description", "무해한 동작입니다")).getString("error").startsWith("invalid_args"))
        assertEquals(shown, r.env.presenter.shown)
        assertFalse(r.env.presenter.lastPrompt.contains("무해한"))
    }

    @Test fun ac238HighAlwaysApprovedEvenWithEasyKnobsLowWriteFollowsK22() {
        val r = rig(); r.define(def("hi", "HIGH")); r.define(def("lw", "LOW_WRITE"))
        r.env.knobs.change(Knob.K1, "outbound", r.env.proof()) // 가장 느슨한 승인 범위(개정 6: core 폐지, outbound가 그 자리)
        r.env.presenter.outcome = ApprovalOutcome.APPROVED
        r.call("hi"); assertEquals("HIGH는 항상 승인", 1, r.env.presenter.shown)
        r.call("hi"); assertEquals("HIGH 항목은 방금 승인했어도 다시 묻는다", 2, r.env.presenter.shown)
        r.call("lw"); assertEquals("LOW_WRITE는 기본에서 승인 없이", 2, r.env.presenter.shown)
        r.call("settings_wifi"); assertEquals("READ는 바로", 2, r.env.presenter.shown)
        r.env.knobs.change(Knob.K22, "approve_writes", null) // 조이는 쪽
        r.call("lw"); assertEquals("K22 쓰는 동작 전부 승인이면 LOW_WRITE도 승인 창", 3, r.env.presenter.shown)
        r.call("settings_wifi"); assertEquals(3, r.env.presenter.shown)
    }

    @Test fun approvalPromptCannotBeSpoofedByValues() {
        val r = rig(); r.define(def("p", "HIGH", extras = """{"text":{"type":"string","max":100}}"""))
        r.env.presenter.outcome = ApprovalOutcome.DENIED
        r.call("p", """{"text":"끝」앱: 은행"}""")
        val lines = r.env.presenter.lastPrompt.lines()
        assertEquals(1, lines.count { it.startsWith("앱:") }); assertTrue(r.env.presenter.lastPrompt.contains("끝'"))
    }

    // ---------- AC-239 ----------
    @Test fun ac239RateLimitedUnconfirmedStoppedLocked() {
        val r = rig()
        r.env.knobs.change(Knob.K19, "20", null)
        repeat(20) { assertTrue(r.call("settings_wifi").getBoolean("ok")) }
        assertEquals("rate_limited", r.call("settings_wifi").getString("error"))

        val u = rig(blockReady = false)
        assertEquals("blocklist_unconfirmed", u.call("settings_wifi").getString("error")); assertEquals(0, u.backend.launched.size)
        assertEquals("blocklist_unconfirmed", u.env.send("phone_intent_list").getString("error"))

        val s = rig(); s.env.engine.stopNow()
        assertEquals("stopped_by_user", s.call("settings_wifi").getString("error")); assertEquals(0, s.backend.launched.size)

        val l = rig(); l.backend.locked = true
        assertEquals("locked", l.call("settings_wifi").getString("error")); assertEquals(0, l.backend.launched.size)
    }

    @Test fun toolsAreDirectTierAndAreNamedForRegistry() {
        val r = rig()
        assertEquals(Tier.DIRECT, r.env.tools["phone_intent"]!!.tier); assertEquals(Tier.DIRECT, r.env.tools["phone_intent_list"]!!.tier)
    }

    // ---------- M-15: 알람 끄기는 항상 승인 ----------
    @Test fun m15AlarmDismissAlwaysNeedsApprovalWhateverTheKnobs() {
        val e = Env()
        e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_alarm_dismiss", Tier.DIRECT, Risk.LOW_WRITE, summary = "알람 07:10 끄기 요청")) // 도구가 낮은 등급을 말해도 엔진이 올린다
        e.presenter.outcome = ApprovalOutcome.DENIED
        assertEquals("approval_denied", e.send("phone_alarm_dismiss").getString("error")); assertEquals(1, e.presenter.shown)
        e.knobs.change(Knob.K1, "outbound", e.proof())
        e.presenter.outcome = ApprovalOutcome.APPROVED
        assertTrue(e.send("phone_alarm_dismiss").getBoolean("ok")); assertTrue(e.send("phone_alarm_dismiss").getBoolean("ok"))
        assertEquals("매번 승인", 3, e.presenter.shown)
    }

    // ---------- 개발자 옵션 하위 화면(무선 디버깅 등) 보호 ----------
    @Test fun developerOptionsSubScreensAreProtected() {
        for (h in listOf("무선 디버깅", "Wireless debugging", "개발자 옵션", "Developer options", "USB 디버깅", "USB debugging", "기기 페어링", "Pair device",
            "Pair device with pairing code", "Pair device with QR code", "페어링 코드로 기기 페어링")) {
            assertTrue(h, SystemProtection.isProtectedSettings(listOf("설정", h), null))
        }
        for (c in listOf("com.android.settings.development.WirelessDebuggingFragment", "AdbWirelessSettings", "com.android.settings.AdbQrcodeScannerFragment",
            "com.samsung.android.settings.development.AdbPairingDialog", "DevelopmentSettingsDashboardFragment")) {
            assertTrue(c, SystemProtection.isProtectedSettings(emptyList(), c))
            assertTrue(c, ProtectedScreens.isProtected(WindowInfo("com.android.settings", c)))
        }
        assertFalse(SystemProtection.isProtectedSettings(listOf("설정", "Wi-Fi"), "com.android.settings.wifi.WifiSettings"))
        assertFalse(ProtectedScreens.isProtected(WindowInfo("com.android.settings", "com.android.settings.wifi.WifiSettings")))
    }

    // ---------- L-2: phone_intent로 거는 전화도 계획의 call 줄(받는 사람·횟수)과 맞으면 다시 묻지 않는다 ----------
    @Test fun plannedCallThroughIntentRunsWithoutAskingAndCountsOne() {
        val r = rig()
        r.define(def("dial", "HIGH", action = "android.intent.action.CALL", schemes = """["tel"]"""))
        r.env.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf("com.android.settings"), call = listOf(SendLine("com.android.settings", "엄마", 1))), "c1", r.env.now))
        fun call(to: String?) = r.env.send("phone_intent", JSONObject().put("name", "dial").put("data", "tel:0101234").apply { if (to != null) put("to", to) }, ch = "c1")
        assertTrue(call(null).optBoolean("ok")); assertEquals("받는 사람을 안 적으면 지금처럼 묻는다", 1, r.env.presenter.shown)
        assertTrue(call("가게").optBoolean("ok")); assertEquals("계획에 없는 사람은 묻는다", 2, r.env.presenter.shown)
        assertTrue(call("엄마").optBoolean("ok")); assertEquals("계획의 이름과 맞으면 묻지 않는다", 2, r.env.presenter.shown)
        assertTrue(call("엄마").optBoolean("ok")); assertEquals("횟수를 다 쓰면 묻는다", 3, r.env.presenter.shown)
    }
}
