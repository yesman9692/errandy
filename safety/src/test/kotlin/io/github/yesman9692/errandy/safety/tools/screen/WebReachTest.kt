package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 18절: 네이버 지도 장소 화면의 구조(2026-12-26 자료)를 가짜 글로 옮긴 것. */
class WebReachTest {
    private class N(val name: String, val top: Int, val bottom: Int, val click: Boolean = false, val web: Boolean = false, val visible: Boolean = true, val act: Boolean = false, val text: Boolean = false, val left: Int = 0, val right: Int = 1080) {
        var parent: N? = null
        val kids = ArrayList<N>()
        operator fun invoke(vararg c: N): N { c.forEach { it.parent = this; kids += it }; return this }
    }

    private fun at(root: N, y: Int, passThrough: Boolean = true, maxPassed: Int = WebReach.MAX_PASSED, x: Int? = null) = WebReach.at(
        root, { it.kids }, { it.web }, { it.visible }, { y >= it.top && y < it.bottom && (x == null || (x >= it.left && x < it.right)) }, { false }, { 0 }, { it.click || it.act }, { false }, 40, 400, passThrough, maxPassed,
    )

    private fun chosenAt(root: N, money: Boolean) = WebReach.choose(money, { at(root, 1949, false) }, { at(root, 1949) }, { it.click })
    private fun unsure(a: WebReach.At<N>) = WebReach.unsure(a, { it.click }, { it.parent })

    /** 번호 누름의 웹 확인(webAim과 같은 조립). */
    private fun press(root: N, activated: N, money: Boolean = false, area: Box = Box(45, 1896, 1035, 2003)): WebTap.Verdict {
        val others = others(root, activated, area)
        return WebTap.judge(
            true, area, Box(0, 0, 1080, 2340), Box(0, 74, 1080, 2205),
            requireClear = { _, _ -> }, sameElement = { x, y -> chosen(at(root, y, x = x)) == activated }, smallWindowAt = { _, _ -> false },
            overlappedAt = { _, _ -> !WebTap.centerClear(area, others.boxes, others.cut) },
        )
    }
    private fun others(root: N, activated: N, area: Box, maxNodes: Int = WebReach.MAX_PASSED) = WebReach.others(
        root, activated, generateSequence(activated.parent) { it.parent }.toSet(), area, Box(activated.left, activated.top, activated.right, activated.bottom), { it.kids }, { it.web }, { it.visible },
        { Box(it.left, it.top, it.right, it.bottom) }, { false }, { it.click }, { it.text }, 40, maxNodes,
    )
    private fun byIndex(root: N, activated: N, money: Boolean = false) = (press(root, activated, money) as WebTap.Verdict.Press).byIndex

    /** rc1 실기: 눈에 보이는 고정 막대 밑에 지나가야만 닿는 후기 칸이 깔려 있다. */
    private fun barOverHiddenRow(): Triple<N, N, N> {
        val bar = N("bar", 1850, 2050, click = true)
        val covered = N("covered", 1896, 2003, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(N("outer", 74, 74, visible = false)(covered), bar))
        return Triple(root, bar, covered)
    }

    @Test fun `a number press on a bar with a row under it goes by index, coordinates stay`() {
        val (root, bar, _) = barOverHiddenRow()
        assertTrue(byIndex(root, bar))
        val xy = WebReach.choose(false, { at(root, 1949, false) }, { at(root, 1949) }, { it.click }, true) { unsure(it) }
        assertEquals(bar, chosen(xy))
        assertFalse("좌표 누름을 막지 않는다", unsure(xy))
    }

    @Test fun `the row under the bar is never pressed by position`() {
        val (root, _, covered) = barOverHiddenRow()
        assertTrue(byIndex(root, covered))
    }

    /** 올리브영 실기: 고른 줄은 23 훑기에 잡히고, 위의 필터 막대는 지나가야만 닿는다. */
    @Test fun `a picked row under a bar that only passing through reaches is not pressed by position`() {
        val row = N("row", 1850, 2050, click = true)
        val filter = N("filter", 1896, 2003, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(N("app-root", 74, 74)(filter), row))
        assertEquals("23 훑기는 줄만 본다", row, chosen(chosenAt(root, money = false)))
        assertTrue(byIndex(root, row))
        assertTrue(byIndex(root, row, money = true))
    }

    @Test fun `money still counts what was passed through`() {
        val (root, bar, _) = barOverHiddenRow()
        assertTrue(unsure(chosenAt(root, money = true)))
        assertTrue(byIndex(root, bar, money = true))
    }

