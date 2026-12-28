package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.OwnUiCatalog
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.ui.R

/** 홈 고리 가운데 로봇 얼굴. */
enum class Mood { IDLE, SLEEP, STOP, WAIT }

data class HomeInput(
    val safety: SafetySnapshot,
    val server: ServerState,
    val channel: ChannelState,
    val clients: Int,
    /** 새 연결 받기 남은 시간(ms). 0 = 닫힘. */
    val windowMs: Long,
    val usage: TunnelUsage?,
    val checklist: ChecklistSummary,
    /** 빠른 터널 주소가 지난번에 본 것과 달라짐(V-AC-072). */
    val addressChanged: Boolean,
    /** 업데이트(덮어 설치) 뒤에 접근성이 꺼져 있다([AccUpdate]). */
    val accAfterUpdate: Boolean = false,
    /** 연결 승인 요청이 사람을 기다리는 중(10.6의 2). */
    val consentWaiting: Boolean = false,
)

/** 홈의 누를 수 있는 요소 하나. [id]는 [OwnUiCatalog.HOME]의 이름이며 화면은 이 목록으로만 누를 것을 만든다. */
data class HomeAction(val id: String, val label: String, val enabled: Boolean = true)

/** 메뉴 줄 오른쪽 글의 색 톤. */
enum class Tone { PLAIN, ACCENT, WARN, DANGER }

/** 메뉴 줄 앞의 작은 그림. */
enum class RowIcon { LEVEL, APPS, LINK, CLOCK, CHECK }

/** 지문 없이 돈이 나갈 수 있을 때의 상자 글. */
data class FingerprintBox(val title: String, val line: String, val restore: HomeAction)

/** 메뉴 한 줄(HR-FR-40): 이름, 오른쪽 글, 오른쪽 글의 톤. */
data class HomeRow(val action: HomeAction, val icon: RowIcon, val value: String? = null, val tone: Tone = Tone.PLAIN)

/** 큰 단추의 모양. 연결 취소는 기다리면 되는 때라 흰 단추다(HR-FR-48). */
enum class BigStyle { PRIMARY, WHITE }

data class HomeView(
    val mood: Mood,
    val headline: String,
    val subline: String,
    /** 알림 띠: 많아야 하나(HR-FR-42). 누르면 [연결]로 간다([consentNotice]면 승인 창을 연다). */
    val notice: HomeAction?,
    /** 큰 단추는 늘 하나(HR-FR-40, 4.1 표). */
    val big: HomeAction,
    val bigStyle: BigStyle,
    /** 메뉴는 늘 다섯 줄, 같은 자리(HR-FR-40). */
    val rows: List<HomeRow>,
    /** 큰 정지 단추(정지 중이면 없음). */
    val emergencyStop: HomeAction?,
    /** 새 연결을 받는 중. */
    val accepting: Boolean = false,
    /** 메뉴 아래 작은 안내(K33이 켜져 Claude가 이 화면을 볼 수 있을 때만, HR-FR-44). */
    val selfUiNote: String? = null,
    /** 지문 한 번 없이 돈이 나갈 수 있는 동안의 빨간 상자(13.4, 시안 34). 닫는 단추가 없다. */
    val fingerprints: FingerprintBox? = null,
    /** [notice]가 "연결 요청이 기다리고 있어요"인가. Claude는 이 띠를 읽지도 누르지도 못한다. */
    val consentNotice: Boolean = false,
) {
    val actions: List<HomeAction> get() = listOfNotNull(emergencyStop, big, notice, fingerprints?.restore) + rows.map { it.action }
}

object Home {
    fun isSensitive(id: String): Boolean = id in OwnUiCatalog.SENSITIVE

    /** 큰 단추를 고르는 일곱 상태(4.1 표, spec-first-use 2.4). 위에서부터 처음 맞는 것. */
    enum class State { STOPPED, STARTING, SETUP_LEFT, NOT_CONNECTED, SERVER_OFF, PAUSED, IDLE }

    fun state(i: HomeInput): State {
        val running = i.server is ServerState.Running
        return when {
            i.safety.stopped -> State.STOPPED
            i.channel is ChannelState.Starting -> State.STARTING
            !i.checklist.ready -> State.SETUP_LEFT
            i.clients == 0 -> State.NOT_CONNECTED
            !running -> State.SERVER_OFF
            i.safety.paused -> State.PAUSED
            else -> State.IDLE
        }
    }

