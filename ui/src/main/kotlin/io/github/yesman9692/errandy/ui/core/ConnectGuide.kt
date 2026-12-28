package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.ui.R

/**
 * 연결 화면의 "지금 고른 방법"과 "다음 할 일" 안내. 순수 코틀린(화면은 [io.github.yesman9692.errandy.ui.screens.ConnectActivity]).
 * 시안의 연결 진행표에 해당한다. 고른 길(claude.ai / PC의 Claude Code / 고급)에 따라 같은 통로 상태라도 다음 할 일이 다르다.
 */
object ConnectGuide {
    const val GROUP_CLAUDE_AI = "claude_ai"
    const val GROUP_PC = "pc"
    const val GROUP_ADVANCED = "advanced"
    /** 갈래를 모를 때(온보딩을 거치지 않았고 저장된 통로도 없음): 어느 쪽으로도 단정하지 않는다. */
    const val GROUP_NEUTRAL = "neutral"

    /** 저장된 통로 종류로 갈래를 정한다. 저장된 게 없으면 null. */
    fun groupFor(savedKind: ChannelKind?): String? = when (savedKind) {
        null -> null
        ChannelKind.WIFI, ChannelKind.VPN -> GROUP_PC
        ChannelKind.USER_TUNNEL, ChannelKind.CLOUDFLARE_NAMED -> GROUP_ADVANCED
        ChannelKind.NGROK, ChannelKind.CLOUDFLARE_QUICK -> GROUP_CLAUDE_AI
    }

    /**
     * 연결 화면의 갈래: 부른 쪽이 정해 준 갈래([explicit]) > 저장된 통로 종류 > 온보딩에서 고른 갈래([remembered]) > 중립.
     * 홈에서 들어올 때는 [explicit]이 없다.
     */
    fun resolveGroup(explicit: String?, savedKind: ChannelKind?, remembered: String?): String =
        explicit ?: groupFor(savedKind) ?: remembered ?: GROUP_NEUTRAL

    /** 서버·통로가 어디까지 됐는가. */
    enum class Phase { OFF, LOCAL, HTTPS }

    /** 맨 위 큰 단추가 무엇인가. */
    enum class Primary { NONE, TOKEN, CLAUDE }

    fun phase(running: Boolean, publicUrl: String?): Phase = when {
        !running -> Phase.OFF
        publicUrl != null && publicUrl.startsWith("https://") -> Phase.HTTPS
        else -> Phase.LOCAL
    }

    fun chosenLabel(t: UiTexts, group: String): String = when (group) {
        GROUP_PC -> t.get(R.string.ui_guide_group_pc)
        GROUP_ADVANCED -> t.get(R.string.ui_guide_group_advanced)
        GROUP_NEUTRAL -> t.get(R.string.ui_guide_group_neutral)
        else -> t.get(R.string.ui_guide_group_claude_ai)
    }

    /**
     * 주 단추. PC 갈래는 주소가 https여도 항상 "PC 연결 토큰 만들기"(실기 피드백 6번: 터널을 켜자 claude.ai 단추만 나왔다).
     * claude.ai 갈래는 https 주소가 있어야 커넥터에 붙일 수 있다.
     */
    fun primary(group: String, phase: Phase): Primary = when (group) {
        GROUP_PC -> if (phase == Phase.OFF) Primary.NONE else Primary.TOKEN
        GROUP_ADVANCED, GROUP_NEUTRAL -> when (phase) { Phase.OFF -> Primary.NONE; Phase.LOCAL -> Primary.TOKEN; Phase.HTTPS -> Primary.CLAUDE }
        else -> if (phase == Phase.HTTPS) Primary.CLAUDE else Primary.NONE
    }

    /** 고급 갈래에서 https 주소가 있을 때는 PC용 토큰 단추도 보조로 둔다. */
    fun showTokenToo(group: String, phase: Phase): Boolean = (group == GROUP_ADVANCED || group == GROUP_NEUTRAL) && phase == Phase.HTTPS

    /** "Claude에 커넥터 추가하는 순서" 카드를 보여 줄 갈래. */
    fun showClaudeHowto(group: String): Boolean = group == GROUP_CLAUDE_AI || group == GROUP_ADVANCED

    /**
     * 통로를 켠 뒤 "고급" 칸을 펼쳐 둘지(L-4): 이미 펼쳐 놨거나, 새 갈래가 고급이거나, 켠 통로 카드가 고급 카드면 펼친 채로 둔다.
     * (고급에서 VPN을 켜면 갈래는 pc로 바뀌지만 펼친 칸이 접히면 안 된다.)
     */
    fun keepAdvancedOpen(currentlyOpen: Boolean, newGroup: String, startedCardIsAdvanced: Boolean): Boolean =
        currentlyOpen || newGroup == GROUP_ADVANCED || startedCardIsAdvanced

    /** 순서 카드를 실제로 보일지: 갈래가 그렇거나, 주 단추가 "Claude 열기"라 "자세한 순서는 아래에"라고 말하고 있을 때. */
    fun showHowto(group: String, phase: Phase): Boolean = showClaudeHowto(group) || primary(group, phase) == Primary.CLAUDE

    /**
     * 갈래 없이 들어온 연결 화면에서 통로를 바꿔 켠 뒤의 갈래(M-3): 켠 통로 종류를 따른다. 부른 쪽이 갈래를 정해 줬으면 그대로.
     */
    fun groupAfterStart(given: Boolean, current: String, startedKind: ChannelKind?): String =
        if (given) current else groupFor(startedKind) ?: current

    /** claude.ai 갈래인데 아직 https 주소가 없을 때 알려 줄 말(통로를 바꿔야 한다). */
    fun needHttpsNote(t: UiTexts, group: String, phase: Phase): String? =
        if (group == GROUP_CLAUDE_AI && phase == Phase.LOCAL) t.get(R.string.ui_guide_need_https) else null

    /** (다음 할 일 목록, 지금 해야 할 칸의 번호). */
    fun steps(t: UiTexts, group: String, phase: Phase): Pair<List<String>, Int> = when (group) {
        GROUP_PC -> listOf(
            t.get(R.string.ui_guide_pc_1), t.get(R.string.ui_guide_pc_2), t.get(R.string.ui_guide_pc_3),
        ) to (if (phase == Phase.OFF) 0 else 1)
        GROUP_ADVANCED, GROUP_NEUTRAL -> listOf(
            t.get(R.string.ui_guide_pc_1), t.get(R.string.ui_guide_adv_2), t.get(R.string.ui_guide_adv_3),
        ) to (if (phase == Phase.OFF) 0 else 1)
        else -> listOf(
            t.get(R.string.ui_guide_ai_1), t.get(R.string.ui_guide_ai_2), t.get(R.string.ui_guide_ai_3),
        ) to (if (phase == Phase.HTTPS) 1 else 0)
    }

    /** claude.ai 커넥터 추가 순서(피드백 7·8). 영어 화면 이름을 병기한다. */
    fun claudeAiHowto(t: UiTexts): String = t.get(R.string.ui_guide_howto)

    fun claudeAiNotes(t: UiTexts): String = t.get(R.string.ui_guide_notes)

    /** ngrok일 때만 등록 안내에 더하는 한 줄(NG-FR-50): 무료 주소는 처음 브라우저로 열면 경고 화면이 먼저 뜰 수 있다. */
    fun ngrokNote(t: UiTexts): String = t.get(R.string.ui_ngrok_warning_page)
}
