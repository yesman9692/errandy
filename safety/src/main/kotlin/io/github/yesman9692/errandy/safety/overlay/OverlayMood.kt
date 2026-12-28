package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.TextFit
import io.github.yesman9692.errandy.safety.text.SafetyTexts

/**
 * 작은 창이 "지금 무슨 상태인지" 보이는 표정·말풍선(실기 피드백 9번). 폰이 아는 사실(도구가 도는 중인가·마지막 도구가 끝난 지 얼마나 됐나·마지막 결과 코드)만으로 정한다.
 * Claude가 쓴 글·화면 글·앱 쪽 글은 쓰지 않는다. 순수 코드라 가짜 시계로 시험한다.
 *
 * 전환: 도구 실행 중 [WORKING] → 도구가 끝난 지 [OverlayMachine.THINK_AFTER_MS] 뒤 [THINKING] → [OverlayMachine.WAIT_AFTER_MS] 뒤 [WAITING_REPLY].
 * 마지막 도구가 오류면 끝난 직후 [OverlayMachine.ERROR_HOLD_MS] 동안 [ERROR]. `phone_finish`·작업 끝은 [DONE]. 다음 도구가 시작되면 [WORKING]으로 돌아간다.
 * 승인 기다림·일시정지·정지·차단 앱 튕김은 이 틀 밖(기존 표시)이 우선한다.
 */
internal enum class Mood { WORKING, THINKING, WAITING_REPLY, ERROR, DONE }

internal class OverlayMachine(private val clock: () -> Long) {
    companion object {
        /** 마지막 도구 응답 뒤 이만큼 지나면 "생각 중". */
        const val THINK_AFTER_MS = 3_000L
        /** 이만큼 도구 호출이 없으면 "Claude 쪽을 확인해 주세요". */
        const val WAIT_AFTER_MS = 60_000L
        /** 마지막 도구가 오류로 끝난 뒤 사유를 보여 주는 시간. 지나면 시간 경과에 따라 생각 중·기다림으로. */
        const val ERROR_HOLD_MS = 15_000L
        /**
         * 마지막 명령 뒤 이만큼 조용하면 작업을 끝내고 작은 창을 닫는다(K21; 90초 → 5분, 2026-12-18 결정). 답 기다림(60초)부터 졸린 눈이 이 사이에 보이게 [WAIT_AFTER_MS]보다 한참 길다.
         * 작업 승인(5.17)이 살아 있는 동안은 10분. 이 시간이 지나도 `phone_finish`가 없었으면 "다 했어요"가 아니라 [CloseKind.TIMEOUT] 표시로 닫는다.
         */
        const val CLOSE_AFTER_MS = 5 * 60_000L
        const val CLOSE_AFTER_PLAN_MS = 10 * 60_000L
        /**
         * 차단 앱 되튕김 감시 창(LaunchGuard)이 "작업 중"으로 보는 시간: 도구 실행 중이거나 마지막 명령이 끝난 뒤 이만큼까지. 작은 창이 떠 있는 시간([CLOSE_AFTER_MS])과 **따로**다 —
         * 작은 창이 "손대셔도 돼요"라고 말하는 동안(90초~)에는 사람이 연 차단 앱을 되튕기지 않는다. 60~90초 사이는 "Claude 쪽을 확인해 주세요"만 보이고 보조 문구는 이 창이 닫힌 뒤에 붙는다(M-4).
         */
        const val GUARD_AFTER_MS = 90_000L
    }

    private var running = 0
    private var lastEnd = -1L
    private var lastError: String? = null
    /** 막힘 안내(④ 강화)용: 마지막 오류의 화면 막힘 이유(폰이 아는 [io.github.yesman9692.errandy.contracts.BlockReasons] 값)와 "앱 열기 거절이 차단·미허용 때문"인지. */
    private var lastBlock: String? = null
    private var lastOpenBlocked = false
    private var done = false

    /** 조작·읽기 도구가 시작됐다. */
    @Synchronized fun toolStarted() { running++; done = false }

    /** 도구가 끝났다. [errorCode]가 있으면 마지막 결과가 오류(폰이 아는 코드). 시작 없이 끝난 읽기 도구는 실행 수를 줄이지 않는다. */
    @Synchronized fun toolEnded(errorCode: String?) {
        if (running > 0) running--
        lastEnd = clock(); lastError = errorCode; lastBlock = null; lastOpenBlocked = false; done = false
    }

