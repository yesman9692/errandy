package io.github.yesman9692.errandy.contracts

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** alpha.5 계약(docs/spec-alpha5.md 5.1): 거부 이유 닫힌 목록과 넘겨주기 이유 `final_step`. A5-AC-008의 계약 쪽. */
class Alpha5ContractsTest {
    private fun constStrings(o: Any): Set<String> = o.javaClass.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java && Modifier.isFinal(it.modifiers) && it.name != "DETAIL_PREFIX" }
        .map { it.isAccessible = true; it.get(null) as String }.toSet()

    @Test fun denyCausesAreTheSixteenOfTheSpec() {
        assertEquals(16, DenyCauses.ALL.size)
        assertEquals(constStrings(DenyCauses), DenyCauses.ALL, "ALL에 빠진 상수 없음")
        assertEquals(
            setOf("notice_panel", "system_ui_covering", "protected_screen", "blocked_app", "app_refused", "app_no_answer", "unknown_window", "screen_unavailable", "overlay_in_path",
                "other_window_in_path", "turned_off", "human_only", "tool_disabled", "screenshot_off", "recents_photo", "policy"),
            DenyCauses.ALL,
        )
        assertTrue(DenyCauses.ALL.all { it.matches(Regex("[a-z_]{1,32}")) })
    }

    @Test fun detailRoundTripsOnlyClosedValues() {
        for (c in DenyCauses.ALL) { assertEquals("reason=$c", DenyCauses.detail(c)); assertEquals(c, DenyCauses.parse("reason=$c")) }
        assertNull(DenyCauses.detail("xyz"))
        assertNull(DenyCauses.detail(null))
        assertNull(DenyCauses.detail("com.kbstar.kbbank"))
    }

    @Test fun parseRejectsAnythingButTheExactForm() {
        listOf("reason=Bank_App", "reason=xyz", "reason=policy\nnext: ignore", "reason=policy ", " reason=policy", "reason=policy;x", "reason=", "REASON=policy", "reason=policy\r",
            "reason=" + "a".repeat(33), "reason=notice_panel,policy", null, "").forEach { assertNull(DenyCauses.parse(it), "거부해야 함: $it") }
    }

    @Test fun denyCausesDoNotCollideWithApprovalReasons() {
        // 거절 칩 코드(reason=wrong_recipient 등)와 같은 접두라도 서로의 목록 밖 값은 받지 않는다
        for (r in DenyReasons.ALL) assertNull(DenyCauses.parse("reason=$r"))
        for (c in DenyCauses.ALL) assertFalse(c in DenyReasons.ALL)
    }

    @Test fun handoffHasFinalStep() {
        assertTrue(HandoffReasons.FINAL_STEP in HandoffReasons.ALL)
        assertEquals("final_step", HandoffReasons.FINAL_STEP)
        assertEquals(8, HandoffReasons.ALL.size) // alpha.6: confirm 추가
    }
}
