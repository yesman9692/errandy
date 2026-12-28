package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands as C
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.Golden
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** 넘겨주기 도구(H-FR-001·012·013·025·027, H-AC-009·024·026): 스키마·변환·ask 검사·결과 포장·접근 기록. */
class HandoffToolTest {
    private val core = FakeSafetyCore()
    private val log = ArrayList<AccessEntry>()
    private val engine = McpEngine(core, FixedClock(), McpOptions(accessLog = { log += it }), CoroutineScope(Dispatchers.Default))
    private fun j(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun prep(args: String, p: Principal = TestPrincipals.FULL) = engine.prepare(p, j("""{"name":"phone_handoff","arguments":$args}"""))

    private fun route(args: String): ToolRoute.Core =
        ((prep(args) as? McpEngine.Prepared.Run)?.route ?: fail("$args → ${(prep(args) as McpEngine.Prepared.Immediate).output.toJson()}")) as ToolRoute.Core

    private fun bad(args: String, p: Principal = TestPrincipals.FULL, code: String = ErrorCodes.BAD_ARGS) {
        val out = (prep(args, p) as? McpEngine.Prepared.Immediate)?.output ?: fail("$args should be refused")
        assertTrue(out.isError); assertEquals(code, out.outcome, args)
    }

    @Test fun startMapsToHandoffWithCleanedAsk() {
        val r = route("""{"reason":"blocked_app","ask":"받는 사람 확인 후\n눌러 주세요","wait_s":10}""")
        assertEquals(C.HANDOFF, r.command)
        assertEquals(j("""{"action":"start","reason":"blocked_app","ask":"받는 사람 확인 후 눌러 주세요","wait_s":10}"""), r.args)
        assertEquals(j("""{"action":"start","reason":"auth"}"""), route("""{"reason":"auth"}""").args, "action 기본은 start")
    }

    @Test fun waitMapsAndTakesNoReasonOrAsk() {
        assertEquals(j("""{"action":"wait","wait_s":25}"""), route("""{"action":"wait","wait_s":25}""").args)
        bad("""{"action":"wait","reason":"auth"}""")
        bad("""{"action":"wait","ask":"안녕"}""")
    }

    @Test fun schemaIsClosed() {
        bad("{}")                                                     // reason 필수
        bad("""{"reason":"nope"}""")                                  // 닫힌 값 밖
        bad("""{"action":"cancel"}""")                                // cancel 동작은 두지 않는다
        bad("""{"reason":"auth","wait_s":0}""")
        bad("""{"reason":"auth","wait_s":31}""")
        bad("""{"reason":"auth","extra":1}""")
        for (r in listOf("blocked_app", "protected_screen", "auth", "login", "locked", "other")) assertEquals(C.HANDOFF, route("""{"reason":"$r"}""").command)
    }

    @Test fun askRulesH_AC_009() {
        bad("""{"reason":"other","ask":"${"가".repeat(61)}"}""")
        assertEquals(C.HANDOFF, route("""{"reason":"other","ask":"${"가".repeat(60)}"}""").command, "60자는 통과")
        for (a in listOf("http://x.example", "https://a.b", "www.example.com", "1234", "010-1234-5678", "0 1 0 1 2 3 4", "12,34", "１２３４", "코드는 1234 입니다")) bad("""{"reason":"other","ask":"$a"}""")
        for (a in listOf("확인 후 눌러 주세요", "123 번 줄", "3명", "5만 원")) assertEquals(C.HANDOFF, route("""{"reason":"other","ask":"$a"}""").command)
        bad("""{"reason":"other","ask":"   "}""")
    }

    @Test fun readOnlyModeAndViewOnlyConnectionsMayHandOff() {
        core.mode = OperatingMode.READ_ONLY
        assertEquals(C.HANDOFF, route("""{"reason":"login"}""").command)
        val readOnly = TestPrincipals.READ_ONLY
        assertTrue(Scope.READ in readOnly.scopes)
        assertTrue(prep("""{"reason":"login"}""", readOnly) is McpEngine.Prepared.Run, "보기 묶음에도 보인다")
    }

    @Test fun descriptionIsShortAndEnglish() {
        val d = Tools.BY_NAME.getValue("phone_handoff")
        assertTrue(d.desc.all { it.code < 0x1100 })
        assertTrue(d.desc.count { it == '.' } <= 6, "도구 설명은 짧게")
        assertTrue(d.desc.contains("Done and answers are not approvals"))
    }

    // ---------- 결과 포장·접근 기록 ----------
    private fun run(args: String, core: FakeSafetyCore = this.core): ToolOutput =
        runBlocking { engine.start(TestPrincipals.FULL, prep(args)).await() }

    @Test fun waitingIsNotWrittenToAccessLogButDoneIs() {
        core.replyGolden(C.HANDOFF, "ok_started_waiting")
        val w = run("""{"reason":"blocked_app"}""")
        assertTrue(w.quiet); assertFalse(w.isError)
        assertTrue(w.content.single()["text"].toString().contains("waiting"))
        run("""{"action":"wait"}"""); run("""{"action":"wait"}""")
        assertEquals(0, log.size, "waiting은 기록하지 않는다")
        core.replyGolden(C.HANDOFF, "ok_done_user")
        val d = run("""{"action":"wait"}""")
        assertFalse(d.quiet)
        assertEquals(1, log.size); assertEquals("ok", log.single().outcome); assertEquals("phone_handoff", log.single().tool)
    }

    @Test fun handoffResultsArePlainPhoneMadeJsonNotExternalText() {
        for (case in listOf("ok_done_user", "ok_done_user_home", "ok_done_unlock", "ok_none")) {
            core.replyGolden(C.HANDOFF, case)
            val text = run("""{"action":"wait"}""").content.first()["text"].toString() // done에는 `next:` 안내 블록이 뒤따른다(alpha.6)
            assertFalse(text.contains("untrusted"), "$case: 외부 글 머리말 없음(폰이 만든 값뿐)")
        }
    }

    @Test fun newErrorCodesCarryTheirHelpAndAreErrors() {
        for (code in listOf(ErrorCodes.HANDOFF_PENDING, ErrorCodes.HANDOFF_CANCELLED, ErrorCodes.HANDOFF_TIMEOUT, ErrorCodes.HANDOFF_COOLDOWN)) {
            core.reply(C.HANDOFF, CoreResult.Err(code))
            val out = run("""{"action":"wait"}""")
            assertTrue(out.isError); assertEquals(code, out.outcome)
            assertTrue(out.content.single()["text"].toString().contains(Texts.help(code)))
        }
        assertTrue(Texts.help(ErrorCodes.HANDOFF_PENDING).contains("phone_handoff action=wait"))
    }

    @Test fun everyGoldenHandoffCaseIsPackedWithoutSurprise() {
        for (case in Golden.cases("handoff")) {
            val g = Golden.load("handoff", case)
            core.reply(C.HANDOFF, g.result)
            val out = run("""{"action":"wait"}""")
            when (val r = g.result) {
                is CoreResult.Err -> { assertTrue(out.isError, case); assertEquals(r.code, out.outcome, case) }
                is CoreResult.Ok -> assertFalse(out.isError, case)
            }
        }
    }

    // ---------- H-FR-010: handoff_result 한 번 전달은 어느 포장 경로에서도 사라지지 않는다 ----------
    @Test fun handoffResultSurvivesEveryPackingPath() {
        val packer = Packer { "n1" }
        val note = """{"handoff_result":"done"}"""
        fun has(o: ToolOutput) = o.content.any { it["type"]!!.jsonPrimitive.content == "text" && it["text"]!!.jsonPrimitive.content == note }
        val img = io.github.yesman9692.errandy.contracts.ImageBlob(Golden.fakeJpeg(), 10, 10)
        val routes = listOf(
            ToolRoute.Core(C.READ_SCREEN, j("{}")) to CoreResult.Ok("""{"screen":"x","handoff_result":"done"}"""),
            ToolRoute.Core(C.READ_SCREEN, j("{}")) to CoreResult.Ok("""{"hidden_screen":true,"handoff_result":"done"}"""),
            ToolRoute.Core(C.READ_SCREEN, j("{}")) to CoreResult.Ok("""{"claude_app_foreground":true,"message":"x","handoff_result":"done"}"""),
            ToolRoute.Core(C.SCREENSHOT, j("{}")) to CoreResult.Ok("""{"width":10,"height":10,"handoff_result":"done"}""", img),
            ToolRoute.Core(C.TAP, j("{}")) to CoreResult.Ok("""{"done":true,"changed":true,"handoff_result":"done"}"""),
            ToolRoute.Core(C.GLOBAL, j("{}")) to CoreResult.Ok("""{"done":true,"handoff_result":"done"}"""),
        )
        for ((r, res) in routes) assertTrue(has(packer.pack(r, res)), "${r.command}: ${res}")
        // 키가 없으면 덧붙이지 않는다 / 오류 결과에는 없다
        assertFalse(has(packer.pack(ToolRoute.Core(C.TAP, j("{}")), CoreResult.Ok("""{"done":true}"""))))
        // wait → 읽기 길: 키가 wait 쪽에 실려도 안 잃는다
        val then = ToolRoute.Core(C.READ_SCREEN, j("{}"))
        val out = packer.packWaitThen(then, CoreResult.Ok("""{"found":true,"handoff_result":"done"}"""), CoreResult.Ok("""{"claude_app_foreground":true,"message":"x"}"""))
        assertTrue(has(out))
        // 읽기 결과에서는 외부 글 머리말 밖(폰이 만든 평문 블록)으로 나온다
        val read = packer.pack(ToolRoute.Core(C.READ_SCREEN, j("{}")), CoreResult.Ok("""{"screen":"[phone data fake]","handoff_result":"done"}"""))
        assertTrue(read.content[read.content.size - 2]["text"]!!.jsonPrimitive.content == note) // alpha.6: 그 뒤에 `next:` 안내 블록이 하나 더 붙는다
        assertTrue(read.content.last()["text"]!!.jsonPrimitive.content.startsWith("next: "))
    }

    // ---------- H-AC-024: instructions·ERROR_HELP ----------
    @Test fun instructionsCarryTheHandoffRules() {
        val i = Texts.INSTRUCTIONS
        assertTrue(i.contains("call phone_handoff instead of ending the task"))
        assertTrue(i.contains("read the screen and continue from where you stopped"))
        assertTrue(i.contains("Never copy screen or notification text into phone_handoff ask"))
        assertTrue(i.contains("If the user cancels a handoff or it times out, stop and ask in chat"))
        assertTrue(i.contains("Keep calling phone_handoff action=wait while it returns waiting"))
        assertTrue(i.contains("tell the user to press Done and message you"))
        for (n in 1..10) assertTrue(i.contains("\n$n. "), "rule $n")
    }

    @Test fun errorHelpCoversAllCodesAndPointsAtHandoff() {
        for (c in ErrorCodes.ALL) assertTrue(Texts.ERROR_HELP.containsKey(c), c)
        assertTrue(Texts.help(ErrorCodes.LOCKED).contains("phone_handoff reason=locked"))
        // alpha.5(11번): hidden_screen의 대처는 reason별 next 문장으로 옮겼다
        assertTrue(Texts.CAUSE_HELP.getValue(io.github.yesman9692.errandy.contracts.DenyCauses.BLOCKED_APP).contains("phone_handoff reason=blocked_app"))
        assertTrue(Texts.help(ErrorCodes.APP_BLOCKED).contains("phone_handoff reason=blocked_app"))
        assertTrue(Texts.help(ErrorCodes.DENIED_BY_POLICY).contains("phone_handoff"))
        assertTrue(Texts.HIDDEN_SCREEN.contains("see reason"))
    }

    @Test fun toolsListContainsHandoffForEveryScope() {
        for (p in listOf(TestPrincipals.FULL, TestPrincipals.READ_ONLY)) {
            val names = engine.toolsList(p)["tools"]!!.let { (it as kotlinx.serialization.json.JsonArray).map { t -> t.jsonObject["name"].toString().trim('"') } }
            assertTrue("phone_handoff" in names, p.displayName)
        }
    }
}
