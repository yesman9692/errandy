package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 중간 창 안내 글의 자료형(M0 임시 문구 — 기획 확정 뒤 함께 고친다). */
class StartApprovalMidCompareTest {
    @Test fun everyReasonBuildsItsBodyInBothLanguages() {
        for (t in listOf(TestTexts.ko, TestTexts.en)) for (r in MidReason.values()) {
            val body = MidCompare(r, endCause = PlanEndCause.IDLE, over = krw(1000), spent = krw(500), usedCount = 2, approvedCurrency = "KRW").body().resolve(t)
            assertTrue("$r: $body", body.isNotBlank() && !body.contains('%'))
        }
    }

    @Test fun missingValueIsNeverInvented() {
        for (r in listOf(MidReason.PLAN_ENDED, MidReason.OVER_AMOUNT, MidReason.COUNT_USED, MidReason.CURRENCY_DIFFERS))
            assertThrows(r.name, IllegalArgumentException::class.java) { MidCompare(r).body() }
    }
}
