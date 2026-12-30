package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 앱 목록 저장 단추와 보조 화면 묶음. */
class HelperPickTest {
    @Test fun `B15 helpers alone need a fingerprint and turning them off does not`() {
        AppPick.save(0, 0, 0, 0, 0, helpers = true).let { assertEquals(AppPick.Kind.FINGERPRINT, it.kind); assertEquals(1, it.count); assertFalse(it.addOnly) }
        AppPick.save(0, 0, 0, 0, 0, helpers = false).let { assertEquals(AppPick.Kind.REMOVE_ONLY, it.kind); assertEquals(1, it.count) }
        assertEquals("금융 앱이 섞이면 지금의 큰 경고 창", AppPick.Kind.SHEET, AppPick.save(0, 1, 0, 0, 0, helpers = true).kind)
        assertEquals("빼기와 켜기가 섞이면 지문", AppPick.Kind.FINGERPRINT, AppPick.save(0, 0, 0, 0, 2, helpers = true).kind)
    }

    @Test fun `the first button names helpers only when nothing else is picked`() {
        assertEquals(AppPick.First.HELPERS, AppPick.first(0, 0, helpers = true))
        assertEquals(AppPick.First.APPS, AppPick.first(5, 0, helpers = true))
        assertEquals(AppPick.First.SYSTEM, AppPick.first(0, 1, helpers = true))
        assertEquals(AppPick.First.ZERO, AppPick.first(0, 0, helpers = false))
    }
}
