package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.PlanStatusLine
import io.github.yesman9692.errandy.safety.policy.TextFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 실기 피드백 9번: 작은 창 상태 전환(가짜 시계). 일하는 중 → 생각 중 → 답 기다림, 오류 → 막힘, 끝 → 다 했어요. */
class OverlayMoodTest {
    private val ko get() = TestTexts.ko
    private var now = 1_000_000L
    private val m = OverlayMachine { now }
    private fun after(ms: Long) { now += ms }

    @Test fun workingWhileToolRunsEvenIfLong() {
        m.toolStarted()
        assertEquals(Mood.WORKING, m.mood())
        after(10 * 60_000L)
        assertEquals("도구가 도는 동안은 몇 분이 지나도 일하는 중", Mood.WORKING, m.mood())
    }

    @Test fun workingThenThinkingThenWaitingReply() {
        m.toolStarted(); m.toolEnded(null)
        assertEquals(Mood.WORKING, m.mood())
        after(OverlayMachine.THINK_AFTER_MS - 1); assertEquals(Mood.WORKING, m.mood())
        after(1); assertEquals(Mood.THINKING, m.mood())
        after(OverlayMachine.WAIT_AFTER_MS - OverlayMachine.THINK_AFTER_MS - 1); assertEquals(Mood.THINKING, m.mood())
        after(1); assertEquals(Mood.WAITING_REPLY, m.mood())
        after(9 * 60_000L); assertEquals(Mood.WAITING_REPLY, m.mood())
    }

    @Test fun nextToolBringsWorkingBack() {
        m.toolStarted(); m.toolEnded(null); after(OverlayMachine.WAIT_AFTER_MS + 1)
        assertEquals(Mood.WAITING_REPLY, m.mood())
        m.toolStarted(); assertEquals(Mood.WORKING, m.mood())
        m.toolEnded(null); assertEquals(Mood.WORKING, m.mood()); after(OverlayMachine.THINK_AFTER_MS); assertEquals(Mood.THINKING, m.mood())
    }

    @Test fun errorShowsReasonThenFallsToThinkingAndWaiting() {
        m.toolStarted(); m.toolEnded("approval_denied")
        assertEquals(Mood.ERROR, m.mood()); assertEquals("승인이 거절됐어요", ko.get(m.errorReason()!!))
        after(OverlayMachine.ERROR_HOLD_MS - 1); assertEquals(Mood.ERROR, m.mood())
        after(1); assertEquals("사유를 보여 준 뒤에는 시간 경과대로", Mood.THINKING, m.mood())
        after(OverlayMachine.WAIT_AFTER_MS); assertEquals(Mood.WAITING_REPLY, m.mood())
    }

    @Test fun nextToolClearsErrorAndOkResultClearsItToo() {
        m.toolStarted(); m.toolEnded("denied_by_policy"); assertEquals(Mood.ERROR, m.mood())
        m.toolStarted(); assertEquals(Mood.WORKING, m.mood())
        m.toolEnded(null); assertNull(m.errorReason()); assertEquals(Mood.WORKING, m.mood())
    }

    @Test fun stopAndPauseCodesDoNotMakeAnErrorFace() {
        for (c in listOf("stopped_by_user", "paused_by_user")) {
            val x = OverlayMachine { now }; x.toolStarted(); x.toolEnded(c)
            assertEquals(c, Mood.WORKING, x.mood()); assertNull(x.errorReason())
        }
    }

    @Test fun finishGivesDoneAndNextToolRestarts() {
        m.toolStarted(); m.toolEnded(null); m.finished()
        assertEquals(Mood.DONE, m.mood()); after(5 * 60_000L); assertEquals(Mood.DONE, m.mood())
        m.toolStarted(); assertEquals(Mood.WORKING, m.mood())
    }

