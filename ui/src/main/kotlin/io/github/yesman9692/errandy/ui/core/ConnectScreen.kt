package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.R

/** 연결 화면·연결 방식 화면의 글과 규칙(시안 14·17·18·19). 순수 코틀린. */
object ConnectScreen {
    /** 목록·스위치 줄에 쓰는 짧은 방식 이름. 브랜드 이름은 번역하지 않는다. */
    fun shortName(t: UiTexts, kind: ChannelKind): String = when (kind) {
        ChannelKind.NGROK -> "ngrok"
        ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED -> "Cloudflare"
        ChannelKind.WIFI -> t.get(R.string.ui_chan_wifi_title)
        ChannelKind.VPN -> "VPN"
        ChannelKind.USER_TUNNEL -> t.get(R.string.ui_chan_user_title)
    }

    /** 서버 스위치 줄의 아래 글. */
    fun serverLine(t: UiTexts, server: ServerState, channel: ChannelState): String = when {
        channel is ChannelState.Starting -> t.get(R.string.ui_cn_server_starting_via, shortName(t, channel.kind))
        channel is ChannelState.Up && server is ServerState.Running -> t.get(R.string.ui_cn_server_on_via, shortName(t, channel.kind))
        channel is ChannelState.Failed -> Channels.errorText(t, channel.reason, channel.detail)
        server is ServerState.Failed -> t.get(R.string.ui_home_banner_server_failed, server.reason)
        else -> t.get(R.string.ui_cn_server_off)
    }

    /** 스위치가 켜진 모양인가(여는 중도 켜는 중이므로 켜진 모양 — 끄면 취소). */
    fun switchOn(server: ServerState, channel: ChannelState): Boolean =
        channel is ChannelState.Starting || (channel is ChannelState.Up && server is ServerState.Running)

    /** 연결 방식 줄의 오른쪽 글: 지금 쓰는 방식, 없으면 저장된 방식, 둘 다 없으면 "고르기". */
    fun methodValue(t: UiTexts, channel: ChannelState, saved: ChannelKind?): String =
        (Channels.kindOf(channel) ?: saved)?.let { shortName(t, it) } ?: t.get(R.string.ui_cn_method_none)

    /** "사용 중" 표시를 붙일 방식(통로가 열렸거나 여는 중일 때만). */
    fun inUse(channel: ChannelState): ChannelKind? = when (channel) {
        is ChannelState.Up -> channel.kind
        is ChannelState.Starting -> channel.kind
        else -> null
    }

    /** 새 기기 받기 줄의 남은 시간(분 올림, 최소 1분). */
    fun waitingLeft(t: UiTexts, leftMs: Long): String =
        t.get(R.string.ui_cn_accept_left, ((leftMs + 59_999) / 60_000).coerceAtLeast(1))

    /** 서버가 꺼졌으면 열려 있던 새 기기 받기도 닫는다(HR-FR-49). */
    fun mustCloseWindow(server: ServerState, windowLeftMs: Long): Boolean = server !is ServerState.Running && windowLeftMs > 0

    /** 공개 주소가 바뀌었다는 맨 위 안내를 보일 때(HR-FR-53). */
    fun showAddressChanged(channel: ChannelState, reconnect: Boolean, seenQuickUrl: String?, claudeUrl: String?, claudeAiDevice: Boolean): Boolean {
        val url = (channel as? ChannelState.Up)?.publicBaseUrl ?: return false
        if (!claudeAiDevice) return false
        return reconnect || (claudeUrl != null && claudeUrl.trimEnd('/') != url.trimEnd('/')) || Home.addressChanged(channel, seenQuickUrl)
    }

    /** claude.ai로 연결한 기기인가(승인할 때 폰이 적어 둔 값). PC 토큰·PC의 Claude Code는 아니다. */
    fun isClaudeAi(client: ConnectedClient): Boolean = client.kind == ClientKind.OAUTH && client.redirectHost == "claude.ai"

    /** 직접 띄운 통로의 [이 방식으로 바꾸기]를 켤 수 있는 입력인가: https 주소(HR-FR-58). */
    fun userUrlOk(url: String): Boolean = url.trim().let { it.startsWith("https://") && it.length > "https://".length }

    /** 시안 18: 포트 칸. 숫자가 아니거나 범위 밖이면 null. */
    fun parsePort(s: String): Int? = s.trim().toIntOrNull()?.takeIf { it in 1024..65535 }

    /**
     * [이 방식으로 바꾸기]를 누를 수 있나.
     * ngrok은 저장된 토큰을 그대로 쓰거나 새 토큰을 넣었을 때, 직접 띄운 통로는 https 주소가 있을 때, 같은 와이파이·VPN은
     * 주소 후보가 있을 때만. 필수 설정이 남았거나 앞 요청이 돌아오지 않았으면 못 누른다.
     */
    fun canApply(kind: ChannelKind, ready: Boolean, free: Boolean, hasToken: Boolean, typedToken: Boolean, userUrl: String, hasAddress: Boolean): Boolean {
        if (!ready || !free) return false
        return when (kind) {
            ChannelKind.NGROK -> hasToken || typedToken
            ChannelKind.USER_TUNNEL -> userUrlOk(userUrl)
            ChannelKind.WIFI, ChannelKind.VPN -> hasAddress
            ChannelKind.CLOUDFLARE_QUICK -> true
            // 고정 터널은 첫 공개에서 뺐다: 이 화면에서는 어떤 입력으로도 켜지지 않는다(HR-FR-58)
            ChannelKind.CLOUDFLARE_NAMED -> false
        }
    }
}