    /** 알림 띠(많아야 하나): 서버·통로 실패 > 주소 바뀜 > ngrok 사용량 80%(HR-FR-42). 까닭 글은 지금 문구를 쓴다. */
    fun noticeText(t: UiTexts, i: HomeInput): String? {
        (i.server as? ServerState.Failed)?.let { return t.get(R.string.ui_home_banner_server_failed, it.reason) }
        (i.channel as? ChannelState.Failed)?.let { return Channels.errorText(t, it.reason, it.detail) }
        if (i.addressChanged) return t.get(R.string.ui_home_banner_address_changed)
        if (i.usage?.warn == true) return Channels.usageText(t, i.usage)
        return null
    }

    /** 홈 화면 글은 [t]의 지금 앱 언어로 만든다. 숫자가 든 글은 문장 통째로 형식 문자열(T-1). */
    fun view(t: UiTexts, i: HomeInput): HomeView {
        val s = i.safety
        val running = i.server is ServerState.Running
        val st = state(i)
        val mood = when (st) {
            State.STOPPED -> Mood.STOP
            State.STARTING -> Mood.WAIT
            State.PAUSED -> Mood.SLEEP
            State.IDLE -> Mood.IDLE
            State.NOT_CONNECTED -> if (running) Mood.IDLE else Mood.SLEEP
            State.SETUP_LEFT, State.SERVER_OFF -> Mood.SLEEP
        }
        // 남은 필수가 접근성 하나뿐일 때만 업데이트 뒤의 글을 쓴다. 다른 것도 남았으면 지금 제목
        val accOnly = st == State.SETUP_LEFT && i.accAfterUpdate && i.checklist.pendingRequired == listOf(PermKey.ACCESSIBILITY)
        val headline = t.get(
            if (accOnly) R.string.ui_hm_head_acc_update else when (st) {
                State.STOPPED -> R.string.ui_hm_head_stopped
                State.STARTING -> R.string.ui_hm_head_starting
                State.SETUP_LEFT -> R.string.ui_hm_head_setup
                State.NOT_CONNECTED -> R.string.ui_fs_end_later
                State.SERVER_OFF -> R.string.ui_home_head_off
                State.PAUSED -> R.string.ui_hm_head_paused
                State.IDLE -> R.string.ui_home_head_running
            },
        )
        val subline = when (st) {
            State.STOPPED -> t.get(R.string.ui_hm_sub_stopped)
            // 빠른 터널을 여는 중이면 오래 걸릴 수 있다는 안내를 제목 아래에(HR-FR-43)
            State.STARTING -> Channels.startingNote(t, i.channel) ?: t.get(R.string.ui_hm_sub_starting)
            State.SETUP_LEFT -> t.get(
                when {
                    accOnly -> R.string.ui_hm_sub_acc_update
                    running -> R.string.ui_hm_sub_setup_on // 서버가 켜져 있는데 "마치면 연결할 수 있어요"라고 하지 않는다
                    else -> R.string.ui_hm_sub_setup
                },
            )
            State.NOT_CONNECTED -> t.get(R.string.ui_fs_home_connect_sub)
            State.SERVER_OFF -> t.get(R.string.ui_hm_sub_off)
            State.PAUSED -> t.get(R.string.ui_home_status_paused)
            State.IDLE -> t.get(R.string.ui_hm_sub_running)
        }
        val noticeText = noticeText(t, i)
        // 기다리는 연결 요청은 2분 안에 끝나므로 다른 알림보다 먼저다(10.6의 2)
        val notice = (if (i.consentWaiting) t.get(R.string.ui_consent_waiting) else noticeText)?.let { HomeAction("home_notice_open", it) }

        val (big, bigStyle) = when (st) {
            State.STOPPED -> HomeAction("home_resume_from_stop", t.get(R.string.ui_hm_btn_resume)) to BigStyle.PRIMARY
            State.STARTING -> HomeAction("home_server_toggle", t.get(R.string.ui_home_btn_cancel_connect)) to BigStyle.WHITE
            State.SETUP_LEFT -> HomeAction("home_checklist_open", t.get(R.string.ui_hm_btn_finish_setup)) to BigStyle.PRIMARY
            State.NOT_CONNECTED -> HomeAction("home_connect_guide", t.get(R.string.ui_fs_home_connect)) to BigStyle.PRIMARY
            State.SERVER_OFF -> HomeAction("home_server_toggle", t.get(R.string.ui_home_btn_server_on)) to BigStyle.PRIMARY
            State.PAUSED, State.IDLE -> HomeAction("home_open_claude", t.get(R.string.ui_home_btn_open_claude)) to BigStyle.PRIMARY
        }

        // 맡길 정도 줄: 단계 이름만(기획서 7.7). 돈이 "안 함"이면 "함께하기 · 돈은 안 함". "바꾼 것 N"은 설정 화면에만 보인다.
        val level = Levels.of(t, s.level).name
        val levelRow = when {
            s.moneyWithoutFingerprint -> t.get(R.string.ui_hm_val_level_fp_off, level) to Tone.DANGER
            s.moneyOff && s.level == 2 -> t.get(R.string.ui_hm_val_level_money_off, level) to Tone.PLAIN
            else -> level to Tone.PLAIN
        }
        val connectRow = when {
            s.stopped -> t.get(R.string.ui_fs_home_stopped) to Tone.PLAIN
            noticeText != null -> t.get(R.string.ui_hm_val_connect_need) to Tone.WARN
            i.channel is ChannelState.Starting -> t.get(R.string.ui_hm_val_connect_opening) to Tone.ACCENT
            i.windowMs > 0 -> t.get(R.string.ui_hm_val_connect_waiting) to Tone.ACCENT
            running -> t.get(R.string.ui_hm_val_connect_on, i.clients) to Tone.ACCENT
            else -> t.get(R.string.ui_hm_val_connect_off) to Tone.PLAIN
        }
        val settingsRow = if (i.checklist.ready) t.get(R.string.ui_hm_val_settings_ok) to Tone.PLAIN
        else t.get(R.string.ui_hm_val_settings_left, i.checklist.pendingRequired.size) to Tone.WARN
        val rows = listOf(
            HomeRow(HomeAction("home_level_open", t.get(R.string.ui_hm_row_level)), RowIcon.LEVEL, levelRow.first, levelRow.second),
            HomeRow(HomeAction("home_app_access_open", t.get(R.string.ui_st_apps_title)), RowIcon.APPS, s.allowedApps?.let { t.get(R.string.ui_fs_home_apps_n, it) }),
            HomeRow(HomeAction("home_channel_change", t.get(R.string.ui_hm_row_connect)), RowIcon.LINK, connectRow.first, connectRow.second),
            HomeRow(HomeAction("home_activity_open", t.get(R.string.ui_hm_row_activity)), RowIcon.CLOCK),
            HomeRow(HomeAction("home_settings_open", t.get(R.string.ui_hm_row_settings)), RowIcon.CHECK, settingsRow.first, settingsRow.second),
        )

        val stop = if (s.stopped) null else HomeAction("home_emergency_stop", emergencyStopLabel(t))
        return HomeView(mood, headline, subline, notice, big, bigStyle, rows, stop, accepting = i.windowMs > 0,
            selfUiNote = selfUiNote(t).takeIf { selfUiOn(s.customized) },
            fingerprints = fingerprintBox(t, s), consentNotice = i.consentWaiting)
    }

