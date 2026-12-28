package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.ToolException
import io.github.yesman9692.errandy.safety.tools.screen.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 27.4(S8·S10): 누르기를 보내지 않고 끝난 명령은 센 것(횟수·금액)을 되돌리고, 보냈을 수 있으면 되돌리지 않는다. */
class RefundTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"

    private val full = PlanSpec(
        apps = listOf(eats, talk), payPkg = eats, payMax = krw(30_000), payCount = 1, payTo = "가게",
        moneyPkg = talk, moneyMax = krw(30_000), moneyCount = 1, moneyTo = "엄마",
        send = listOf(SendLine(talk, "엄마", 1)), postPkg = talk, postCount = 1, deletePkg = talk, deleteCount = 1,
        installPkg = eats, installCount = 1, call = listOf(SendLine(talk, "엄마", 1)),
    )

    private class Case(val kind: OutKind, val pkg: String, val to: String? = null, val amount: Long? = null)

    private val cases = listOf(
        Case(OutKind.PAY, eats, "가게", 9_000), Case(OutKind.MONEY, talk, "엄마", 9_000), Case(OutKind.SEND, talk, "엄마"),
        Case(OutKind.POST, talk), Case(OutKind.DELETE, talk), Case(OutKind.INSTALL, eats), Case(OutKind.CALL, talk, "엄마"),
    )

    private fun env(k36: String = "errandy_in_plan"): Pair<Env, PlanGrant> {
        val e = Env()
        e.knobs.setVerified(Knob.K36, k36)
        val g = PlanGrant(full, "c1", e.now)
        e.engine.issuePlan(g)
        return e to g
    }

    private fun Env.run(c: Case, onRun: Env.() -> Unit) {
        add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, c.pkg, "단추", kind = c.kind, value = krw(c.amount), recipient = c.to, onRun = { onRun() }))
        send("phone_tap", ch = "c1")
    }

    private fun PlanGrant.state(now: Long) = remainingJson(now).toString()
    private fun refuse(): Nothing = throw ToolException(ErrorCode.TARGET_CHANGED, "moved")

    @Test fun refusedBeforeThePressGivesBackCountAndAmountForEveryKind() {
        for (k36 in listOf("errandy_in_plan", "errandy")) for (c in cases) { // errandy: 돈은 창을 거친 개별 승인으로 센다
            val (e, g) = env(k36)
            val before = g.state(e.now)
            var during = ""
            e.run(c) { during = g.state(now); refuse() }
            assertTrue("$k36 ${c.kind} 누르기 전에 세어져 있다", during != before)
            assertEquals("$k36 ${c.kind}", before, g.state(e.now))
            assertEquals("not_pressed", e.engine.lastOutJson("c1")!!.getString("result"))
        }
    }

    @Test fun onceThePressIsSentNothingComesBack() {
        for (c in cases) {
            val (e, g) = env()
            val before = g.state(e.now)
            e.run(c) { engine.notePressing(); refuse() }
            assertTrue("${c.kind}", g.state(e.now) != before)
        }
    }

    @Test fun sentWithUnknownOutcomeIsNotGivenBack() { // S10: changed:null인 성공
        val (e, g) = env()
        val before = g.state(e.now)
        e.run(cases[2]) { engine.notePressing(); engine.notePressed() }
        assertTrue(g.state(e.now) != before)
    }

    @Test fun replacedPlanIsLeftAlone() {
        val (e, g) = env()
        val next = PlanGrant(full, "c1", e.now)
        val fresh = next.state(e.now)
        e.run(cases[2]) { engine.issuePlan(next); refuse() }
        assertEquals(fresh, next.state(e.now))
        assertTrue(g.state(e.now) != fresh)
    }

    /** S9: 누르기를 보내는 모든 길이 보내기 바로 앞에서 notePressing()을 부른다. 하나라도 빠지면 보낸 것을 되돌리게 된다. */
    @Test fun everySendPathMarksThePressFirst() {
        val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val screen = File(root, "tools/screen/ScreenTools.kt").readLines()
        val sends = listOf("svc.dispatchStroke(", "performEditorAction(", "ic.commitText(", "ACTION_SET_TEXT, bundle", "ACTION_IME_ENTER.id", "ACTION_LONG_CLICK else")
        val found = screen.indices.filter { i -> sends.any { it in screen[i] } && !screen[i].trimStart().startsWith("//") }
        assertEquals("보내는 자리의 수가 바뀌었다. 새 자리도 notePressing()을 부르는지 보고 이 수를 고친다", 7, found.size)
        for (i in found) assertTrue("${i + 1}: ${screen[i].trim()}", (maxOf(0, i - 6)..i).any { "notePressing()" in screen[it] })
        val flow = File(root, "direct/DirectFlow.kt").readText()
        assertTrue(flow.indexOf("policy.notePressing()") in 0 until flow.indexOf("block().also"))
    }
}
