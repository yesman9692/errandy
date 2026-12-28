package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands as C
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** V-AC-011(변환표 4.2·4.2.1 전 행)·V-AC-012(스키마 밖·판정 인자·ch 거부)·권한 묶음·읽기 전용 호출. */
class MappingTest {
    private val core = FakeSafetyCore()
    private val engine = McpEngine(core, FixedClock(), McpOptions(), CoroutineScope(Dispatchers.Default))

    private fun j(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    private fun prep(tool: String, args: String, p: Principal = TestPrincipals.FULL): McpEngine.Prepared =
        engine.prepare(p, j("""{"name":"$tool","arguments":$args}"""))

    /** 공개 도구 + 인자 → (내부 명령, 인자 JSON)이 기대와 같아야 한다. */
    private fun row(tool: String, args: String, command: String, expectArgs: String) {
        val r = prep(tool, args)
        val route = (r as? McpEngine.Prepared.Run)?.route ?: fail("$tool $args → ${(r as McpEngine.Prepared.Immediate).output.toJson()}")
        val core = route as? ToolRoute.Core ?: fail("$tool $args → $route")
        assertEquals(command, core.command, "$tool $args")
        assertEquals(j(expectArgs), core.args, "$tool $args")
    }

    private fun err(tool: String, args: String, code: String, p: Principal = TestPrincipals.FULL) {
        val r = prep(tool, args, p)
        val out = (r as? McpEngine.Prepared.Immediate)?.output ?: fail("$tool $args should fail with $code but → $r")
        assertTrue(out.isError)
        assertEquals(code, out.outcome, "$tool $args → ${out.toJson()}")
    }

    /** 20.1 M6: JSON 숫자 12.50은 글자 그대로 `:safety`에 간다. */
    @Test
    fun `money numbers keep their written digits`() {
        val press = """{"index":1,"does":"money","amount":"$12.50","to":"x","value":12.50,"currency":"USD"}"""
        val r = prep("phone_tap", press) as McpEngine.Prepared.Run
        assertEquals("\"12.50\"", (r.route as ToolRoute.Core).args["value"].toString())
        val plan = """{"title":"t","steps":["a"],"apps":["s"],"pay":{"app":"s","max":12.50,"currency":"AUD","count":1}}"""
        val p = prep("phone_plan", plan) as McpEngine.Prepared.Run
        assertEquals("\"12.50\"", ((p.route as ToolRoute.Core).args["pay"] as JsonObject)["max"].toString())
    }

    @Test
    fun `screen rows`() {
        row("phone_screen", "{}", C.READ_SCREEN, "{}")
        row("phone_screen", """{"mode":"text"}""", C.READ_SCREEN, "{}")
        row("phone_screen", """{"mode":"image"}""", C.SCREENSHOT, "{}")
        val r = (prep("phone_screen", """{"wait_text":"예시","gone":true,"timeout_s":5}""") as McpEngine.Prepared.Run).route
        assertEquals(ToolRoute.WaitThen(j("""{"text":"예시","gone":true,"timeout_s":5}"""), C.READ_SCREEN), r)
        val r2 = (prep("phone_screen", """{"wait_text":"예시","mode":"image"}""") as McpEngine.Prepared.Run).route
        assertEquals(ToolRoute.WaitThen(j("""{"text":"예시"}"""), C.SCREENSHOT), r2)
        err("phone_screen", """{"gone":true}""", ErrorCodes.BAD_ARGS)
        err("phone_screen", """{"timeout_s":31,"wait_text":"a"}""", ErrorCodes.BAD_ARGS)
        err("phone_screen", """{"mode":"video"}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `tap rows`() {
        row("phone_tap", """{"index":3,"does":"none"}""", C.TAP, """{"index":3,"does":"none"}""")
        row("phone_tap", """{"text":"예시 단추","exact":true,"does":"none"}""", C.TAP, """{"text":"예시 단추","exact":true,"does":"none"}""")
        row("phone_tap", """{"text":"예시 단추","does":"none"}""", C.TAP, """{"text":"예시 단추","does":"none"}""")
        row("phone_tap", """{"index":3,"long":true,"does":"none"}""", C.LONG_PRESS, """{"index":3,"does":"none"}""")
        row("phone_tap", """{"text":"예시","long":true,"exact":false,"does":"none"}""", C.LONG_PRESS, """{"text":"예시","exact":false,"does":"none"}""")
        row("phone_tap", """{"label":"(none)","x":720,"y":1560,"does":"none"}""", C.GESTURE, """{"kind":"tap","label":"(none)","x":720,"y":1560,"does":"none"}""")
        row("phone_tap", """{"label":"(none)","x":720,"y":1560,"long":true,"does":"none"}""", C.GESTURE, """{"kind":"tap","label":"(none)","x":720,"y":1560,"duration_ms":600,"does":"none"}""")
        err("phone_tap", "{}", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"index":1,"text":"a","does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"x":1,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"index":1,"exact":true,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"text":"  ","does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"x":10001,"y":5,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"index":-1,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_tap", """{"index":"3","does":"none"}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `type rows`() {
        row("phone_type", """{"text":"예시","index":2,"submit":true,"append":false,"does":"none"}""", C.TYPE, """{"text":"예시","submit":true,"append":false,"index":2,"does":"none"}""")
        row("phone_type", """{"text":"예시","target":"focused"}""", C.TYPE, """{"text":"예시","target":"focused"}""")
        row("phone_type", """{"text":"예시","label":"(none)","x":10,"y":20,"submit":false,"does":"none"}""", C.TYPE, """{"text":"예시","submit":false,"label":"(none)","x":10,"y":20,"does":"none"}""")
        err("phone_type", """{"index":2}""", ErrorCodes.BAD_ARGS)
        err("phone_type", """{"text":"a"}""", ErrorCodes.BAD_ARGS)
        err("phone_type", """{"text":"a","index":1,"target":"focused"}""", ErrorCodes.BAD_ARGS)
        err("phone_type", """{"text":"a","target":"all"}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `swipe rows`() {
        row("phone_swipe", """{"direction":"down"}""", C.SCROLL, """{"direction":"down"}""")
        row("phone_swipe", """{"direction":"down","index":4}""", C.SCROLL, """{"direction":"down","index":4}""")
        row("phone_swipe", """{"x":720,"y":2400,"x2":720,"y2":900,"duration_ms":300,"does":"none"}""", C.GESTURE,
            """{"kind":"swipe","x":720,"y":2400,"x2":720,"y2":900,"duration_ms":300,"does":"none"}""")
        row("phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4,"does":"none"}""", C.GESTURE, """{"kind":"swipe","x":1,"y":2,"x2":3,"y2":4,"does":"none"}""")
        err("phone_swipe", """{"x":1,"y":2,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_swipe", """{"direction":"down","x":1,"y":2,"x2":3,"y2":4,"does":"none"}""", ErrorCodes.BAD_ARGS)
        err("phone_swipe", "{}", ErrorCodes.BAD_ARGS)
        err("phone_swipe", """{"direction":"sideways"}""", ErrorCodes.BAD_ARGS)
        err("phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4,"duration_ms":10,"does":"none"}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `navigate rows`() {
        for (a in listOf("back", "home", "recents", "notifications")) row("phone_navigate", """{"action":"$a"}""", C.GLOBAL, """{"action":"$a"}""")
        row("phone_navigate", """{"action":"open_app","app":"예시 메모"}""", C.OPEN_APP, """{"app":"예시 메모","place":"auto"}""")
        row("phone_navigate", """{"action":"open_app","app":"last","place":"side"}""", C.OPEN_APP, """{"app":"last","place":"side"}""")
        err("phone_navigate", """{"action":"open_app"}""", ErrorCodes.BAD_ARGS)
        err("phone_navigate", """{"action":"back","app":"x"}""", ErrorCodes.BAD_ARGS)
        err("phone_navigate", """{"action":"power"}""", ErrorCodes.BAD_ARGS)
        err("phone_navigate", "{}", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `notification rows with since conversion`() {
        row("phone_notifications", "{}", C.NOTIFICATIONS, "{}")
        row("phone_notifications", """{"since":1797475000000,"app":"메신저","limit":10}""", C.NOTIFICATIONS,
            """{"since":1797475000000,"app":"메신저","limit":10}""")
        row("phone_notifications", """{"source":"stored","since":"2026-12-17T00:00:00Z"}""", C.NOTIFICATIONS, """{"since":1797465600000}""")
        row("phone_notifications", """{"source":"stored","since":"2026-12-17T09:00:00+09:00"}""", C.NOTIFICATIONS, """{"since":1797465600000}""")
        row("phone_notifications", """{"since":"1797475000000"}""", C.NOTIFICATIONS, """{"since":1797475000000}""")
        row("phone_notifications", """{"source":"active","limit":5,"app":"com.example.chat","since":1797470000000}""", C.ACTIVE_NOTIFICATIONS,
            """{"limit":5,"package":"com.example.chat","since":1797470000000}""")
        err("phone_notifications", """{"since":"어제"}""", ErrorCodes.BAD_ARGS)
        err("phone_notifications", """{"source":"all"}""", ErrorCodes.BAD_ARGS)
        val seoul = ZoneId.of("Asia/Seoul")
        assertEquals(1797465600000, sinceToEpochMs(JsonPrimitive("2026-12-17T09:00"), seoul))
        assertEquals(1797433200000, sinceToEpochMs(JsonPrimitive("2026-12-17"), seoul))
    }

    @Test
    fun `reply plan finish rows`() {
        row("phone_reply", """{"id":"n12","text":"예시 답장"}""", C.REPLY_NOTIFICATION, """{"id":"n12","text":"예시 답장"}""")
        err("phone_reply", """{"id":"n12"}""", ErrorCodes.BAD_ARGS)
        val plan = """{"title":"예시 주문","steps":["a"],"apps":["예시 쇼핑","전화"],"pay":{"app":"예시 쇼핑","max":"50000","currency":"KRW","count":1},
            "send":[{"app":"예시 메신저","to":"예시 대화방","count":1}],"money":{"app":"예시 송금","max":"30000","currency":"KRW","count":1},
            "install":{"store_app":"스토어","count":1},"call":[{"to":"예시 연락처","count":1}],"post":{"app":"a","count":1},"delete":{"app":"a","count":2}}"""
        row("phone_plan", plan, C.PLAN, plan)
        // 중첩 범위의 안쪽 키는 안전 코어가 판정한다(기준 예시 plan_rejected) — MCP 층은 그대로 넘긴다
        row("phone_plan", """{"title":"t","steps":["a"],"apps":["x"],"send":[{"app":"x","count":2}]}""", C.PLAN,
            """{"title":"t","steps":["a"],"apps":["x"],"send":[{"app":"x","count":2}]}""")
        err("phone_plan", """{"title":"t","steps":["a"],"apps":["x"],"auto_approve":true}""", ErrorCodes.BAD_ARGS)
        err("phone_plan", """{"title":"t","steps":["a"]}""", ErrorCodes.BAD_ARGS)
        err("phone_plan", """{"title":"t","steps":"a","apps":["x"]}""", ErrorCodes.BAD_ARGS)
        row("phone_finish", "{}", C.FINISH, "{}")
        err("phone_finish", """{"all":true}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `alarm calendar contacts rows`() {
        row("phone_alarm", """{"action":"set","hour":6,"minute":0,"label":"예시 알람","days":["mon","wed","fri"]}""", C.ALARM_SET,
            """{"hour":6,"minute":0,"label":"예시 알람","days":["mon","wed","fri"]}""")
        row("phone_alarm", """{"action":"set","hour":6,"minute":0,"date":"2026-12-31"}""", C.ALARM_SET, """{"hour":6,"minute":0,"date":"2026-12-31"}""")
        row("phone_alarm", """{"action":"dismiss","label":"예시 알람"}""", C.ALARM_DISMISS, """{"label":"예시 알람"}""")
        row("phone_alarm", """{"action":"dismiss","hour":7,"minute":30}""", C.ALARM_DISMISS, """{"hour":7,"minute":30}""")
        row("phone_alarm", """{"action":"timer","seconds":300,"label":"예시 타이머"}""", C.TIMER_SET, """{"seconds":300,"label":"예시 타이머"}""")
        err("phone_alarm", """{"action":"set","hour":25,"minute":0}""", ErrorCodes.BAD_ARGS)
        err("phone_alarm", """{"action":"timer","seconds":5,"hour":1}""", ErrorCodes.BAD_ARGS)
        row("phone_calendar", """{"action":"list","start":"2026-12-18","end":"2026-12-31","limit":1}""", C.CALENDAR_LIST,
            """{"start":"2026-12-18","end":"2026-12-31","limit":1}""")
        row("phone_calendar", """{"action":"add","title":"예시 회의","start":"2026-12-18T10:00","location":"예시 회의실"}""", C.CALENDAR_ADD,
            """{"title":"예시 회의","start":"2026-12-18T10:00","location":"예시 회의실"}""")
        err("phone_calendar", """{"action":"list","start":"a","end":"b","title":"x"}""", ErrorCodes.BAD_ARGS)
        row("phone_contacts", """{"query":"예시"}""", C.CONTACTS_SEARCH, """{"query":"예시"}""")
        err("phone_contacts", "{}", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `device intent settings rows (key renames)`() {
        row("phone_device", """{"kind":"media","op":"now_playing"}""", C.MEDIA, """{"action":"now_playing"}""")
        row("phone_device", """{"kind":"volume","op":"set","stream":"ring","level":3}""", C.VOLUME, """{"action":"set","stream":"ring","level":3}""")
        row("phone_device", """{"kind":"volume","op":"get"}""", C.VOLUME, """{"action":"get"}""")
        row("phone_device", """{"kind":"flashlight","op":"on"}""", C.FLASHLIGHT, """{"state":"on"}""")
        row("phone_device", """{"kind":"dnd","op":"on","mode":"alarms"}""", C.DND, """{"state":"on","mode":"alarms"}""")
        row("phone_device", """{"kind":"dnd","op":"status"}""", C.DND, """{"state":"status"}""")
        err("phone_device", """{"kind":"flashlight","op":"play"}""", ErrorCodes.BAD_ARGS)
        err("phone_device", """{"kind":"media","op":"play","stream":"media"}""", ErrorCodes.BAD_ARGS)
        err("phone_device", """{"kind":"dnd","op":"on","mode":"silent"}""", ErrorCodes.BAD_ARGS)
        row("phone_intent", """{"action":"list"}""", C.INTENT_LIST, "{}")
        row("phone_intent", """{"action":"run","name":"settings_wifi","extras":{"x":1},"data":"https://example.com"}""", C.INTENT,
            """{"name":"settings_wifi","extras":{"x":1},"data":"https://example.com"}""")
        err("phone_intent", """{"action":"run"}""", ErrorCodes.BAD_ARGS)
        err("phone_intent", """{"action":"list","name":"x"}""", ErrorCodes.BAD_ARGS)
        row("phone_settings", """{"action":"get"}""", C.SETTINGS_GET, "{}")
        row("phone_settings", """{"action":"request","changes":[{"key":"K28","value":"100000"},{"key":"allow_apps","value":["예시 쇼핑"]}],"reason":"예시"}""",
            C.SETTINGS_REQUEST, """{"changes":[{"key":"K28","value":"100000"},{"key":"allow_apps","value":["예시 쇼핑"]}],"reason":"예시"}""")
        // 절대 바닥·모르는 키는 안전 코어가 setting_not_requestable로 판정한다(V-AC-069) — MCP 층은 넘긴다
        row("phone_settings", """{"action":"request","changes":[{"key":"emergency_stop","value":"off"}]}""",
            C.SETTINGS_REQUEST, """{"changes":[{"key":"emergency_stop","value":"off"}]}""")
        err("phone_settings", """{"action":"request"}""", ErrorCodes.BAD_ARGS)
        err("phone_settings", """{"action":"request","changes":[{"key":"K28","value":5}]}""", ErrorCodes.BAD_ARGS)
        err("phone_settings", """{"action":"request","changes":[{"key":"K28","value":"50000"}],"reason":"${"x".repeat(81)}"}""", ErrorCodes.BAD_ARGS)
        err("phone_settings", """{"action":"get","changes":[]}""", ErrorCodes.BAD_ARGS)
    }

    @Test
    fun `status row`() {
        assertEquals(ToolRoute.Status(null), (prep("phone_status", "{}") as McpEngine.Prepared.Run).route)
        assertEquals(ToolRoute.Status("t1"), (prep("phone_status", """{"ticket":"t1"}""") as McpEngine.Prepared.Run).route)
    }

    @Test
    fun `judgement arguments and ch are rejected, never passed (V-AC-012)`() {
        for (k in listOf("risk", "safe", "approved", "ch", "principal", "confirm")) {
            err("phone_tap", """{"index":1,"$k":true,"does":"none"}""", ErrorCodes.BAD_ARGS)
            err("phone_status", """{"$k":"x"}""", ErrorCodes.BAD_ARGS)
        }
        assertTrue(core.calls.isEmpty())
    }

    @Test
    fun `explicit nulls count as absent`() {
        row("phone_tap", """{"index":3,"text":null,"x":null,"does":"none"}""", C.TAP, """{"index":3,"does":"none"}""")
    }

    @Test
    fun `scope denied and read only mode on call (V-FR-013, V-AC-017)`() {
        val ro = TestPrincipals.READ_ONLY
        err("phone_tap", """{"index":1}""", ErrorCodes.SCOPE_DENIED, ro)
        err("phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4}""", ErrorCodes.SCOPE_DENIED, ro)
        err("phone_calendar", """{"action":"add","title":"a","start":"b"}""", ErrorCodes.SCOPE_DENIED, ro)
        err("phone_intent", """{"action":"run","name":"x"}""", ErrorCodes.SCOPE_DENIED, ro)
        err("phone_device", """{"kind":"flashlight","op":"on"}""", ErrorCodes.SCOPE_DENIED, ro)
        // 보기 동작은 된다
        row("phone_swipe", """{"direction":"down"}""", C.SCROLL, """{"direction":"down"}""")
        assertTrue(prep("phone_calendar", """{"action":"list","start":"a","end":"b"}""", ro) is McpEngine.Prepared.Run)

        core.mode = OperatingMode.READ_ONLY
        val full = TestPrincipals.FULL
        err("phone_tap", """{"index":1}""", ErrorCodes.READ_ONLY_MODE, full)
        err("phone_plan", """{"title":"t","steps":["a"],"apps":["x"]}""", ErrorCodes.READ_ONLY_MODE, full)
        err("phone_reply", """{"id":"1","text":"a"}""", ErrorCodes.READ_ONLY_MODE, full)
        err("phone_alarm", """{"action":"timer","seconds":5}""", ErrorCodes.READ_ONLY_MODE, full)
        err("phone_calendar", """{"action":"add","title":"a","start":"b"}""", ErrorCodes.READ_ONLY_MODE, full)
        // 보기만 연결 기기는 읽기 전용 모드에서도 scope_denied가 먼저(묶음 = 연결 기기에 영구)
        err("phone_tap", """{"index":1}""", ErrorCodes.SCOPE_DENIED, ro)
        for (t in listOf("phone_status" to "{}", "phone_screen" to "{}", "phone_navigate" to """{"action":"home"}""",
            "phone_finish" to "{}", "phone_settings" to """{"action":"request","changes":[{"key":"K30","value":"full"}]}""")) {
            assertTrue(prep(t.first, t.second, full) is McpEngine.Prepared.Run, t.first)
        }
        assertTrue(core.calls.isEmpty())
    }

    @Test
    fun `unknown tool is a JSON-RPC error`() {
        val e = runCatching { prep("phone_pair_start", "{}") }.exceptionOrNull()
        assertTrue(e is RpcError && e.code == -32602)
    }
}
