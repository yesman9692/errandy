package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.ui.R

/** 처음 안내의 순서와 진행 규칙(docs/spec-first-use.md 2·3절). 순수 코틀린. */
enum class Step(val labelRes: Int) {
    HELLO(R.string.ui_step_hello),
    PROMISES(R.string.ui_step_promises),
    SCREEN_LOCK(R.string.ui_step_screen_lock),
    LEVEL(R.string.ui_step_level),
    APPS(R.string.ui_step_apps),
    ACCESSIBILITY(R.string.ui_step_accessibility),
    ALERTS(R.string.ui_step_alerts),
    CONNECT(R.string.ui_step_connect),
    FINISH(R.string.ui_step_finish),
}

object Onboarding {
    /** 화면 잠금 단계는 잠금이 없는 폰에만 끼운다(화면을 새로 열 때 한 번 정한다). */
    fun steps(lockMissing: Boolean): List<Step> = Step.values().filter { lockMissing || it != Step.SCREEN_LOCK }

    /** 번호가 붙는 단계(인사와 끝은 번호가 없다). */
    fun numbered(steps: List<Step>): List<Step> = steps.filter { it != Step.HELLO && it != Step.FINISH }

    /** 단계에서 켜야 하는 필수 항목. 안드로이드 13 미만은 "알림 띄우기"가 없다. */
    fun required(step: Step, sdk: Int): List<PermKey> = when (step) {
        Step.SCREEN_LOCK -> listOf(PermKey.SCREEN_LOCK)
        Step.APPS -> listOf(PermKey.APP_ACCESS)
        Step.ACCESSIBILITY -> listOf(PermKey.ACCESSIBILITY)
        Step.ALERTS -> listOfNotNull(PermKey.NOTIFICATIONS.takeIf { sdk >= 33 }, PermKey.NOTIFICATION_ACCESS)
        else -> emptyList()
    }

    /** 알림과 배터리 화면에 그리는 줄. 필수([required])에 선택인 배터리를 더한 것(시안 55). */
    fun alertRows(sdk: Int): List<PermKey> = required(Step.ALERTS, sdk) + PermKey.BATTERY

    /** 필수가 안 된 첫 단계. 없으면 null. */
    fun firstUnfinished(steps: List<Step>, granted: Map<PermKey, Boolean>, sdk: Int): Step? =
        steps.firstOrNull { s -> required(s, sdk).any { granted[it] != true } }

    /**
     * 다시 들어왔을 때 보여 줄 단계(이름으로 저장, 2.2). 지나온 단계에 안 된 필수가 있으면 거기부터.
     * [saved]가 없는데 옛 번호 기록([oldFurthest])이 있으면 안 된 첫 단계, 둘 다 없으면 인사.
     */
    fun resume(steps: List<Step>, saved: String?, oldFurthest: Int, granted: Map<PermKey, Boolean>, sdk: Int): Int {
        val name = Step.values().firstOrNull { it.name == saved }
        val unfinished = firstUnfinished(steps, granted, sdk)?.let { steps.indexOf(it) }
        if (name == null) return if (oldFurthest > 0) unfinished ?: steps.indexOf(Step.CONNECT) else 0
        // 저장된 단계가 이번 순서에 없으면(화면 잠금) 그 다음 단계로
        val far = steps.indexOfFirst { it.ordinal >= name.ordinal }.coerceAtLeast(0)
        return if (unfinished != null && unfinished < far) unfinished else far
    }

    /** 온보딩을 끝냈다고 적어도 되나: 필수 설정이 모두 됐을 때만. */
    fun complete(t: UiTexts, granted: Map<PermKey, Boolean>, sdk: Int): Boolean = Checklist.summarize(Checklist.items(t, sdk), granted).ready

    enum class Ending { SETUP_LEFT, CONNECTED, WAITING_PC, LATER }

    /** 끝 화면의 아래 칸은 화면 높이의 2/3까지만 고정한다(spec-install 6절). */
    fun pinned(bottomPx: Int, screenPx: Int): Boolean = bottomPx * 3 <= screenPx * 2

