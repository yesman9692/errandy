package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.direct.DirectFlow
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

/** 16.3·16.4 D1~D3: phone_status의 last_out. */
class LastOutTest {
    private fun p(id: String) = Principal(ClientId(id), "기기 $id", ClientKind.BEARER, Scope.values().toSet())

    private class Rig {
        val e = Env()
        val core = SafetyCoreImpl(e.engine, e.disp, LevelStore(e.knobs), FileActivityLog(File.createTempFile("activity", ".log").also { it.delete() }, clock = { e.now }), { e.now })
        var press: () -> Unit = { e.engine.notePressing(); e.engine.notePressed() }
        init {
            e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기", kind = OutKind.SEND, recipient = "홍길동", value = krw(12_345), onRun = { press() }))
        }
        fun tap(ch: String = "clientA") = e.send("tap", ch = ch)
    }

    private fun Rig.lastOut(id: String = "clientA"): Any = JSONObject(core.status(p(id))).get("last_out")
    private fun Rig.result() = (lastOut() as JSONObject).getString("result")

    @Test fun nothingSentIsNull() {
        assertEquals(JSONObject.NULL, Rig().lastOut())
    }

    @Test fun approvedPressIsPressedAndStaysAfterReading() {
        val r = Rig()
        r.tap()
        r.e.now += 42_000
        val o = r.lastOut() as JSONObject
        assertEquals("send", o.getString("kind"))
        assertEquals("pressed", o.getString("result"))
        assertEquals("individual", o.getString("approval"))
        assertEquals(42L, o.getLong("ago_s"))
        assertEquals("Pressed, not confirmed complete. Check the screen.", o.getString("note"))
        assertEquals("pressed", r.result())
        r.e.send("finish", ch = "clientA")
        assertEquals("pressed", r.result())
    }

    @Test fun deniedTimeoutAndCancelledWindowAreNotPressed() {
        for (outcome in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT, ApprovalOutcome.CANCELLED)) {
            val r = Rig()
            r.e.presenter.outcome = outcome
            try { r.tap() } catch (_: CancellationException) {}
            val o = r.lastOut() as JSONObject
            assertEquals("$outcome", "not_pressed", o.getString("result"))
            assertFalse(o.has("approval"))
            assertFalse(o.has("note"))
        }
    }

    @Test fun waitingForTheWindowIsInProgress() {
        val r = Rig()
        var seen = ""
        r.e.presenter.during = { seen = r.result() }
        r.tap()
        assertEquals("in_progress", seen)
    }

    @Test fun noAnswerToThePressIsUnknown() {
        val r = Rig()
        r.press = { r.e.engine.notePressing() }
        r.tap()
        assertEquals("unknown", r.result())
        assertEquals("It may have been pressed. Check the screen before pressing again.", (r.lastOut() as JSONObject).getString("note"))
    }

    @Test fun callCancelledRightAfterThePressStillSaysPressed() {
        val r = Rig()
        r.press = { r.e.engine.notePressing(); r.e.engine.notePressed(); throw CancellationException("call dropped") }
        try { r.tap() } catch (_: CancellationException) {}
        assertEquals("pressed", r.result())
        assertEquals("pressed", r.result())
    }

    @Test fun otherDevicesDoNotSeeItAndRevokingRemovesIt() {
        val r = Rig()
        r.tap()
        assertEquals(JSONObject.NULL, r.lastOut("clientB"))
        r.e.engine.onClientRevoked("clientA")
        assertEquals(JSONObject.NULL, r.lastOut())
    }

    @Test fun carriesNoRecipientAmountOrAppName() {
        val r = Rig()
        r.tap()
        val o = r.lastOut() as JSONObject
        assertEquals(setOf("kind", "result", "approval", "ago_s", "note"), o.keys().asSequence().toSet())
        for (leak in listOf("홍길동", "12345", "kakao", "보내기")) assertFalse(leak, o.toString().contains(leak))
    }

    @Test fun nextOutboundOverwritesAndNonOutboundDoesNot() {
        val r = Rig()
        r.tap()
        r.e.add(FakeTool("phone_screen", Tier.DIRECT, Risk.READ))
        r.e.send("screen", ch = "clientA")
        assertEquals("pressed", r.result())
        r.press = { r.e.engine.notePressing() }
        r.tap()
        assertEquals("unknown", r.result())
    }

    @Test fun refusedRetryDoesNotHideAnEarlierPress() {
        for ((sent, expected) in listOf(true to "pressed", false to "unknown")) {
            for (outcome in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT)) {
                val r = Rig()
                r.press = { r.e.engine.notePressing(); if (sent) r.e.engine.notePressed() }
                r.tap()
                r.e.now += 100_000
                r.e.presenter.outcome = outcome
                r.tap()
                assertEquals(expected, r.result())
                assertEquals("앞 누르기의 시각 그대로", 100L, (r.lastOut() as JSONObject).getLong("ago_s"))
                r.tap() // 거절이 거듭돼도
                assertEquals(expected, r.result())
            }
        }
    }

    @Test fun refusalAfterARefusalIsStillNotPressed() {
        val r = Rig()
        r.e.presenter.outcome = ApprovalOutcome.DENIED
        r.tap()
        r.e.now += 100_000
        r.tap()
        assertEquals("not_pressed", r.result())
    }

    @Test fun directToolPathRecordsThePress() {
        for ((ok, expected) in listOf(true to "pressed", false to "unknown")) {
            val r = Rig()
            r.e.engine.beginCommand("clientA")
            runSuspend {
                DirectFlow.guarded(r.e.engine, ActionRequest("phone_reply", "com.kakao.talk", Risk.HIGH, "답장", OutKind.SEND)) { ToolResult(ok, null, if (ok) null else "gone") }
            }
            r.e.engine.commandEnded()
            assertEquals(expected, r.result())
        }
    }

    @Test fun screenToolPressSitesAreAllRecorded() {
        // 화면 도구의 누르기 자리는 실제 서비스가 있어야 돈다: 보내기 전·답 자리가 다 있는지만 글자로 본다
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        assertTrue(Regex("notePressing\\(\\)").findAll(src).count() == 7) // 27.4 L-51: 탭은 performAction 앞과 획 앞 두 곳
        assertTrue(Regex("notePressed\\(\\)").findAll(src).count() == 6)
    }
}

/** 17.4 B4: 엔터 결과의 새 모양에서도 돈 안내(money_note)와 last_out이 같다. */
class EnterSentMoneyNoteTest {
    private class Enter(private val inner: FakeTool, private val data: JSONObject) : io.github.yesman9692.errandy.safety.tools.PhoneTool by inner {
        override suspend fun run(args: JSONObject, policy: io.github.yesman9692.errandy.safety.tools.PolicyGate): ToolResult {
            val r = inner.run(args, policy)
            return if (r.ok) ToolResult(true, JSONObject(data.toString())) else r
        }
    }

    @Test fun moneyNoteStaysForEnterSentAndNotForUnsent() {
        for ((data, noted) in listOf(JSONObject().put("done", true).put("enter_sent", true) to true, JSONObject().put("done", true).put("submitted", false) to false)) {
            val e = Env()
            e.add(Enter(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, "com.kakao.talk", "결제", kind = OutKind.PAY, onRun = { e.engine.notePressing(); e.engine.notePressed() }), data))
            val r = e.send("tap", ch = "clientA")
            assertEquals(r.toString(), noted, r.toString().contains("money_note"))
            assertEquals("pressed", e.engine.lastOutJson("clientA")!!.getString("result"))
        }
    }
}
