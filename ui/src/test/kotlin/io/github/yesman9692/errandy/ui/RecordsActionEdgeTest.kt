package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.Records
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** tester 보강(AC-018·FR-009): 사건 코드 풀이의 경계 — 옛 한국어 줄·깨진 코드·큰 수·언어 전환 뒤 같은 코드가 새 언어로. */
class RecordsActionEdgeTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en

    @Test fun `AC-018 같은 사건 코드는 앱 언어를 바꾸면 같은 줄이 새 언어로 보인다`() {
        for (code in listOf("client_added", "client_revoked", "auth_failed:1", "auth_failed:2", "auth_failed:30")) {
            val k = Records.action(ko, code); val e = Records.action(en, code)
            assertTrue(code, k.isNotBlank() && e.isNotBlank()); assertFalse("번역 누락: $code → $k", k == e)
            assertFalse("영어 줄에 한글: $e", e.any { it in '가'..'힣' })
        }
    }

    @Test fun `AC-018 모르는 값과 옛 한국어 줄과 깨진 횟수는 그대로 보이고 죽지 않는다`() {
        for (raw in listOf("연결 기기 추가", "인증 실패 3회(최근 1시간)", "auth_failed:", "auth_failed:x", "auth_failed: 3", "auth_failed:99999999999", "auth_failed:3.5", "client_added ", "CLIENT_ADDED", "", "phone_tap\nfake"))
            for (t in listOf(ko, en)) assertEquals("'$raw'", raw, Records.action(t, raw))
    }

    @Test fun `AC-018 영어 인증 실패 횟수는 1은 단수 나머지는 복수다`() {
        assertEquals("1 failed sign-in (last hour)", Records.action(en, "auth_failed:1"))
        for (n in listOf(0, 2, 11, 100)) assertEquals("$n failed sign-ins (last hour)", Records.action(en, "auth_failed:$n"))
        assertEquals("인증 실패 1회(최근 1시간)", Records.action(ko, "auth_failed:1"))
    }
}