    /**
     * 도구가 실행되기 전에 거절됐거나(읽기 전용·속도 제한·정책 거부·승인 거절 등) 결과가 오류였다. 다른 도구가 돌고 있으면 무시한다.
     * 일시정지·정지 코드는 [OverlayTexts.errorReason]이 null이라 막힘 표정이 되지 않는다(그쪽은 전용 표시가 우선).
     */
    @Synchronized fun failed(errorCode: String, blockReason: String? = null, openRefusedBlocked: Boolean = false) {
        if (OverlayTexts.errorReason(errorCode) == null) return
        if (running == 0) { lastEnd = clock(); lastError = errorCode; lastBlock = blockReason; lastOpenBlocked = openRefusedBlocked; done = false }
    }

    /** 도구 호출이 들어왔다는 사실만 있는 활동(직행 도구·읽기 시작 등): 실행 수는 건드리지 않고, 도구가 돌고 있지 않을 때만 "마지막 활동" 시각을 갱신한다. 이전 오류 표시는 걷는다. */
    @Synchronized fun activity() { if (running == 0 && lastEnd >= 0) { lastEnd = clock(); lastError = null; lastBlock = null; lastOpenBlocked = false } }

    /** `phone_finish`(또는 작업 끝)가 왔다. */
    @Synchronized fun finished() { done = true; running = 0 }

    @Synchronized fun reset() { running = 0; lastEnd = -1L; lastError = null; lastBlock = null; lastOpenBlocked = false; done = false }

    @Synchronized fun mood(): Mood {
        if (done) return Mood.DONE
        if (running > 0 || lastEnd < 0) return Mood.WORKING
        val since = clock() - lastEnd
        return when {
            lastError != null && OverlayTexts.errorReason(lastError) != null && since < holdMs() -> Mood.ERROR
            since < THINK_AFTER_MS -> Mood.WORKING
            since < WAIT_AFTER_MS -> Mood.THINKING
            else -> Mood.WAITING_REPLY
        }
    }

    /** 되튕김 감시가 "작업 중"으로 볼 때인가: 도구 실행 중이거나 마지막 명령(도구 끝·실패·활동)이 [GUARD_AFTER_MS] 안. 끝났거나 시작 전이면 false. */
    @Synchronized fun guardWindowOpen(): Boolean = !done && (running > 0 || (lastEnd >= 0 && clock() - lastEnd <= GUARD_AFTER_MS))

    @Synchronized fun errorReason(): Int? = lastError?.let { OverlayTexts.errorReason(it) }

    /** 사람이 풀 수 있는 막힘이면 두 줄 안내의 문구 이름([HandoffGuide.key]), 아니면 null. */
    @Synchronized fun guideKey(): String? = lastError?.let { HandoffGuide.key(it, lastBlock, lastOpenBlocked) }

    /** 막힘 표시를 보이는 시간: 두 줄 안내는 60초(다음 도구 시작 전까지), 그 밖은 기존 15초. */
    private fun holdMs(): Long = if (HandoffGuide.key(lastError, lastBlock, lastOpenBlocked) != null) HandoffGuide.HOLD_MS else ERROR_HOLD_MS
}

/**
 * 작업이 끝날 때 Claude 앱으로 되돌아갈지(순수 규칙, 시험용). 돌아가지 않는 사유를 돌려주고, 돌아가야 하면 null.
 * **시간 초과로 닫힐 때는 돌아가지 않는다**(`timed_out`): 한동안 요청이 없었으니 사용자가 이미 폰을 쓰고 있을 수 있다 — 작은 창만 조용히 닫는다.
 * `phone_finish`·정상 끝에서는 기존대로 돌아간다.
 */
internal object ReturnRules {
    fun skipReason(returnRequested: Boolean, settingOn: Boolean, timedOut: Boolean, wasActive: Boolean, userSwitched: Boolean, stopped: Boolean): String? = when {
        !returnRequested || !settingOn -> "disabled"
        timedOut -> "timed_out"
        !wasActive -> "no_active_task"
        userSwitched -> "user_switched"
        stopped -> "stopped"
        else -> null
    }
}

/** 작은 창이 닫히는 이유: `phone_finish`로 끝남(웃는 눈 "다 했어요") / 한동안 요청이 없어 시간 초과로 닫음(졸린 눈 + 안내, 웃는 눈 금지). */
internal enum class CloseKind { DONE, TIMEOUT }

/**
 * 말풍선 글. 폰이 만든 고정 문구뿐이다(오류 코드 → 사람 말). 12sp·글 칸 200dp·최대 2줄이라 **한 줄 약 15자**([TextFit.LINE_UNITS])에 들어가게 짧게 쓴다(시험이 확인).
 * 줄 구성: 일하는 중 = 작업 승인 줄(있으면) 다음 지금 동작 / 생각 중·답 기다림·막힘 = **상태 줄이 첫 줄**, 둘째 줄은 작업 승인 줄(있으면) 아니면 보조 한마디.
 */
