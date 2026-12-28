package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 23절: 보낸 사진은 받는 쪽이 다시 줄이지 않는 크기이고, 그 크기로 되돌린 자리가 원래 자리와 맞는다. */
class ShotSizeTest {
    @Test fun knownSizes() {
        assertArrayEquals(intArrayOf(724, 1568), ShotSize.of(1080, 2340))
        assertArrayEquals(intArrayOf(1568, 724), ShotSize.of(2340, 1080))
        assertArrayEquals("작은 그림은 키우지 않는다", intArrayOf(400, 700), ShotSize.of(400, 700))
    }

    @Test fun everyShapeFitsBothLimits() {
        for ((w, h) in listOf(1080 to 2340, 1440 to 3088, 1080 to 1920, 2340 to 1080, 1600 to 2560, 2560 to 1600, 1812 to 2176, 2000 to 2000, 1080 to 1170, 1 to 4000)) {
            val (sw, sh) = ShotSize.of(w, h)
            assertTrue("$w x $h -> $sw x $sh", maxOf(sw, sh) <= ShotSize.MAX_LONG && ShotSize.tokens(sw, sh) <= ShotSize.MAX_TOKENS)
            assertTrue("비율 $w x $h -> $sw x $sh", abs(sw.toLong() * h - sh.toLong() * w) <= maxOf(w, h))
        }
    }

    /** 분할로 자른 사진: 자른 자리까지 더해 되돌리고, 끝 점도 자른 사각형 안이다. */
    @Test fun convertsBackThroughTheSentSize() {
        val (w, h) = ShotSize.of(1080, 1170)
        val f = ShotFrame(0, 1170, 1080, 2340, w, h, 1080, 2340, 0, 0)
        for ((x, y) in listOf(0 to 0, w / 2 to h / 2, w - 1 to h - 1)) {
            val r = ShotFrames.convert(f, x, y, 1, 1080, 2340, 0) as ShotFrames.Conv.Ok
            assertTrue(r.x in 0..1079 && r.y in 1170..2339)
            assertEquals(x * 1080.0 / w, r.x.toDouble(), 1.0)
            assertEquals(1170 + y * 1170.0 / h, r.y.toDouble(), 1.0)
        }
    }
}
