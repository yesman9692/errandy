package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.PermKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [권한 점검]의 [그림 보며 풀기]: 권한 값이 그대로여도 설정에 다녀오면 생긴다(공기계 2026-12-27). */
class HelpButtonTest {
    private val off = mapOf(PermKey.ACCESSIBILITY to false, PermKey.NOTIFICATION_ACCESS to false)

    @Test fun appearsAfterSettingsWereOpenedWithSameGrants() {
        val tried = mutableSetOf<PermKey>()
        assertNull(Checklist.helpKey(off, 34) { it in tried })
        tried.add(PermKey.ACCESSIBILITY)
        assertEquals(PermKey.ACCESSIBILITY, Checklist.helpKey(off, 34) { it in tried })
    }

    @Test fun goneWhenOnOrBefore13() {
        assertNull(Checklist.helpKey(off, 32) { true })
        assertNull(Checklist.helpKey(mapOf(PermKey.ACCESSIBILITY to true, PermKey.NOTIFICATION_ACCESS to true), 34) { true })
        assertEquals(PermKey.NOTIFICATION_ACCESS, Checklist.helpKey(off + (PermKey.ACCESSIBILITY to true), 34) { true })
    }
}
