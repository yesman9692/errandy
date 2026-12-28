package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.MoneyValue

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.ui.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 작업 기록·연결 기기·토큰 화면의 글(V-FR-040: 보낸 글·받는 사람·화면 글은 애초에 기록에 없다).
 * 글은 모두 제공자([UiTexts])로 풀고, 기록에 저장된 값은 글이 아니라 코드다 — 모르는 값(옛 한국어 줄)은 그대로 보여 준다(5.9).
 */
object Records {
    private val tools = mapOf(
        "phone_status" to R.string.ui_rec_tool_phone_status, "phone_screen" to R.string.ui_rec_tool_phone_screen,
        "phone_tap" to R.string.ui_rec_tool_phone_tap, "phone_type" to R.string.ui_rec_tool_phone_type,
        "phone_swipe" to R.string.ui_rec_tool_phone_swipe, "phone_navigate" to R.string.ui_rec_tool_phone_navigate,
        "phone_notifications" to R.string.ui_rec_tool_phone_notifications, "phone_reply" to R.string.ui_rec_tool_phone_reply,
        "phone_plan" to R.string.ui_rec_tool_phone_plan, "phone_finish" to R.string.ui_rec_tool_phone_finish,
        "phone_alarm" to R.string.ui_rec_tool_phone_alarm, "phone_calendar" to R.string.ui_rec_tool_phone_calendar,
        "phone_contacts" to R.string.ui_rec_tool_phone_contacts, "phone_device" to R.string.ui_rec_tool_phone_device,
        "phone_intent" to R.string.ui_rec_tool_phone_intent, "phone_settings" to R.string.ui_rec_tool_phone_settings,
        "phone_handoff" to R.string.ui_rec_tool_phone_handoff,
    )
    private val outKinds = mapOf(
        "pay" to R.string.ui_rec_out_pay, "money" to R.string.ui_rec_out_money, "send" to R.string.ui_rec_out_send,
        "post" to R.string.ui_rec_out_post, "delete" to R.string.ui_rec_out_delete, "install" to R.string.ui_rec_out_install,
        "call" to R.string.ui_rec_out_call, "contract" to R.string.ui_rec_out_contract, "account" to R.string.ui_rec_out_account,
    )
    private val outcomes = mapOf(
        "ok" to R.string.ui_rec_result_ok, "ok_marker" to R.string.ui_rec_result_ok_marker, "unauthorized" to R.string.ui_rec_result_unauthorized,
        ErrorCodes.APPROVAL_DENIED to R.string.ui_rec_result_approval_denied, ErrorCodes.APPROVAL_TIMEOUT to R.string.ui_rec_result_approval_timeout,
        ErrorCodes.DENIED_BY_POLICY to R.string.ui_rec_result_denied_by_policy, ErrorCodes.HIDDEN_SCREEN to R.string.ui_rec_result_hidden_screen,
        ErrorCodes.STOPPED_BY_USER to R.string.ui_rec_result_stopped_by_user, ErrorCodes.PAUSED_BY_USER to R.string.ui_rec_result_paused_by_user,
        "turned_off" to R.string.ui_rec_result_turned_off, ErrorCodes.READ_ONLY_MODE to R.string.ui_rec_result_read_only_mode, ErrorCodes.LOCKED to R.string.ui_rec_result_locked,
    )

    // :auth(AuthEvents)가 저장하는 연결 사건 코드. :ui는 :auth를 모르므로 같은 이름을 여기 적는다(시험이 맞춰 본다).
    private const val EVENT_CLIENT_ADDED = "client_added"
    private const val EVENT_CLIENT_REVOKED = "client_revoked"
    private const val EVENT_AUTH_FAILED = "auth_failed:"

    /** 기록의 `action`: 도구 이름·연결 사건 코드를 앱 언어 글로. 모르는 값(옛 한국어 줄 포함)은 그대로. */
    fun action(t: UiTexts, name: String): String {
        tools[name]?.let { return t.get(it) }
        return when {
            name == EVENT_CLIENT_ADDED -> t.get(R.string.ui_rec_event_client_added)
            name == EVENT_CLIENT_REVOKED -> t.get(R.string.ui_rec_event_client_revoked)
            name.startsWith(EVENT_AUTH_FAILED) ->
                name.removePrefix(EVENT_AUTH_FAILED).toIntOrNull()?.let { t.plural(R.plurals.ui_rec_event_auth_failed, it, it) } ?: name
            else -> name
        }
    }

    fun outcome(t: UiTexts, code: String): String = handoffOutcome(t, code) ?: noWindowCount(code)?.let { t.plural(R.plurals.ui_rec_result_nobio, it, it) } ?: outcomes[code]?.let { t.get(it) } ?: t.get(R.string.ui_rec_outcome_unknown, code)
    fun isOk(code: String): Boolean = code == "ok" || isHandoffEvent(code) || noWindowCount(code) != null

    /** 지문 없이 시작한 계획의 줄 `nobio:<횟수>`. */
    private fun noWindowCount(code: String): Int? = if (code.startsWith("nobio:")) code.removePrefix("nobio:").toIntOrNull() else null

