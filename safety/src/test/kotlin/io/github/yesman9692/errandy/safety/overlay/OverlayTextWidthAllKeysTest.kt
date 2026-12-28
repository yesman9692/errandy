package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.PlanStatusLine
import io.github.yesman9692.errandy.safety.policy.TextFit
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TestTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * tester 보강(FR-010·AC-015, T-2): 기존 `OverlayMoodTest`는 한국어 완료 글("다 했어요")을 영어 상태에도 넣어 돌리고 일부 고정 문구만 쟀다.
 * 여기서는 작은 창에 실제로 그려지는 **모든** 고정 문구(이름 규칙 `a_overlay_*`·`safety_overlay_*`)와 작업 승인 줄의 모든 종류·두 자리 수를
 * 두 언어에서 [TextFit] 기준(한 줄 15단위·최대 2줄)으로 잰다. 영어 폭은 한글 기준 근사라 실기(수동 4번)가 최종 확인이다.
 */
class OverlayTextWidthAllKeysTest {
    private val langs = listOf("ko" to TestTexts.ko, "en" to TestTexts.en)

    /** 상태·힌트·오류 문구: 말풍선의 한 줄 칸(상태 줄 + 둘째 줄이 함께 보이므로 한 줄) */
    private val oneLine = listOf(
        R.string.a_overlay_working, R.string.safety_overlay_working_hint, R.string.safety_overlay_thinking, R.string.safety_overlay_waiting_reply, R.string.safety_overlay_waiting_reply_hint,
        R.string.safety_overlay_err_denied, R.string.safety_overlay_err_app_not_found, R.string.safety_overlay_err_approval_denied, R.string.safety_overlay_err_approval_timeout,
        R.string.safety_overlay_err_no_window, R.string.safety_overlay_err_screen_changed, R.string.safety_overlay_err_action_failed, R.string.safety_overlay_err_locked,
        R.string.safety_overlay_err_accessibility, R.string.safety_overlay_err_generic, R.string.a_overlay_done, R.string.safety_overlay_plan_ended,
    )

    /** 단독으로 둘째 줄까지 쓸 수 있는 닫기·정지·일시정지·차단 안내 */
    private val twoLines = listOf(R.string.a_overlay_paused, R.string.a_overlay_blocked, R.string.a_overlay_stopped, R.string.safety_overlay_timeout_close)

    @Test fun `AC-015 말풍선 상태 문구는 두 언어 모두 한 줄 안이다`() {
        for ((lang, t) in langs) for (id in oneLine) {
            val s = t.get(id)
            assertEquals("[$lang] '$s' (${TextFit.units(s)}단위)", 1, TextFit.visualLines(s))
        }
    }

    @Test fun `AC-015 정지 일시정지 차단 닫기 안내는 두 언어 모두 두 줄 안이다`() {
        for ((lang, t) in langs) for (id in twoLines) {
            val s = t.get(id)
            assertTrue("[$lang] '$s' (${TextFit.units(s)}단위, ${TextFit.visualLines(s)}줄)", TextFit.fits(s))
        }
    }

    /** 작업 승인 줄: 종류 일곱 개 모두·두 자리 수·60분 — 맞지 않는 뒤쪽은 줄어도 첫 부분은 한 줄에 남는다. */
    @Test fun `AC-015 작업 승인 줄은 모든 종류와 두 자리 수에서도 두 언어 모두 한 줄이다`() {
        val uses = listOf(R.string.safety_overlay_use_pay, R.string.safety_overlay_use_money, R.string.safety_overlay_use_install, R.string.safety_overlay_use_call,
            R.string.safety_overlay_use_send, R.string.safety_overlay_use_post, R.string.safety_overlay_use_delete)
        for ((lang, t) in langs) for ((a, b) in listOf(0 to 1, 1 to 3, 9 to 10, 10 to 10, 99 to 99)) for (mins in listOf(1, 9, 12, 30, 60)) {
            val parts = uses.map { t.get(R.string.safety_overlay_plan_part, t.get(it), a, b) }
            for (n in 1..parts.size) {
                val line = PlanStatusLine.fit(t.get(R.string.safety_overlay_plan_head), parts.take(n), t.get(R.string.safety_overlay_plan_minutes, mins))
                assertEquals("[$lang] $a/$b ${mins}분 x$n → '$line'", 1, TextFit.visualLines(line))
                // 한 자리 횟수(작업 승인의 실제 범위 — 보통 1~5회)에서는 첫 사용 항목이 남는다. 두 자리 횟수에서 영어 줄이 항목 없이 "Approved · N min"만 남는 것은 한 줄 규칙을 지키는 정상 축약이다(비고)
                if (b < 10 && mins < 60) assertTrue("[$lang] 앞부분 '${parts[0]}' 는 남는다: '$line'", line.contains(parts[0]))
            }
        }
    }

    /** 영어 완료 글을 넣은 모든 상태 조합(기존 시험은 한국어 완료 글만 넣었다). */
    @Test fun `AC-015 영어 완료 글과 모든 상태 조합이 말풍선 두 줄 안이다`() {
        for ((lang, t) in langs) {
            val done = t.get(R.string.a_overlay_done)
            for (mood in Mood.values()) for (act in listOf("", "x", "'Coupang' → 'Pay now' tap", "a".repeat(80), "가".repeat(40))) for (plan in listOf<String?>(null, "${t.get(R.string.safety_overlay_plan_head)} · ${t.get(R.string.safety_overlay_use_send)} 1/3 · 9")) for (err in listOf<Int?>(null, R.string.safety_overlay_err_generic, R.string.safety_overlay_err_approval_timeout)) {
                val s = OverlayTexts.compose(t as SafetyTexts, mood, act, plan, err, done)
                assertTrue("[$lang] $mood/$act/$plan/$err → '$s' (${TextFit.visualLines(s)}줄)", TextFit.fits(s))
            }
        }
    }
}
