package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.screen.WebTap.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 16.1 C1~C5: 웹 화면의 자리 누름 판정. */
class WebTapTest {
    private class N(val cls: String, val parent: N? = null)

    private val window = Box(0, 0, 1000, 2000)
    private val web = Box(0, 100, 1000, 1900)
    private val button = Box(100, 500, 300, 600)

    private fun judge(element: Box = button, visible: Boolean = true, same: Boolean = true, small: Boolean = false, clear: (Int, Int) -> Unit = { _, _ -> }) =
        WebTap.judge(visible, element, window, web, clear, { _, _ -> same }, { _, _ -> small })

    private class Presses(private val answer: Boolean = true) {
        var clicks = 0
        val strokes = ArrayList<Pair<Int, Int>>()
        fun run(v: Verdict) = WebTap.press(v as Verdict.Press, { clicks++; answer }, { x, y -> strokes += x to y; answer })
    }

    private fun webViewOf(n: N) = WebTap.webViewOf(n, { it.parent }, { it.cls })

    @Test fun `C1 조상에 WebView가 있을 때만 웹 화면이다`() {
        val view = N(WebTap.WEBVIEW, N("android.widget.FrameLayout"))
        assertTrue(webViewOf(N("android.widget.Button", N("android.view.View", view))) === view)
        assertNull(webViewOf(N("android.widget.Button", N("android.widget.FrameLayout"))))
        assertNull("이름이 비슷한 것은 아니다", webViewOf(N("android.widget.Button", N("com.x.MyWebView"))))
        assertNull("사슬이 끊기면 웹 화면이 아니다", webViewOf(N("android.widget.Button")))
    }

    @Test fun `C1 자리 누름 한 번, ACTION_CLICK 0번`() {
        val p = Presses()
        assertTrue(p.run(judge()))
        assertEquals(listOf(200 to 550), p.strokes)
        assertEquals(0, p.clicks)
    }

    @Test fun `C2 다른 요소, 큰 줄의 다른 단추, 화면 밖은 거절`() {
        assertEquals(Verdict.OtherElement, judge(same = false))
        // 큰 줄을 누르려는데 가운데에 다른 안쪽 단추가 있다: 조상 사슬이 맞아도 거절
        assertEquals(false, WebTap.sameTarget<String>("inner", "row") { true })
        assertEquals(true, WebTap.sameTarget<String>("row", "row") { false })
        assertEquals(true, WebTap.sameTarget<String>(null, "row") { true })
        assertEquals(false, WebTap.sameTarget<String>(null, "row") { false })
        assertEquals(Verdict.OffScreen, judge(element = Box(100, 1950, 300, 2050)))
        assertEquals(Verdict.OffScreen, judge(element = Box(1100, 500, 1300, 600)))
        assertEquals(Verdict.OffScreen, judge(visible = false))
    }

    @Test fun `C3 요소가 옮겨지면 새 자리, 걸쳐 있으면 겹친 부분의 가운데`() {
        assertEquals(Verdict.Press(200, 950, false), judge(element = Box(100, 900, 300, 1000)))
        assertEquals(Verdict.Press(200, 1875, false), judge(element = Box(100, 1850, 300, 1950)))
    }

    @Test fun `C4 답이 false여도 다시 누르지 않는다`() {
        val p = Presses(answer = false)
        assertEquals(false, p.run(judge()))
        assertEquals(1, p.strokes.size)
        assertEquals(0, p.clicks)
    }

    @Test fun `C5 작은 창이 덮으면 ACTION_CLICK 한 번, 자리 누름 0번`() {
        for (answer in listOf(true, false)) {
            val p = Presses(answer)
            assertEquals(answer, p.run(judge(small = true)))
            assertEquals(1, p.clicks)
            assertEquals(0, p.strokes.size)
        }
    }

    @Test fun `C5 키보드나 다른 창이 덮으면 작은 창이 있어도 거절`() {
        val e = runCatching { judge(small = true, clear = { _, _ -> throw IllegalStateException("other_window") }) }.exceptionOrNull()
        assertEquals("other_window", e?.message)
    }

    @Test fun `L-17 submit과 줄바꿈은 아무것도 넣거나 누르기 전에 돌려보낸다, L-19 시스템 창이 덮으면 승인 전 확인을 미룬다`() {
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        val type = src.substring(src.indexOf("class TypeTool"))
        val refuse = type.indexOf("submit && hasLineBreak(text)")
        assertTrue(refuse > 0 && refuse < type.indexOf("guardedStroke(") && refuse < type.indexOf("viaIme("))
        assertTrue(src.contains("!systemWindowOver(c, h)) webAim(c, h, activated, d)"))
    }

    /** 문서 앞쪽의 고정 머리 막대(단추)와 뒤쪽의 줄이 겹친 모양. drawingOrder가 같으면 문서 뒤쪽(줄)이 골라진다. */
    private val root = N("root")
    private val bar = N("bar", root)
    private val row = N("row", root)
    private fun pickAt(): PointPick.Pick<N> = PointPick.pick(PointPick.Cand(root, PointPick.topFirst(listOf(bar, row)) { 0 }.map { PointPick.Cand(it, emptyList(), true, true) }, false, false))

    private fun tapByIndex(selected: N, answer: Boolean = true): Presses {
        val hit = pickAt()
        val atPoint = hit.path + hit.above + hit.rest
        val v = WebTap.judge(true, button, window, web, { _, _ -> }, { _, _ -> WebTap.sameTarget(hit.path.last(), selected) { false } }, { _, _ -> false },
            { _, _ -> WebTap.otherClickable(atPoint, selected, { it === bar || it === row }, { it.parent }) })
        return Presses(answer).also { it.run(v) }
    }

