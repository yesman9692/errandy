package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Test

/** 화면을 잠깐 못 읽는 것은 거절하되 locked라고 말하지 않는다. */
class UnreadableNotLockedTest {
    private fun send(confirmedUnlocked: Boolean): Pair<String, String> {
        val e = Env()
        val tool = e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        e.engine.probe = object : ScreenProbe {
            override fun windows(): List<WindowInfo> = throw ScreenUnavailable()
            override fun isLockedOrOff() = true
            override fun unreadableButUnlocked() = confirmedUnlocked
            override fun foregroundPackage(): String? = null
        }
        val r = e.send("phone_tap")
        assertEquals("눌리지 않는다", 0, tool.ran)
        return r.optString("error") to r.optString("detail")
    }

    @Test fun `unknown lock state stays locked`() = assertEquals(ErrorCodes.LOCKED, send(false).first)

    @Test fun `an unlocked phone is told the screen could not be read`() =
        assertEquals(ErrorCodes.DENIED_BY_POLICY to "reason=screen_unavailable", send(true))
}
