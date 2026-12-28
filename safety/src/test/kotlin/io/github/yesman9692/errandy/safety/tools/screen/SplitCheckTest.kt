package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.screen.SplitCheck.W
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 실기 보완 9: 옆 칸 판정은 "두 창이 나란히 화면을 나누는가"로만. 자기 작은 창·떠 있는 창·화면 가득 창은 옆 칸이 아니다. */
class SplitCheckTest {
    private val dw = 1440; private val dh = 3120
    private val own = "io.github.yesman9692.errandy"
    private val claude = "com.anthropic.claude"
    private val memo = "com.samsung.android.app.notes"

    private fun stackedSplit() = listOf(W(claude, 0, 0, dw, 1540), W(memo, 0, 1580, dw, dh))
    private fun side(ws: List<W>, pkg: String = memo) = SplitCheck.isSideBySide(ws, pkg, dw, dh, own)

    @Test fun claudeAboveAndTargetBelowIsSplit() {
        assertTrue(side(stackedSplit()))
        assertTrue(SplitCheck.isSplitActive(stackedSplit(), dw, dh, own))
    }

    @Test fun leftRightSplitIsSplit() {
        assertTrue(side(listOf(W(claude, 0, 0, 700, dh), W(memo, 740, 0, dw, dh))))
    }

    @Test fun ownSmallFloatingWindowDoesNotMakeASplit() {
        // 대상 앱이 화면 가득(95% 미만이어도) + 자기 작은 안내 창 → 예전 판정은 옆 칸이라 했다
        val ws = listOf(W(memo, 0, 0, dw, 2950), W(own, 100, 200, 700, 380))
        assertFalse(side(ws))
        assertFalse(SplitCheck.isSplitActive(ws, dw, dh, own))
    }

    @Test fun smallerTargetAloneIsNotSplit() {
        assertFalse(side(listOf(W(memo, 0, 0, dw, 2900))))
    }

    @Test fun floatingOverlappingWindowIsNotSplit() {
        val ws = listOf(W(claude, 0, 0, dw, dh), W(memo, 200, 800, 1240, 2200))
        assertFalse(side(ws))
    }

    @Test fun twoWindowsThatDoNotCoverTheScreenAreNotSplit() {
        assertFalse(side(listOf(W(claude, 0, 0, 500, 900), W(memo, 520, 0, 1020, 900))))
    }

    @Test fun differentAppNextToTargetCountsButTargetMustBeOneOfThePair() {
        val other = "com.other.app"
        val ws = listOf(W(claude, 0, 0, dw, 1540), W(other, 0, 1580, dw, dh), W(memo, 300, 600, 900, 1200))
        assertFalse("대상은 떠 있는 작은 창일 뿐", side(ws))
        assertTrue(SplitCheck.isSplitActive(ws, dw, dh, own))
    }

    @Test fun ownLargeWindowCountsAsPartner() {
        assertTrue(side(listOf(W(own, 0, 0, dw, 1540), W(memo, 0, 1580, dw, dh))))
    }

    @Test fun windowsWithoutPackageAreIgnored() {
        assertFalse(side(listOf(W(null, 0, 0, dw, 1540), W(memo, 0, 1580, dw, dh))))
    }
}