    @Test fun readToolWithoutStartCountsAsActivityAndNeverGoesNegative() {
        m.toolEnded(null) // 시작 없이 끝난 읽기 도구
        after(OverlayMachine.THINK_AFTER_MS); assertEquals(Mood.THINKING, m.mood())
        m.toolStarted(); assertEquals(Mood.WORKING, m.mood()); m.toolEnded(null)
    }

    @Test fun nothingYetMeansWorking() {
        assertEquals(Mood.WORKING, m.mood()); after(10 * 60_000L); assertEquals(Mood.WORKING, m.mood())
    }

    // ---------- 결정 1: 닫기 ----------
    @Test fun closeAfterIsFiveMinutesAndTenWithPlanAndSleepyShowsBeforeThat() {
        assertEquals(5 * 60_000L, OverlayMachine.CLOSE_AFTER_MS); assertEquals(10 * 60_000L, OverlayMachine.CLOSE_AFTER_PLAN_MS)
        assertTrue("졸린 눈(60초)이 닫히기 전에 한참 보인다", OverlayMachine.CLOSE_AFTER_MS - OverlayMachine.WAIT_AFTER_MS >= 4 * 60_000L)
        m.toolStarted(); m.toolEnded(null)
        after(OverlayMachine.WAIT_AFTER_MS); assertEquals(Mood.WAITING_REPLY, m.mood())
        after(OverlayMachine.CLOSE_AFTER_MS - OverlayMachine.WAIT_AFTER_MS - 1); assertEquals(Mood.WAITING_REPLY, m.mood())
    }

    @Test fun timeoutCloseIsSleepyWithNoticeNeverTheSmilingDone() {
        assertEquals(OverlayFace.DONE, OverlayFace.forClose(CloseKind.DONE))
        assertEquals(OverlayFace.SLEEPY, OverlayFace.forClose(CloseKind.TIMEOUT))
        assertEquals("다 했어요", OverlayTexts.closeText(ko, CloseKind.DONE, "다 했어요"))
        assertEquals("한동안 Claude 요청이 없어 작은 창을 닫아요", OverlayTexts.closeText(ko, CloseKind.TIMEOUT, "다 했어요"))
        assertFalse(OverlayTexts.closeText(ko, CloseKind.TIMEOUT, "다 했어요").contains("다 했어요"))
    }

    // ---------- 결정 2: 사전 거절도 막힘 ----------
    @Test fun failedBeforeRunningShowsErrorUnlessAToolIsRunningOrPauseStop() {
        m.toolStarted(); m.toolEnded(null); after(OverlayMachine.THINK_AFTER_MS)
        assertEquals(Mood.THINKING, m.mood())
        m.failed("read_only_mode"); assertEquals(Mood.ERROR, m.mood()); assertEquals("요청을 처리하지 못했어요", ko.get(m.errorReason()!!))
        m.failed("rate_limited"); assertEquals(Mood.ERROR, m.mood())
        after(OverlayMachine.ERROR_HOLD_MS); assertEquals(Mood.THINKING, m.mood())
        val x = OverlayMachine { now }; x.toolStarted(); x.toolEnded(null); after(OverlayMachine.THINK_AFTER_MS)
        x.failed("paused_by_user"); assertEquals("일시정지는 전용 표시가 우선", Mood.THINKING, x.mood())
        x.failed("stopped_by_user"); assertEquals(Mood.THINKING, x.mood())
        val y = OverlayMachine { now }; y.toolStarted(); y.failed("approval_denied")
        assertEquals("도구가 돌고 있으면 무시", Mood.WORKING, y.mood())
    }

