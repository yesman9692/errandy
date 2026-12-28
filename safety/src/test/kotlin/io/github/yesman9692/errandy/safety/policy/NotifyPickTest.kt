package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.ui.policy.NotifyPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 22.2 N1~N4: 더하기는 증표 없으면 저장되지 않고 빼기는 저장된다. 막은 앱의 옛 선택은 남고, 지워진 앱은 빠진다. */
class NotifyPickTest {
    private val now = 1_000_000L
    private val store = InMemoryStore()
    private val np = NotificationPolicy(store, KnobSettings(store), BlockListStore(store), clock = { now })

    @Test fun addingNeedsProofAndRemovingDoesNot() {
        assertFalse(np.setAllowList(setOf("com.a.talk")))
        assertTrue(np.picked().isEmpty())
        assertTrue(np.setAllowList(setOf("com.a.talk", "com.b.map"), BiometricProof.issueAfterUserVerification(now)))
        assertTrue(np.setAllowList(setOf("com.a.talk")))
        assertEquals(setOf("com.a.talk"), np.picked())
        assertFalse(np.setAllowList(setOf("com.c.new")))
        assertEquals(setOf("com.a.talk"), np.picked())
    }

    @Test fun blockedPicksStayAndUninstalledOnesLeave() {
        val c = NotifyPick.change(stored = setOf("blocked.app", "gone.app", "off.app", "kept.app"), checked = setOf("kept.app", "new.app"), blocked = setOf("blocked.app"))
        assertEquals(setOf("blocked.app", "kept.app", "new.app"), c.result)
        assertEquals(setOf("new.app"), c.added)
        assertEquals(setOf("gone.app", "off.app"), c.removed)
    }
}
