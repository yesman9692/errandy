package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Sample
import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Snapshot
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** alpha.6 검수 H-4(개정 1): isPassword 없는 앱 PIN 숫자판 꼴에서는 저절로 끝내지 않고, 60초 보호가 그 창도 막는다. 구조만 본다(글자 없음). */
class AutoResumeKeypadTest {
    private fun grid(n: Int, cls: String = "android.widget.Button", clickable: Boolean = true) = (0 until n).map { i ->
        KeypadNode(cls, clickable, 0, 100 + (i % 3) * 300, 800 + (i / 3) * 200, 360 + (i % 3) * 300, 960 + (i / 3) * 200)
    }

    @Test fun twelveKeyGridIsAKeypadButShortListsAndNonClickableGridsAreNot() {
        assertTrue(KeypadShape.looks(grid(12))); assertTrue(KeypadShape.looks(grid(10)))
        assertFalse(KeypadShape.looks(grid(9))); assertFalse(KeypadShape.looks(grid(12, clickable = false)))
        // 한 열로 늘어선 같은 크기 목록(내역 줄)은 숫자판이 아니다
        assertFalse(KeypadShape.looks((0 until 12).map { KeypadNode("android.widget.Button", true, 0, 0, it * 100, 900, it * 100 + 90) }))
    }

    private val start = Snapshot("bank", 11, 1000L, false)
    private fun s(t: Long, keypad: Boolean) = Sample(t, Snapshot("bank", 12, 2000L, false, pinLike = keypad), keypad = keypad)

    @Test fun keypadOnTheNewWindowKeepsAutoEndFromHappening() {
        val ok = (4..6).map { s(it * 1000L, false) }
        assertTrue(AutoResumeRules.decide(start, 0L, ok, 6000L, true, "auth"))
        val pin = (4..6).map { s(it * 1000L, true) }
        assertFalse(AutoResumeRules.decide(start, 0L, pin, 6000L, true, "auth"))
        assertFalse("한 표본에라도 숫자판이 보였으면", AutoResumeRules.decide(start, 0L, listOf(s(4000, false), s(5000, true), s(6000, false)), 6000L, true, "auth"))
    }

    @Test fun guardAlsoProtectsAPinLikeWindowWithinSixtySeconds() {
        val pinWin = Snapshot("bank", 99, 5555L, false, pinLike = true)
        val seen = setOf(5555L)
        assertTrue("넘겨주기 중에 본 숫자판 화면", AutoResumeRules.protectedAfterAuto(start, pinWin, 0L, 30_000L, seen))
        assertFalse("60초 뒤에는 푼다", AutoResumeRules.protectedAfterAuto(start, pinWin, 0L, 61_000L, seen))
        assertFalse(AutoResumeRules.protectedAfterAuto(start, pinWin.copy(pinLike = false), 0L, 30_000L, seen))
        // 재심사 M-7: 처음 보는 숫자판(금액 입력 등)은 막지 않는다. 열쇠를 못 만든 숫자판은 막는다(닫힌 쪽)
        assertFalse("처음 보는 숫자판", AutoResumeRules.protectedAfterAuto(start, pinWin.copy(key = 9999L), 0L, 30_000L, seen))
        assertTrue("열쇠 없는 숫자판", AutoResumeRules.protectedAfterAuto(start, pinWin.copy(key = null), 0L, 30_000L, seen))
    }
}

/** 재심사 H-4·M-7: 키 크기 흔들림·가장자리 흔들림·빈 칸·한 열 목록/2열/달력, 끝나기 전 본 숫자판 열쇠, 막이 표본 null. */
class KeypadShapeJitterTest {
    private fun key(l: Int, t: Int, w: Int, h: Int, children: Int = 0, cls: String = "android.widget.Button") = KeypadNode(cls, true, children, l, t, l + w, t + h)
    private fun grid(cols: Int, rows: Int, count: Int, wOf: (Int) -> Int = { 348 }, dl: (Int) -> Int = { 0 }, children: Int = 0): List<KeypadNode> =
        (0 until count).map { i -> key(30 + (i % cols) * 350 + dl(i), 900 + (i / cols) * 200 + dl(i + 1), wOf(i), 180, children) }

    @Test fun jitterInWidthAndEdgesStillLooksLikeAKeypad() {
        assertTrue("347/348", KeypadShape.looks(grid(3, 4, 12, wOf = { if (it % 2 == 0) 347 else 348 })))
        assertTrue("359/360", KeypadShape.looks(grid(3, 4, 12, wOf = { if (it % 2 == 0) 359 else 360 })))
        assertTrue("±3px", KeypadShape.looks(grid(3, 4, 12, wOf = { 348 + (it % 7) - 3 })))
        assertTrue("가장자리 ±2px", KeypadShape.looks(grid(3, 4, 12, dl = { (it % 5) - 2 })))
        assertTrue("한 칸 빈 11키", KeypadShape.looks(grid(3, 4, 11)))
        assertTrue("자식 1개 키", KeypadShape.looks(grid(3, 4, 12, children = 1)))
    }

    @Test fun nonKeypadShapesAreNot() {
        assertFalse("한 열 목록", KeypadShape.looks((0 until 12).map { key(0, it * 100, 900, 90) }))
        assertFalse("2열 버튼", KeypadShape.looks(grid(2, 6, 12)))
        assertFalse("7열 달력", KeypadShape.looks((0 until 35).map { i -> key(10 + (i % 7) * 150, 900 + (i / 7) * 150, 140, 120) }))
        assertFalse("누를 수 없는 격자", KeypadShape.looks(grid(3, 4, 12).map { KeypadNode(it.className, false, 0, it.left, it.top, it.right, it.bottom) }))
    }

    @Test fun guardFailsClosedWhenTheCurrentScreenCannotBeRead() {
        val e = Env()
        e.add(FakeTool("phone_read_screen", Tier.SIDE, Risk.READ))
        e.engine.autoGuard = AutoResumeGuard(Snapshot("bank", 11, 1000L, false), e.now) { null }
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.send("phone_read_screen", ch = "A").optString("error"))
    }

}
