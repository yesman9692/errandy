package io.github.yesman9692.errandy.safety.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기획 10.4 2번: 앱을 지우면 허용도 지운다. 줄이기만 한다. */
class UninstallForgetTest {
    private val store = InMemoryStore()
    private val list = BlockListStore(store).also {
        store.putString("al.confirmed", "1")
        store.putStringSet("al.allowed", setOf("com.a", "com.b"))
        store.putStringSet("al.fin_allowed", setOf("com.a"))
        store.putStringSet("al.pending", setOf("com.c"))
        store.putStringSet("al.seen", setOf("com.a", "com.b", "com.c"))
        store.putStringSet("k6.allow", setOf("com.a", "com.d"))
    }

    @Test fun forgetRemovesEveryRecordAndReinstallIsNew() {
        list.forget(listOf("com.a", "com.c"))
        assertEquals(setOf("com.b"), list.allowed())
        assertEquals(emptySet<String>(), list.financialAllowed())
        assertEquals(emptySet<String>(), list.pending())
        assertEquals(setOf("com.b"), list.seen())
        assertTrue(list.isBlocked("com.a"))
        assertTrue(list.onNewApp("com.a", "A"))
        assertTrue(list.isBlocked("com.a"))
    }

    @Test fun staleAllowanceIsDroppedOnInstallOnlyWhenNotInAnotherProfile() {
        // 모르거나 다른 프로필에 있으면 그대로
        assertFalse(list.onInstalled("com.a", "A", null))
        assertFalse(list.onInstalled("com.a", "A", true))
        assertFalse(list.isBlocked("com.a"))
        // 확인되면 새 앱: 막고 확인 대기
        assertTrue(list.onInstalled("com.a", "A", false))
        assertTrue(list.isBlocked("com.a"))
        assertEquals(emptySet<String>(), list.financialAllowed())
        assertEquals(setOf("com.c", "com.a"), list.pending())
        assertFalse(list.isBlocked("com.b"))
    }

    @Test fun forgetDropsNotificationPickAndEmptyMeansNone() {
        list.forget(listOf("com.a"))
        assertEquals(setOf("com.d"), store.getStringSet("k6.allow"))
        assertEquals(setOf("com.d"), list.forgetMissing(setOf("com.b", "com.c")).toSet())
        assertEquals(emptySet<String>(), store.getStringSet("k6.allow"))
    }

    @Test fun forgetMissingKeepsPresentAndIgnoresEmptyList() {
        assertEquals(emptyList<String>(), list.forgetMissing(emptySet()))
        assertFalse(list.isBlocked("com.b"))
        assertEquals(setOf("com.a", "com.c", "com.d"), list.forgetMissing(setOf("com.b")).toSet())
        assertEquals(setOf("com.b"), list.allowed())
        assertEquals(setOf("com.b"), list.seen())
    }
}
