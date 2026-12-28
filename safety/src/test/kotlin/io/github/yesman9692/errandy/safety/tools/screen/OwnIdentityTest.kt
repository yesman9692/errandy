package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.SafetyComponents
import io.github.yesman9692.errandy.safety.policy.OwnIdentity
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1: 자기 패키지·뷰 id 앞부분은 고정 문자열이 아니라 실행 중 값이다(설계서 6.1·6.4). */
class OwnIdentityTest {
    @After fun reset() = OwnIdentity.resetForTest()

    @Test fun ownPackageFollowsRuntimeValue() {
        OwnIdentity.configure("org.example.fork", "org.example.fork")
        assertEquals("org.example.fork", SystemProtection.OWN_PACKAGE)
        assertEquals("org.example.fork", ProtectedScreens.OWN_PACKAGE)
        assertTrue(SystemProtection.isProtectedPackage("org.example.fork"))
        assertTrue(ProtectedScreens.isProtectedPackage("org.example.fork"))
        assertFalse("옛 기본 패키지는 더 이상 자기 앱이 아니다", ProtectedScreens.isProtectedPackage(OwnIdentity.DEFAULT_PACKAGE))
        assertTrue(OwnRules.isScreenId("org.example.fork:id/own_screen"))
        assertFalse(OwnRules.isScreenId("io.github.yesman9692.errandy:id/own_screen"))
        assertTrue(OwnRules.isSensitiveId("org.example.fork:id/own_sensitive_field"))
    }

    @Test fun resourcePackageCanDifferFromPackageName() {
        OwnIdentity.configure("io.github.yesman9692.errandy.debug", "io.github.yesman9692.errandy")
        assertTrue(OwnRules.isMaskedId("io.github.yesman9692.errandy:id/own_masked"))
        assertTrue(ProtectedScreens.isProtected(WindowInfo("io.github.yesman9692.errandy.debug", "X")))
    }

    @Test fun safetyComponentNamesMatchRealClasses() {
        assertEquals(SafetyComponents.ACCESSIBILITY_SERVICE, io.github.yesman9692.errandy.safety.access.AgentAccessibilityService::class.java.name)
        assertEquals(SafetyComponents.NOTIFICATION_LISTENER, io.github.yesman9692.errandy.safety.notify.PhoneNotificationListener::class.java.name)
    }
}
