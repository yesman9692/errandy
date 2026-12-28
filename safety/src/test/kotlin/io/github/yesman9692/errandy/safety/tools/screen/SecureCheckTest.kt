package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** alpha.6 M6: FLAG_SECURE 판정(A6-FR-026, A6-AC-027). 실제 폰에서 막힌 화면이 순수 검정으로 찍히는지·`takeScreenshotOfWindow` 오류는 실기(V-6·V-7). */
class SecureCheckTest {
    private val full = intArrayOf(0, 0, 1000, 2000)
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test fun allBlackRegionIsSecure() = assertTrue(SecureCheck.isPureBlack(full, emptyList()) { _, _ -> black })

    @Test fun transparentBlackCountsAsPureBlackToo() = assertTrue(SecureCheck.isPureBlack(full, emptyList()) { _, _ -> 0 })

    @Test fun darkScreenWithTenPercentWhiteTextIsSavedNotBlocked() {
        // 가로 줄무늬로 약 10%가 흰색(검은 바탕에 흰 글씨)
        assertFalse(SecureCheck.isPureBlack(full, emptyList()) { _, y -> if ((y / 20) % 10 == 0) white else black })
    }

    @Test fun nearBlackIsNotPureBlack() = assertFalse(SecureCheck.isPureBlack(full, emptyList()) { _, _ -> 0xFF010101.toInt() })

    @Test fun lessThanOnePercentNonBlackStillCountsAsSecure() {
        // 표본 4096개 중 40개 미만이 검정이 아니면(99% 이상 검정) 막힌 화면 - 모서리 한 점 같은 잡티는 흔들지 못한다
        assertTrue(SecureCheck.isPureBlack(full, emptyList()) { x, y -> if (x < 10 && y < 10) white else black })
        assertFalse(SecureCheck.isPureBlack(full, emptyList()) { x, _ -> if (x < 60) white else black }) // 왼쪽 6%가 흰색
    }

    @Test fun paintedAreasWeBlackedOutAreNotSampled() {
        // 위쪽 절반은 우리가 칠한 곳(순수 검정), 아래쪽 절반은 정상 화면 -> 막힌 화면이 아니다
        val excluded = listOf(intArrayOf(0, 0, 1000, 1000))
        assertFalse(SecureCheck.isPureBlack(full, excluded) { _, y -> if (y < 1000) black else white })
        // 칠한 곳을 빼고도 남은 쪽이 전부 검정이면 막힌 화면
        assertTrue(SecureCheck.isPureBlack(full, excluded) { _, _ -> black })
    }

    @Test fun nothingLeftToSampleIsNotBlocked() {
        assertFalse("전부 우리가 칠한 화면은 판정하지 않는다", SecureCheck.isPureBlack(full, listOf(intArrayOf(0, 0, 1000, 2000))) { _, _ -> black })
        assertFalse("빈 영역", SecureCheck.isPureBlack(intArrayOf(5, 5, 5, 5), emptyList()) { _, _ -> black })
    }

    @Test fun windowErrorCodeSixIsTheSecureWindow() {
        assertTrue(SecureCheck.windowErrorIsSecure(6))
        for (c in listOf(0, 1, 2, 3, 4, 5, 7)) assertFalse(SecureCheck.windowErrorIsSecure(c))
        assertEquals(64, SecureCheck.GRID); assertEquals(0.99, SecureCheck.THRESHOLD, 0.0)
    }
}
