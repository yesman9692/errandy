package io.github.yesman9692.errandy.safety.alpha5

import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.contracts.testing.ResStrings
import io.github.yesman9692.errandy.safety.overlay.HandoffCards
import io.github.yesman9692.errandy.safety.overlay.HandoffStrings
import io.github.yesman9692.errandy.safety.policy.DevOptionsRules
import io.github.yesman9692.errandy.safety.policy.DevStatus
import io.github.yesman9692.errandy.safety.policy.Env
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** alpha.5 15번 개발자 옵션(A5-AC-025·028), 화면 문구(A5-AC-017·038), 12번 final_step 카드. */
class Alpha5MiscTest {
    // ───────── 15번: 켜짐 판정 ─────────
    private fun on(vararg kv: Pair<String, Int?>): Boolean? { val m = kv.toMap(); return DevStatus.isOn { m[it] } }

    @Test fun `AC-025 세 키 중 하나라도 1이면 켜짐 - 셋 다 0이면 꺼짐 - 못 읽으면 모름`() {
        val d = DevStatus.DEVELOPMENT_SETTINGS_ENABLED; val a = DevStatus.ADB_ENABLED; val w = DevStatus.ADB_WIFI_ENABLED
        assertEquals(true, on(d to 1, a to 0, w to 0)); assertEquals(true, on(d to 0, a to 1, w to 0)); assertEquals(true, on(d to 0, a to 0, w to 1))
        assertEquals(false, on(d to 0, a to 0, w to 0))
        assertEquals("1이 있으면 못 읽은 키가 있어도 켜짐", true, on(d to 0, a to 1, w to null))
        assertNull("1이 없고 못 읽은 키가 있으면 모름(안내하지 않는다)", on(d to 0, a to null, w to 0)); assertNull(on(d to null, a to null, w to null))
        assertEquals(true, DevStatus.isOn { if (it == d) throw SecurityException("권한") else 1 })
        assertNull("읽다 예외가 나면 모름", DevStatus.isOn { throw SecurityException("권한") })
    }

    @Test fun `phone_status에 usb_debugging_enabled가 있다`() {
        val o = JSONObject(); DevStatus.put(o) { if (it == DevStatus.ADB_ENABLED) 1 else 0 }
        assertEquals(true, o.getBoolean("usb_debugging_enabled")); assertEquals(false, o.getBoolean("developer_options_enabled")); assertEquals(false, o.getBoolean("adb_wifi_enabled"))
        val u = JSONObject(); DevStatus.put(u) { null }
        assertTrue(u.isNull("usb_debugging_enabled"))
    }

    @Test fun `안내는 켜짐이 확실하고 금융·의심 앱일 때만 - 모름·꺼짐·일반 앱은 안내 없음`() {
        assertTrue(DevOptionsRules.shouldWarn(true, true))
        assertFalse(DevOptionsRules.shouldWarn(true, false)); assertFalse(DevOptionsRules.shouldWarn(true, null)); assertFalse(DevOptionsRules.shouldWarn(false, true))
        val e = Env()
        assertTrue(DevOptionsRules.financialOrSuspicious(e.bl, "com.kbstar.kbbank", "KB스타뱅킹"))
        assertTrue("이름으로 금융 의심", DevOptionsRules.financialOrSuspicious(e.bl, "com.q.paywatch", "페이워치"))
        assertFalse(DevOptionsRules.financialOrSuspicious(e.bl, "com.kakao.talk", "카카오톡"))
        assertEquals("developer_options_on", DevOptionsRules.WARNING)
    }

