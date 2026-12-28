package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.InMemoryActivityLog
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.overlay.HandoffCards
import io.github.yesman9692.errandy.safety.overlay.HandoffStrings
import io.github.yesman9692.errandy.safety.tools.HandoffTool
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * alpha.6 M4 폰에서 묻기(`reason=confirm`): 상태·도구·로그·카드 모양(A6-FR-001~016, A6-AC-001~014). 화면에 실제로 그려지는 것은 실기(V-4).
 */
class HandoffConfirmTest {
    private val A = Principal(ClientId("clientA"), "기기 clientA", ClientKind.BEARER, Scope.values().toSet())

    private class Rig {
        val e = Env()
        val handoff = e.add(HandoffTool(e.engine))
        val tap = e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE))
        val send = e.add(FakeTool("phone_send_like", Tier.FULL, Risk.HIGH, "com.kakao.talk", "보내기", kind = OutKind.SEND))
        val log = InMemoryActivityLog()
        val core = SafetyCoreImpl(e.engine, e.disp, LevelStore(e.knobs), log, { e.now })
        fun call(pr: Principal, cmd: String, args: JSONObject = JSONObject()): CoreResult = runSuspend { core.call(CoreCall(pr, cmd, args.toString())) }
    }
    private fun start(g: Rig, args: JSONObject): CoreResult = g.call(A, InternalCommands.HANDOFF, JSONObject(args.toString()).put("action", "start").put("wait_s", 1))
    private fun confirm(g: Rig, ask: String = "누구에게 보낼까요?", choices: List<String>? = null) =
        start(g, JSONObject().put("reason", "confirm").put("ask", ask).also { o -> choices?.let { o.put("choices", JSONArray(it)) } })
    private fun wait(g: Rig): JSONObject = (g.call(A, InternalCommands.HANDOFF, JSONObject().put("action", "wait").put("wait_s", 1)) as CoreResult.Ok).let { JSONObject(it.json) }
    private fun ok(r: CoreResult) = JSONObject((r as CoreResult.Ok).json)
    private fun err(r: CoreResult) = (r as CoreResult.Err).code

    // ---------- A6-AC-001~003: 검사 ----------
    @Test fun confirmNeedsAskAndChoicesAreCheckedByThePhoneToo() {
        val g = Rig()
        for (args in listOf(
            JSONObject().put("reason", "confirm"),
            JSONObject().put("reason", "confirm").put("ask", "고르세요").put("choices", JSONArray(listOf("a"))),
            JSONObject().put("reason", "confirm").put("ask", "고르세요").put("choices", JSONArray(listOf("a", "b", "c", "d", "e"))),
            JSONObject().put("reason", "confirm").put("ask", "고르세요").put("choices", JSONArray(listOf("kb.com", "b"))),
            JSONObject().put("reason", "confirm").put("ask", "고르세요").put("choices", JSONArray(listOf("Mom", "mom"))),
            JSONObject().put("reason", "confirm").put("ask", "계좌 고르세요").put("choices", JSONArray(listOf("110", "234", "56"))),
            JSONObject().put("reason", "login").put("choices", JSONArray(listOf("a", "b"))),
        )) {
            val r = start(g, args)
            assertEquals(args.toString(), ErrorCodes.BAD_ARGS, err(r))
            assertFalse("카드가 뜨지 않는다", g.e.engine.handoff.isActive)
        }
        assertEquals("ask: required for confirm", (start(g, JSONObject().put("reason", "confirm")) as CoreResult.Err).detail)
        assertEquals("waiting", ok(confirm(g, choices = listOf("1번", "2번", "3번", "4번"))).getString("handoff"))
    }

    // ---------- A6-AC-006·007·008: 답 ----------
    @Test fun yesAnswerArrivesOnceWithNoText() {
        val g = Rig(); confirm(g)
        assertEquals("waiting", wait(g).getString("handoff"))
        assertTrue(g.e.engine.handoff.answer(HandoffState.ANSWER_YES))
        val d = wait(g)
        assertEquals("done", d.getString("handoff")); assertEquals("user", d.getString("by")); assertEquals("yes", d.getString("answer")); assertFalse(d.has("index"))
        assertEquals("none", wait(g).getString("handoff"))
    }

    @Test fun choiceAnswerCarriesOnlyTheIndexAndNothingElseLeaks() {
        val g = Rig(); confirm(g, "받는 분이 누구예요?", listOf("엄마", "아빠", "형"))
        assertTrue(g.e.engine.handoff.answer(2))
        val d = wait(g)
        assertEquals("choice", d.getString("answer")); assertEquals(2, d.getInt("index"))
        assertFalse(d.toString().contains("형"))
        val logs = g.log.all().joinToString("\n") { "${it.action} ${it.outcome}" }
        for (secret in listOf("엄마", "아빠", "형", "받는 분이 누구예요")) assertFalse("기록에 글이 없다: $secret", logs.contains(secret))
        assertTrue("기록에 답 번호만: $logs", logs.contains("answer=choice:3"))
    }

    @Test fun noIsDoneToAndHasNoCooldown() {
        val g = Rig(); confirm(g)
        assertTrue(g.e.engine.handoff.answer(HandoffState.ANSWER_NO))
        assertEquals("no", wait(g).getString("answer"))
        assertEquals("waiting", ok(confirm(g)).getString("handoff")) // 쿨다운 없이 바로 새 묻기(AC-008)
    }

    @Test fun answersAreRejectedWhenNotAskingOrOutOfRange() {
        val g = Rig(); confirm(g, choices = listOf("가", "나"))
        assertFalse("선택지가 있으면 맞아요 단추는 없다", g.e.engine.handoff.answer(HandoffState.ANSWER_YES))
        assertFalse(g.e.engine.handoff.answer(2)); assertFalse(g.e.engine.handoff.answer(-3))
        assertFalse("고르는 중에는 [다 했어요]가 없다", g.e.engine.handoff.done())
        assertTrue(g.e.engine.handoff.isActive)
        val g2 = Rig(); start(g2, JSONObject().put("reason", "other").put("ask", "확인해 주세요"))
        assertFalse("다른 사유에는 답이 없다", g2.e.engine.handoff.answer(HandoffState.ANSWER_YES))
        assertTrue(g2.e.engine.handoff.done())
    }

    // ---------- A6-AC-009·010: 직접·그만 ----------
    @Test fun selfTakeOverKeepsTimeAndEndsWithSelfAnswer() {
        val g = Rig(); confirm(g)
        g.e.now += 120_000
        assertTrue(g.e.engine.handoff.selfTakeOver())
        assertEquals(HandoffState.Mode.HUMAN, g.e.engine.handoff.current()!!.mode)
        assertEquals("시간은 이어서 센다(15분 - 2분)", 780L, ok(g.call(A, InternalCommands.HANDOFF, JSONObject().put("action", "wait").put("wait_s", 1))).getLong("left_s"))
        assertFalse("사람 차례가 된 뒤에는 답 단추가 먹지 않는다", g.e.engine.handoff.answer(HandoffState.ANSWER_YES))
        assertFalse("두 번 누를 수 없다", g.e.engine.handoff.selfTakeOver())
        assertTrue(g.e.engine.handoff.done())
        val d = wait(g); assertEquals("self", d.getString("answer"))
    }

    @Test fun cancelEndsAndBlocksStartForSixtySeconds() {
        val g = Rig(); confirm(g)
        assertTrue(g.e.engine.handoff.cancel())
        assertEquals(ErrorCodes.HANDOFF_CANCELLED, err(g.call(A, InternalCommands.HANDOFF, JSONObject().put("action", "wait"))))
        assertEquals(ErrorCodes.HANDOFF_COOLDOWN, err(confirm(g)))
        g.e.now += 61_000
        assertEquals("waiting", ok(confirm(g)).getString("handoff"))
    }

    @Test fun sixthConfirmInFiveMinutesIsCooldown() {
        val g = Rig()
        repeat(5) { assertEquals("waiting", ok(confirm(g)).getString("handoff")); assertTrue(g.e.engine.handoff.answer(HandoffState.ANSWER_YES)); wait(g); g.e.now += 10_000 }
        assertEquals(ErrorCodes.HANDOFF_COOLDOWN, err(confirm(g)))
        g.e.now += 5 * 60_000
        assertEquals("5분이 지나면 다시", "waiting", ok(confirm(g)).getString("handoff"))
    }

    // ---------- A6-AC-011·012·014·015 ----------
    @Test fun otherToolsArePendingWhileAsking() {
        val g = Rig(); confirm(g)
        for (n in listOf("phone_tap", "phone_send_like")) assertEquals(n, ErrorCodes.HANDOFF_PENDING, g.e.send(n, ch = "clientA").optString("error"))
        assertEquals("아무 도구도 실행되지 않았다", 0, g.tap.ran)
    }

    @Test fun anAnswerIsNotAnApprovalAndOutboundStillAsks() {
        val g = Rig(); g.e.bl.allowVerified(listOf(AppRef("com.kakao.talk", "카톡", false, false)))
        confirm(g); g.e.engine.handoff.answer(HandoffState.ANSWER_YES)
        assertEquals("yes", wait(g).getString("answer"))
        val before = g.e.presenter.shown
        g.e.probe.fg = "com.kakao.talk"; g.e.probe.wins = listOf(WindowInfo("com.kakao.talk"))
        g.e.send("phone_send_like", ch = "clientA")
        assertEquals("답과 상관없이 승인 창이 뜬다", before + 1, g.e.presenter.shown)
    }

    @Test fun deliveredWithTheNextCallWhenNobodyWasWaiting() {
        val g = Rig(); confirm(g, choices = listOf("가", "나"))
        g.e.engine.handoff.answer(1)
        val r = g.e.send("phone_tap", ch = "clientA").getJSONObject("result") // 다음 호출에 한 번 실린다
        assertEquals("done", r.getString("handoff_result")); assertEquals("choice", r.getString("handoff_answer")); assertEquals(1, r.getInt("handoff_index"))
        assertFalse(g.e.send("phone_tap", ch = "clientA").getJSONObject("result").has("handoff_result"))
    }

    @Test fun statusShowsTheAnswerWithoutConsumingIt() {
        val g = Rig(); confirm(g); g.e.engine.handoff.answer(HandoffState.ANSWER_NO)
        val s = JSONObject(g.core.status(A)).getJSONObject("handoff")
        assertEquals("done", s.getString("state")); assertEquals("no", s.getString("answer"))
        assertEquals("no", wait(g).getString("answer"))
    }

    // ---------- 카드 모양 ----------
    private fun strings(ko: Boolean) = object : HandoffStrings {
        private val map = io.github.yesman9692.errandy.contracts.testing.ResStrings.parse(java.io.File("src/main/res/" + if (ko) "values-ko" else "values")).strings
        override fun get(name: String) = map[name] ?: error(name)
        override fun fmt(name: String, n: Int) = String.format(get(name), n)
    }

    @Test fun cardModelsForBothModesAndBothLanguages() {
        for (ko in listOf(true, false)) {
            val st = strings(ko)
            val fixed = HandoffCards.model("confirm", "누구에게 보낼까요?", 900, st, emptyList(), asking = true)
            assertTrue(fixed.asking); assertFalse(fixed.autoCollapse); assertNull("기본 [맞아요]/[아니에요]는 꼬리표 없이", fixed.choicesLabel)
            assertEquals(st.get("h_btn_yes"), fixed.btnYes); assertEquals(st.get("h_question_label"), fixed.noteLabel)
            assertEquals("「누구에게 보낼까요?」", fixed.note)
            assertEquals(st.get("h_collapsed_confirm"), fixed.collapsed)
            val withChoices = HandoffCards.model("confirm", "누구?", 900, st, listOf("엄마", "아빠"), asking = true)
            assertEquals(st.get("h_choices_label"), withChoices.choicesLabel); assertEquals(listOf("엄마", "아빠"), withChoices.choices)
            // 알림: 고정 문구뿐, 질문·선택지 글이 없다
            for (m in listOf(fixed, withChoices)) { assertEquals(st.get("h_notice_title_confirm"), m.noticeTitle); assertEquals(st.get("h_notice_text_confirm"), m.noticeText) }
            // [직접 할게요] 뒤 사람 차례 모양: other 문구 + 질문 꼬리표
            val human = HandoffCards.model("confirm", "누구?", 900, st, listOf("엄마", "아빠"), asking = false)
            assertFalse(human.asking); assertTrue(human.autoCollapse); assertEquals(st.get("h_reason_other"), human.reason); assertEquals(st.get("h_note_label"), human.noteLabel)
            assertEquals(st.get("h_footer"), human.footer)
        }
    }

    @Test fun confirmTitleAndFixedWordingDoNotDependOnClaudeWords() {
        val st = strings(true)
        val a = HandoffCards.model("confirm", null, 900, st, emptyList(), asking = true)
        val b = HandoffCards.model("confirm", "아무 말", 900, st, listOf("가", "나"), asking = true)
        assertEquals(a.title, b.title); assertEquals(a.reason, b.reason); assertEquals(a.todo, b.todo); assertEquals(a.footer, b.footer)
        assertEquals("Claude가 물어봐요", a.title)
    }
}
