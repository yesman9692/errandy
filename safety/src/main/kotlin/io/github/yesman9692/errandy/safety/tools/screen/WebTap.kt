package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 16.1·24: 번호·글의 짧은 누름은 ACTION_CLICK 대신 자리를 한 번 누른다(앱이 ACTION_CLICK을 받았다고 답하고 무시한다). 여기는 판정만 둔다(화면 글·앱 이름·낱말은 보지 않는다).
 */
object WebTap {
    const val WEBVIEW = "android.webkit.WebView"
    const val VIA_POSITION = "position"
    const val VIA_INDEX = "index"

    /** 요소 자신부터 맨 위까지 올라가며 처음 만나는 WebView. 없거나 부모 사슬이 끊기면 null(지금처럼 누른다). */
    fun <T> webViewOf(node: T, parent: (T) -> T?, className: (T) -> String?): T? =
        generateSequence(node) { parent(it) }.take(64).firstOrNull { className(it) == WEBVIEW }

    /** 요소·앱 창·웹 화면이 겹치는 부분. 없으면 null. */
    fun area(element: Box, window: Box, web: Box): Box? {
        val l = maxOf(element.left, window.left, web.left)
        val t = maxOf(element.top, window.top, web.top)
        val r = minOf(element.right, window.right, web.right)
        val b = minOf(element.bottom, window.bottom, web.bottom)
        return if (l < r && t < b) Box(l, t, r, b) else null
    }

    /** [area]의 가운데. */
    fun point(element: Box, window: Box, web: Box): Pair<Int, Int>? = area(element, window, web)?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 }

    /**
     * 19절: 번호·글 누름은 [area]의 가운데가 깨끗할 때만 자리로 한다 - 남의 칸([others])에 걸리거나 다 못 봤으면([cut]) 번호로 누른다.
     * 다른 점은 찾지 않는다(덮은 단추의 빈 곳일 수 있다, M-8).
     */
    fun centerClear(area: Box, others: List<Box>, cut: Boolean): Boolean =
        !cut && others.none { it.contains((area.left + area.right) / 2, (area.top + area.bottom) / 2) }

    /** 그 점의 누를 수 있는 요소가 누를 요소와 같아야 한다. 누를 수 있는 요소가 없을 때만 조상 사슬([chainAllows])로 본다. */
    fun <T> sameTarget(clickTarget: T?, activated: T, chainAllows: () -> Boolean): Boolean =
        if (clickTarget != null) clickTarget == activated else chainAllows()

    /**
     * M-5: 그 점에 [activated]의 조상도 자손도 아닌 누를 수 있는 요소가 겹쳐 있나. 웹은 어느 쪽이 위에 그려졌는지
     * 알 수 없어(고정 막대) 추측하지 않고 번호로 누른다. 부모를 못 읽어 관계를 모르면 남남으로 본다(자리를 누르지 않는 쪽).
     */
    fun <T> otherClickable(atPoint: List<T>, activated: T, clickable: (T) -> Boolean, parent: (T) -> T?): Boolean {
        fun inside(n: T, outer: T) = generateSequence(parent(n)) { parent(it) }.take(64).any { it == outer }
        return atPoint.any { clickable(it) && it != activated && !inside(it, activated) && !inside(activated, it) }
    }

    sealed class Verdict {
        object OffScreen : Verdict()
        object OtherElement : Verdict()
        /** [byIndex]: Errandy 작은 창이 그 점을 덮었거나 그 요소만 있는 점이 없다 - 번호(ACTION_CLICK)로 한 번 누른다. */
        data class Press(val x: Int, val y: Int, val byIndex: Boolean) : Verdict()
    }

    /**
     * 승인 전과 누르기 직전에 같이 쓰는 판정. [requireClear]는 다른 창·위젯·키보드·정지면 던진다(작은 창은 보지 않는다).
     */
    fun judge(
        visible: Boolean, element: Box, window: Box, web: Box,
        requireClear: (Int, Int) -> Unit, sameElement: (Int, Int) -> Boolean, smallWindowAt: (Int, Int) -> Boolean,
        overlappedAt: (Int, Int) -> Boolean = { _, _ -> false },
    ): Verdict {
        val (x, y) = (if (visible) point(element, window, web) else null) ?: return Verdict.OffScreen
        requireClear(x, y)
        if (overlappedAt(x, y)) return Verdict.Press(x, y, true)
        if (!sameElement(x, y)) return Verdict.OtherElement
        return Verdict.Press(x, y, smallWindowAt(x, y))
    }

    /**
     * 24절: 웹이 아닌 화면. 지금까지 번호로 되던 것을 막지 않는다 - 자리로 누를 수 있다고 확인된 때만 [Verdict.Press](자리),
     * 그 밖은 모두(맨 위가 아님·한도·작은 창·화면 밖·다른 요소·[refused]인 거절) null = 지금처럼 번호로.
     */
    fun plainAim(judge: () -> Verdict, refused: (Exception) -> Boolean): Verdict.Press? {
        val v = try { judge() } catch (e: Exception) { if (refused(e)) return null; throw e }
        return when (v) {
            is Verdict.Press -> v.takeUnless { it.byIndex }
            Verdict.OffScreen, Verdict.OtherElement -> null
        }
    }

    /** 24절: 그 점에서 맨 위에 있어 눌림을 받을 것이 고른 요소인가. 그 밑에 깔린 칸은 보지 않는다. 다 못 봤거나([cut]) 모르면([unsure]) 아니다. */
    fun <T> onTop(unsure: Boolean, cut: Boolean, clickTarget: T?, activated: T, chainAllows: () -> Boolean): Boolean =
        !unsure && !cut && sameTarget(clickTarget, activated, chainAllows)

    /** L-46: 누르기 바로 앞에 다시 읽은 요소가 그대로인가. [fresh]는 다시 읽기 성공+보임, [aimed]는 자리를 정할 때의 칸. */
    fun unmoved(fresh: Boolean, aimed: Box, now: Box, x: Int, y: Int): Boolean = fresh && now == aimed && now.contains(x, y)

    /** 누름은 한 번만 간다: 자리를 정했으면 [press] 하나, 아니면 번호([click])이고 앱이 안 받았다고 답할 때만 [fallback]. */
    fun send(aim: Verdict.Press?, click: () -> Boolean, stroke: (Int, Int) -> Boolean, fallback: () -> Boolean): Boolean =
        if (aim != null) press(aim, click, stroke) else click() || fallback()

    /** 두 방식 중 하나만, 한 번만. 답이 false여도 다른 방식으로 다시 누르지 않는다. */
    fun press(v: Verdict.Press, click: () -> Boolean, stroke: (Int, Int) -> Boolean): Boolean =
        if (v.byIndex) click() else stroke(v.x, v.y)
}
