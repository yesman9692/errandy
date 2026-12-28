package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.Does
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 27절 B·D (2026-12-26 허용): 웹의 겹친 자리는 `does=none`이고 승인 창이 안 뜨는 누름만 이름으로 누른다. 나머지는 지금 판정. */
class WebPressByNameTest {
    private fun web(label: String?, names: List<String> = listOf("상품"), webNames: List<String> = listOf("상품", "할인율순"), unsure: Boolean = true, cut: Boolean = false) =
        SpotCheck.web(label, names, emptyList(), webNames, unsure, cut)

    @Test fun onlyNoneWithoutAWindowIsLoosened() { // S4: 엄격한 쪽은 그대로
        for (does in Does.entries + null) for (field in listOf(false, true)) for (swipe in listOf(false, true))
            for (asksNothing in listOf(false, true)) for (own in listOf(false, true))
                assertEquals("$does $field $swipe $asksNothing $own",
                    does == Does.NONE && !field && !swipe && asksNothing && !own, SpotCheck.loosens(field, swipe, does, asksNothing, own))
    }

    @Test fun aNameAtThePointPassesEvenWhenSomethingElseSeemsOnTop() { // S3
        assertEquals(SpotCheck.Web.Pass("할인율순"), web("할인율순"))
        assertEquals(SpotCheck.Web.Pass(null), web("상품"))
    }

    @Test fun aNameThatIsNotAtThePointIsStillRefused() {
        assertTrue(web("낮은 가격순") is SpotCheck.Web.Refused)
        assertTrue(web(null) is SpotCheck.Web.Refused)
        assertEquals(SpotCheck.Web.Blocked, web("낮은 가격순", cut = true))
        assertEquals(SpotCheck.Web.Pass("할인율순"), web("할인율순", cut = true)) // S5
    }

    @Test fun noneKeepsTheOldRule() { // S5
        assertEquals(SpotCheck.Web.Blocked, web(SpotCheck.NONE))
        assertEquals(SpotCheck.Web.Pass(null), web(SpotCheck.NONE, names = emptyList(), unsure = false))
        assertTrue(web(SpotCheck.NONE, unsure = false) is SpotCheck.Web.Refused)
    }

    @Test fun onlyElementsUnderAWebViewAreCollected() {
        fun c(n: String, vararg kids: PointPick.Cand<String>) = PointPick.Cand(n, kids.toList(), actionable = false, hasText = true)
        val tree = c("root", c("nativeBar"), c("web", c("item", c("text"))))
        assertEquals(listOf("item", "text"), PointPick.underWeb(tree) { it == "web" })
        assertNull(PointPick.underWeb(c("root", c("nativeBar"))) { it == "web" })
    }

    private class Node(val name: String, val cls: String, val parent: Node? = null)

    @Test fun aBarTheAppDrewOverTheWebKeepsTheStrictRule() { // L-54
        val root = Node("root", "android.widget.FrameLayout")
        val web = Node("web", WebTap.WEBVIEW, root)
        val hidden = Node("할인율순", "android.widget.TextView", web)
        val bar = Node("구매하기", "android.widget.Button", root)
        fun cand(n: Node, vararg kids: PointPick.Cand<Node>) = PointPick.Cand(n, kids.toList(), actionable = n.name != "root" && n.name != "web", hasText = true)
        // 막대가 위에 그려졌다(kids는 위의 것이 먼저)
        val picked = PointPick.pick(cand(root, cand(bar), cand(web, cand(hidden)))).path.last()
        assertEquals(bar, picked)
        fun gate(p: Node?) = SpotCheck.webIfPicked(true, p, { it.parent }, { it.cls }) { listOf("할인율순") }
        assertNull(gate(picked))
        assertEquals(SpotCheck.Web.Refused::class, SpotCheck.web("할인율순", listOf("구매하기"), emptyList(), gate(picked).orEmpty(), unsure = false, cut = false)::class)
        assertEquals(listOf("할인율순"), gate(hidden))
        assertNull(SpotCheck.webIfPicked(false, hidden, { it.parent }, { it.cls }) { listOf("x") })
        assertNull(gate(null))
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        assertTrue("SpotCheck.webIfPicked(loose && !swipe, hits.first()?.node," in src)
        assertEquals("webAt은 이 조건 뒤에서만 부른다", 1, Regex("NodeReader[.]webAt[(]").findAll(src).count())
    }

    @Test fun thePreApprovalCheckIsSkippedOnlyForAPressThatAsksNothing() { // L-58
        for (long in listOf(false, true)) for (does in Does.entries + null) for (asksNothing in listOf(false, true)) for (web in listOf(false, true))
            assertEquals("$long $does $asksNothing $web", !long && does == Does.NONE && asksNothing && web, SpotCheck.oneRead(long, does, asksNothing, web))
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText()
        assertTrue("val oneRead = SpotCheck.oneRead(long, d.does, c.policy.plainPressAsksNothing(h.pkg), webViewOf(h.node) != null)" in src)
        assertTrue("if (!long && !oneRead && !systemWindowOver(c, h)) webAim(c, h, activated, d)" in src)
    }

    @Test fun pressByXyMessageFitsAndSaysWhere() { // S11
        val m = SpotCheck.pressByXy(9999, 9999)
        assertTrue("${m.length}", m.length <= 300)
        assertTrue("x=9999, y=9999" in m)
    }
}