    // ---------- 글 ----------
    @Test fun everyKnownErrorCodeHasPlainReasonAndNoScreenText() {
        for (c in listOf("denied_by_policy", "app_not_found", "approval_denied", "approval_timeout", "no_target_window", "stale_screen", "action_failed", "locked", "bad_args", "whatever_new"))
            assertNotNull(c, OverlayTexts.errorReason(c))
        assertEquals("그 앱은 열 수 없어요", ko.get(OverlayTexts.errorReason("app_not_found")!!)) // 앱 이름을 싣지 않는다
        assertEquals("요청을 처리하지 못했어요", ko.get(OverlayTexts.errorReason("모르는 코드")!!))
        assertEquals("영어도 같은 코드에서 같은 문구 번호", OverlayTexts.errorReason("app_not_found"), R.string.safety_overlay_err_app_not_found)
    }

    @Test fun composeLayoutStateLineFirstWhenThinkingWaitingOrError() {
        val act = "'카카오톡' 앱에서 '전송' 누르기"
        val plan = "승인 중 · 보내기 1/3 · 9분"
        assertEquals("계획 없이 일하는 중: 동작 + 보조 한마디", "$act\n${OverlayTexts.workingHint(ko)}", OverlayTexts.compose(ko, Mood.WORKING, act, null, null, "다 했어요"))
        assertEquals("일하는 중: 승인 줄 다음 동작", "$plan\n${TextFit.clip(act)}", OverlayTexts.compose(ko, Mood.WORKING, act, plan, null, "다 했어요"))
        assertEquals("${OverlayTexts.thinking(ko)}\n$plan", OverlayTexts.compose(ko, Mood.THINKING, act, plan, null, "다 했어요"))
        assertEquals("${OverlayTexts.waitingReply(ko)}\n$plan", OverlayTexts.compose(ko, Mood.WAITING_REPLY, act, plan, null, "다 했어요"))
        assertEquals("승인이 거절됐어요\n$plan", OverlayTexts.compose(ko, Mood.ERROR, act, plan, R.string.safety_overlay_err_approval_denied, "다 했어요"))
        assertEquals("승인 줄이 없고 감시 창이 닫혔으면 보조 한마디", "${OverlayTexts.waitingReply(ko)}\n${OverlayTexts.waitingReplyHint(ko)}", OverlayTexts.compose(ko, Mood.WAITING_REPLY, act, null, null, "다 했어요", guardOpen = false))
        assertEquals("감시 창이 열려 있으면(60~90초) 보조 한마디 없음", OverlayTexts.waitingReply(ko), OverlayTexts.compose(ko, Mood.WAITING_REPLY, act, null, null, "다 했어요", guardOpen = true))
        assertEquals(OverlayTexts.thinking(ko), OverlayTexts.compose(ko, Mood.THINKING, act, null, null, "다 했어요"))
        assertEquals("다 했어요", OverlayTexts.compose(ko, Mood.DONE, act, plan, null, "다 했어요"))
    }

    /** 폭 200dp − 여백·12sp 한글 기준 한 줄 약 15자([TextFit]). 모든 상태·작업 승인 유무·긴 동작 글에서 말풍선 2줄 안에 들어가고 상태 줄이 가려지지 않는다(M-3). */
    @Test fun everyMoodFitsTwoVisualLinesAndKeepsTheStateLineVisible() {
        // FR-010·AC-015: 한국어·영어 모두 한 줄 15단위·최대 2줄(영어는 글자 폭이 달라 따로 센다, T-2)
        for (texts in listOf(TestTexts.ko, TestTexts.en)) everyMoodFits(texts)
    }

