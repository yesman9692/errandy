package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** phone_swipe: 폰이 누르기로 처리하는 밀기는 거절(versionCode 16). 지속 시간은 판정에 들어가지 않아 긴 누르기도 같다. */
class SwipePressTest {
    private val button = Box(100, 1000, 700, 1150)

    /** ScreenTools.guardedStroke와 같은 순서로 분류한 뒤 거절 여부. [inside]는 표본 점이 전부 한 클릭 요소 안인가. */
    private fun refused(x1: Int, y1: Int, x2: Int, y2: Int, target: Box? = button, inside: Boolean = false, slop: Int = 24): Boolean {
        val long = !GestureShape.isTapLike(x1, y1, x2, y2, 3f) && (x1 != x2 || y1 != y2)
        return GestureShape.swipePresses(long && !inside, target, x2, y2, slop)
    }

    @Test fun zeroAndShortStrokes() {
        assertTrue("0px", refused(400, 1070, 400, 1070))
        assertTrue("몇 px", refused(400, 1070, 405, 1072))
        assertTrue("요소를 못 찾아도", refused(400, 1070, 400, 1070, target = null))
    }

    @Test fun boundaryOfTheExistingJudgement() {
        assertTrue("141px = 47dp", refused(400, 500, 541, 500, target = null))
        assertFalse("144px = 48dp", refused(400, 500, 544, 500, target = null))
        assertTrue("길어도 한 클릭 요소 안", refused(120, 1070, 600, 1070, inside = true))
    }

    @Test fun touchSlopAroundTheFirstElement() {
        assertTrue("오른쪽 끝 바로 밖", refused(500, 1070, 723, 1070))
        assertFalse("slop 밖", refused(500, 1070, 724, 1070))
        assertTrue("위쪽 slop 안", refused(400, 1140, 400, 976))
        assertFalse("위쪽 slop 밖", refused(400, 1140, 400, 975))
    }

    @Test fun ordinarySwipes() {
        assertFalse("목록 올리기", refused(500, 1100, 500, 400))
        assertFalse("옆으로 넘기기", refused(650, 1070, 50, 1070))
        assertFalse("누를 것 없는 곳", refused(500, 2000, 500, 800, target = null))
    }
}
