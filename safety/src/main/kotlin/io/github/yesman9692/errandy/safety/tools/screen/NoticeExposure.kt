package io.github.yesman9692.errandy.safety.tools.screen

/** 화면 위의 네모 하나. 안드로이드 Rect 없이 시험하려고 따로 둔 순수 값. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    fun contains(x: Int, y: Int): Boolean = x >= left && x < right && y >= top && y < bottom
}

/**
 * 알림창(상단 패널)·큰 알림 배너가 화면에 있는가 (M-11).
 * 시스템 UI 창 중 가로가 화면 절반 이상이고 세로가 화면의 8% 이상인 것이 있으면 "알림이 보일 수 있는 자리"로 본다 -
 * 상태 표시줄(보통 세로 3~4%)·내비게이션 바(5% 안팎)는 이 기준에 걸리지 않는다. [실기 확인: One UI의 알림창·헤드업 배너 창 크기]
 * 어림 판정이라 놓치는 쪽을 줄이려 기준을 낮게 잡았다(차단 앱 알림이 실제로 있을 때만 가려지므로 오탐 비용이 작다).
 */
object NoticeExposure {
    fun panelLike(systemUiWindows: List<Box>, displayW: Int, displayH: Int): Boolean =
        systemUiWindows.any { it.width * 2 >= displayW && it.height * 100 >= displayH * 8 }
}

/** 좌표 제스처 대상의 판정 요약. 승인 전후에 비교해 달라졌으면 실행하지 않는다(M-10). */
data class GestureTargetView(val pkg: String?, val label: String, val resolved: Boolean, val onKeyboard: Boolean)

/**
 * 제자리·짧은 밀기는 탭과 같은 물리 동작이다(0.2.6 H-2). 시작과 끝이 같거나 몇 px만 움직이는 한 획은 dispatchStroke가 누르기(오래 두면 길게 누르기)로 실행한다.
 * 그래서 이동 거리가 [TAP_LIKE_DP] 미만인 밀기는 누르기와 똑같이 분류한다(위험 낱말·K4·개발자 옵션 입구 차단·차단 앱 판정 전부).
 */
object GestureShape {
    const val TAP_LIKE_DP = 48

    /** 시작~끝 직선거리가 48dp 미만인가(같은 점 포함). [density]는 화면 밀도(dp -> px). */
    fun isTapLike(x1: Int, y1: Int, x2: Int, y2: Int, density: Float): Boolean {
        val d = if (density > 0f) density else 1f
        val dx = (x2 - x1).toDouble(); val dy = (y2 - y1).toDouble()
        return Math.sqrt(dx * dx + dy * dy) < TAP_LIKE_DP * d
    }

    /**
     * 좌표 밀기(phone_swipe)를 폰이 누르기로 처리하는가. 48dp 미만이면 밀지 않고 거절하고, 그보다 길면 phone_tap처럼 label을 대조한다.
     * [swipe]가 false면 지금 판정이 이미 누르기다(48dp 미만 - 안드로이드 touch slop은 이 안 - 또는 한 클릭 요소 안).
     * 밀기로 분류돼도 끝점이 처음 닿은 요소([target])의 가장자리에서 [slop] 안이면 안드로이드는 그 요소를 누른 것으로 받는다.
     */
    fun swipePresses(swipe: Boolean, target: Box?, x2: Int, y2: Int, slop: Int): Boolean =
        !swipe || (target != null && Box(target.left - slop, target.top - slop, target.right + slop, target.bottom + slop).contains(x2, y2))

    /**
     * 화면을 위아래로 미는 획인가: 누르기가 되지 않는 밀기([swipe], [swipePresses]가 아님)이고 세로로 더 길다.
     * 시작한 자리의 줄을 누르지 않으므로 그 줄의 이름을 막힌 앱과 견주지 않는다.
     */
    fun scrolls(swipe: Boolean, target: Box?, x1: Int, y1: Int, x2: Int, y2: Int, slop: Int): Boolean =
        !swipePresses(swipe, target, x2, y2, slop) && Math.abs(y2 - y1) > Math.abs(x2 - x1)

    /**
     * 표본 점들 아래의 "누를 수 있는 요소"가 전부 같은 하나인가(0.2.7 L-34). 하나라도 없거나(null) 다르면 false.
     * 긴 밀기도 이 경우에는 그 요소를 누르는 것과 다름없어 누르기로 분류한다.
     */
    fun <T : Any> insideOneClickable(clickables: List<T?>): Boolean {
        if (clickables.isEmpty()) return false
        val first = clickables.first() ?: return false
        return clickables.all { it != null && it == first }
    }

    /** 경로를 훑을 표본 점: 시작·1/4·중간·3/4·끝. 누르기류(짧은 밀기 포함)는 시작·끝 둘만. */
    fun samples(x1: Int, y1: Int, x2: Int, y2: Int, longPath: Boolean): List<Pair<Int, Int>> {
        if (!longPath) return listOf(x1 to y1, x2 to y2).distinct()
        return listOf(0, 25, 50, 75, 100).map { t -> (x1 + (x2 - x1) * t / 100) to (y1 + (y2 - y1) * t / 100) }.distinct()
    }
}

object GestureTarget {
    /**
     * @param hitLabel 좌표 아래 요소의 글자(없으면 null = 요소를 못 찾음)
     * @param hitResolved 요소의 뜻을 알 수 있나(누를 수 있거나 글자가 있거나 입력칸)
     * @param hitHasElement 창 루트가 아닌 요소가 있나(밀기 판정용)
     * @param keyboardLabel 키보드 위 좌표의 대상 이름(승인 창 요약에 보이는 글 — 앱 언어)
     * @param ime 화면에 떠 있는 키보드 창들 - 좌표가 그 위면 앱 요소가 아니라 키보드 요소다(L-17)
     */
    fun view(
        swipe: Boolean, pkg: String?, hitLabel: String?, hitResolved: Boolean, hitHasElement: Boolean,
        points: List<Pair<Int, Int>>, ime: List<Box>, keyboardLabel: String,
    ): GestureTargetView {
        if (points.any { (x, y) -> ime.any { it.contains(x, y) } }) {
            // 키보드 위: 어느 글쇠인지 접근성으로 알 수 없다 -> 뜻 모름(K4가 적용된다)
            return GestureTargetView(pkg, keyboardLabel, false, true)
        }
        return GestureTargetView(pkg, hitLabel.orEmpty(), if (swipe) hitHasElement else hitResolved, false)
    }

    /** 승인 뒤 다시 읽은 대상이 승인 때와 다르면 [ErrorCode.TARGET_CHANGED]. */
    fun requireSame(before: GestureTargetView, after: GestureTargetView) {
        if (before != after) throw ToolException(ErrorCode.TARGET_CHANGED, "The element at that spot changed during approval")
    }
}
