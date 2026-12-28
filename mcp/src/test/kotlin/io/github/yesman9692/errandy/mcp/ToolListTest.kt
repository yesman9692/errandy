package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.ToolHints
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** V-AC-010(도구 17개·권한 묶음별 목록)·V-AC-017(읽기 전용)·V-AC-020(크기). */
class ToolListTest {
    private val core = FakeSafetyCore()
    private val engine = McpEngine(core, FixedClock(), McpOptions(), CoroutineScope(Dispatchers.Default))

    private fun list(p: Principal): Map<String, JsonObject> =
        engine.toolsList(p)["tools"]!!.jsonArray.associate { it.jsonObject["name"]!!.jsonPrimitive.content to it.jsonObject }

    private fun props(t: JsonObject) = t["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
    private fun enumOf(t: JsonObject, k: String) = props(t)[k]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `ToolHints public names equal Tools ALL and hint texts only name public tools`() {
        assertEquals(Tools.ALL.map { it.name }.toSet(), ToolHints.PUBLIC_TOOL_NAMES)
        for (t in ToolHints.ALL_TEXTS) for (m in ToolHints.NAME_REGEX.findAll(t)) {
            assertTrue(m.value in ToolHints.PUBLIC_TOOL_NAMES, "hint '$t' names ${m.value}, not a public tool")
        }
    }

    @Test
    fun `navigate description tells open_app result keys`() {
        val d = Tools.ALL.first { it.name == "phone_navigate" }.desc
        assertTrue("side_verified" in d && "placement" in d && "side_unavailable" in d, d)
    }

    @Test
    fun `17 public tools exactly (spec 4-2 + handoff)`() {
        val expected = listOf(
            "phone_status", "phone_screen", "phone_tap", "phone_type", "phone_swipe", "phone_navigate", "phone_notifications",
            "phone_reply", "phone_plan", "phone_finish", "phone_handoff", "phone_alarm", "phone_calendar", "phone_contacts", "phone_device",
            "phone_intent", "phone_settings",
        )
        assertEquals(expected, Tools.ALL.map { it.name })
        assertEquals(expected.toSet(), list(TestPrincipals.FULL).keys)
    }

    @Test
    fun `view-only connection sees only view tools and view actions (4-3)`() {
        val t = list(TestPrincipals.READ_ONLY)
        assertEquals(
            setOf("phone_status", "phone_screen", "phone_swipe", "phone_navigate", "phone_notifications", "phone_finish",
                "phone_handoff", "phone_calendar", "phone_contacts", "phone_intent", "phone_settings"),
            t.keys,
        )
        assertEquals(setOf("direction", "index", "does"), props(t.getValue("phone_swipe")).keys)
        assertEquals(listOf("list"), enumOf(t.getValue("phone_calendar"), "action"))
        assertEquals(setOf("action", "start", "end", "limit"), props(t.getValue("phone_calendar")).keys)
        assertEquals(listOf("list"), enumOf(t.getValue("phone_intent"), "action"))
        assertEquals(setOf("action"), props(t.getValue("phone_intent")).keys)
        // 보기 묶음이 아닌 설명 글자가 새지 않는다
        assertFalse(t.getValue("phone_swipe")["description"]!!.jsonPrimitive.content.contains("x2"))
    }

    @Test
    fun `read_only mode does not change the list - only the connection's scopes do (V-AC-017 2026-12-17)`() {
        val full = list(TestPrincipals.FULL)
        core.mode = OperatingMode.READ_ONLY
        assertEquals(full, list(TestPrincipals.FULL))
        assertEquals(11, list(TestPrincipals.READ_ONLY).size)
    }

    @Test
    fun `read-only annotation on pure read tools`() {
        val t = list(TestPrincipals.FULL)
        val ro = t.filterValues { (it["annotations"] as? JsonObject)?.get("readOnlyHint") == JsonPrimitive(true) }.keys
        assertEquals(setOf("phone_status", "phone_screen", "phone_notifications", "phone_contacts"), ro)
    }

    @Test
    fun `every schema rejects unknown arguments`() {
        for (t in list(TestPrincipals.FULL).values) {
            assertEquals(JsonPrimitive(false), t["inputSchema"]!!.jsonObject["additionalProperties"], t["name"].toString())
        }
    }

    @Test
    fun `instructions carry the 10 rules in English`() {
        val i = Texts.INSTRUCTIONS
        for (n in 1..10) assertTrue(i.contains("\n$n. "), "rule $n")
        assertTrue(i.all { it.code < 0x1100 }, "instructions must be English (U-11)")
        for (t in Tools.ALL) assertTrue(t.desc.all { it.code < 0x1100 }, "${t.name} description must be English")
    }

    /**
     * V-AC-020(완화): 이 판의 tools/list(+ instructions) 글자 수가 14,000자 이하(옛 bridge의 약 53% — 처음 기준 50% 이하는 기획서 7.1 새 글로 늘어난 길이를 담지 못해 2026-12-24 지휘 결정으로 올렸다).
     * 옛 값 25,305자 = 옛 bridge `build_server().list_tools()`를 `model_dump(by_alias, exclude_none)` 해 간결 JSON(`{"tools":[…]}`, 비ASCII 그대로)으로 잰 글자 수
     * 24,695 + SERVER_INSTRUCTIONS 610(2026-12-17, docs/notes/P2.md). 여기서도 같은 방법(간결 JSON 글자 수 + instructions 글자 수).
     */
    @Test
    fun `tools-list size stays within the 14,000 char budget (V-AC-020)`() {
        val old = 25_305
        val tools = engine.toolsList(TestPrincipals.FULL).toString()
        val total = tools.length + Texts.INSTRUCTIONS.length
        val report = buildString {
            appendLine("tools_list_chars=${tools.length} instructions_chars=${Texts.INSTRUCTIONS.length} total=$total old=$old ratio=${"%.3f".format(total.toDouble() / old)}")
            appendLine("utf8_bytes=${tools.toByteArray().size + Texts.INSTRUCTIONS.toByteArray().size}")
            for (t in (engine.toolsList(TestPrincipals.FULL)["tools"] as JsonArray)) appendLine("  ${t.jsonObject["name"]!!.jsonPrimitive.content}=${t.toString().length}")
        }
        println(report)
        File("build/reports").mkdirs()
        File("build/reports/p2-tools-list-size.txt").writeText(report)
        assertTrue(total <= 14_000, "tools/list $total chars > 14,000") // 한도 14,000자: 13.6의 새 안내 글(시작 지문·처음 계획 안이면 바로)만큼 늘린 길이 예산(2026-12-25 지휘 결정). 안전 기준이 아님
    }

    @Test
    fun `hidden tool view is null when no scope matches`() {
        val tap = Tools.BY_NAME.getValue("phone_tap")
        assertNull(tap.view(setOf(io.github.yesman9692.errandy.contracts.Scope.READ)))
    }
}
