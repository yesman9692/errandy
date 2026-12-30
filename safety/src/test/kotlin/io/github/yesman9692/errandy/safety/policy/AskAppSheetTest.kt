package io.github.yesman9692.errandy.safety.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import io.github.yesman9692.errandy.safety.R
import org.junit.Test

/** 6.3: "○○ 앱이 막혀 있어요. Claude에게 허용할까요?" 창은 Claude의 요청이 앱 허용뿐이고 금융·의심 앱이 없을 때만. */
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

    /** B16: 보조 화면만이면 "화면", 보통 앱이 하나라도 섞이면 "화면과 알림". */
    @Test
    fun helperScreensAloneAreDescribedAsScreenOnly() {
        val h = AppRef(HelperScreens.FIXED.first(), "사진 선택", false, false)
        val h2 = AppRef(HelperScreens.FIXED.last(), "문서", false, false)
        assertEquals(R.string.safety_ask_app_what_scr, AskApps(listOf(h), false).what())
        assertEquals(R.string.safety_ask_app_what_scr_view, AskApps(listOf(h), true).what())
        assertEquals(R.string.safety_ask_app_what_scr_n, AskApps(listOf(h, h2), false).what())
        assertEquals(R.string.safety_ask_app_what_scr_view_n, AskApps(listOf(h, h2), true).what())
        assertEquals(R.string.safety_ask_app_what_v, AskApps(listOf(app(1)), false).what())
        assertEquals(R.string.safety_ask_app_what_v_n, AskApps(listOf(h, app(1)), false).what())
        assertEquals(R.string.safety_ask_app_what_view_n, AskApps(listOf(h, app(1)), true).what())
    }

    /** 막힌 자리의 창은 계획이 이어지고 이번 심부름 동안 다시 묻지 않는다고 적는다. Claude가 먼저 여쭤본 창은 지금 글 그대로다. */
    @Test
    fun theHereWindowSaysWhatHappensHere() {
        val here = SettingsSheet.here(listOf(app(1)), false).ask!!
        assertEquals(R.string.safety_here_sub, here.sub())
        assertEquals(R.string.safety_here_more_plan, here.morePlan())
        assertEquals(R.string.safety_here_more_no, here.moreNo())
        assertEquals(R.string.safety_here_sub_float, SettingsSheet.here(listOf(app(1)), false, floating = true).ask!!.sub())
        val two = SettingsSheet.here(listOf(app(1), app(2)), false).ask!!
        assertEquals(R.string.safety_here_sub_n, two.sub())
        assertEquals(R.string.safety_here_more_no_n, two.moreNo())
        val asked = SettingsSheet.of(plan(allow(app(1))), "d", null).ask!!
        assertNull(asked.sub())
        assertEquals(R.string.safety_ask_app_more_plan, asked.morePlan())
        assertEquals(R.string.safety_ask_app_more_no, asked.moreNo())
        assertEquals(R.string.safety_ask_app_title, asked.title())
        assertEquals(R.string.safety_ask_app_title_sys, AskApps(listOf(AppRef("com.example.x", "com.example.x", false, false)), false).title())
    }
}
