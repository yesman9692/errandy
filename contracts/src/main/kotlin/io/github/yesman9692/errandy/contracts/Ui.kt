package io.github.yesman9692.errandy.contracts

// ── 6. 화면(UI)이 쓰는 것 — 구현 :safety·:app, 호출 :ui ──

/**
 * 안전 코어 소유 화면(설계서 7.5). [LEVEL] = 맡길 정도 고르기(3.11 — 느슨한 쪽은 생체인증).
 * [APP_ACCESS] = 앱 허용 목록 화면(옛 차단 목록 화면, 설계서 3.7 — 설계서의 BLOCK_LIST를 M0이 이름만 바꿈, 1절 4단계가 허락).
 */
enum class SafetyScreen { LEVEL, APP_ACCESS, POLICY_SETTINGS, INTENT_LIST }

/**
 * 맡길 정도 = 순서 있는 정수(1 = 가장 조심). 앱 안에서만 쓰는 숫자다 - 요청·저장에 쓰는 이름은 [NAMES]이다(기획서 6.4).
 * 1 보기만 · 2 함께하기(추천) · 3 맡기기. 단계는 저장하지 않고 K30·K36에서 계산한다(이름·손잡이 표는 안전 코어가 소유).
 */
object SafetyLevels {
    const val MIN = 1
    const val MAX = 3
    const val RECOMMENDED = 2
    /** 요청·결과에 쓰는 이름. 숫자는 받지 않는다(옛 "3"이 새 3으로 읽히는 일이 없게). */
    val NAMES: List<String> = listOf("view", "together", "handle")
    fun nameOf(level: Int): String = NAMES[level.coerceIn(MIN, MAX) - 1]
    /** 이름 → 단계. 모르는 이름이면 null. */
    fun levelOf(name: String): Int? = NAMES.indexOf(name).takeIf { it >= 0 }?.plus(1)
}

/**
 * 조절 가능한 것 전부(3.11·3.12). 사람이 바꾸든 비서가 요청하든(`settings_request`) 같은 키·같은 규칙: 조이기 = 바로, 느슨하게 = 생체 1회.
 * 값은 모두 글자(`{key, value}`). 단 [ALLOW_APPS]·[DENY_APPS]의 값은 앱 이름 배열(1~3개).
 * 절대 바닥(키가 없음 = 어떤 설정·요청으로도 못 없앰): ① 긴급 정지·일시정지 ② Claude가 돈·설치·통화라고 답한 누르기는 승인 창을 끄는 설정이 없다(돈은 K36이 정하고 지문을 뺄 수 없다)
 * ③ 작업 승인은 늘 쓸 수 있다(전체 권한일 때) — 끄는 설정이 없다(SA-FR-151, K27 삭제).
 * 설정이 아닌 구조(키 없음): 승인·생체·연결 승인 창의 보호 화면, 외부 글 머리말.
 */
object RequestableSettings {
    const val LEVEL = "level"              // view|together|handle ([SafetyLevels.NAMES])
    const val SCOPE = "K1"                 // everything|outbound
    const val APPROVAL = "K2"              // all_bio|default — 어느 값이든 결제·돈·설치·통화는 생체(절대 바닥)
    const val OTP_MASK = "K7"              // on|off
    const val FIN_BLOCK = "K8"             // on|off — 금융·결제·인증 기본 목록 차단 전체(끄기 창은 가장 큰 경고)
    const val SEND_NO_RECIPIENT = "K31"    // off|on
    const val SELF_UI = "K33"              // off|on
    const val NEW_APP_BLOCK = "K34"        // on|off — 새로 설치된 앱 기본 차단
    const val HIGH_OUT_BLOCK = "K35"       // on|off — 결제·돈·설치·통화 동작 자체 금지(승인 창 없이 거부, 계획에도 못 넣음). on = 조이기(바로), off = 느슨하게(생체). 단계 1의 값
    const val DIRECT = "K22"               // approve_writes|default
    const val RETURN_TO_CLAUDE = "K21"     // off|on
    const val FINAL_TAP = "K36"            // off|user|errandy|errandy_in_plan — 돈이 나가는 마지막 단추(기획서 6.1·6.4·13): 안 함 / 직접 누르기 / 지문 뒤 Errandy / 처음 계획 안이면 바로
    const val START_FINGERPRINT = "K37"    // on|off — 시작할 때 지문(off = 계획 창 없이 시작)
    const val REPLAN_FINGERPRINT = "K38"   // on|off — 계획을 바꿀 때 지문(off는 K37이 off일 때만)
    const val ALLOW_APPS = "allow_apps"    // 허용 목록에 넣을 앱 1~3개 — 금융·의심 앱도 가능(창에 큰 경고)
    const val DENY_APPS = "deny_apps"      // 허용 목록에서 뺄 앱(조이기)

