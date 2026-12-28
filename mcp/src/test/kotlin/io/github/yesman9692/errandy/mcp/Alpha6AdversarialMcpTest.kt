package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.ErrorCodes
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

/**
 * 시험자(tester)가 더한 Claude 쪽 입구 시험: `money` 인자(A6-AC-066·075·076)와 `confirm`·`choices` 인자 형태 혼동(A6-AC-001~003).
 */
class Alpha6AdversarialMcpTest {
    private fun newEngine() = McpEngine(FakeSafetyCore(), FixedClock(), McpOptions(), CoroutineScope(Dispatchers.Default))
    // SA-FR-119: 안내문·도구 목록은 한 벌 — 두 이름은 같은 엔진이다
    private val human = newEngine()
    private val guarded = human
    private fun j(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun prep(e: McpEngine, tool: String, args: String, p: Principal = TestPrincipals.FULL) = e.prepare(p, j("""{"name":"$tool","arguments":$args}"""))
    private fun isRefusedBadArgs(e: McpEngine, tool: String, args: String): Boolean {
        val out = (prep(e, tool, args) as? McpEngine.Prepared.Immediate)?.output ?: return false
        return out.isError && out.outcome == ErrorCodes.BAD_ARGS
    }
    private fun passes(e: McpEngine, tool: String, args: String) = prep(e, tool, args) is McpEngine.Prepared.Run

    // ---------- money ----------

    @Test fun moneyIsRefusedWhereItHasNoMeaningEvenInGuarded() {
        assertTrue(isRefusedBadArgs(guarded, "phone_swipe", """{"direction":"down","money":true}"""), "옛 money 없음")
        assertTrue(isRefusedBadArgs(guarded, "phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4}"""), "좌표 밀기는 pay가 있어야 한다")
        assertTrue(isRefusedBadArgs(guarded, "phone_type", """{"index":1,"text":"a","submit":true}"""), "입력 완료는 pay가 있어야 한다")
        assertTrue(isRefusedBadArgs(guarded, "phone_type", """{"label":"(none)","x":1,"y":2,"text":"a"}"""), "좌표를 눌러 넣기도 pay가 있어야 한다")
        assertTrue(isRefusedBadArgs(guarded, "phone_type", """{"index":1,"text":"a","money":true}"""), "입력 완료는 확인 화면 지킴이 맡는다")
        assertTrue(isRefusedBadArgs(guarded, "phone_handoff", """{"reason":"other","money":true}"""))
    }


    @Test fun tapAndTypeByCoordinatesNeedALabelButSwipeDoesNot() {
        for (pay in listOf("money", "post", "none")) {
            for (a in listOf("""{"x":1,"y":2,"does":"$pay"}""", """{"x":1,"y":2,"long":true,"does":"$pay"}""", """{"x":1,"y":2,"label":" ","does":"$pay"}""")) assertTrue(isRefusedBadArgs(guarded, "phone_tap", a), a)
            for (submit in listOf(true, false)) assertTrue(isRefusedBadArgs(guarded, "phone_type", """{"x":1,"y":2,"text":"a","submit":$submit,"does":"$pay"}"""))
            assertTrue(passes(guarded, "phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4,"does":"$pay"}"""))
        }
        assertTrue(isRefusedBadArgs(guarded, "phone_tap", """{"index":1,"label":"a","does":"none"}"""))
        val r = (prep(guarded, "phone_tap", """{"x":1,"y":2,"label":"(none)","does":"none"}""") as McpEngine.Prepared.Run).route as ToolRoute.Core
        assertEquals("\"(none)\"", r.args["label"]?.toString())
    }

    // ---------- choices / ask 형태 혼동 ----------
    @Test fun choicesAndAskShapeConfusionIsBadArgs() {
        val bad = listOf(
            """{"reason":"confirm","ask":"고르세요","choices":"엄마,아빠"}""",
            """{"reason":"confirm","ask":"고르세요","choices":[1,2]}""",
            """{"reason":"confirm","ask":"고르세요","choices":[null,"a"]}""",
            """{"reason":"confirm","ask":"고르세요","choices":[["a"],["b"]]}""",
            """{"reason":"confirm","ask":"고르세요","choices":{"0":"a","1":"b"}}""",
            """{"reason":"confirm","ask":["고르세요"],"choices":["a","b"]}""",
            """{"reason":"confirm","ask":7,"choices":["a","b"]}""",
            """{"reason":"confirm","ask":"고르세요","choices":[]}""",
            """{"reason":"confirm","ask":"고르세요","choices":["a"]}""",
            """{"reason":"Confirm","ask":"고르세요"}""",
            """{"reason":"confirm ","ask":"고르세요"}""",
            """{"reason":"confirm","ask":""}""",
            """{"reason":"confirm","ask":"   "}""",
            """{"reason":["confirm"],"ask":"고르세요"}""",
        )
        for (a in bad) assertTrue(isRefusedBadArgs(human, "phone_handoff", a), a)
    }

    @Test fun choicesAreRefusedOnEveryReasonExceptConfirmAndOnWait() {
        for (r in listOf("blocked_app", "protected_screen", "auth", "login", "locked", "other", "final_step"))
            assertTrue(isRefusedBadArgs(human, "phone_handoff", """{"reason":"$r","choices":["a","b"]}"""), r)
        assertTrue(isRefusedBadArgs(human, "phone_handoff", """{"action":"wait","choices":["a","b"]}"""))
        assertTrue(isRefusedBadArgs(human, "phone_handoff", """{"action":"wait","ask":"질문"}"""))
    }

    @Test fun linksLongNumbersAndFillersInChoicesAreRefusedAtTheEntrance() {
        val bad = listOf("kb.com", "https://x", "1234", "엄마ㅤ", "예​", "１２３４５")
        for (c in bad) assertTrue(isRefusedBadArgs(human, "phone_handoff", """{"reason":"confirm","ask":"고르세요","choices":["엄마","$c"]}"""), c)
        for (c in bad) assertTrue(isRefusedBadArgs(guarded, "phone_handoff", """{"reason":"confirm","ask":"고르세요","choices":["엄마","$c"]}"""), "guarded $c")
    }

    @Test fun capturePermissionBoundaries() {
        // 읽기 전용 모드·보기 연결은 Alpha6McpTest가 본다. 여기서는 인자가 있으면 거부(도구 정의가 인자 없음)
        val out = prep(human, "phone_navigate", """{"action":"capture","index":1}""")
        if (out is McpEngine.Prepared.Run) fail("capture에 알 수 없는 인자가 붙어도 통과했다")
    }
}
