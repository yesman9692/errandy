package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Does
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 기획서 9.4 ②: 승인 창이 닫힌 뒤 대상 앱이 초점을 못 받아도(분할 화면) 막지 않는다. 같은 길(authorizeWith)로 세 경우를 본다. */
class FrontReturnTest {
    private val shop = "com.coupang.eats"
    private val talk = "com.kakao.talk"
    private val own = ProtectedScreens.OWN_PACKAGE

    private class Fake(override val visiblePackages: List<String>, private val front: Boolean) : SceneFacts {
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
        override fun isFront(pkg: String?): Boolean = front
    }
    private class NoNotice : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    /** 승인이 필요한 누름(`does=send`, 계획 없음)을 처음 장면과 승인 뒤 장면으로 돌린다. 던진 오류를 돌려준다. */
    private fun run(before: List<String>, after: Fake): ToolException? {
        val e = Env()
        e.probe.wins = before.map { WindowInfo(it) }
        val first = Fake(before, true)
        return try {
            runSuspend { authorizeWith(e.engine, Auth(ScreenAction.TAP, "phone_tap", first, talk, "보내기", label = "보내기", does = Does.SEND, to = "엄마"), NoNotice(), {}, TestTexts.ko) { after } }
            assertEquals("승인 창이 한 번 떴다", 1, e.presenter.shown)
            null
        } catch (x: ToolException) { x }
    }

    @Test fun `split screen with focus on the other pane goes on`() = assertNull(run(listOf(talk, shop), Fake(listOf(talk, shop), false))?.code)
    @Test fun `target window gone is target_changed`() = assertEquals("target_changed", run(listOf(talk, shop), Fake(listOf(shop), false))?.code)
    @Test fun `approval window still up is target_changed`() = assertEquals("target_changed", run(listOf(talk, shop), Fake(listOf(talk, shop, own), false))?.code)
    @Test fun `target in front goes on at once`() = assertNull(run(listOf(talk, shop), Fake(listOf(talk, shop), true))?.code)
}