    val KEYS: Set<String> = setOf(
        LEVEL, SCOPE, APPROVAL, OTP_MASK, FIN_BLOCK,
        SEND_NO_RECIPIENT, SELF_UI, NEW_APP_BLOCK, HIGH_OUT_BLOCK, DIRECT, RETURN_TO_CLAUDE, FINAL_TAP, START_FINGERPRINT, REPLAN_FINGERPRINT, ALLOW_APPS, DENY_APPS,
    )
}

/** 구현 :app(앱 Context로 :safety 화면 열기). */
interface SafetyScreens {
    fun open(screen: SafetyScreen)
    /** 맡길 정도 화면을 [preselect] 단계가 골라진 채로 연다. 저장(느슨해지면 생체)은 그 화면에서. 기본 = 그냥 연다. */
    fun openLevel(preselect: Int) = open(SafetyScreen.LEVEL)
}

data class SafetySnapshot(
    val stopped: Boolean,
    val paused: Boolean,
    /** 앱 허용 목록을 사람이 저장했나(저장 전에는 모든 화면 도구가 blocklist_unconfirmed). */
    val blocklistConfirmed: Boolean,
    val mode: OperatingMode,
    val planActive: Boolean,
    val accessibilityOn: Boolean,
    val notificationAccessOn: Boolean,
    val screenLockSet: Boolean,
    /** 지금 맡길 정도(SafetyLevels.MIN..MAX). 저장하지 않고 K30·K36에서 계산한 값이다. */
    val level: Int,
    /** 기본값과 다른 세부 설정의 키(RequestableSettings 키, K30·K36 제외). 비어 있으면 모두 기본값. */
    val customized: Set<String>,
    /** 돈이 나가는 마지막 단추가 "안 함"(K36 off)인가 - 이때 단계는 2로 보이고 홈에 "돈은 안 함"이 붙는다. */
    val moneyOff: Boolean = false,
    /** 마지막 단추가 "처음 계획 안이면 바로"(K36 errandy_in_plan)인가. */
    val inPlanTap: Boolean = false,
    /** [inPlanTap]이면서 시작할 때 지문(K37)도 꺼져 있다 — 지문 한 번 없이 돈이 나갈 수 있어 홈에 계속 알린다(13.4). */
    val moneyWithoutFingerprint: Boolean = false,
    /** 시작할 때·계획을 바꿀 때 지문(K37·K38)이 모두 꺼져 있다. */
    val replanWithoutFingerprint: Boolean = false,
    /** 사람이 허용한 앱 수(시스템 구성 요소는 뺌). 저장 전이거나 못 읽으면 null. 화면 표시용이며 Claude에게 가지 않는다. */
    val allowedApps: Int? = null,
)

/** 구현 :safety. */
interface SafetyStatusReader {
    fun snapshot(): SafetySnapshot
    /** 조이는 동작 — UI에서 바로 부름. 풀기는 안전 코어 화면에서만. */
    fun emergencyStop()
    /** 조이는 동작(지문 없음): 마지막 단추는 "지문 뒤 Errandy", 시작할 때·계획을 바꿀 때 지문은 켬. */
    fun restoreFingerprints() {}
    fun addListener(l: () -> Unit)
    fun removeListener(l: () -> Unit)
}