    @Test fun `AC-028 앱 코드에는 개발자 옵션·설정 값을 쓰는 호출이 없다 - 읽기만`() {
        val root = File("src/main/kotlin")
        val writes = Regex("""Settings\.(Global|Secure|System)\.put|Settings\.Global\.putInt|putInt\(\s*\w*\.?contentResolver|ACTION_APPLICATION_DEVELOPMENT_SETTINGS""")
        val hits = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { writes.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), hits)
    }

    // ───────── 5.9 화면 문구 ─────────
    private val res = File("src/main/res")
    private val en by lazy { ResStrings.en(res) }
    private val ko by lazy { ResStrings.ko(res) }

    @Test fun `AC-038 5-9의 모든 키가 values와 values-ko에 같은 키로 있고 값이 기획서와 같다`() {
        val table = linkedMapOf(
            "safety_overlay_shade_wait" to ("Continuing once the shade closes" to "알림창이 닫히면 계속할게요"),
            "safety_overlay_shade_closing" to ("Closing the shade to continue" to "알림창을 닫고 계속할게요"),
            "safety_overlay_devopts" to ("Dev options on: bank app may refuse" to "개발자 옵션이 켜져 있어요"),
            "h_guide_notice_why" to ("Notification shade is open" to "알림창이 열려 있어요"),
            "h_guide_notice_todo" to ("Close it to continue" to "닫으면 이어서 해요"),
            "h_reason_final_step" to ("The last step is yours" to "마지막 단추는 직접 눌러 주세요"),
            "h_todo_final_step" to ("Check it, tap it, then tap Done" to "내용을 확인하고 누른 뒤 [다 했어요]"),
            "safety_settings_warn_devopts" to ("Developer options or USB debugging is on. Many banking apps won't run then. Turn it off yourself in Settings › Developer options (debugging stops)." to
                "개발자 옵션(USB 디버깅)이 켜져 있어요. 은행 앱이 실행을 막을 수 있어요. 설정 › 개발자 옵션에서 직접 꺼 주세요(디버깅이 끊겨요)."),
            "safety_settings_allow_for_title" to ("Allow for how long?" to "얼마 동안 허용할까요?"),
            "safety_settings_allow_for_task" to ("This task only" to "이번 작업만"),
            "safety_settings_allow_for_today" to ("Today only" to "오늘만"),
            "safety_settings_allow_for_always" to ("Until I change it" to "계속"),
            "safety_settings_allow_for_note" to ("It is blocked again automatically when this ends" to "끝나면 저절로 다시 막혀요"),
            "safety_blocklist_temp_task" to ("Allowed for this task" to "이번 작업 동안 허용"),
            "safety_blocklist_temp_today" to ("Allowed until %1\$s" to "%1\$s까지 허용"),
            "safety_blocklist_make_permanent" to ("Keep allowing" to "계속 허용하기"),
            "safety_audit_temp_granted" to ("'%1\$s' allowed (%2\$s)" to "'%1\$s' 허용(%2\$s)"),
            "safety_audit_temp_expired" to ("Temporary access to '%1\$s' ended. Blocked again" to "'%1\$s' 임시 허용이 끝나 다시 막았어요"),
        )
        assertEquals("5.9 표의 키 18개 전부", 18, table.size)
        for ((k, v) in table) { assertEquals("en $k", v.first, en.get(k)); assertEquals("ko $k", v.second, ko.get(k)) }
        assertEquals(emptyList<String>(), io.github.yesman9692.errandy.contracts.testing.I18nChecks.resourceProblems(res))
    }

    @Test fun `AC-017 final_step 카드 첫 줄과 할 일 줄이 두 언어에서 5-9의 값이다`() {
        assertTrue(HandoffReasons.FINAL_STEP in HandoffReasons.ALL)
        for ((lang, st, reason, todo) in listOf(Quad("en", en, "The last step is yours", "Check it, tap it, then tap Done"), Quad("ko", ko, "마지막 단추는 직접 눌러 주세요", "내용을 확인하고 누른 뒤 [다 했어요]"))) {
            val strings = object : HandoffStrings { override fun get(name: String) = st.get(name); override fun fmt(name: String, n: Int) = st.get(name).replace("%1\$d", n.toString()) }
            val m = HandoffCards.model(HandoffReasons.FINAL_STEP, null, 600, strings)
            assertEquals(lang, reason, m.reason); assertEquals(lang, todo, m.todo)
        }
    }
    private data class Quad(val lang: String, val st: ResStrings, val reason: String, val todo: String)

    @Test fun `알림창이 끝내 안 닫혀 거부된 막힘은 두 줄 안내 notice를 만든다 - 조작은 denied 읽기는 hidden`() {
        assertEquals("notice", io.github.yesman9692.errandy.safety.overlay.HandoffGuide.key(io.github.yesman9692.errandy.contracts.ErrorCodes.DENIED_BY_POLICY, io.github.yesman9692.errandy.contracts.BlockReasons.NOTICE_PANEL))
        assertEquals("notice", io.github.yesman9692.errandy.safety.overlay.HandoffGuide.key(io.github.yesman9692.errandy.contracts.ErrorCodes.HIDDEN_SCREEN, io.github.yesman9692.errandy.contracts.BlockReasons.NOTICE_PANEL))
        assertNull(io.github.yesman9692.errandy.safety.overlay.HandoffGuide.key(io.github.yesman9692.errandy.contracts.ErrorCodes.HIDDEN_SCREEN, io.github.yesman9692.errandy.contracts.BlockReasons.PROTECTED_SCREEN))
    }

    @Test fun `새 화면 글은 코드에 직접 적히지 않는다 - 영어와 한국어 모두 리소스에서만`() {
        val newFiles = listOf("tools/screen/ShadeEnvAndroid.kt", "policy/TempAllow.kt", "policy/DevOptionsRules.kt", "tools/ShadeWait.kt", "tools/screen/ShotFrame.kt")
        for (f in newFiles) {
            val code = io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(File("src/main/kotlin/io/github/yesman9692/errandy/safety/$f").readText())
            assertFalse("$f 에 한글 문자열이 직접 적혀 있다", Regex("\"[^\"\\n]*[가-힣][^\"\\n]*\"").containsMatchIn(code))
        }
    }
}