    private fun everyMoodFits(ko: io.github.yesman9692.errandy.safety.text.SafetyTexts) {
        val actions = listOf("", "'카카오톡' 앱에서 '전송' 누르기", "'쿠팡이츠' 앱에서 '결제하기 22,900원' 누르기 아주 긴 동작 이름", "a".repeat(80))
        val plans = listOf(null,
            PlanStatusLine.fit(ko.get(R.string.safety_overlay_plan_head), listOf(ko.get(R.string.safety_overlay_plan_part, ko.get(R.string.safety_overlay_use_send), 1, 3)), ko.get(R.string.safety_overlay_plan_minutes, 9)),
            PlanStatusLine.fit(ko.get(R.string.safety_overlay_plan_head), listOf(ko.get(R.string.safety_overlay_plan_part, ko.get(R.string.safety_overlay_use_pay), 0, 2), ko.get(R.string.safety_overlay_plan_part, ko.get(R.string.safety_overlay_use_send), 0, 3), ko.get(R.string.safety_overlay_plan_part, ko.get(R.string.safety_overlay_use_post), 0, 1), ko.get(R.string.safety_overlay_plan_part, ko.get(R.string.safety_overlay_use_delete), 0, 1)), ko.get(R.string.safety_overlay_plan_minutes, 12)))
        val errors = listOf("denied_by_policy", "app_not_found", "approval_denied", "approval_timeout", "no_target_window", "stale_screen", "action_failed", "locked", "accessibility_off", "미지의 코드").map { OverlayTexts.errorReason(it) }
        for (plan in plans) {
            if (plan != null) assertTrue("승인 줄은 한 줄: $plan", TextFit.visualLines(plan) == 1)
            for (act in actions) for (mood in listOf(Mood.WORKING, Mood.THINKING, Mood.WAITING_REPLY)) {
                val t = OverlayTexts.compose(ko, mood, act, plan, null, "다 했어요")
                assertTrue("$mood/$plan/$act → '$t' (${TextFit.visualLines(t)}줄)", TextFit.fits(t))
                if (plan != null) assertTrue("승인 줄이 있어도 상태·동작 줄은 한 줄로 보인다: $t", t.split('\n').all { TextFit.visualLines(it) == 1 })
            }
            for (r in errors) {
                val t = OverlayTexts.compose(ko, Mood.ERROR, "x", plan, r, "다 했어요")
                assertTrue("ERROR → '$t'", TextFit.fits(t))
                assertTrue(t.split('\n').all { TextFit.visualLines(it) == 1 })
            }
        }
        assertTrue("시간 초과 안내는 두 줄 안", TextFit.fits(OverlayTexts.closeText(ko, CloseKind.TIMEOUT, "다 했어요")))
        for (c in listOf(OverlayTexts.thinking(ko), OverlayTexts.waitingReply(ko), OverlayTexts.waitingReplyHint(ko), OverlayTexts.workingHint(ko), OverlayTexts.workingFallback(ko)))
            assertEquals("고정 문구는 한 줄: $c", 1, TextFit.visualLines(c))
    }

    @Test fun planLineKeepsLeadingPartsAndDropsWhatDoesNotFit() {
        assertEquals("승인 중 · 보내기 1/3 · 9분", PlanStatusLine.fit("승인 중", listOf("보내기 1/3"), "9분"))
        val many = PlanStatusLine.fit("승인 중", listOf("결제 0/2", "보내기 0/3", "게시 0/1"), "12분")
        assertTrue(many, many.startsWith("승인 중 · 결제 0/2") && TextFit.visualLines(many) == 1)
        assertFalse("넘치는 뒤쪽은 뺀다: $many", many.contains("게시"))
    }

    // ---------- 감시 창·복귀(작은 창 수명과 따로) ----------
    @Test fun guardWindowIsNinetySecondsNotFiveMinutes() {
        assertEquals(90_000L, OverlayMachine.GUARD_AFTER_MS)
        assertFalse("시작 전", m.guardWindowOpen())
        m.toolStarted(); assertTrue("도구 실행 중", m.guardWindowOpen())
        after(10 * 60_000L); assertTrue("도구가 도는 동안은 몇 분이어도", m.guardWindowOpen())
        m.toolEnded(null); assertTrue(m.guardWindowOpen())
        after(OverlayMachine.GUARD_AFTER_MS); assertTrue("90초까지", m.guardWindowOpen())
        after(1); assertFalse("90초가 지나면 작은 창이 떠 있어도 감시 창은 닫힌다", m.guardWindowOpen())
        after(2 * 60_000L); assertFalse(m.guardWindowOpen()); assertEquals("작은 창 쪽은 아직 답 기다림", Mood.WAITING_REPLY, m.mood())
        m.activity(); assertTrue("새 명령(활동)이 오면 다시 90초", m.guardWindowOpen())
        m.finished(); assertFalse(m.guardWindowOpen())
    }