    @Test fun `M-5 막대에 덮인 줄도, 눈에 보이는 막대 단추도 번호로 한 번 누른다`() {
        assertTrue("골라지는 것은 뒤쪽의 줄", pickAt().path.last() === row)
        for (selected in listOf(row, bar)) for (answer in listOf(true, false)) {
            val p = tapByIndex(selected, answer)
            assertEquals(1, p.clicks)
            assertEquals("번호 누름이 실패해도 자리 누름은 없다", 0, p.strokes.size)
        }
    }

    @Test fun `M-5 조상과 자손은 겹친 것으로 치지 않는다`() {
        val inner = N("inner", row)
        val text = N("text", inner)
        val all = listOf(root, row, inner, text)
        assertEquals(false, WebTap.otherClickable(all, inner, { true }, { it.parent }))
        assertEquals(false, WebTap.otherClickable(listOf(row, bar), row, { it === row }, { it.parent })) // 누를 수 없는 것이 겹친 것
        assertEquals(true, WebTap.otherClickable(all + bar, inner, { true }, { it.parent }))
    }

    /** ACTION_CLICK에 true를 주고 아무것도 하지 않는 앱. */
    private class Deaf {
        var clicks = 0; var strokes = 0; var fallbacks = 0
        fun send(aim: Verdict.Press?, click: Boolean = true, stroke: Boolean = true) =
            WebTap.send(aim, { clicks++; click }, { _, _ -> strokes++; stroke }, { fallbacks++; true })
    }

    private val refused: (Exception) -> Boolean = { it is IllegalStateException }
    private fun plain(element: Box = button, visible: Boolean = true, same: Boolean = true, small: Boolean = false, covered: Boolean = false, clear: (Int, Int) -> Unit = { _, _ -> }) =
        WebTap.plainAim({ WebTap.judge(visible, element, window, window, clear, { _, _ -> same }, { _, _ -> small }, { _, _ -> covered }) }, refused)

    @Test fun `24 ACTION_CLICK을 무시하는 단추는 자리로 한 번만`() {
        val app = Deaf()
        assertTrue(app.send(plain() as Verdict.Press))
        assertEquals(listOf(0, 1, 0), listOf(app.clicks, app.strokes, app.fallbacks))
        val failed = Deaf()
        assertEquals(false, failed.send(plain() as Verdict.Press, stroke = false))
        assertEquals("자리 누름이 실패해도 번호로 이어 누르지 않는다", listOf(0, 1, 0), listOf(failed.clicks, failed.strokes, failed.fallbacks))
    }

    @Test fun `24 겹침, 화면 밖, 작은 창, 거절은 지금처럼 번호로 한 번`() {
        assertNull(plain(covered = true))
        assertNull(plain(covered = true, same = false))
        assertNull(plain(element = Box(1100, 500, 1300, 600)))
        assertNull(plain(visible = false))
        assertNull(plain(small = true))
        assertNull(plain(clear = { _, _ -> throw IllegalStateException("keyboard") }))
        val app = Deaf()
        assertTrue(app.send(null))
        assertEquals(listOf(1, 0, 0), listOf(app.clicks, app.strokes, app.fallbacks))
        val off = Deaf()
        off.send(null, click = false)
        assertEquals("앱이 안 받았다고 답하면 지금처럼 자리 확인 길", listOf(1, 0, 1), listOf(off.clicks, off.strokes, off.fallbacks))
    }

    @Test fun `24 다른 요소가 그 자리에 있어도 거절하지 않고 번호로, 정지는 그대로 던진다`() {
        assertNull(plain(same = false))
        val e = runCatching { plain(clear = { _, _ -> throw RuntimeException("stopped") }) }.exceptionOrNull()
        assertEquals("stopped", e?.message)
    }

    @Test fun `L-46 누르기 바로 앞에 요소가 옮겨졌거나 없어지면 그대로가 아니다`() {
        val aimed = Box(100, 500, 300, 600)
        assertTrue(WebTap.unmoved(true, aimed, aimed, 200, 550))
        assertEquals(false, WebTap.unmoved(false, aimed, aimed, 200, 550))
        assertEquals(false, WebTap.unmoved(true, aimed, Box(100, 560, 300, 660), 200, 550))
        assertEquals(false, WebTap.unmoved(true, aimed, Box(100, 501, 300, 601), 200, 550))
    }

    @Test fun `24 일반 화면의 번호 누름 안내`() {
        fun note(outbound: Boolean, changed: Boolean) = org.json.JSONObject().apply { if (changed) put("changed", true) }.also { ScreenOutcome.plainIndex(it, outbound) }.optString("note")
        assertEquals(ScreenOutcome.INDEX_OUT_NOTE, note(true, true))
        assertEquals(ScreenOutcome.INDEX_NOTE, note(false, false))
        assertEquals("", note(false, true))
    }

    @Test fun `누름 도구는 승인 전과 누르기 직전에 같은 판정을 쓴다`() {
        // 화면 도구는 실제 서비스가 있어야 돈다: 순서만 글자로 본다
        val tap = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        val first = tap.indexOf("webAim(c, h, activated, d)") // ① 승인 전
        val auth = tap.indexOf("c.authorize(auth)", first)
        val second = tap.indexOf("webAim(c, h, activated, d)", auth)
        assertTrue(first > 0 && auth > first && second > auth && tap.indexOf("c.policy.notePressing()", second) > second)
    }
}
