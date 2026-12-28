package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands as C
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** tester 보강: `phone_handoff` 인자 자료형·경계 퍼징(H-AC-009). 폰도 같은 검사를 한 번 더 하지만 mcp가 먼저 닫아야 한다. */
class HandoffToolAdversarialTest {
    private val core = FakeSafetyCore()
    private val engine = McpEngine(core, FixedClock(), McpOptions(), CoroutineScope(Dispatchers.Default))
    private fun j(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun prep(args: String, p: Principal = TestPrincipals.FULL) = engine.prepare(p, j("""{"name":"phone_handoff","arguments":$args}"""))

    private fun refused(args: String) {
        val out = (prep(args) as? McpEngine.Prepared.Immediate)?.output ?: fail("거부돼야 함: $args")
        assertTrue(out.isError, args); assertEquals(ErrorCodes.BAD_ARGS, out.outcome, args)
    }
    private fun accepted(args: String): ToolRoute.Core =
        ((prep(args) as? McpEngine.Prepared.Run)?.route ?: fail("받아들여야 함: $args")) as ToolRoute.Core

    @Test fun `AC-009 보조 - 자료형이 틀린 reason ask wait_s action은 모두 bad_args`() {
        for (a in listOf(
            """{"reason":5}""", """{"reason":["auth"]}""", """{"reason":{"a":1}}""", """{"reason":true}""", """{"reason":null}""",
            """{"reason":"AUTH"}""", """{"reason":" auth"}""", """{"reason":"auth "}""", """{"reason":""}""",
            """{"reason":"auth","ask":1234}""", """{"reason":"auth","ask":true}""", """{"reason":"auth","ask":["가"]}""", """{"reason":"auth","ask":{"a":"가"}}""", """{"reason":"auth","ask":""}""",
            """{"reason":"auth","wait_s":"10"}""", """{"reason":"auth","wait_s":10.5}""", """{"reason":"auth","wait_s":true}""", """{"reason":"auth","wait_s":-1}""",
            """{"reason":"auth","wait_s":9999999999}""", """{"reason":"auth","wait_s":[10]}""",
            """{"action":"WAIT"}""", """{"action":"Start","reason":"auth"}""", """{"action":1}""", """{"action":"start,wait","reason":"auth"}""", """{"action":"wait","wait_s":"5"}""",
            """{"reason":"auth","Reason":"auth"}""", """{"reason":"auth","cancel":true}""",
        )) refused(a)
    }

    @Test fun `AC-001 보조 - wait_s 경계 1과 30과 기본 생략은 받아들여진다`() {
        for (w in listOf(1, 2, 29, 30)) assertEquals(C.HANDOFF, accepted("""{"reason":"auth","wait_s":$w}""").command, "wait_s=$w")
        assertEquals(C.HANDOFF, accepted("""{"action":"wait"}""").command)
        assertEquals(C.HANDOFF, accepted("""{"reason":"other","ask":"왜 넘기는지"}""").command)
    }

    @Test fun `AC-009 보조 - 보이는 모양을 바꾼 숫자와 링크 문구는 mcp 단계에서 거부된다`() {
        val digits = listOf("①②③④", "１２３４", "١٢٣٤", "𝟏𝟐𝟑𝟒", "1\\u200B2\\u200B3\\u200B4", "1 2 3 4", "1-2-3-4", "1,2,3,4", "ｗｗｗ．ａ．ｂ")
        for (a in digits) refused("""{"reason":"other","ask":"$a"}""")
    }
}
