package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.PromptLines
import io.github.yesman9692.errandy.safety.tools.PlanTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 검수 반려(design 브랜치) 재작업의 순수 규칙 시험: 줄 나누기(H-1)·승인 단추 첫 입력 무시(M-1)·보호 줄 체크(M-7)·요약 줄(L-1)·「」 정리(L-2). */
class ReviewReworkTest {
    // ---------- H-1: 칸이 폭 0으로 사라지지 않는다 ----------

    @Test fun `FlowRows - 한 줄에 안 들어가는 칸은 다음 줄로 내려가고 폭을 잃지 않는다`() {
        // 360dp 폰 글 칸 약 316px 가정: 본문 200 + 칩 140 (합 346 > 316) → 칩이 아래 줄
        val r = FlowRows.pack(intArrayOf(200, 140), intArrayOf(20, 22), 316, 6)
        assertEquals(2, r.placements.size)
        assertEquals(0, r.placements[0].y); assertEquals(0, r.placements[0].x)
        assertEquals("뒤 칸은 다음 줄 맨 앞", 0, r.placements[1].x); assertEquals(20 + 6, r.placements[1].y)
        assertEquals(20 + 6 + 22, r.totalHeight)
    }

    @Test fun `FlowRows - 들어가면 같은 줄에 간격을 두고 놓고 줄 높이는 가장 큰 칸`() {
        val r = FlowRows.pack(intArrayOf(100, 80, 60), intArrayOf(28, 30, 28), 316, 6)
        assertEquals(listOf(0, 106, 192), r.placements.map { it.x }); assertTrue(r.placements.all { it.y == 0 && it.rowHeight == 30 })
        assertEquals(30, r.totalHeight)
    }

    @Test fun `FlowRows - 한 줄보다 넓은 칸은 혼자 한 줄을 쓰고 다음 칸은 그 아래`() {
        val r = FlowRows.pack(intArrayOf(400, 50), intArrayOf(40, 20), 316, 6)
        assertEquals(0, r.placements[0].y); assertEquals(0, r.placements[1].x); assertEquals(46, r.placements[1].y)
    }

    @Test fun `FlowRows - 안 보이는 칸(-1)은 건너뛰고 칸이 없으면 높이 0`() {
        val r = FlowRows.pack(intArrayOf(-1, 90, -1), intArrayOf(0, 20, 0), 316, 6)
        assertEquals(listOf(1), r.placements.map { it.index }); assertEquals(20, r.totalHeight)
        assertEquals(0, FlowRows.pack(IntArray(0), IntArray(0), 316, 6).totalHeight)
    }

    @Test fun `FlowRows - 칸이 겹치지 않는다 - 같은 줄 칸의 끝은 줄 폭 안`() {
        val widths = intArrayOf(120, 90, 200, 40, 316, 10, 70)
        val r = FlowRows.pack(widths, IntArray(widths.size) { 20 }, 316, 6)
        assertEquals(widths.size, r.placements.size)
        r.placements.groupBy { it.y }.values.forEach { row ->
            val sorted = row.sortedBy { it.x }
            if (sorted.size > 1) assertTrue(sorted.all { it.x + widths[it.index] <= 316 })
            sorted.zipWithNext().forEach { (a, b) -> assertTrue("겹침", a.x + widths[a.index] <= b.x) }
        }
    }

    // ---------- M-1: 승인 단추 첫 입력 무시 ----------

    @Test fun `ApprovalArming - 포커스를 받기 전과 0_5초 안에는 승인 단추가 안 켜진다`() {
        assertFalse("포커스 전", ApprovalArming.armed(null, 10_000))
        assertFalse(ApprovalArming.armed(1_000, 1_000)); assertFalse(ApprovalArming.armed(1_000, 1_499))
        assertTrue(ApprovalArming.armed(1_000, 1_500)); assertTrue(ApprovalArming.armed(1_000, 9_000))
    }

    @Test fun `ApprovalArming - 단추는 무장됨과 확인 칸 체크가 모두 맞을 때만`() {
        assertTrue(ApprovalArming.okEnabled(true, true))
        assertFalse(ApprovalArming.okEnabled(true, false)); assertFalse(ApprovalArming.okEnabled(false, true)); assertFalse(ApprovalArming.okEnabled(false, false))
    }

    // ---------- M-7: 보호 묶음 줄 체크는 켜져 있을 때만 ----------

    @Test fun `protectEngaged - 켬은 체크, 끔은 체크 아님, 더 조심스러운 값은 체크`() {
        for (k in listOf(Knob.K7, Knob.K8, Knob.K34)) {
            assertTrue("$k on", KnobPresentation.protectEngaged(k, "on"))
            assertFalse("$k off", KnobPresentation.protectEngaged(k, "off"))
        }
        assertTrue("모든 6자리 숫자는 켬보다 더 가린다", KnobPresentation.protectEngaged(Knob.K7, "all6"))
        assertTrue("묶음 밖 손잡이는 늘 true(체크를 달 일 자체가 없다)", KnobPresentation.protectEngaged(Knob.K1, "everything"))
        assertFalse("모르는 값은 체크 아님", KnobPresentation.protectEngaged(Knob.K8, "nonsense"))
    }

    // ---------- L-1: 요약 줄이 값 줄 모양이어도 종류 줄이 밀리지 않는다 ----------

    @Test fun `summaryLine - 값 줄 접두로 시작하면 앞에 점을 붙이고 아니면 그대로`() {
        assertEquals("· 패키지: com.fake", PromptLines.summaryLine(TestTexts.ko, "패키지: com.fake"))
        assertEquals("· 내용: 가짜", PromptLines.summaryLine(TestTexts.ko, "내용: 가짜"))
        assertEquals("· ${PromptLines.recipientPrefix(TestTexts.ko)}가짜", PromptLines.summaryLine(TestTexts.ko, "${PromptLines.recipientPrefix(TestTexts.ko)}가짜"))
        assertEquals("'전송' 단추 누르기", PromptLines.summaryLine(TestTexts.ko, "'전송' 단추 누르기"))
        assertEquals("내용을 입력", PromptLines.summaryLine(TestTexts.ko, "내용을 입력"))
    }

    // ---------- L-2: 계획서·설정 글의 「」 ----------

    @Test fun `PlanTool sanitize - 「」는 작은따옴표로`() {
        assertEquals("'가짜'", PlanTool.sanitize("「가짜」", 40))
        assertEquals("한 줄 '글'", PlanTool.sanitize("한 줄\n「글」", 40))
    }
}
