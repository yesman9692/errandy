package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.HandoffClose

/** 화면 문구를 이름으로 받는 곳(안드로이드는 values 폴더들의 handoff_strings.xml, 시험은 같은 파일을 읽는 가짜). 코드에는 글자를 적지 않는다(H-FR-026). */
internal interface HandoffStrings {
    fun get(name: String): String
    /** `%1$d`가 든 문구. */
    fun fmt(name: String, n: Int): String
}

/** 사람 차례(⑥) 카드·알림에 보이는 글 묶음. 제목·이유·할 일은 폰의 고정 문구, 남긴 말(Claude 글)은 꼬리표 아래 「」 안에만 둔다(D8). */
internal class HandoffCardModel(
    val title: String, val reason: String, val todo: String,
    val noteLabel: String?, val note: String?,
    val footer: String, val left: String, val collapsed: String,
    val btnDone: String, val btnCancel: String, val btnStop: String,
    val leftMinutes: Int,
    /** 묻기 카드(reason=confirm, 고르는 중, alpha.6 5.4)인가. 그러면 아래 값들이 쓰이고 [다 했어요] 대신 선택지·[직접 할게요]가 있다. */
    val asking: Boolean = false,
    /** Claude가 준 답(테두리 단추, 꼬리표 [choicesLabel]). 비면 폰 고정 [yes]/[no]가 꼬리표 없이 나온다. */
    val choices: List<String> = emptyList(), val choicesLabel: String? = null,
    val btnYes: String = "", val btnNo: String = "", val btnSelf: String = "",
    /** 묻기 카드는 저절로 접히지 않는다(몸통을 누르면 접히고 접힌 것을 누르면 펼친다, A6-FR-006). */
    val autoCollapse: Boolean = true,
    /** 알림: 묻기는 고정 제목·본문, 단추는 [그만할래요]만(A6-FR-012). */
    val noticeTitle: String = "", val noticeText: String? = null,
)

internal object HandoffCards {
    /** 펼친 카드 글 폭: 260dp·13sp 한글 한 줄 약 17자(여백 뺀 폭) — 시험이 이 값으로 고정 문구가 3줄 안에 드는지 본다. */
    const val CARD_LINE_UNITS = 17.0
    /** 카드가 펼친 채로 보이는 시간 — 지나면 접힌 모양(은행 앱 단추를 가리지 않게, H-FR-015). */
    const val AUTO_COLLAPSE_MS = 10_000L
    /** 끝 문구가 보이는 시간(다 했어요·그만) / 시간 초과는 글이 길어 조금 더. */
    const val END_SHOW_MS = 3_000L
    const val END_SHOW_TIMEOUT_MS = 5_000L

    fun leftMinutes(leftS: Long): Int = ((leftS + 59) / 60).toInt().coerceAtLeast(0)

    fun reasonKey(reason: String) = "h_reason_$reason"
    fun todoKey(reason: String) = "h_todo_$reason"