internal object OverlayTexts {
    fun workingFallback(t: SafetyTexts): String = t.get(R.string.a_overlay_working)
    fun workingHint(t: SafetyTexts): String = t.get(R.string.safety_overlay_working_hint)
    fun thinking(t: SafetyTexts): String = t.get(R.string.safety_overlay_thinking)
    fun waitingReply(t: SafetyTexts): String = t.get(R.string.safety_overlay_waiting_reply)
    fun waitingReplyHint(t: SafetyTexts): String = t.get(R.string.safety_overlay_waiting_reply_hint)
    fun timeoutClose(t: SafetyTexts): String = t.get(R.string.safety_overlay_timeout_close)
    fun genericError(t: SafetyTexts): String = t.get(R.string.safety_overlay_err_generic)

    /** 닫을 때 보이는 글. 끝남은 "다 했어요"([doneText]), 시간 초과는 [timeoutClose](두 줄까지). */
    fun closeText(t: SafetyTexts, kind: CloseKind, doneText: String): String = if (kind == CloseKind.DONE) doneText else timeoutClose(t)

    /**
     * 오류 코드를 사람 말의 글 번호로(한 줄에 들어가게 짧게). 화면 글·앱 이름은 쓰지 않는다. 정지·일시정지는 기존 표시가 따로 있어 null(= 오류 표정을 띄우지 않는다). 코드를 모르면 일반 문구.
     * 글이 아니라 번호를 돌려주므로 막힘 판정(null 여부)은 언어와 무관하다.
     */
    fun errorReason(code: String?): Int? = when (code) {
        null -> null
        "stopped_by_user", "paused_by_user" -> null
        "handoff_pending", "handoff_cancelled", "handoff_timeout", "handoff_cooldown" -> null // 사람 차례(⑥) 표시가 따로 있다 — 막힘(④)을 만들지 않는다
        "denied_by_policy" -> R.string.safety_overlay_err_denied
        "app_not_found", "app_blocked" -> R.string.safety_overlay_err_app_not_found
        "approval_denied" -> R.string.safety_overlay_err_approval_denied
        "approval_timeout" -> R.string.safety_overlay_err_approval_timeout
        "no_target_window" -> R.string.safety_overlay_err_no_window
        "stale_screen", "target_changed", "selector_not_found" -> R.string.safety_overlay_err_screen_changed
        "action_failed", "not_editable", "no_input_focus", "ime_unavailable", "screenshot_failed" -> R.string.safety_overlay_err_action_failed
        "locked" -> R.string.safety_overlay_err_locked
        "accessibility_off" -> R.string.safety_overlay_err_accessibility
        else -> R.string.safety_overlay_err_generic
    }

    /**
     * [action]은 폰이 만든 "지금 동작" 문구(`WorkSession.note`). [planLine]은 [io.github.yesman9692.errandy.safety.policy.PlanStatusLine.of](한 줄).
     * [guardOpen]은 되튕김 감시 창이 열려 있나([OverlayMachine.guardWindowOpen]). **"손대셔도 돼요"는 감시 창이 닫힌 뒤(`!guardOpen`)에만** 붙인다 —
     * 60~90초에는 아직 사람이 연 차단 앱을 되튕기므로 "손대도 된다"고 말하면 안 된다(M-4). 기본값 true = 보조 문구를 붙이지 않는 안전한 쪽.
     */
    fun compose(t: SafetyTexts, mood: Mood, action: String, planLine: String?, errorReason: Int?, doneText: String, guardOpen: Boolean = true, guide: String? = null): String {
        // 두 줄 안내(이유 / 할 일)가 보이는 동안에는 작업 승인 줄을 뺀다(H-FR-023). 60초가 지나면 기존 규칙으로 돌아간다
        if (mood == Mood.ERROR && guide != null) return guide
        val plan = planLine?.let { TextFit.clip(it) }
        if (mood == Mood.DONE) return doneText
        if (mood == Mood.WORKING) {
            val a = action.ifBlank { workingFallback(t) }
            return when {
                plan != null -> "$plan\n${TextFit.clip(a)}"
                TextFit.units(a) <= TextFit.LINE_UNITS -> "$a\n${workingHint(t)}"
                else -> TextFit.clip(a, 2 * TextFit.LINE_UNITS) // 긴 동작 글은 두 줄을 다 쓰고 보조 한마디는 뺀다
            }
        }
        val state: String; val hint: String?
        when (mood) {
            Mood.THINKING -> { state = thinking(t); hint = null }
            Mood.WAITING_REPLY -> { state = waitingReply(t); hint = if (guardOpen) null else waitingReplyHint(t) }
            else -> { state = errorReason?.let { t.get(it) } ?: genericError(t); hint = null }
        }
        return when {
            plan != null -> "$state\n$plan" // 상태 줄이 첫 줄, 작업 승인 줄이 둘째 줄
            hint != null -> "$state\n$hint"
            else -> state
        }
    }
}