    /** M-4: 모든 시각 t에서 "손대셔도 돼요"가 보이면 감시 창은 닫혀 있다(1초 간격으로 훑는다). */
    @Test fun handsOffHintOnlyShowsWhileGuardWindowIsClosed() {
        m.toolStarted(); m.toolEnded(null)
        var sawHint = false; var sawWaitingWithoutHint = false
        for (sec in 0..(6 * 60)) {
            val mood = m.mood(); val guard = m.guardWindowOpen()
            val t = OverlayTexts.compose(ko, mood, "x", null, m.errorReason(), "다 했어요", guardOpen = guard)
            if (t.contains(OverlayTexts.waitingReplyHint(ko))) { sawHint = true; assertFalse("t=${sec}s 보조 문구가 보이는데 감시 창이 열려 있다", guard) }
            if (mood == Mood.WAITING_REPLY && !t.contains(OverlayTexts.waitingReplyHint(ko))) sawWaitingWithoutHint = true
            after(1_000L)
        }
        assertTrue("90초 뒤에는 보조 문구가 보인다", sawHint)
        assertTrue("60~90초에는 보조 문구 없이 상태만", sawWaitingWithoutHint)
    }

    @Test fun humanOpenedBlockedAppTwoMinutesAfterLastCommandIsNotBounced() {
        val t0 = 5_000_000L
        val lw = io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch
        val saved = lw.sessionActive
        try {
            lw.sessionActive = { m.guardWindowOpen() }
            m.toolStarted(); lw.arm(t0)
            assertTrue("도구 실행 중이면 감시", lw.armed(t0 + 5 * 60_000L))
            m.toolEnded(null); lw.arm(t0)
            now = 1_000_000L + 60_000L
            assertTrue("마지막 명령 90초 이내: 10초 창이 지나도 감시", lw.armed(t0 + 30_000L))
            now = 1_000_000L + 2 * 60_000L
            assertFalse("2분 뒤 사람이 연 차단 앱은 되튕기지 않는다", lw.armed(t0 + 2 * 60_000L))
        } finally { lw.sessionActive = saved }
    }

    @Test fun timeoutCloseNeverReturnsToClaudeButFinishDoes() {
        assertEquals("timed_out", ReturnRules.skipReason(true, true, timedOut = true, wasActive = true, userSwitched = false, stopped = false))
        assertEquals("정상 끝은 복귀(null)", null, ReturnRules.skipReason(true, true, timedOut = false, wasActive = true, userSwitched = false, stopped = false))
        assertEquals("disabled", ReturnRules.skipReason(false, true, false, true, false, false))
        assertEquals("disabled", ReturnRules.skipReason(true, false, false, true, false, false))
        assertEquals("no_active_task", ReturnRules.skipReason(true, true, false, false, false, false))
        assertEquals("user_switched", ReturnRules.skipReason(true, true, false, true, true, false))
        assertEquals("stopped", ReturnRules.skipReason(true, true, false, true, false, true))
    }

