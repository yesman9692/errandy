package io.github.yesman9692.errandy.safety.tools.screen

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 분할 화면(옆 칸) 판정(실기 보완 9, 순수 함수라 JVM 시험이 된다).
 * 예전에는 "앱 창이 둘 이상이고 대상 창이 화면의 95%보다 작다"만 봐서, Errandy 자기 작은 창(떠 있는 안내 창)이나 크기만 줄어든 창이 있어도 옆 칸으로 보고했다.
 * 지금은 **두 창이 서로 겹치지 않고 맞붙어 화면을 나누고 있는가**로만 본다. Claude 앱 창은 분할의 짝으로 센다(Claude 옆에 대상 앱을 여는 것이 보통이다).
 * Errandy 자기 창은 작은 것(화면의 25% 미만, 떠 있는 안내 창)만 뺀다.
 */
object SplitCheck {
    class W(val pkg: String?, val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = max(0, right - left)
        val height: Int get() = max(0, bottom - top)
        val area: Long get() = width.toLong() * height
    }

    private const val OWN_SMALL = 0.25      // 자기 창이 화면의 이만큼보다 작으면 떠 있는 안내 창으로 보고 뺀다
    private const val MIN_PART = 0.15       // 분할의 한쪽이 되려면 화면의 이만큼은 차지해야 한다
    private const val COVER = 0.70          // 두 창 넓이의 합이 화면의 이만큼은 돼야 "화면을 나눈다"
    private const val GAP = 0.06            // 가운데 구분선·여백 허용(화면 크기 비율)
    private const val OVERLAP = 0.05        // 두 창이 겹쳐도 되는 비율(작은 창 기준)
    private const val ALIGN = 0.60          // 맞붙은 변 쪽으로 서로 겹쳐 있어야 하는 비율

    /** 분할 판정에 쓸 창: 패키지를 알고, 자기(Errandy)의 작은 창이 아닌 것. 시스템 UI·가장자리 조각은 부르는 쪽이 미리 뺀다. */
    fun relevant(ws: List<W>, dw: Int, dh: Int, ownPkg: String?): List<W> {
        val screen = dw.toLong() * dh
        return ws.filter { it.pkg != null && it.area > 0 && !(it.pkg == ownPkg && it.area < OWN_SMALL * screen) }
    }

    private fun overlapArea(a: W, b: W): Long = max(0, min(a.right, b.right) - max(a.left, b.left)).toLong() * max(0, min(a.bottom, b.bottom) - max(a.top, b.top))

    /** a와 b가 서로 겹치지 않고 맞붙어(좌우 또는 위아래) 화면을 나누는 한 쌍인가. */
    fun isPair(a: W, b: W, dw: Int, dh: Int): Boolean {
        val screen = dw.toLong() * dh
        if (screen <= 0 || a.area < MIN_PART * screen || b.area < MIN_PART * screen) return false
        if (overlapArea(a, b) > OVERLAP * min(a.area, b.area)) return false
        if (a.area + b.area < COVER * screen) return false
        val tolX = (dw * GAP).toInt(); val tolY = (dh * GAP).toInt()
        val vAlign = max(0, min(a.bottom, b.bottom) - max(a.top, b.top)) >= ALIGN * min(a.height, b.height)
        val hAlign = max(0, min(a.right, b.right) - max(a.left, b.left)) >= ALIGN * min(a.width, b.width)
        val sideBySide = vAlign && (abs(a.right - b.left) <= tolX || abs(b.right - a.left) <= tolX)
        val stacked = hAlign && (abs(a.bottom - b.top) <= tolY || abs(b.bottom - a.top) <= tolY)
        return sideBySide || stacked
    }

    /**
     * 분할 화면이 이미 켜져 있을 수 있나: 자기 작은 창을 뺀 앱 창이 둘 이상이면 true(예전과 같은 기준, 자기 작은 창만 뺐다).
     * 기하로 한 쌍을 못 찾아도 켜져 있는 분할을 다시 불러 **끄는** 일이 없게 넉넉한 쪽으로 본다. "옆 칸이 됐다"는 판정([isSideBySide])만 엄격하다.
     */
    fun splitLikely(ws: List<W>, dw: Int, dh: Int, ownPkg: String?): Boolean = relevant(ws, dw, dh, ownPkg).size >= 2

    /** 지금 분할 화면이 켜져 있나(어떤 두 창이든 한 쌍이면). 엄격한 쪽 - 시험·진단용. */
    fun isSplitActive(ws: List<W>, dw: Int, dh: Int, ownPkg: String?): Boolean {
        val r = relevant(ws, dw, dh, ownPkg)
        return r.indices.any { i -> (i + 1 until r.size).any { j -> isPair(r[i], r[j], dw, dh) } }
    }

    /** [targetPkg] 앱이 분할 화면의 한쪽 칸에 나란히 떠 있나. */
    fun isSideBySide(ws: List<W>, targetPkg: String, dw: Int, dh: Int, ownPkg: String?): Boolean {
        val r = relevant(ws, dw, dh, ownPkg)
        val targets = r.filter { it.pkg == targetPkg }
        return targets.any { t -> r.any { o -> o !== t && o.pkg != targetPkg && isPair(t, o, dw, dh) } }
    }
}