    /**
     * [ask]는 이미 [io.github.yesman9692.errandy.contracts.HandoffAsk]로 정리된 글(없으면 null).
     * [choices]는 묻기 카드에서 Claude가 준 답(정리된 글). [asking]이 참이면(reason=confirm이고 아직 고르는 중) 묻기 카드 모양이다.
     * [asking]이 거짓인 `confirm`은 [직접 할게요]를 눌러 사람 차례로 바뀐 모양이다(이유·할 일은 `other`와 같고 질문은 꼬리표 아래 남는다).
     */
    fun model(reason: String, ask: String?, leftS: Long, st: HandoffStrings, choices: List<String> = emptyList(), asking: Boolean = false,
        /** 폰이 아는 까닭(SA-FR-123). 있으면 카드·알림 첫 줄이 이 까닭, 둘째 줄이 해 달라는 일이다. null이면 [reason]의 글. */
        why: io.github.yesman9692.errandy.safety.policy.HandoffWhy? = null): HandoffCardModel {
        val min = leftMinutes(leftS)
        if (reason == "confirm" && asking) {
            return HandoffCardModel(
                title = st.get("h_title_confirm"), reason = st.get("h_reason_confirm"), todo = st.get("h_todo_confirm"),
                noteLabel = ask?.let { st.get("h_question_label") }, note = ask?.let { "\u300C$it\u300D" },
                footer = st.get("h_footer_confirm"), left = st.fmt("h_left", min), collapsed = st.get("h_collapsed_confirm"),
                btnDone = st.get("h_btn_done"), btnCancel = st.get("h_btn_cancel"), btnStop = st.get("h_btn_stop"), leftMinutes = min,
                asking = true, choices = choices, choicesLabel = if (choices.isEmpty()) null else st.get("h_choices_label"),
                btnYes = st.get("h_btn_yes"), btnNo = st.get("h_btn_no"), btnSelf = st.get("h_btn_self"),
                autoCollapse = false, noticeTitle = st.get("h_notice_title_confirm"), noticeText = st.get("h_notice_text_confirm"),
            )
        }
        val r = if (reason in REASONS && reason != "confirm") reason else "other" // [직접 할게요] 뒤의 묻기 카드는 `other` 문구
        return HandoffCardModel(
            title = st.get("h_title"), reason = st.get(if (why != null) "h_why_${why.key}" else reasonKey(r)), todo = st.get(if (why != null) "h_do_${why.key}" else todoKey(r)),
            noteLabel = ask?.let { st.get("h_note_label") }, note = ask?.let { "\u300C$it\u300D" },
            footer = st.get("h_footer"), left = st.fmt("h_left", min), collapsed = st.fmt("h_collapsed", min),
            btnDone = st.get("h_btn_done"), btnCancel = st.get("h_btn_cancel"), btnStop = st.get("h_btn_stop"), leftMinutes = min,
            noticeTitle = st.get("h_notice_title"),
        )
    }

    private val REASONS = io.github.yesman9692.errandy.contracts.HandoffReasons.ALL.toSet()
}

/**
 * 막힘 안내(④ 강화, H-FR-023·024, spec 5.7 둘째 표): 폰이 아는 오류 코드 + `block_reason`만으로 "이유 / 할 일" 두 줄을 고른다. 화면 글·앱 이름은 쓰지 않는다.
 * 표에 없는 코드는 null(기존 한 줄·15초). 관문·감시·타이머는 건드리지 않는 순수 표시 규칙이다.
 */
internal object HandoffGuide {
    /** 두 줄을 보이는 시간(다음 도구가 시작되기 전까지). 그 밖의 막힘은 기존 15초. */
    const val HOLD_MS = 60_000L

    /** 문구 이름의 가운데 부분(`h_guide_<key>_why`·`_todo`). */
    fun key(code: String?, blockReason: String?, openRefusedBlocked: Boolean = false): String? = when (code) {
        ErrorCodes.LOCKED -> "locked"
        ErrorCodes.DENIED_BY_POLICY -> when (blockReason) {
            BlockReasons.PROTECTED_SCREEN -> "protected"
            BlockReasons.SYSTEM_UI_COVERING -> "systemui"
            BlockReasons.BLOCKED_APP -> "blocked"
            BlockReasons.NOTICE_PANEL -> "notice" // alpha.5 10번: 알림창이 기다려도 안 닫혔다(사용자가 알림을 보는 중일 수 있다)
            else -> null // block_reason 없음 = 사람 전용 단추·정책 한도: 기존 한 줄
        }
        ErrorCodes.HIDDEN_SCREEN -> when (blockReason) {
            BlockReasons.BLOCKED_APP -> "blocked"
            BlockReasons.NOTICE_PANEL -> "notice" // alpha.5 10번: 읽기가 알림창 때문에 끝내 가려졌다
            else -> null
        }
        ErrorCodes.APP_BLOCKED -> "notfound"
        ErrorCodes.APP_NOT_FOUND -> if (openRefusedBlocked) "notfound" else null // 설치 안 됨은 기존 한 줄
        ErrorCodes.PERMISSION_MISSING -> "permission"
        ErrorCodes.BLOCKLIST_UNCONFIRMED -> "blocklist"
        ErrorCodes.READ_ONLY_MODE -> "readonly"
        else -> null
    }