    @Test fun `a header button alone is pressed by position`() {
        val head = N("back", 1896, 2003, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(N("app-root", 74, 74)(N("header", 1850, 2050)(head))))
        assertFalse(byIndex(root, head))
        assertFalse(byIndex(root, head, money = true))
    }

    @Test fun `money is unsure when the picked branch has nothing to press but something else there does`() {
        val field = N("field", 1896, 2003, click = false, act = true)
        val buried = N("buried", 1896, 2003, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(N("outer", 74, 74, visible = false)(buried), field))
        val got = at(root, 1949)
        assertTrue(WebReach.unsure(got, { it.click }, { it.parent }, strict = true))
        assertFalse(WebReach.unsure(got, { it.click }, { it.parent }))
    }

    @Test fun `passing through is used when 23 finds nothing to press`() {
        val more = N("more", 1896, 2003, click = true)
        val root = page(more)
        assertEquals(null, chosen(at(root, 1949, false)))
        val got = chosenAt(root, money = false)
        assertEquals(more, chosen(got))
        assertFalse(unsure(got))
        assertFalse(byIndex(root, more))
    }

    /** rc1 실기: 높이 0인 app-root 안의 머리 단추("이전 페이지"·"페이지 닫기") 밑으로 후기 칸이 올라와 있다. 둘 다 지나가야만 닿는다. */
    @Test fun `a header button over scrolled rows - coordinates as in 23, index and money stay careful`() {
        val head = N("back", 1896, 2003, click = true)
        val under = N("review", 1896, 2003, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(
            N("app-root", 74, 74)(N("header", 1850, 2050)(head), N("list", 74, 2205)(under))))
        fun choose(money: Boolean, coordinate: Boolean) =
            WebReach.choose(money, { at(root, 1949, false) }, { at(root, 1949) }, { it.click }, coordinate) { unsure(it) }
        val xy = choose(money = false, coordinate = true)
        assertEquals("23처럼: 누를 요소를 못 정하고 자리를 누른다", null, chosen(xy))
        assertFalse(unsure(xy))
        // 번호 누름은 어느 것이 위인지 몰라 그대로 번호로(웹에서는 효과가 없을 수 있다 - note)
        assertTrue(byIndex(root, head))
        assertTrue(unsure(choose(money = true, coordinate = true)))
    }

    @Test fun `an index press on a web screen says to check, and never to press again after money`() {
        val plain = org.json.JSONObject().put("note", "a").also { ScreenOutcome.webIndex(it, false) }.getString("note")
        assertTrue(plain.startsWith("a ") && "screenshot" in plain && "x,y" in plain && "visible text" in plain)
        val cut = org.json.JSONObject().also { ScreenOutcome.webIndex(it, false, cut = true) }.getString("note")
        assertFalse("통하지 않는 좌표 누름을 권하지 않는다", "tap it with x,y" in cut || "(none)" in cut)
        val out = org.json.JSONObject().also { ScreenOutcome.webIndex(it, true, cut = true) }.getString("note")
        assertTrue("Check the result" in out && "x,y" !in out)
    }

