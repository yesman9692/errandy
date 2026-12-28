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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 누를 때마다 Claude가 적는 `does` 답(기획서 4절·7.1): 없거나 어긋나면 아무것도 누르지 않고 `bad_args`로 돌려보낸다. */
class DoesArgTest {
    private val engine = McpEngine(FakeSafetyCore(), FixedClock(), McpOptions(), CoroutineScope(Dispatchers.Default))
    private fun j(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun prep(tool: String, args: String, p: Principal = TestPrincipals.FULL) = engine.prepare(p, j("""{"name":"$tool","arguments":$args}"""))
    private fun refused(tool: String, args: String): Boolean {
        val out = (prep(tool, args) as? McpEngine.Prepared.Immediate)?.output ?: return false
        return out.isError && out.outcome == ErrorCodes.BAD_ARGS
    }
    private fun passes(tool: String, args: String) = prep(tool, args) is McpEngine.Prepared.Run
    private fun detail(tool: String, args: String): String =
        (prep(tool, args) as McpEngine.Prepared.Immediate).output.content.mapNotNull { it["text"]?.jsonPrimitive?.content }.joinToString("\n")

    @Test fun everyPressNeedsADoesAnswer() {
        assertTrue(refused("phone_tap", """{"index":1}"""))
        assertTrue(detail("phone_tap", """{"index":1}""").contains(Texts.DOES_ASK))
        for (d in DOES_VALUES) if (d != "send" && d != "call") assertTrue(passes("phone_tap", """{"index":1,"does":"$d"}"""), d)
    }

    @Test fun unknownAnswersAndOldPayKeysAreRefused() {
        for (bad in listOf("\"maybe\"", "\"\"", "\"None\"", "true", "1", "[]", "{}")) assertTrue(refused("phone_tap", """{"index":1,"does":$bad}"""), bad)
        for (old in listOf("\"pay\":\"yes\"", "\"pay\":\"no\"", "\"pay_amount\":\"1원\"", "\"pay_to\":\"a\"", "\"pay_none\":true", "\"money\":true")) {
            assertTrue(refused("phone_tap", """{"index":1,"does":"none",$old}"""), old)
            assertTrue(detail("phone_tap", """{"index":1,"does":"none",$old}""").contains("replaced by does"), old)
        }
        // 낡은 답만 있을 때도 다음 걸음은 does를 적는 것
        assertTrue(detail("phone_tap", """{"index":1,"pay":"no"}""").contains(Texts.DOES_ASK))
    }

    @Test fun sendAndCallNeedToAndAmountGoesOnlyWithMoney() {
        for (d in listOf("send", "call")) {
            assertTrue(refused("phone_tap", """{"index":1,"does":"$d"}"""), d)
            assertTrue(refused("phone_tap", """{"index":1,"does":"$d","to":"  "}"""), d)
            assertTrue(passes("phone_tap", """{"index":1,"does":"$d","to":"엄마"}"""), d)
        }
        assertTrue(passes("phone_tap", """{"index":1,"does":"money","amount":"22,900원","to":"쿠팡"}"""))
        assertTrue(passes("phone_tap", """{"index":1,"does":"money"}"""))
        for (d in listOf("none", "send", "post", "delete", "install", "call", "other")) assertTrue(refused("phone_tap", """{"index":1,"does":"$d","to":"엄마","amount":"1원"}"""), d)
    }

    @Test fun answerRidesThroughToTheCoreAsGiven() {
        val r = (prep("phone_tap", """{"index":2,"does":"money","amount":"22,900원","to":"쿠팡"}""") as McpEngine.Prepared.Run).route as ToolRoute.Core
        assertEquals(j("""{"index":2,"does":"money","amount":"22,900원","to":"쿠팡"}"""), r.args)
        val s = (prep("phone_tap", """{"index":2,"does":"none"}""") as McpEngine.Prepared.Run).route as ToolRoute.Core
        assertEquals(j("""{"index":2,"does":"none"}"""), s.args)
    }

    @Test fun typeAndSwipeNeedDoesOnlyWhereTheyActOnWhatTheyTouch() {
        assertTrue(passes("phone_type", """{"index":1,"text":"a"}"""))
        assertTrue(refused("phone_type", """{"index":1,"text":"a","submit":true}"""))
        assertTrue(passes("phone_type", """{"index":1,"text":"a","submit":true,"does":"send","to":"엄마"}"""))
        assertTrue(refused("phone_type", """{"label":"(none)","x":1,"y":2,"text":"a"}"""))
        assertTrue(passes("phone_swipe", """{"direction":"down"}"""))
        assertTrue(refused("phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4}"""))
        assertTrue(passes("phone_swipe", """{"x":1,"y":2,"x2":3,"y2":4,"does":"none"}"""))
    }

    @Test fun readOnlyViewSeesDirectionScrollWithoutDoesRequirement() {
        val tools = engine.toolsList(TestPrincipals.READ_ONLY)["tools"]!!.jsonArray.map { it.jsonObject }
        val sw = tools.first { it["name"]!!.jsonPrimitive.content == "phone_swipe" }
        assertFalse("x" in sw["inputSchema"]!!.jsonObject["properties"]!!.jsonObject.keys)
    }

    @Test fun doesValuesAreTheEightOfTheSpec() {
        assertEquals(listOf("none", "money", "send", "post", "delete", "install", "call", "other"), DOES_VALUES)
        val enum = engine.toolsList(TestPrincipals.FULL)["tools"]!!.jsonArray.map { it.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "phone_tap" }["inputSchema"]!!
            .jsonObject["properties"]!!.jsonObject["does"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(DOES_VALUES, enum)
    }
}
