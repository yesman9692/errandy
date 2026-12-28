package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.21 A: 폰비서 자기 화면 단위 허용(5.18.1) - 순수 규칙과 정책 쪽 이중 방어 */
class Rev7OwnScreenTest {
    private val own = "io.github.yesman9692.errandy"

    private class P(var wins: List<WindowInfo>) : ScreenProbe {
        override fun windows(): List<WindowInfo> = wins
        override fun isLockedOrOff() = false
        override fun foregroundPackage(): String? = null
    }

    @Test fun markerOrParentAllowsButFlagOverrides() {
        assertTrue(OwnRules.allowed(flagActive = false, hasMarker = true, parentAllowed = false))
        assertTrue(OwnRules.allowed(flagActive = false, hasMarker = false, parentAllowed = true))
        assertFalse("표식도 부모도 없으면 보호", OwnRules.allowed(flagActive = false, hasMarker = false, parentAllowed = false))
        assertFalse("깃발이 서 있으면 표식이 있어도 보호", OwnRules.allowed(flagActive = true, hasMarker = true, parentAllowed = true))
    }

    @Test fun markerIdsAreExact() {
        assertTrue(OwnRules.isSensitiveId("io.github.yesman9692.errandy:id/own_sensitive"))
        assertTrue(OwnRules.isSensitiveId("io.github.yesman9692.errandy:id/own_sensitive_field"))
        assertFalse(OwnRules.isSensitiveId("com.other:id/own_sensitive"))
        assertTrue(OwnRules.isMaskedId("io.github.yesman9692.errandy:id/own_masked"))
        assertFalse(OwnRules.isMaskedId("io.github.yesman9692.errandy:id/own_masked2"))
        assertTrue(OwnRules.isScreenId("io.github.yesman9692.errandy:id/own_screen"))
        assertFalse(OwnRules.isScreenId(null))
    }

    @Test fun protectedScreensOnlyOwnAllowedWindowIsOpened() {
        assertTrue(ProtectedScreens.isProtected(WindowInfo(own)))
        assertFalse(ProtectedScreens.isProtected(WindowInfo(own, null, ownAllowed = true)))
        // 다른 보호 앱은 allowed 값이 있어도 그대로 보호
        assertTrue(ProtectedScreens.isProtected(WindowInfo("com.android.permissioncontroller", null, ownAllowed = true)))
        // 자기 패키지는 목록에 그대로 남는다
        assertTrue(ProtectedScreens.isProtectedPackage(own))
    }

    @Test fun engineTapOnOwnScreenOnlyWhenAllWindowsAllowed() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, own, "누르기"))
        e.engine.probe = P(listOf(WindowInfo(own, null, ownAllowed = true)))
        assertTrue(e.send("phone_tap").getBoolean("ok"))
        val e2 = Env()
        e2.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, own, "누르기"))
        e2.engine.probe = P(listOf(WindowInfo(own, null, ownAllowed = false)))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e2.send("phone_tap").optString("error"))
        // 허용 화면과 허용되지 않은 자기 앱 창(승인 창 등)이 함께 보이면 거부
        val e3 = Env()
        e3.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, own, "누르기"))
        e3.engine.probe = P(listOf(WindowInfo(own, null, ownAllowed = true), WindowInfo(own, "ApprovalActivity", ownAllowed = false)))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e3.send("phone_tap").optString("error"))
    }

    @Test fun otherAppTargetsUnchanged() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "누르기"))
        e.engine.probe = P(listOf(WindowInfo("com.kakao.talk")))
        assertTrue(e.send("phone_tap").getBoolean("ok"))
    }

    @Test fun errorDetailIsCleaned() {
        assertEquals("가나 다", io.github.yesman9692.errandy.safety.tools.ErrorDetail.clean("가나\n다"))
        assertTrue(io.github.yesman9692.errandy.safety.tools.ErrorDetail.clean("x".repeat(500))!!.length <= io.github.yesman9692.errandy.safety.tools.ErrorDetail.MAX + 1)
    }
}