data class ActivityEntry(
    val atMs: Long,
    val clientName: String?,
    /** 공개 도구 이름 또는 "연결 승인"·"연결 끊김" 같은 사건. */
    val action: String,
    /** "ok" 또는 오류 코드. 넘겨주기(핑퐁)는 사건이라 `start:<사유>`·`end:<결과>:<걸린 초>s` 형식도 쓴다(소비처 `Records`·`FileActivityLog`). */
    val outcome: String,
    /** 나가는 동작일 때만. 보낸 글·받는 사람·화면 글은 없다(V-FR-040). */
    val outKind: String?,
    val money: MoneyValue?,
)

/** 구현 :safety(파일, 30일·2000줄). :auth도 연결 사건을 쓴다. */
interface ActivityLog {
    fun append(e: ActivityEntry)
    fun recent(limit: Int): List<ActivityEntry>
}

/** 구현 :app — UI의 "연결 설정" 화면이 부른다. */
interface ServerSetup {
    fun savedConfig(): ChannelConfig?
    /**
     * 통로 시작 → 서버 시작(또는 재시작). 작업 승인 소멸. 서버까지 뜨거나 실패할 때까지 기다린다(빠른 터널은 15분 넘게 걸릴 수 있다).
     * 기다리는 동안 [stopAll]이나 다른 설정의 [apply]가 오면 진행 중이던 켜기를 **취소하고 곧바로** 새 일을 한다 —
     * 먼저 부른 쪽은 그때의 [channelState]를 받고 돌아온다. 같은 설정의 빠른 터널이 이미 열렸거나 여는 중이면
     * 다시 열지 않고 그 결과를 함께 기다린다(다시 열면 주소가 바뀐다).
     * 부른 쪽(화면)의 코루틴을 취소해도 켜기는 계속된다 — 그만두려면 [stopAll].
     */
    suspend fun apply(cfg: ChannelConfig): ChannelState
    /** 서버와 통로를 끈다. 진행 중인 [apply]가 끝나기를 기다리지 않고 취소한다. */
    suspend fun stopAll()
    fun serverState(): ServerState
    fun channelState(): ChannelState
}

/** 권한 체크리스트가 "켜졌나"를 볼 클래스 이름. */
object SafetyComponents {
    const val ACCESSIBILITY_SERVICE = "io.github.yesman9692.errandy.safety.access.AgentAccessibilityService"
    const val NOTIFICATION_LISTENER = "io.github.yesman9692.errandy.safety.notify.PhoneNotificationListener"
    /** 돌아오는 작은 창이 여는 :ui 화면(:safety는 :ui를 모른다). */
    const val TUTORIAL_ACTIVITY = "io.github.yesman9692.errandy.ui.screens.TutorialActivity"
}

/** 자기 앱 화면 표식 뷰 id 이름(자원은 :safety·:ui가 같은 이름으로 각자 정의 — 자원 병합). */
object OwnMarkers {
    const val SCREEN = "own_screen"
    const val SENSITIVE = "own_sensitive"
    const val SENSITIVE_FIELD = "own_sensitive_field"
    const val MASKED = "own_masked"
}

/**
 * 홈 화면의 누를 수 있는 요소 전부(설계서 3.10). P5가 이 id로 뷰를 만들고, P1이 이 목록으로 판정한다.
 * 목록에 없는 누를 수 있는 요소는 P5 시험이 실패하고 P1 판정이 거부한다. 요소 추가는 계약 변경 절차(7.3).
 */
object OwnUiCatalog {
    enum class Kind { SENSITIVE, AGENT_OK }