    @Test fun `an index press whose inner button is reached only by passing goes by index`() {
        val inner = N("inner", 1896, 2003, click = true)
        val row = N("row", 1850, 2050, click = true)(N("outer", 1850, 1850, visible = false)(inner))
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(row))
        assertEquals("늘 훑던 대로는 줄", row, chosen(chosenAt(root, money = false)))
        assertEquals("지나가면 안쪽 단추", inner, chosen(at(root, 1949)))
        assertTrue("target_changed 거절이 아니라 번호로", byIndex(root, row))
        assertTrue(byIndex(root, row, money = true))
    }

    private val card = Box(39, 74, 528, 734)
    private fun screen(vararg c: N) = N("window", 0, 2340)(N("web", 74, 2205, web = true)(*c))
    private fun index(v: WebTap.Verdict) = (v as WebTap.Verdict.Press).byIndex
    private fun cardNode(vararg c: N) = N("card", 74, 734, click = true, left = 39, right = 528)(*c)

    /** rc3 실기(b1): 누를 수 없는 글 필터가 상품 칸 가운데를 덮었다. */
    @Test fun `a row under a plain text filter goes by index, money or not`() {
        val item = cardNode(N("name", 500, 560, text = true, left = 39, right = 528))
        val root = screen(N("list", 74, 2205)(item), N("bar", 372, 467)(N("오늘드림", 372, 467, text = true, left = 39, right = 292)))
        assertTrue(index(press(root, item, area = card)))
        assertTrue(index(press(root, item, money = true, area = card)))
    }

    @Test fun `a button inside the chosen row over its centre keeps the press off it`() {
        val item = cardNode(N("cart", 350, 460, click = true, left = 200, right = 380))
        assertTrue(index(press(screen(item), item, area = card)))
        val low = cardNode(N("cart", 650, 720, click = true, left = 400, right = 520))
        assertFalse("가운데에 안 걸리면 그대로", index(press(screen(low), low, area = card)))
    }

    /** M-8: 글은 좁고 단추 칸은 넓은데 누를 수 있다고 알려지지 않은 막대. */
    @Test fun `the blank part of a box that holds a text counts too`() {
        val row = N("row", 400, 600, click = true)
        val bar = N("bar", 460, 540, left = 40, right = 1040)(N("구매하기", 480, 520, text = true, left = 800, right = 1000))
        assertTrue(index(press(screen(row, bar), row, area = Box(0, 400, 1080, 600))))
    }

    /** 흔한 웹 꼴: 카드를 덮은 투명 링크와 글·그림이 형제. */
    @Test fun `a card link with its texts beside it is pressed by position unless a text is at the centre`() {
        val link = N("link", 74, 734, click = true, left = 39, right = 528)
        val name = N("name", 560, 620, text = true, left = 39, right = 528)
        val price = N("price", 640, 700, text = true, left = 39, right = 528)
        assertFalse(index(press(screen(N("li", 74, 734)(link, name, price)), link, area = card)))
        val mid = N("name", 380, 440, text = true, left = 39, right = 528)
        assertTrue(index(press(screen(N("li", 74, 734)(link, mid)), link, area = card)))
    }

    @Test fun `a described region around the row is background, but not when it can be pressed`() {
        val row = N("row", 400, 600, click = true)
        val area = Box(0, 400, 1080, 600)
        // 네이버 지도 꼴: 화면을 감싼 설명만 있는 칸
        val map = N("지도", 0, 2205, text = true)(N("tile", 1800, 1900))
        assertFalse(index(press(N("window", 0, 2340)(N("web", 74, 2205, web = true)(row), map), row, area = area)))
        val clickMap = N("지도", 0, 2205, text = true, click = true)(N("tile", 1800, 1900))
        assertTrue(index(press(N("window", 0, 2340)(N("web", 74, 2205, web = true)(row), clickMap), row, area = area)))
        val sheet = N("sheet", 0, 2205, text = true)(N("label", 450, 550, text = true))
        assertTrue("구역 안의 글은 센다", index(press(screen(row, sheet), row, area = area)))
        assertTrue("자식 없는 큰 글은 센다", index(press(screen(row, N("veil", 0, 2205, text = true)), row, area = area)))
    }

    /** L-30: 감싸는지는 고른 글의 작은 칸이 아니라 activated의 칸으로 잰다. */
    @Test fun `a small filter over the chosen title of a row is not background`() {
        val title = N("title", 380, 430, text = true, left = 60, right = 500)
        val item = cardNode(title)
        val filter = N("필터", 370, 440, text = true, left = 40, right = 520)(N("icon", 370, 440, left = 40, right = 80))
        assertTrue(index(press(screen(item, filter), item, area = Box(60, 380, 500, 430))))
    }

    @Test fun `a head button and a tab with nothing over them are pressed at the centre`() {
        val more = N("더보기", 900, 960, click = true, left = 800, right = 1000)(N("t", 910, 950, text = true, left = 820, right = 980))
        val tab = N("사이즈", 900, 960, click = true, left = 100, right = 300)
        val root = screen(N("bar", 900, 960)(tab, more))
        assertFalse(index(press(root, more, area = Box(800, 900, 1000, 960))))
        assertFalse(index(press(root, tab, area = Box(100, 900, 300, 960))))
    }

    @Test fun `a screen too big to see through goes by index`() {
        val item = cardNode(N("name", 500, 560, text = true, left = 39, right = 528))
        assertTrue(others(screen(item), item, card, maxNodes = 1).cut)
        assertFalse(WebTap.centerClear(card, emptyList(), cut = true))
    }

    @Test fun `the phone asks the passing walk whether a picked element is covered`() {
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        val aim = src.substringAfter("private fun webAim").substringBefore("private fun tapCenter")
        assertTrue("elementAt(win, x, y, strict = true" in aim && "centerClear(win, h.node, activated" in aim)
        assertTrue("c.spotCut = xy?.unsure == true && xy.cut" in aim)
        val tap = src.substringAfter("private fun tapCenter").substringBefore("private fun ")
        assertTrue("centerClear(win, h.node, activated" in tap && "WebTap.sameTarget(all.clickTarget, activated)" in tap)
    }

    private fun chosen(a: WebReach.At<N>) = PointPick.pick(a.root).path.lastOrNull { it.click }
    private fun all(a: WebReach.At<N>) = PointPick.pick(a.root).let { it.path + it.above + it.rest }

    /** 바깥 칸(app-root)은 화면 위쪽까지만, 단추는 그 아래. */
    private fun page(button: N, vararg extra: N, outerVisible: Boolean = true, web: Boolean = true) =
        N("window", 0, 2340)(N("web", 74, 2205, web = web)(N("app-root", 74, 74 + if (outerVisible) 1110 else 0, visible = outerVisible)(
            N("list", 74, 2205)(N("row", 1244, 2003)(button)), *extra)))

    @Test fun `the button outside its outer box is reached`() {
        val more = N("more", 1896, 2003, click = true)
        for (visible in listOf(true, false)) {
            val got = at(page(more, outerVisible = visible), 1949)
            assertEquals(more, chosen(got))
            assertTrue(got.passed)
        }
    }

    @Test fun `outside a WebView nothing changes`() {
        val got = at(page(N("more", 1896, 2003, click = true), web = false), 1949)
        assertEquals(null, chosen(got))
        assertFalse(got.passed)
    }

    @Test fun `a button that is not visible itself is not a candidate`() {
        assertEquals(null, chosen(at(page(N("more", 1896, 2003, click = true, visible = false)), 1949)))
        assertEquals(null, chosen(at(page(N("more", 2205, 2205, click = true)), 1949)))
    }

    @Test fun `a bar over the row still turns the press into an index press`() {
        val more = N("more", 1896, 2003, click = true)
        val bar = N("bar", 1850, 2050, click = true)
        val root = N("window", 0, 2340)(N("web", 74, 2205, web = true)(
            bar, N("app-root", 74, 74, visible = false)(N("row", 1244, 2003)(more))))
        val got = at(root, 1949)
        assertTrue(bar in all(got) && more in all(got))
        val verdict = WebTap.judge(
            true, Box(45, 1896, 1035, 2003), Box(0, 0, 1080, 2340), Box(0, 74, 1080, 2205),
            requireClear = { _, _ -> }, sameElement = { _, _ -> chosen(got) == more }, smallWindowAt = { _, _ -> false },
            overlappedAt = { _, _ -> WebTap.otherClickable(all(got), more, { it.click }, { it.parent }) },
        )
        assertTrue(verdict is WebTap.Verdict.Press && verdict.byIndex)
        assertTrue("좌표 누름은 거절할 겹침", got.passed && WebTap.otherClickable(all(got), chosen(got)!!, { it.click }, { it.parent }))
    }

    /** 고른 줄은 얕고, 겹친 막대만 [barDepth]겹 안에 있다. */
    private fun deepBar(barDepth: Int, padding: Int = 0): Pair<N, N> {
        val bar = N("bar", 1850, 2050, click = true)
        var wrapped = bar
        repeat(barDepth) { wrapped = N("w", 1850, 2050)(wrapped) }
        val pad = (0 until padding).map { N("p", 0, 0) }.toTypedArray()
        val more = N("more", 1896, 2003, click = true)
        return N("window", 0, 2340)(N("web", 74, 2205, web = true)(N("row", 1244, 2003)(more), N("holder", 74, 2205)(*pad, wrapped))) to bar
    }

    @Test fun `a bar deeper than the native limit is still seen under a WebView`() {
        val (root, bar) = deepBar(43)
        val got = at(root, 1949)
        assertTrue(bar in all(got))
        assertFalse(got.cut)
    }

    @Test fun `money coordinates stop at the old limit`() {
        val root = deepBar(1, padding = WebReach.MONEY_MAX_PASSED + 100).first
        assertFalse(at(root, 1949).cut)
        assertTrue(at(root, 1949, maxPassed = WebReach.MONEY_MAX_PASSED).cut)
    }

    @Test fun `what the limits hide is reported as cut`() {
        assertTrue(at(deepBar(70).first, 1949).cut)
        assertTrue(at(deepBar(1, padding = WebReach.MAX_PASSED + 100).first, 1949).cut)
    }

    @Test fun `walking past invisible boxes is limited`() {
        val p = WebReach.Passing()
        repeat(WebReach.MAX_PASSED) { assertTrue(p.enter(false, true)) }
        assertFalse(p.enter(false, true))
        assertTrue(p.enter(true, true))
        assertFalse(WebReach.Passing().enter(false, false))
    }

    @Test fun `web nodes without area get no number`() {
        assertFalse(WebReach.shown(visible = true, inWeb = true, hasArea = false))
        assertTrue(WebReach.shown(visible = true, inWeb = true, hasArea = true))
        assertTrue(WebReach.shown(visible = true, inWeb = false, hasArea = false))
        assertFalse(WebReach.shown(visible = false, inWeb = true, hasArea = true))
    }
}
