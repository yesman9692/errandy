package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.R

/** 따라 하기가 저장하는 것(spec-connect-guide 2.1). 구현은 Prefs. */
interface GuideStore {
    var guideStep: String?
    var guideKnownIds: Set<String>?
}

/** 따라 하기가 바깥에 시키는 일. 5분 열기는 [openWindow] 하나다. */
interface GuideActions {
    fun openWindow()
    fun copyAddress()
    /** 브라우저를 열었으면 true. */
    fun openClaudeSite(): Boolean
    fun openConnectors(): Boolean
}

/**
 * Claude 처음 연결 따라 하기의 단계 규칙(docs/spec-connect-guide.md 2·5절). 순수 코틀린.
 * 보여 줄 단계는 저장해 둔 단계 + 지금 사실로 정한다. 5분 열기는 사용자가 누른 단추(3단계, 막혔을 때 셋)에서만 부른다.
 */
class ConnectGuideFlow(private val store: GuideStore, private val act: GuideActions) {
    enum class Step { ADDRESS, LOGIN, PASTE, VISIT, DIGITS, DONE }
    enum class Page { STEPS, STUCK_LIST, STUCK_TIME, STUCK_LOGIN, STUCK_ADDRESS }

    /** [newLogins] = 로그인 방식(OAUTH) 기기 번호, [ids] = 모든 기기 번호. */
    data class Facts(
        val https: Boolean,
        val channel: ChannelState,
        val ids: Set<String>,
        val newLogins: Set<String>,
        val windowOpen: Boolean,
    ) {
        val kind: ChannelKind? get() = Channels.kindOf(channel)
        val ngrok: Boolean get() = kind == ChannelKind.NGROK
        /** 주소가 곧 생길 수 있는 여는 중. */
        val starting: Boolean get() = (channel as? ChannelState.Starting)?.kind in
            setOf(ChannelKind.NGROK, ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED, ChannelKind.USER_TUNNEL)
    }

    var page: Page = Page.STEPS
    /** "주소가 바뀌었어요" 카드로 들어왔다. */
    var fromCard: Boolean = false
    /** "끝"이 한 번 떴다. 저장한 기록은 그때 지운다. */
    var done: Boolean = false

    /** 새로 들어온 경우에만 부른다(되살아난 화면에서는 부르지 않는다). */
    fun enter(card: Boolean, f: Facts) {
        fromCard = card
        done = false
        if (card) {
            // 하다 만 기록이 남아 있으면 예전 연결을 새 기기로 잘못 보므로 새로 적는다
            store.guideKnownIds = f.ids
            store.guideStep = Step.PASTE.name
            page = Page.STUCK_ADDRESS
            return
        }
        page = Page.STEPS
        if (store.guideKnownIds == null) store.guideKnownIds = f.ids
        // 기다리는 요청이 없는 4자리 화면은 소용이 없다
        if ((saved() == Step.VISIT || saved() == Step.DIGITS) && !f.windowOpen) store.guideStep = Step.PASTE.name
    }

    private fun saved(): Step? = Step.values().firstOrNull { it.name == store.guideStep }

    fun step(f: Facts): Step {
        if (done) return Step.DONE
        val known = store.guideKnownIds
        if (known != null && f.newLogins.any { it !in known }) {
            done = true
            page = Page.STEPS
            store.guideStep = null
            store.guideKnownIds = null
            return Step.DONE
        }
        if (!f.https && !f.starting) {
            page = Page.STEPS // 서버가 꺼졌거나 주소가 없으면 막혔을 때도 닫는다
            return Step.ADDRESS
        }
        val at = saved() ?: return Step.LOGIN
        return if (at == Step.VISIT && !f.ngrok) Step.DIGITS else at
    }

    /** ngrok은 다섯, 그 밖은 4단계(영어 화면)를 뺀 넷. 아직 방식을 안 골랐으면 다섯. */
    fun total(f: Facts): Int = if (f.kind == null || f.ngrok) 5 else 4

    fun number(step: Step, f: Facts): Int = when (step) {
        Step.ADDRESS -> 1
        Step.LOGIN -> 2
        Step.PASTE -> 3
        Step.VISIT -> 4
        Step.DIGITS, Step.DONE -> total(f)
    }

    /** ‹ 뒤로. 화면을 닫아야 하면 false. */
    fun back(f: Facts): Boolean {
        when (page) {
            Page.STUCK_LIST -> page = Page.STEPS
            Page.STUCK_ADDRESS -> if (fromCard) return false else page = Page.STUCK_LIST
            Page.STUCK_TIME, Page.STUCK_LOGIN -> page = Page.STUCK_LIST
            Page.STEPS -> when (step(f)) {
                Step.ADDRESS, Step.LOGIN, Step.DONE -> return false
                Step.PASTE -> store.guideStep = Step.LOGIN.name
                Step.VISIT -> store.guideStep = Step.PASTE.name
                Step.DIGITS -> store.guideStep = (if (f.ngrok) Step.VISIT else Step.PASTE).name
            }
        }
        return true
    }

    fun openSite() { act.openClaudeSite() }
    fun loggedIn() { store.guideStep = Step.LOGIN.let { Step.PASTE.name } }
    fun visited() { store.guideStep = Step.DIGITS.name }
    fun stuck() { page = Page.STUCK_LIST }
    fun pick(trouble: Page) { page = trouble }
    fun resume() { page = Page.STEPS }

    /** 3단계 [주소 복사하고 Claude 열기]: 5분 열기 → 복사 → 열기. 못 열면 단계를 넘기지 않는다. */
    fun paste(f: Facts) {
        if (!f.https) return
        act.openWindow()
        act.copyAddress()
        if (act.openConnectors()) store.guideStep = (if (f.ngrok) Step.VISIT else Step.DIGITS).name
    }

    /** 막혔을 때 "5분이 지났어요": 5분만 다시 열고 하던 단계로. */
    fun reopen(f: Facts) {
        if (!f.https) return
        act.openWindow()
        page = Page.STEPS
    }

    /** 막혔을 때 "로그인 화면이 떠요". */
    fun loginAgain(f: Facts) {
        if (!f.https) return
        act.openWindow()
        if (!act.openConnectors()) return
        store.guideStep = Step.DIGITS.name
        page = Page.STEPS
    }

    /** 막혔을 때 "주소가 바뀌었어요". 새 주소를 복사했으면 true. */
    fun newAddress(f: Facts): Boolean {
        if (!f.https) return false
        act.openWindow()
        act.copyAddress()
        if (act.openConnectors()) {
            store.guideStep = Step.PASTE.name
            page = Page.STEPS
            fromCard = false
        }
        return true
    }

    companion object {
        /** 4·5단계의 기다리는 줄. 시간이 다 되면 글만 바꾼다(스스로 다시 열지 않는다). */
        fun waitLine(t: UiTexts, leftMs: Long): String =
            if (leftMs > 0) t.get(R.string.ui_cn_accept_waiting) + " · " + ConnectScreen.waitingLeft(t, leftMs)
            else t.get(R.string.ui_cg_wait_over)
    }
}
