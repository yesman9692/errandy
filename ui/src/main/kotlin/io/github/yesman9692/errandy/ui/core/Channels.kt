package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.ui.R

/** 통로 카드 글(설계서 1.2). 카드마다 "내 폰 화면 내용이 지나가는 곳"을 적는다. */
data class ChannelCard(
    val kind: ChannelKind,
    val title: String,
    val passesThrough: String,
    /** claude.ai(폰 앱·웹)에서 쓸 수 있나 — https 공개 주소가 있어야 한다. */
    val forClaudeAi: Boolean,
    val advanced: Boolean,
)

object Channels {
    /** 통로 카드 다섯 장(Cloudflare 고정 터널은 첫 공개에서 뺐다, HR-FR-58)(정해진 순서). 글은 [t]의 지금 앱 언어. 브랜드 이름(ngrok·Cloudflare)은 번역하지 않는다. */
    fun cards(t: UiTexts): List<ChannelCard> = listOf(
        ChannelCard(ChannelKind.NGROK, "ngrok", "ngrok", true, false),
        ChannelCard(ChannelKind.CLOUDFLARE_QUICK, t.get(R.string.ui_chan_quick_title), "Cloudflare", true, false),
        ChannelCard(ChannelKind.WIFI, t.get(R.string.ui_chan_wifi_title), t.get(R.string.ui_chan_wifi_passes), false, false),
        ChannelCard(ChannelKind.VPN, t.get(R.string.ui_chan_vpn_title), t.get(R.string.ui_chan_vpn_passes), false, true),
        ChannelCard(ChannelKind.USER_TUNNEL, t.get(R.string.ui_chan_user_title), t.get(R.string.ui_chan_user_passes), true, true),
    )

    /** 이 빌드·기기에서 쓸 수 있는 카드만, 정해진 순서로. */
    fun available(t: UiTexts, supported: Set<ChannelKind>): List<ChannelCard> = cards(t).filter { it.kind in supported }

    fun card(t: UiTexts, kind: ChannelKind): ChannelCard = cards(t).firstOrNull { it.kind == kind }
        // 옛 버전에서 저장된 고정 터널 설정이 남아 있어도 글은 그리게 한다(여는 코드는 없다)
        ?: ChannelCard(kind, "Cloudflare", "Cloudflare", true, true)

    /** [TunnelErrors]의 모든 코드에 안내가 있어야 한다(시험). */
    fun errorText(t: UiTexts, reason: String, detail: String? = null): String = when (reason) {
        TunnelErrors.PORT_IN_USE -> t.get(R.string.ui_chan_err_port_in_use)
        TunnelErrors.NO_INTERFACE -> t.get(R.string.ui_chan_err_no_interface)
        TunnelErrors.BAD_PUBLIC_URL -> t.get(R.string.ui_chan_err_bad_public_url)
        TunnelErrors.SECRET_MISSING -> t.get(R.string.ui_chan_err_secret_missing)
        TunnelErrors.AUTH_REJECTED -> t.get(R.string.ui_chan_err_auth_rejected)
        TunnelErrors.QUOTA_EXCEEDED -> t.get(R.string.ui_ngrok_err_quota_exceeded)
        TunnelErrors.ADDRESS_IN_USE -> t.get(R.string.ui_ngrok_err_address_in_use)
        TunnelErrors.AGENT_LIMIT -> t.get(R.string.ui_ngrok_err_agent_limit)
        TunnelErrors.RATE_LIMITED -> t.get(R.string.ui_chan_err_rate_limited)
        TunnelErrors.BINARY_MISSING -> t.get(R.string.ui_chan_err_binary_missing)
        // 번호를 아는 그 밖의 ngrok 오류는 글 끝에 번호를 붙인다(NG-FR-34): "(ERR_NGROK_1234)"
        TunnelErrors.START_FAILED -> t.get(R.string.ui_chan_err_start_failed).let { base -> if (detail.isNullOrEmpty()) base else t.get(R.string.ui_ngrok_err_with_number, base, detail) }
        TunnelErrors.PROCESS_DIED -> t.get(R.string.ui_chan_err_process_died)
        TunnelErrors.NETWORK -> t.get(R.string.ui_chan_err_network)
        TunnelErrors.TIMEOUT -> t.get(R.string.ui_chan_err_timeout)
        TunnelErrors.UNSUPPORTED -> t.get(R.string.ui_chan_err_unsupported)
        TunnelErrors.INTERNAL -> t.get(R.string.ui_chan_err_internal)
        else -> t.get(R.string.ui_chan_err_unknown, reason)
    }

