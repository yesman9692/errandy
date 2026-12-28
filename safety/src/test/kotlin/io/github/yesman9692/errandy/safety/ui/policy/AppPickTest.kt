package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A6·14.4: 전체 선택은 금융·의심 앱을 건드리지 않고 보이는 앱만 바꾼다. 저장 단추가 할 일. */
class AppPickTest {
    private fun item(p: String, fin: Boolean = false, on: Boolean = false, vis: Boolean = true) = AppPick.Item(p, fin, on, vis)

    @Test fun `select all turns on every visible upper app and never touches the finance group or hidden rows`() {
        val items = listOf(item("a", on = true), item("b"), item("hidden", vis = false), item("bank", fin = true), item("pay", fin = true, on = true))
        assertEquals(mapOf("a" to true, "b" to true), AppPick.toggle(items))
        val h = AppPick.head(items)
        assertEquals(listOf(1, 2), listOf(h.picked, h.total)); assertTrue(h.some); assertFalse(h.all)
    }

    @Test fun `when all visible are on it turns them off, and with no upper app visible the row is hidden`() {
        assertEquals(mapOf("a" to false), AppPick.toggle(listOf(item("a", on = true), item("b", vis = false))))
        assertFalse(AppPick.head(listOf(item("bank", fin = true), item("x", vis = false))).show)
    }

    @Test fun `save button - nothing, removals only, plain adds with one fingerprint, any finance or suspicious change through the sheet`() {
        assertEquals(AppPick.Kind.NONE, AppPick.save(0, 0, 0, 0, 0).kind)
        assertEquals(AppPick.Kind.REMOVE_ONLY, AppPick.save(0, 0, 0, 0, 2).kind)
        AppPick.save(3, 0, 0, 0, 0).let { assertEquals(AppPick.Kind.FINGERPRINT, it.kind); assertTrue(it.addOnly); assertEquals(3, it.count) }
        AppPick.save(3, 0, 1, 0, 1).let { assertEquals(AppPick.Kind.FINGERPRINT, it.kind); assertFalse(it.addOnly); assertEquals(5, it.count) }
        assertEquals(AppPick.Kind.SHEET, AppPick.save(0, 1, 0, 0, 0).kind)
        assertEquals(AppPick.Kind.SHEET, AppPick.save(2, 0, 0, 1, 0).kind)
    }

    @Test fun rotationCarriesOnlyWhatThePersonChanged() {
        // L-9: 임시 허용이 켜져 있던 줄(a)은 손대지 않았으면 넘기지 않는다 → 새 화면이 그때 저장값(끝났으면 꺼짐)으로 그린다
        val kept = AppPick.userChanges(listOf(AppPick.Shown("a", true, true), AppPick.Shown("b", false, true), AppPick.Shown("c", true, false), AppPick.Shown("d", false, false)))
        assertEquals(mapOf("b" to true, "c" to false), kept)
    }

    @Test fun selectAllLeavesSystemItemsAlone() {
        val items = listOf(item("a"), AppPick.Item("s", false, false, true, system = true))
        assertEquals(mapOf("a" to true), AppPick.toggle(items))
        assertEquals(1, AppPick.head(items).total)
    }

    @Test fun firstSaveWordingSplitsAppsAndSystemItems() {
        assertEquals(AppPick.First.APPS, AppPick.first(5, 0))
        assertEquals(AppPick.First.MIXED, AppPick.first(5, 1))
        assertEquals(AppPick.First.SYSTEM, AppPick.first(0, 1))
        assertEquals(AppPick.First.ZERO, AppPick.first(0, 0))
    }

    @Test fun packageOnlyNamesAreGroupedWithoutLosingTheCount() {
        val apps = listOf("com.a" to "지도", "com.x.one" to "com.x.one", "com.x.two" to "com.x.two")
        assertEquals(listOf("지도", "시스템 항목 2개"), AppPick.named(apps, "시스템 항목") { "시스템 항목 ${it}개" })
        assertEquals(listOf("시스템 항목"), AppPick.named(apps.drop(2), "시스템 항목") { "시스템 항목 ${it}개" })
    }
}
