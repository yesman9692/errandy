package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.HandoffReasons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SA-FR-123: 카드에 먼저 보일 까닭. */
class StartApprovalHandoffWhyTest {
    @Test fun refusalOverridesClaudeReasonOnlyForRefusableReasons() {
        for (r in listOf(HandoffReasons.FINAL_STEP, HandoffReasons.OTHER, HandoffReasons.BLOCKED_APP, HandoffReasons.PROTECTED_SCREEN))
            assertEquals(HandoffWhy.OTHER, HandoffWhy.of(r, HandoffWhy.OTHER))
        for (r in listOf(HandoffReasons.AUTH, HandoffReasons.LOGIN, HandoffReasons.LOCKED, HandoffReasons.CONFIRM))
            assertNull(r, HandoffWhy.of(r, HandoffWhy.MONEY_BY_USER))
    }

    @Test fun withoutRefusalTheReasonDecides() {
        assertEquals(HandoffWhy.MONEY_BY_USER, HandoffWhy.of(HandoffReasons.FINAL_STEP, null))
        assertEquals(HandoffWhy.PROTECTED, HandoffWhy.of(HandoffReasons.PROTECTED_SCREEN, null))
        assertEquals(HandoffWhy.BLOCKED, HandoffWhy.of(HandoffReasons.BLOCKED_APP, null))
        assertEquals(HandoffWhy.OTHER, HandoffWhy.of(HandoffReasons.OTHER, null))
    }
}