    /**
     * 메인과 [설정]에서 Claude가 누를 수 있는 목록(spec-home-redesign 3.1·0.1): 17개, 가능 6·사람만 11.
     * 연결 안의 화면(연결·방식·기기·토큰)과 [맡길 정도]·[안전 설정] 안은 표식이 없는 보호 화면이라 여기 없다.
     */
    val HOME: Map<String, Kind> = mapOf(
        // 사람만
        "home_server_toggle" to Kind.SENSITIVE,
        "home_channel_change" to Kind.SENSITIVE,     // 메인의 [연결] 줄
        "home_resume_from_stop" to Kind.SENSITIVE,
        "home_notice_open" to Kind.SENSITIVE,        // 알림 띠(누르면 [연결])
        "home_app_access_open" to Kind.SENSITIVE,    // [설정]의 Claude가 다룰 앱
        "home_intro_replay" to Kind.SENSITIVE,       // [설정]의 처음 안내 다시 보기
        "home_fingerprint_restore" to Kind.SENSITIVE, // 메인의 빨간 상자 [다시 켜기](13.4)
        "home_connect_guide" to Kind.SENSITIVE,      // 메인의 [Claude 연결하기](버전 29)
        "home_licenses_open" to Kind.SENSITIVE,      // [설정]의 오픈소스 라이선스(버전 29)
        "home_tutorial_open" to Kind.SENSITIVE,      // 튜토리얼 열기(버전 29)
        "home_release_open" to Kind.SENSITIVE,       // [설정]의 버전 · 새 버전 보기(버전 29)
        // Claude도 가능
        "home_open_claude" to Kind.AGENT_OK,
        "home_level_open" to Kind.AGENT_OK,
        "home_activity_open" to Kind.AGENT_OK,
        "home_emergency_stop" to Kind.AGENT_OK,
        "home_settings_open" to Kind.AGENT_OK,
        "home_checklist_open" to Kind.AGENT_OK,      // 메인의 [남은 설정 마치기]·[설정]의 [권한 점검]
    )

    val AGENT_OK: Set<String> = HOME.filterValues { it == Kind.AGENT_OK }.keys
    val SENSITIVE: Set<String> = HOME.filterValues { it == Kind.SENSITIVE }.keys
}

// ── 7. UI가 구현을 얻는 길(M0 추가 — 설계서 7.4에 없던 이음매) ──

/**
 * 기다리는 연결 요청(10.6의 2). 구현 :safety, 호출 :ui의 띠.
 * 승인·거절·숫자·요청한 곳은 여기로 넘기지 않는다. 열린 창에서 사람이 숫자와 지문으로 정한다.
 */
interface PendingConsent {
    /** 지금 요청의 남은 시간. 없거나 끝났으면 0. */
    fun remainingMs(): Long
    /** 같은 요청의 창을 연다. 요청이 없으면 아무 일도 하지 않는다. */
    fun open()
}

/**
 * :ui 화면이 쓰는 구현 묶음. :ui는 :contracts만 의존하므로 구현을 직접 만들 수 없다 → :app의 `Application`이
 * [UiServicesProvider]를 구현하고, 화면은 `(application as UiServicesProvider).uiServices`로 꺼내 쓴다.
 * 디버그 빌드(M0~P)는 :contracts 시험 고정물(가짜)로, M6부터는 진짜 구현으로 채운다.
 */
interface UiServices {
    /** "연결 요청이 기다리고 있어요" 띠. 남은 시간과 창 열기뿐이다. */
    val pendingConsent: PendingConsent
    val safetyStatus: SafetyStatusReader
    val safetyScreens: SafetyScreens
    val serverSetup: ServerSetup
    /** UI는 supported()·bindCandidates()·state()·usage()만 쓴다. 시작·정지는 [serverSetup]으로. */
    val tunnel: TunnelController
    val clients: ClientRegistry
    val bearerIssuer: BearerIssuer
    /** PC 토큰을 만들기 전 지문 확인(HR-FR-1). */
    val tokenConfirmer: TokenConfirmer
    val connectWindow: ConnectWindow
    val activityLog: ActivityLog
    /** ngrok 인증 토큰 입력(보호 화면)이 저장하는 곳. 이름은 [SecretNames]. */
    val secrets: SecretStore
    val tutorial: TutorialGuide
    val clock: Clock
}

interface UiServicesProvider {
    val uiServices: UiServices
}

/** [SecretStore] 이름(값이 아니라 이름). [ChannelConfig.secretRef]에 이 이름을 넣는다. */
object SecretNames {
    const val NGROK_AUTHTOKEN = "tunnel.ngrok.authtoken"
    const val CLOUDFLARE_TUNNEL_TOKEN = "tunnel.cloudflare.token"
}