    // ---------- 비서가 읽는 화면에 안 나온다 ----------
    @Test fun overlayWindowIsAccessibilityOverlayAndSkippedByWindowReading() {
        val root = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val overlay = java.io.File(root, "overlay/AgentOverlay.kt").readText()
        val service = java.io.File(root, "access/AgentAccessibilityService.kt").readText()
        assertTrue("작은 창은 접근성 오버레이 창 유형", overlay.contains("TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue("창 읽기는 접근성 오버레이 유형을 건너뛴다", Regex("""t == AccessibilityWindowInfo\.TYPE_ACCESSIBILITY_OVERLAY\s*\|\|""").containsMatchIn(service) &&
            service.substringAfter("fun readWindowsOrNull()").substringBefore("continue").contains("TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue("자손도 접근성에서 숨김", overlay.contains("IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS"))
    }

    @Test fun moodTextNeverComesFromScreenOrClaudeOnlyPhoneConstantsAndTheActionLine() {
        // 오류 사유·생각 중·답 기다림 글은 전부 고정 문구다(화면 글·앱 이름·Claude 글이 들어가지 않는다)
        val screenTextLikeCode = "화면의 비밀 글 com.bank.secret"
        for (c in listOf("denied_by_policy", "app_not_found", "approval_denied", "no_target_window", screenTextLikeCode)) {
            val r = ko.get(OverlayTexts.errorReason(c)!!)
            assertFalse(r, r.contains("bank") || r.contains("비밀"))
        }
        for (mood in listOf(Mood.THINKING, Mood.WAITING_REPLY, Mood.ERROR)) {
            val t = OverlayTexts.compose(ko, mood, "'은행' 앱에서 '이체' 누르기", null, OverlayTexts.errorReason("approval_denied"), "다 했어요")
            assertFalse("동작 글은 일하는 중에만: $mood", t.contains("은행") || t.contains("이체"))
        }
    }

    // ---------- 눈 ----------
    @Test fun faceFollowsExistingOverridesFirstThenMood() {
        fun f(mood: Mood, stopped: Boolean = false, paused: Boolean = false, blocked: Boolean = false, done: Boolean = false, waiting: Boolean = false) =
            OverlayFace.pick(stopped, paused, blocked, done, waiting, mood)
        assertEquals(OverlayFace.WORKING, f(Mood.WORKING)); assertEquals(OverlayFace.THINKING, f(Mood.THINKING))
        assertEquals(OverlayFace.SLEEPY, f(Mood.WAITING_REPLY)); assertEquals(OverlayFace.ERROR, f(Mood.ERROR)); assertEquals(OverlayFace.DONE, f(Mood.DONE))
        assertEquals("승인 기다림이 생각 중보다 우선", OverlayFace.WAITING, f(Mood.THINKING, waiting = true))
        assertEquals("일시정지가 우선", OverlayFace.PAUSED, f(Mood.ERROR, paused = true, waiting = true))
        assertEquals("정지가 우선", OverlayFace.STOPPED, f(Mood.THINKING, stopped = true, paused = true))
        assertEquals("차단 앱 튕김이 오류보다 우선", OverlayFace.BLOCKED, f(Mood.ERROR, blocked = true))
        assertFalse(OverlayFace.values().isEmpty())
    }

    // ---------- L-7: 코드포인트·대문자 ----------
    @Test fun textFitClipsByCodePointAndCountsUppercaseWider() {
        val emoji = "\uD83D\uDE00" // 서로게이트 쌍 한 글자(😀)
        val s = emoji.repeat(30)
        val c = TextFit.clip(s)
        assertTrue("서로게이트 쌍을 반으로 가르지 않는다", c.endsWith("…") && c.dropLast(1).all { true } && !Character.isHighSurrogate(c[c.length - 2]) && c.dropLast(1).length % 2 == 0)
        assertTrue(TextFit.units(c) <= TextFit.LINE_UNITS)
        assertEquals("쌍 하나는 한 글자 폭", TextFit.units("가"), TextFit.units(emoji), 1e-9)
        assertTrue("대문자는 소문자보다 넓다", TextFit.units("ABC") > TextFit.units("abc"))
        assertTrue("대문자만 긴 글도 넘치지 않게 잘린다", TextFit.units(TextFit.clip("ABCDEFGHIJKLMNOPQRSTUVWXYZ")) <= TextFit.LINE_UNITS)
    }
}
