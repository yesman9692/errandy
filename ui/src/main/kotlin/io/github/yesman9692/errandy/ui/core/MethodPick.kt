package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.R

/**
 * 연결 방식 고르기의 규칙(docs/spec-connect-guide.md 13, 시안 42). 순수 코틀린.
 * 고르거나 펼치는 것으로는 아무것도 켜지거나 저장되지 않는다 — 여기에는 서비스를 부르는 길이 없다.
 */
object MethodPick {
    /** 켠 뒤 가는 곳(spec-connect-guide 13.3). [BACK] = 따라 하기로 돌아감. */
    enum class Dest { GUIDE, BACK, TOKEN, CONNECT, CONNECT_ADVANCED }

    /** [from] = 들어온 곳: "onboarding" · "guide" · null([연결] 화면). PC의 Claude Code만 = 같은 와이파이. */
    fun destination(from: String?, kind: ChannelKind): Dest {
        val web = kind == ChannelKind.NGROK || kind == ChannelKind.CLOUDFLARE_QUICK
        return when (from) {
            "onboarding" -> when {
                web -> Dest.GUIDE
                kind == ChannelKind.WIFI -> Dest.TOKEN
                else -> Dest.CONNECT_ADVANCED
            }
            "guide" -> when {
                kind == ChannelKind.WIFI -> Dest.TOKEN
                kind == ChannelKind.VPN -> Dest.CONNECT
                else -> Dest.BACK
            }
            else -> Dest.CONNECT
        }
    }

    enum class Card(val kind: ChannelKind) { NGROK(ChannelKind.NGROK), QUICK(ChannelKind.CLOUDFLARE_QUICK), PC(ChannelKind.WIFI) }

    /** [picked]면 사용자가 한 번 고른 것 — 상태를 새로 읽어도 바꾸지 않는다. */
    data class Choice(val selected: Card? = null, val picked: Boolean = false, val open: Set<Card> = emptySet())

    /** 이 빌드에서 쓸 수 있는 카드만, 정해진 순서로. */
    fun cards(supported: Set<ChannelKind>): List<Card> = Card.values().filter { it.kind in supported }

    private fun cardOf(kind: ChannelKind?): Card? = Card.values().firstOrNull { it.kind == kind }

    private fun advanced(kind: ChannelKind?): Boolean =
        kind == ChannelKind.VPN || kind == ChannelKind.USER_TUNNEL || kind == ChannelKind.CLOUDFLARE_NAMED

    /** 지금 쓰는 방식이 고급인가("고급 방법" 줄에 "사용 중"). 꺼져 있으면 저장된 방식으로 본다. */
    fun usingAdvanced(channel: ChannelState, saved: ChannelKind?): Boolean = advanced(ConnectScreen.inUse(channel) ?: saved)

    /** "사용 중" 표시를 붙일 카드(켜져 있거나 여는 중일 때만). */
    fun inUse(channel: ChannelState): Card? = cardOf(ConnectScreen.inUse(channel))

    /** 처음 골라질 카드: 켜진·여는 중인 방식 → 저장된 방식 → ngrok(없으면 첫 카드). 고급 방식을 쓰면 고르지 않는다. */
    private fun first(channel: ChannelState, saved: ChannelKind?, supported: Set<ChannelKind>): Card? {
        val cards = cards(supported)
        val current = ConnectScreen.inUse(channel) ?: saved
        if (advanced(current)) return null
        return cardOf(current)?.takeIf { it in cards } ?: cards.firstOrNull()
    }

    fun refresh(choice: Choice, channel: ChannelState, saved: ChannelKind?, supported: Set<ChannelKind>): Choice =
        if (choice.picked) choice else choice.copy(selected = first(channel, saved, supported))

    fun select(choice: Choice, card: Card): Choice = choice.copy(selected = card, picked = true)

    /** [자세히]·[접기]. 고른 것은 그대로. */
    fun toggle(choice: Choice, card: Card): Choice = choice.copy(open = if (card in choice.open) choice.open - card else choice.open + card)

    /** 아래 단추 글(조사가 달라 문장을 끼워 맞추지 않는다). */
    fun goLabel(selected: Card?): Int = when (selected) {
        Card.NGROK -> R.string.ui_mp_go_ngrok
        Card.QUICK -> R.string.ui_mp_go_quick
        Card.PC -> R.string.ui_mp_go_pc
        null -> R.string.ui_mp_go_none
    }

    /** 방식 화면의 "화면 내용이 지나가는 곳": (값, 그 아래 설명 문단). 다섯 방식 모두에 값이 있다. */
    fun passes(t: UiTexts, kind: ChannelKind): Pair<String, String?> {
        val value = Channels.card(t, kind).passesThrough
        val more = when (kind) {
            ChannelKind.NGROK -> t.get(R.string.ui_fs_pass_ngrok)
            ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED -> t.get(R.string.ui_fs_pass_cf)
            else -> null
        }
        return value to more
    }
}