    private fun fingerprintBox(t: UiTexts, s: SafetySnapshot): FingerprintBox? = if (!s.moneyWithoutFingerprint) null else FingerprintBox(
        t.get(R.string.ui_hm_fp_title),
        t.get(if (s.replanWithoutFingerprint) R.string.ui_hm_fp_line_replan else R.string.ui_hm_fp_line_first),
        HomeAction("home_fingerprint_restore", t.get(R.string.ui_hm_fp_restore)),
    )

    /** 홈 바닥의 큰 정지 단추 글(상태를 읽기 전에도 그린다). */
    fun emergencyStopLabel(t: UiTexts): String = t.get(R.string.ui_home_btn_emergency_stop)

    fun selfUiNote(t: UiTexts): String = t.get(R.string.ui_hm_self_ui_note)

    /** K33(Claude가 Errandy 화면을 직접 누르기)이 켜져 있나: 기본값은 꺼짐이므로 "기본값과 다른 항목"에 K33이 있으면 켜진 것이다(6.2). */
    fun selfUiOn(customized: Set<String>): Boolean = RequestableSettings.SELF_UI in customized

    /**
     * 빠른 터널 주소가 바뀌었나: 지난번에 사람이 확인한 주소 [seen]과 지금 주소가 다를 때.
     * 처음 본 주소(seen = null)는 바뀐 게 아니다.
     */
    fun addressChanged(channel: ChannelState, seen: String?): Boolean =
        channel is ChannelState.Up && channel.kind == ChannelKind.CLOUDFLARE_QUICK &&
            seen != null && channel.publicBaseUrl != null && channel.publicBaseUrl != seen

    /** 남은 시간은 분 단위(올림) — 1초마다 글이 바뀌지 않게(L-1). */
    fun remaining(t: UiTexts, ms: Long): String = t.get(R.string.ui_home_remaining, (ms + 59_999) / 60_000)
}