    val ALL_KEYS: List<String> = listOf("locked", "protected", "systemui", "blocked", "notfound", "permission", "blocklist", "readonly", "notice")

    fun text(key: String, st: HandoffStrings): String = st.get("h_guide_${key}_why") + "\n" + st.get("h_guide_${key}_todo")
}

/** [다 했어요] 때 폰이 할 일(H-FR-018·030, 순수 규칙). */
internal enum class DoneStep {
    /** 기다리는 Claude가 있다 + 직접 하시기로 한(또는 여쭤볼 수 없는) 차단 앱이 앞: 토스트·표시 없이 조용히 홈으로 한 번 나간다. */
    HOME_QUIET,
    /** 기다리는 Claude가 없다: 끝 문구를 "Claude에게 '계속'이라고 말해 주세요"로 바꾸고 Claude 앱을 앞으로 가져온다(설정 K21이 켜져 있을 때). */
    BRING_CLAUDE,
    /** 기다리는 Claude가 있다 + 허용 앱(또는 화면 그대로): 화면을 건드리지 않는다. Claude 앱으로도 돌아가지 않는다. */
    NONE,
}

internal object HandoffDoneRules {
    fun step(hasRecentWaiter: Boolean, leaveApp: Boolean): DoneStep = when {
        !hasRecentWaiter -> DoneStep.BRING_CLAUDE
        leaveApp -> DoneStep.HOME_QUIET
        else -> DoneStep.NONE
    }

    /** 끝났을 때 카드에 잠깐 보이는 글의 이름. 카드가 없는 끝(정지·finish·끊김)은 null. */
    fun endTextKey(close: HandoffClose, step: DoneStep): String? = when (close) {
        HandoffClose.DONE -> if (step == DoneStep.BRING_CLAUDE) "h_end_tell_claude" else "h_end_done"
        HandoffClose.CANCELLED -> "h_end_cancel"
        HandoffClose.TIMEOUT -> "h_end_timeout"
        else -> null
    }

    /**
     * 사람 차례가 끝난 뒤 기다리는 Claude가 있나(개정 1 M-2·M-10): [다 했어요]에 기다리는 Claude가 있을 때만 참.
     * 그만두기·시간 초과·finish·끊김·서버 종료·정지는 기다리는 쪽이 없으니 다음 조작 명령이 [arm]할 때까지 90초 작업 창을 켜지 않는다(사람이 쓰던 앱을 끝 문구 동안 튕기지 않게).
     */
    fun claudeWaitingAfter(close: HandoffClose, step: DoneStep): Boolean = close == HandoffClose.DONE && step != DoneStep.BRING_CLAUDE

    /** Claude 앱을 앞으로 가져오나: 기다리는 Claude가 없어서 [다 했어요]를 받을 쪽이 없고, K21 복귀 설정이 켜져 있을 때만. */
    fun bringClaudeToFront(step: DoneStep, returnSettingOn: Boolean): Boolean = step == DoneStep.BRING_CLAUDE && returnSettingOn
}

/** phone_finish 때 화면 쪽(작은 창 닫기·Claude 앱 복귀)을 건드려도 되나(개정 1 M-5, 순수 규칙). */
internal object HandoffFinishRules {
    /**
     * 사람 차례가 아직 진행 중이면 이 finish는 **소유 기기가 아닌** 기기의 것이다(소유 기기의 finish는 엔진이 먼저 넘겨주기를 거둔다).
     * 그때는 작업 승인만 끝내고 카드·작은 창·Claude 앱 복귀는 건드리지 않는다 - 은행 앱 위로 Claude 앱이 올라와 사람이 쓰던 화면을 빼앗지 않게.
     */
    fun touchesScreen(handoffRunning: Boolean): Boolean = !handoffRunning
}