    /** 끝 화면의 네 가지(2.3). 위에서부터 먼저 맞는 것. [oauth] = 로그인 방식 기기 있음, [pcUsed] = 접속한 적 있는 PC 토큰. */
    fun ending(setupLeft: Boolean, serverOn: Boolean, oauth: Boolean, pcToken: Boolean, pcUsed: Boolean): Ending = when {
        setupLeft -> Ending.SETUP_LEFT
        serverOn && (oauth || pcUsed) -> Ending.CONNECTED
        serverOn && pcToken -> Ending.WAITING_PC
        else -> Ending.LATER
    }

    /** 연결 방식 단계의 큰 단추가 하는 일(spec-connect-guide 13.2). */
    enum class ConnectAction { DETAIL, GUIDE, TOKEN, NEXT }

    /** [using] = 지금 켜져 있거나 여는 중인 방식의 카드. 다른 카드를 고르면 언제나 방식 화면이다. */
    fun connectAction(selected: MethodPick.Card?, using: MethodPick.Card?, oauth: Boolean, pcToken: Boolean): ConnectAction = when {
        selected == null || selected != using -> ConnectAction.DETAIL
        selected == MethodPick.Card.PC -> if (pcToken) ConnectAction.NEXT else ConnectAction.TOKEN
        else -> if (oauth) ConnectAction.NEXT else ConnectAction.GUIDE
    }

    /** 접근성(또는 알림 접근) 단계에서 보일 쪽(3.2, 10.6의 1). ASK = 묻는 화면, BLOCKED = 푸는 화면. */
    enum class AccessPage { CONSENT, ON, ASK, BLOCKED, RETRY, STILL }

    /**
     * [consented] = 이번에 들어와서 동의하고 설정을 열었다. [help] = 저장해 둔 도움 쪽(없음 = 묻는 화면, INFO = 푸는 화면, RETRY).
     * 제한이 풀렸는지는 앱이 읽을 수 없으므로 폰이 판정하지 않고 누른 단추로만 넘어간다.
     */
    fun accessPage(on: Boolean, consented: Boolean, still: Boolean, help: String?, sdk: Int): AccessPage = when {
        on -> AccessPage.ON
        !consented || sdk < 33 -> AccessPage.CONSENT
        still -> AccessPage.STILL
        help == HELP_RETRY -> AccessPage.RETRY
        help == HELP_INFO -> AccessPage.BLOCKED
        else -> AccessPage.ASK
    }

    /** 이 단계가 켜려는 권한. 도움 쪽(`acc_help`)은 이 권한의 것이다. 없으면 null. */
    fun helpKey(step: Step): PermKey? = when (step) {
        Step.ACCESSIBILITY -> PermKey.ACCESSIBILITY
        Step.ALERTS -> PermKey.NOTIFICATION_ACCESS
        else -> null
    }

    /**
     * 저장한 도움 쪽을 지울 때: **지금 단계의** 권한이 켜졌을 때만. 알림 읽기 단계에서 접근성이 켜져 있다고
     * 지우면 [네, 떴어요]를 눌러도 묻는 화면에 머문다.
     */
    fun clearsHelp(step: Step, granted: Map<PermKey, Boolean>): Boolean = helpKey(step)?.let { granted[it] == true } ?: false

    /** 막혔을 때 쪽에서 뒤로 가기(한 번에 한 화면). [page]가 null이면 처음 안내의 앞 화면 또는 [권한 점검]으로 나간다. */
    data class HelpBack(val page: AccessPage?, val help: String?)

    /** [asks] = 묻는 화면이 있는 곳(처음 안내). [권한 점검]에서 연 것은 푸는 화면에서 닫는다. 도움 쪽이 아니면 null. */
    fun helpBack(page: AccessPage?, asks: Boolean): HelpBack? = when (page) {
        AccessPage.STILL -> HelpBack(AccessPage.RETRY, HELP_RETRY)
        AccessPage.RETRY -> HelpBack(AccessPage.BLOCKED, HELP_INFO)
        AccessPage.BLOCKED -> if (asks) HelpBack(AccessPage.ASK, null) else HelpBack(null, null)
        AccessPage.ASK -> HelpBack(null, null)
        else -> null
    }

    const val HELP_INFO = "INFO"
    const val HELP_RETRY = "RETRY"
}
