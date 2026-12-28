package io.github.yesman9692.errandy.safety.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 6.3: "○○을 Claude에게 열어 줄까요?" 창은 Claude의 요청이 앱 허용뿐이고 금융·의심 앱이 없을 때만. */
class AskAppSheetTest {
    private fun app(n: Int, financial: Boolean = false, suspicious: Boolean = false) = AppRef("com.example.a$n", "앱$n", financial, suspicious)
    private fun plan(vararg c: SettingChange) = ChangePlan(c.toList())
    private fun allow(vararg a: AppRef) = SettingChange.AllowApps(a.toList())

    @Test
    fun claudeAskingOnlyForOrdinaryAppsGetsTheNewWindow() {
        for (n in 1..3) {
            val sheet = SettingsSheet.of(plan(allow(*(1..n).map { app(it) }.toTypedArray())), "claude.ai", "의자를 찾아 달라고 하셔서")
            assertEquals(n, sheet.ask!!.apps.size)
            assertEquals(AllowScope.ALWAYS, sheet.allowDefault)
        }
        assertNotNull("이름 모르는 기기의 요청도", SettingsSheet.of(plan(allow(app(1))), null, null, unnamed = true).ask)
        assertEquals(true, SettingsSheet.of(plan(allow(app(1))), "d", null, viewOnly = true).ask!!.viewOnly)
    }

    @Test
    fun anythingElseKeepsTheSettingsWindow() {
        assertNull("직접 바꿀 때", SettingsSheet.of(plan(allow(app(1))), null, null).ask)
        assertNull("금융 앱 하나라도", SettingsSheet.of(plan(allow(app(1), app(2, financial = true))), "d", null).ask)
        assertNull("의심 앱 하나라도", SettingsSheet.of(plan(allow(app(1), app(2, suspicious = true))), "d", null).ask)
        assertNull("다른 설정이 섞임", SettingsSheet.of(plan(allow(app(1)), SettingChange.KnobSet(Knob.K31, "off", "on")), "d", null).ask)
        assertNull("앱 빼기가 섞임", SettingsSheet.of(plan(allow(app(1)), SettingChange.DenyApps(listOf(app(2)))), "d", null).ask)
        assertNull("4개", SettingsSheet.of(plan(allow(app(1), app(2), app(3), app(4))), "d", null).ask)
        assertNull("앱 허용이 없음", SettingsSheet.of(plan(SettingChange.KnobSet(Knob.K31, "off", "on")), "d", null).ask)
    }
}