    /** 통로 상태 한 줄. */
    fun stateLine(t: UiTexts, state: ChannelState): String = when (state) {
        ChannelState.Off -> t.get(R.string.ui_chan_state_off)
        is ChannelState.Starting -> t.get(R.string.ui_chan_state_starting, card(t, state.kind).title)
        is ChannelState.Up -> t.get(R.string.ui_chan_state_up, card(t, state.kind).title)
        is ChannelState.Failed -> errorText(t, state.reason, state.detail)
    }

    /** 통로 상태가 가리키는 통로 종류(꺼짐이면 null). */
    fun kindOf(state: ChannelState): ChannelKind? = when (state) {
        ChannelState.Off -> null
        is ChannelState.Starting -> state.kind
        is ChannelState.Up -> state.kind
        is ChannelState.Failed -> state.kind
    }

    fun plainHttpNote(t: UiTexts): String = t.get(R.string.ui_chan_plain_http_note)

    /** 빠른 터널은 새 주소가 DNS에 잡히는 데 실측 7~15분이 걸렸다(P4). */
    fun quickWaitNote(t: UiTexts): String = t.get(R.string.ui_chan_quick_wait_note)

    fun startingNote(t: UiTexts, state: ChannelState): String? =
        quickWaitNote(t).takeIf { state is ChannelState.Starting && state.kind == ChannelKind.CLOUDFLARE_QUICK }

    /**
     * 켜기·끄기 요청을 지금 받아도 되나. [inFlight] = 앞 요청이 아직 안 돌아옴. 통로가 '여는 중'이면 몇 분씩
     * 걸리므로 그동안에도 취소하거나 다른 길로 바꿀 수 있어야 한다(:app은 앞 요청을 취소하고 이어 간다).
     */
    fun acceptsRequest(state: ChannelState, inFlight: Boolean): Boolean =
        !inFlight || state is ChannelState.Starting || state is ChannelState.Failed

    /** Claude에게 알려 줄 주소(끝에 /mcp). 켜져 있지 않으면 null. */
    fun mcpUrl(state: ChannelState): String? {
        if (state !is ChannelState.Up) return null
        val base = state.publicBaseUrl?.trimEnd('/') ?: "http://${state.bindAddress}:${state.port}"
        return "$base/mcp"
    }

    /** V-FR-049: ngrok 월 사용량 글. 80% 넘으면 [TunnelUsage.warn]. */
    fun usageText(t: UiTexts, u: TunnelUsage): String {
        val parts = ArrayList<String>()
        parts += u.requestLimit?.let { t.get(R.string.ui_chan_usage_requests_limit, grouped(u.requests), grouped(it)) }
            ?: t.get(R.string.ui_chan_usage_requests, grouped(u.requests))
        parts += u.bytesOutLimit?.let { t.get(R.string.ui_chan_usage_data_limit, megabytes(u.bytesOut), megabytes(it)) }
            ?: t.get(R.string.ui_chan_usage_data, megabytes(u.bytesOut))
        // 앱이 센 값은 이 앱의 몫만이다 — 같은 계정을 다른 곳에서도 쓰면 실제는 더 많다(NG-FR-42)
        return parts.joinToString(" · ") + " (" + t.get(R.string.ui_ngrok_usage_by_app) + ")" + if (u.warn) " — " + t.get(R.string.ui_chan_usage_warn) else ""
    }

    private fun megabytes(b: Long): String = "${grouped(b / (1024 * 1024))}MB"

    fun grouped(n: Long): String = String.format(java.util.Locale.US, "%,d", n)
}
