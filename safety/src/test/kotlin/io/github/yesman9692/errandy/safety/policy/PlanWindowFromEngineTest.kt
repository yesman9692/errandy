package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.SendText
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.ui.policy.MidCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 엔진이 창 자료에 넣는 값이 실제 창 글까지 이어지는지(검수 M-1·M-2). */
class PlanWindowFromEngineTest {
    private val talk = "com.kakao.talk"

    private fun Env.card(): MidCard = MidCard.from(presenter.lastStruct!!, false, TestTexts.ko)!!

    @Test fun differentReplyTextShowsTheTextAboutToBeSent() {
        val e = Env()
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(talk), send = listOf(SendLine(talk, "엄마", 1, "안녕하세요"))), "c1", e.now))
        e.add(FakeTool("phone_reply", Tier.FULL, Risk.LOW_WRITE, talk, "답장", does = Does.SEND, recipient = "엄마",
            sendText = SendText.Read("지금 갈게요"), preview = "지금 갈게요"))
        e.send("phone_reply", ch = "c1")
        assertEquals(1, e.presenter.shown)
        val lines = e.card().nowLines
        assertTrue(lines.toString(), lines.contains("지금 갈게요"))
        assertFalse(lines.toString(), lines.any { it.contains("적히지 않았어요") })
    }

    @Test fun unplannedSendShowsRecipientAndTextHead() {
        val e = Env()
        val long = "가".repeat(100)
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, talk, "보내기", does = Does.SEND, recipient = "엄마", preview = long))
        e.send("phone_tap", ch = "c1")
        val lines = e.card().nowLines
        assertTrue(lines.toString(), lines.contains("받는 사람(Claude가 적음) · 엄마"))
        val text = lines.first { it.startsWith("글 앞부분 · ") }
        assertTrue(text, text.endsWith("…") && text.length < 80)
    }

    @Test fun unplannedSendWithoutRecipientOrTextAddsNoInventedLines() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, talk, "보내기", does = Does.SEND))
        e.send("phone_tap", ch = "c1")
        val lines = e.card().nowLines
        assertTrue(lines.toString(), lines.none { it.startsWith("받는 사람(Claude가 적음)") || it.startsWith("글 앞부분") })
    }

    @Test fun unplannedCallShowsTheRecipientOnly() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.samsung.android.dialer", "전화", does = Does.CALL, recipient = "엄마", preview = "무시"))
        e.send("phone_tap", ch = "c1")
        val lines = e.card().nowLines
        assertTrue(lines.toString(), lines.contains("받는 사람(Claude가 적음) · 엄마"))
        assertTrue(lines.toString(), lines.none { it.startsWith("글 앞부분") })
    }

    @Test fun individuallyApprovedCallToSomeoneElseDoesNotEatThePlannedCall() {
        val dialer = "com.samsung.android.dialer"
        val g = PlanGrant(PlanSpec(apps = listOf(dialer), call = listOf(SendLine(dialer, "엄마", 1))), "c1", 0L)
        g.recordIndividual(io.github.yesman9692.errandy.safety.tools.OutKind.CALL, dialer, null, "가게")
        assertEquals(0, g.usage().first { it.first == PlanItemKind.CALL }.second)
        g.recordIndividual(io.github.yesman9692.errandy.safety.tools.OutKind.CALL, dialer, null, null)
        assertEquals("받는 사람을 모르면 세지 않는다", 0, g.usage().first { it.first == PlanItemKind.CALL }.second)
        g.recordIndividual(io.github.yesman9692.errandy.safety.tools.OutKind.CALL, dialer, null, "엄마")
        assertEquals(1, g.usage().first { it.first == PlanItemKind.CALL }.second)
    }
}
