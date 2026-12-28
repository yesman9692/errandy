package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.ui.policy.PayPlacement.Shape
import io.github.yesman9692.errandy.safety.ui.policy.PayPlacement.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PayPlacementTest {
    private val safe = Span(100, 2300)
    private fun choose(must: List<Span>, payees: List<Span> = emptyList(), card: Int = 700, strip: Int = 250) =
        PayPlacement.choose(safe, card, strip, must, payees, 20)

    @Test fun cardSitsJustAboveTheButtonWhenValuesAreOnTop() {
        val spot = choose(listOf(Span(500, 600), Span(2100, 2250)), listOf(Span(350, 450)))
        assertEquals(Shape.CARD, spot.shape)
        assertEquals(2100 - 20 - 700, spot.top)
    }

    @Test fun cardMovesUpWhenAmountIsLow() {
        val spot = choose(listOf(Span(1700, 1800), Span(2100, 2250)), listOf(Span(1400, 1480)))
        assertEquals(Shape.CARD, spot.shape)
        assertTrue(spot.top + 700 + 20 <= 1400 || spot.top + 700 / 2 <= 1200)
    }

    @Test fun stripWhenNoRoomForTheCard() {
        val spot = choose(listOf(Span(700, 800), Span(1500, 1600), Span(2100, 2250)))
        assertEquals(Shape.STRIP, spot.shape)
    }

    /** 5.3 4: 자리가 없으면 넘기지 않고 맨 아래에 놓는다. 가릴 수 있으니 테두리는 그리지 않는다. */
    @Test fun bottomCardWithoutBordersWhenNothingFits() {
        val spot = choose(listOf(Span(250, 350), Span(550, 650), Span(850, 950), Span(1150, 1250), Span(1450, 1550), Span(1750, 1850), Span(2050, 2150)))
        assertEquals(Shape.CARD, spot.shape); assertEquals(safe.bottom - 700, spot.top); assertFalse(spot.boxes)
        assertTrue("자리를 찾은 경우엔 테두리를 그린다", choose(listOf(Span(500, 600))).boxes)
    }

    @Test fun veryShortScreenFallsBackToTheStripAtTheBottom() {
        val spot = PayPlacement.choose(Span(100, 500), 700, 250, listOf(Span(200, 300)), emptyList(), 20)
        assertEquals(Shape.STRIP, spot.shape); assertEquals(250, spot.top); assertFalse(spot.boxes)
    }

    @Test fun oneVisiblePayeeIsEnoughButAllAmountsAreRequired() {
        val twoPayees = listOf(Span(300, 400), Span(1600, 1700))
        val spot = choose(listOf(Span(2100, 2250)), twoPayees)
        assertEquals("아래 받는 분은 가려도 위 받는 분이 보인다", 2100 - 20 - 700, spot.top)
    }

    @Test fun neverCoversMustShow() {
        for (amountTop in 100..2200 step 37) {
            val must = listOf(Span(amountTop, amountTop + 80), Span(2100, 2250))
            val spot = choose(must)
            if (!spot.boxes) continue
            val h = if (spot.shape == Shape.CARD) 700 else 250
            assertTrue("$amountTop $spot", must.none { Span(spot.top, spot.top + h).overlaps(it) })
            assertTrue(spot.top >= safe.top && spot.top + h <= safe.bottom)
        }
    }
}
