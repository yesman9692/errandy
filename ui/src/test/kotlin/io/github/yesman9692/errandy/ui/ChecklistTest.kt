package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.Nudge
import io.github.yesman9692.errandy.ui.core.NudgeLimiter
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.PermMode
import io.github.yesman9692.errandy.ui.core.RuntimeAction
import io.github.yesman9692.errandy.ui.core.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 한국어 문구를 단언하는 시험은 언어를 명시한 제공자만 쓴다(JVM 기본 로캘에 기대지 않음, docs/spec-i18n.md T-11). */
private val T: UiTexts get() = TestTexts.ko

class ChecklistTest {
    private fun keys(sdk: Int) = Checklist.items(T, sdk).map { it.key }
    private fun all(v: Boolean, sdk: Int) = Checklist.items(T, sdk).associate { it.key to v }

    @Test fun itemsDependOnSdk() {
        assertFalse(PermKey.NOTIFICATIONS in keys(32))
        assertTrue(PermKey.NOTIFICATIONS in keys(33))
        assertFalse(PermKey.FULL_SCREEN in keys(33))
        assertTrue(PermKey.FULL_SCREEN in keys(34))
        assertEquals(PermKey.values().toSet(), keys(36).toSet())
    }

    @Test fun requiredItemsFollowSpec() {
        // 설계서 1.1의 필수 단계: 알림·화면 잠금·다룰 앱·접근성·알림 접근(V-AC-061 + 표의 7). 배터리는 선택(10.4 5번)
        assertEquals(
            setOf(PermKey.NOTIFICATIONS, PermKey.SCREEN_LOCK, PermKey.APP_ACCESS, PermKey.ACCESSIBILITY, PermKey.NOTIFICATION_ACCESS),
            Checklist.items(T, 36).filter { it.required }.map { it.key }.toSet(),
        )
    }

    @Test fun settingsItemsExplainNextScreenAndPopupRuntimeItemsDoNot() {
        for (i in Checklist.items(T, 36)) {
            if (i.mode == PermMode.SETTINGS) assertTrue(i.key.name, !i.howTo.isNullOrBlank())
            if (i.mode == PermMode.RUNTIME) assertNull(i.key.name, i.howTo)
        }
    }

    @Test fun readyNeedsOnlyRequiredItems() {
        val items = Checklist.items(T, 36)
        val s = Checklist.summarize(items, items.associate { it.key to it.required })
        assertTrue(s.ready)
        assertFalse(s.showRestrictedHelp)
        assertEquals(items.count { it.required }, s.done)
        assertTrue(s.pendingRequired.isEmpty())
        assertTrue(PermKey.CALENDAR in s.pending)
    }

    @Test fun anyMissingRequiredLocksServer() {
        val items = Checklist.items(T, 36)
        for (k in items.filter { it.required }.map { it.key }) {
            val s = Checklist.summarize(items, all(true, 36) + (k to false))
            assertFalse(k.name, s.ready)
            assertEquals(listOf(k), s.pendingRequired)
        }
    }

    @Test fun unknownStateCountsAsPending() {
        val s = Checklist.summarize(Checklist.items(T, 36), emptyMap())
        assertFalse(s.ready)
        assertEquals(s.total, s.pending.size)
    }

    @Test fun restrictedHelpShownOnlyWhileA11yOrListenerOff() {
        val items = Checklist.items(T, 36)
        val on = all(true, 36)
        assertFalse(Checklist.summarize(items, on).showRestrictedHelp)
        assertTrue(Checklist.summarize(items, on + (PermKey.ACCESSIBILITY to false)).showRestrictedHelp)
        assertTrue(Checklist.summarize(items, on + (PermKey.NOTIFICATION_ACCESS to false)).showRestrictedHelp)
        assertFalse(Checklist.summarize(items, on + (PermKey.DND to false)).showRestrictedHelp)
    }

    @Test fun runtimeActionSendsToAppDetailsOnlyAfterSystemStopsAsking() {
        assertEquals(RuntimeAction.ASK_POPUP, Checklist.runtimeAction(askedBefore = false, shouldShowRationale = false))
        assertEquals(RuntimeAction.ASK_POPUP, Checklist.runtimeAction(askedBefore = true, shouldShowRationale = true))
        assertEquals(RuntimeAction.OPEN_APP_DETAILS, Checklist.runtimeAction(askedBefore = true, shouldShowRationale = false))
    }

    @Test fun componentListParsingHandlesShortAndFullForms() {
        val pkg = "io.github.yesman9692.errandy"
        val cls = "io.github.yesman9692.errandy.safety.access.AgentAccessibilityService"
        assertTrue(Checklist.isComponentListed("$pkg/$cls", pkg, cls))
        assertTrue(Checklist.isComponentListed("x.y/x.y.Z:$pkg/$cls", pkg, cls))
        assertFalse(Checklist.isComponentListed("x.y/x.y.Z", pkg, cls))
        assertFalse(Checklist.isComponentListed("$pkg/$cls.Other", pkg, cls))
        assertFalse(Checklist.isComponentListed("other.pkg/$cls", pkg, cls))
        assertFalse(Checklist.isComponentListed(null, pkg, cls))
        assertFalse(Checklist.isComponentListed("", pkg, cls))
    }

    @Test fun nudgeMapsOnlyKnownPermissionsAndSpacesThem() {
        assertEquals(PermKey.CALENDAR, Nudge.keyFor("READ_CALENDAR"))
        assertEquals(PermKey.CALENDAR, Nudge.keyFor("android.permission.WRITE_CALENDAR"))
        assertEquals(PermKey.CONTACTS, Nudge.keyFor("READ_CONTACTS"))
        assertNull(Nudge.keyFor("CAMERA"))
        assertTrue(Nudge.messageFor(T, PermKey.CALENDAR)!!.contains("캘린더"))
        assertNull(Nudge.messageFor(T, PermKey.ACCESSIBILITY))
        var t = 0L
        val l = NudgeLimiter(1000) { t }
        assertTrue(l.tryAcquire(PermKey.CALENDAR))
        assertFalse(l.tryAcquire(PermKey.CALENDAR))
        assertTrue(l.tryAcquire(PermKey.CONTACTS))
        t = 999; assertFalse(l.tryAcquire(PermKey.CALENDAR))
        t = 1000; assertTrue(l.tryAcquire(PermKey.CALENDAR))
    }
}
