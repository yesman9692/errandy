package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Does
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기획서 5.3(시안 29)의 돈 지문 창이 뜨는 길: 화면을 못 읽어도 창이 뜨고, 지문 뒤 요소가 달라졌으면 누르지 않는다. */
class MoneyWindowFlowTest {
    private val shop = "com.coupang.eats"

    private class Fake : SceneFacts {
        override val visiblePackages = listOf("com.coupang.eats"); override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? = "com.coupang.eats"
        override fun isFront(pkg: String?) = true
    }
    private class NoNotice : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    private fun press(e: Env, read: TextScene?, same: Boolean = true): Result<Unit> {
        val a = Auth(ScreenAction.TAP, "phone_tap", Fake(), shop, "결제하기", label = "결제하기", does = Does.MONEY, amount = "50,000원", to = "홍길동")
        a.names = listOf("결제하기"); a.textScene = { read }; a.pressStillSame = { same }
        return runCatching { runSuspend { authorizeWith(e.engine, a, NoNotice(), {}, TestTexts.ko) { Fake() } } }.map { }
    }
    private fun node(text: String) = TextNode(text = text, left = 0, top = 0, right = 10, bottom = 10)

    @Test fun `an unreadable screen still shows the window and marks both values as not found`() {
        for (scene in listOf(null, TextScene(emptyList(), noNodes = true))) {
            val e = Env()
            assertTrue(press(e, scene).isSuccess)
            val ask = e.presenter.lastStruct!!.money!!
            assertEquals(1, e.presenter.shown)
            assertEquals("50,000원", ask.amount); assertEquals("홍길동", ask.to)
            assertFalse(ask.amountFound); assertFalse(ask.toFound)
            assertTrue(ask.amountBoxes.isEmpty() && ask.toBoxes.isEmpty())
        }
    }

    @Test fun `values found on the screen are marked found and boxed`() {
        val e = Env()
        assertTrue(press(e, TextScene(listOf(node("홍길동"), node("50,000원 을 보낼까요?")))).isSuccess)
        val ask = e.presenter.lastStruct!!.money!!
        assertTrue(ask.amountFound); assertTrue(ask.toFound); assertTrue(ask.amountBoxes.isNotEmpty())
    }

    @Test fun `a changed element after the fingerprint is not pressed`() {
        val e = Env()
        val r = press(e, null, same = false)
        val ex = r.exceptionOrNull() as? ToolException
        assertNotNull(ex); assertEquals("target_changed", ex!!.code)
    }
}