    /**
     * 넘겨주기(핑퐁) 기록은 오류가 아니라 사건이다: 시작 `start:<사유>`, 끝 `end:<결과>:<걸린 초>s`. 경고 색으로 그리지 않는다.
     * (사유 코드·결과 이름·초만 있다 — Claude가 남긴 말은 기록에 없다.)
     */
    private fun isHandoffEvent(code: String) = code.startsWith("start:") || code.startsWith("end:")
    private fun handoffOutcome(t: UiTexts, code: String): String? {
        if (code.startsWith("start:")) return t.get(if (code == "start:confirm") R.string.ui_rec_handoff_asked else R.string.ui_rec_handoff_started)
        if (!code.startsWith("end:")) return null
        val p = code.split(':')
        val sec = p.getOrNull(2)?.removeSuffix("s")?.toIntOrNull()
        val extra = p.drop(3)
        // alpha.6: 묻기(`confirm`)는 답 번호만("Claude가 물어봄 · 답: 맞아요"), 인증 뒤 저절로 이어감은 `auto`. 질문·선택지 글은 기록에 없다
        val label = when {
            "auto" in extra && p.getOrNull(1) == "done" -> t.get(R.string.ui_rec_handoff_auto)
            "confirm" in extra -> {
                val ans = extra.firstOrNull { it.startsWith("answer=") }?.removePrefix("answer=")
                val n = extra.dropWhile { !it.startsWith("answer=") }.getOrNull(1)?.toIntOrNull()
                when {
                    p.getOrNull(1) == "cancelled" -> t.get(R.string.ui_rec_handoff_ans_stop)
                    p.getOrNull(1) == "timeout" -> t.get(R.string.ui_rec_handoff_timeout)
                    ans == "yes" -> t.get(R.string.ui_rec_handoff_ans_yes)
                    ans == "no" -> t.get(R.string.ui_rec_handoff_ans_no)
                    ans == "choice" && n != null -> t.get(R.string.ui_rec_handoff_ans_choice, n)
                    ans == "self" -> t.get(R.string.ui_rec_handoff_ans_self)
                    else -> t.get(R.string.ui_rec_handoff_asked)
                }
            }
            else -> t.get(
                when (p.getOrNull(1)) {
                    "done" -> R.string.ui_rec_handoff_done
                    "cancelled" -> R.string.ui_rec_handoff_cancelled
                    "timeout" -> R.string.ui_rec_handoff_timeout
                    else -> R.string.ui_rec_handoff_ended
                },
            )
        }
        return if (sec == null) label else t.get(R.string.ui_rec_outcome_seconds, label, sec)
    }

    /** "결제 · KRW 12,000" / "Payment · JPY 5,000". 나가는 동작이 아니면 null. */
    fun outText(t: UiTexts, e: ActivityEntry): String? {
        val kind = e.outKind?.let { k -> outKinds[k.lowercase(Locale.US)]?.let { t.get(it) } ?: k } ?: return null
        return kind + (e.money?.let { " · " + t.get(R.string.ui_rec_amount_by_claude, it.shown(t.region, t.get(R.string.ui_money_won, MoneyValue.number(it.amount))) { r -> t.usualMoney(it, r) }) } ?: "")
    }

    fun time(t: UiTexts, atMs: Long, zone: TimeZone = TimeZone.getDefault()): String = format(t, "HH:mm", atMs, zone)
    fun day(t: UiTexts, atMs: Long, zone: TimeZone = TimeZone.getDefault()): String = format(t, t.get(R.string.ui_rec_day_pattern), atMs, zone)

    /** 날짜 글자는 앱 언어(태그 리소스)로 찍는다 — 폰 기본 로캘이 아랍어여도 숫자는 ASCII(T-8). */
    private fun format(t: UiTexts, pattern: String, atMs: Long, zone: TimeZone) =
        SimpleDateFormat(pattern, Locale.forLanguageTag(t.get(R.string.ui_rec_locale_tag))).apply { timeZone = zone }.format(Date(atMs))

    fun clientLine(t: UiTexts, c: ConnectedClient, zone: TimeZone = TimeZone.getDefault()): String {
        val kind = t.get(if (c.kind == ClientKind.BEARER) R.string.ui_rec_client_token else R.string.ui_rec_client_login)
        val made = t.get(R.string.ui_rec_client_made, day(t, c.createdAtMs, zone), time(t, c.createdAtMs, zone))
        val used = c.lastUsedAtMs?.let { t.get(R.string.ui_rec_client_last_used, day(t, it, zone), time(t, it, zone)) } ?: t.get(R.string.ui_rec_client_unused)
        return "$kind · ${t.get(R.string.ui_fs_scope_value, scopes(t, c.scopes))}\n$made · $used"
    }

    fun scopes(t: UiTexts, s: Set<Scope>): String =
        if (s == setOf(Scope.READ)) t.get(R.string.ui_rec_scope_view_only) else listOfNotNull(
            R.string.ui_rec_scope_read.takeIf { Scope.READ in s }, R.string.ui_rec_scope_act.takeIf { Scope.ACT in s },
            R.string.ui_rec_scope_direct_write.takeIf { Scope.DIRECT_WRITE in s },
        ).joinToString("·") { t.get(it) }

    /** Claude Code에 붙이는 명령 한 줄. 토큰 글자는 [token]에서 바로 붙이고, 화면을 떠날 때 호출한 쪽이 지운다. */
    fun claudeCommand(url: String, token: CharArray): CharArray {
        val head = "claude mcp add --transport http errandy $url --header \"Authorization: Bearer ".toCharArray()
        val out = CharArray(head.size + token.size + 1)
        head.copyInto(out)
        token.copyInto(out, head.size)
        out[out.size - 1] = '"'
        return out
    }

    /** 주소가 셸에서 문제를 일으키지 않는 http(s) 주소인가(사람이 넣은 직접 통로 주소 확인용). */
    fun isSafeUrl(url: String): Boolean = Regex("^https?://[A-Za-z0-9.\\-\\[\\]:]+(/[A-Za-z0-9._~\\-/]*)?$").matches(url)

    /** 토큰 이름: 앞뒤 공백 자르기, 비면 기본 이름. 나머지 정리는 :auth가 한다. */
    fun tokenName(t: UiTexts, input: String): String = input.trim().take(40).ifEmpty { t.get(R.string.ui_token_default_name) }
}
