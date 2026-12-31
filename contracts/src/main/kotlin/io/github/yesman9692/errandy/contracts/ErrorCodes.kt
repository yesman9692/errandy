package io.github.yesman9692.errandy.contracts

/**
 * 도구 결과의 오류 코드(모든 모듈 공용). 문자열 비교가 아니라 이 상수로만 쓴다.
 * 설계서 7.4: 옛 폰비서 `policy/ErrorCodes.kt` 상수 전부 + 새 것. 옛 앱 도구가 그 밖에서 문자열로 쓰던 코드와 MCP 층 코드도 M0이 모았다
 * (옛 연결 계층 전용 `save_failed`, PC bridge 전용 코드는 뺐다).
 * :mcp(P2)는 [ALL]의 모든 코드에 대처 문장을 둔다(V-AC-014).
 */
object ErrorCodes {
    // ── 옛 ErrorCodes 상수(그대로) ──
    const val DENIED_BY_POLICY = "denied_by_policy"
    const val APPROVAL_DENIED = "approval_denied"
    const val APPROVAL_TIMEOUT = "approval_timeout"
    const val APPROVAL_PENDING = "approval_pending"       // 승인 창이 떠 있는 동안 들어온 명령
    const val LOCKED = "locked"
    const val STOPPED_BY_USER = "stopped_by_user"
    const val HIDDEN_SCREEN = "hidden_screen"
    const val BLOCKLIST_UNCONFIRMED = "blocklist_unconfirmed"  // 앱 허용 목록 저장 전
    const val RATE_LIMITED = "rate_limited"               // K19
    const val BUSY = "busy"
    const val UNKNOWN_COMMAND = "unknown_command"
    const val PERMISSION_MISSING = "permission_missing"
    const val INTERNAL_ERROR = "internal_error"
    const val PLAN_REJECTED = "plan_rejected"             // 계획서 입력이 스키마·한도를 어김(옛: ok 결과 표식 → MCP 층이 오류로 바꿈)
    const val PLAN_DISABLED = "plan_disabled"             // K30 보기만(SA-FR-151)
    const val PLAN_COOLDOWN = "plan_cooldown"             // 계획서를 거절한 뒤 재요청 대기 중
    const val PAUSED_BY_USER = "paused_by_user"           // 떠 있는 창의 일시정지

    // ── 새(설계서 7.4) ──
    const val SCOPE_DENIED = "scope_denied"               // 연결 기기 권한 묶음 밖(V-FR-013)
    const val READ_ONLY_MODE = "read_only_mode"           // 운영 모드 read_only(V-FR-032)
    const val BAD_ARGS = "bad_args"                       // 스키마 밖·틀린 인자(MCP 층이 거부, 4.2)
    const val SETTINGS_COOLDOWN = "settings_cooldown"     // 설정 변경 요청을 거절한 뒤 재요청 대기(3.12)
    const val SETTINGS_LIMIT = "settings_limit"           // 설정 변경 요청의 1시간 한도를 다 씀(거절이 아님, detail에 남은 분)
    const val SETTING_NOT_REQUESTABLE = "setting_not_requestable" // 절대 바닥·RequestableSettings 밖 키(3.12) — 창 없음

    // ── 옛 앱 도구가 ErrorCodes 밖(화면 도구 ErrorCode·IntentErrors·직행 도구 문자열)에서 내던 코드 — M0이 모음 ──
    // 옛 직행 도구는 "코드: 설명" 한 문자열로 보냈다. 새 판은 code와 detail을 나눈다(CoreResult.Err).
    const val ACCESSIBILITY_OFF = "accessibility_off"     // 접근성 서비스 꺼짐(화면 도구)
    const val NO_TARGET_WINDOW = "no_target_window"       // 읽거나 조작할 앱 창이 없음
    const val STALE_SCREEN = "stale_screen"               // 번호표가 낡음·화면이 바뀜
    const val NOT_EDITABLE = "not_editable"               // 입력칸이 아님
    const val ACTION_FAILED = "action_failed"             // 화면 동작 실행 실패
    const val APP_NOT_FOUND = "app_not_found"             // 그 이름의 앱 없음(phone_intent는 허용 안 된 대상도 이 코드)
    // 2026-12-26 결정으로 바뀜: open_app·plan은 "없음"과 "있지만 허용 안 함"을 따로 답한다(물어본 앱 하나에 대해서만)
    const val APP_BLOCKED = "app_blocked"                 // 설치돼 있으나 사용자가 허용하지 않음·보호 앱
    const val TARGET_CHANGED = "target_changed"           // 승인 중(또는 누르기 직전) 대상이 바뀜
    const val PRESS_BY_XY = "press_by_xy"                 // 웹의 겹친 번호·글 누름: 누르지 않고 x,y로 누르게 자리를 알린다(27절 D)
    const val LOOK_FIRST = "look_first"                   // 웹의 겹친 자리를 x,y로 누르기 전에 화면 사진을 먼저 본다(27절 B)
    const val SCREENSHOT_FAILED = "screenshot_failed"
    const val NO_INPUT_FOCUS = "no_input_focus"           // 초점 입력칸 없음
    const val IME_UNAVAILABLE = "ime_unavailable"         // 안드로이드 13 미만·입력기 연결 없음
    const val SELECTOR_NOT_FOUND = "selector_not_found"   // 글자로 찾은 요소 없음
    const val INVALID_ARGS = "invalid_args"               // 직행 도구 인자 오류(화면 도구의 bad_args와 같은 뜻 — 옛 앱 그대로 둘 다 둠)
    const val RANGE_TOO_LONG = "range_too_long"           // 일정 조회 31일 초과
    const val CLOCK_APP_MISSING = "clock_app_missing"     // 시계 앱이 요청을 못 받음
    const val NO_WRITABLE_CALENDAR = "no_writable_calendar"
    const val NO_MEDIA_SESSION = "no_media_session"       // 제어할 재생 세션 없음
    const val VOLUME_BLOCKED = "volume_blocked"           // 방해금지 중이라 볼륨 못 바꿈
    const val CAMERA_IN_USE = "camera_in_use"             // 손전등: 카메라 사용 중
    const val NOTIFICATION_GONE = "notification_gone"     // 답장할 알림이 없음·사라짐·차단 앱
    const val TOOL_FAILED = "tool_failed"                 // 직행 도구 실행 실패
    const val POLICY_ERROR = "policy_error"               // 정책 관문이 예외를 냄(닫힌 쪽 거부)
    const val INTENT_NOT_ALLOWED = "intent_not_allowed"   // 허용 인텐트 목록에 없음
    const val EXTRAS_REJECTED = "extras_rejected"         // 인텐트 extras가 스키마에 안 맞음
    const val DATA_NOT_ALLOWED = "data_not_allowed"       // 인텐트 주소(data)가 허용 안 됨
    const val AMBIGUOUS_TARGET = "ambiguous_target"       // 인텐트를 받을 앱이 둘 이상

    // ── MCP 층(:mcp)이 "정상 결과 + 표식"을 바꿔 내는 코드(설계서 4.2.1)·긴 호출(V-FR-020 2안) ──
    const val APP_AMBIGUOUS = "app_ambiguous"             // open_app·plan의 ambiguous 표식 → 오류(+candidates)
    const val AMBIGUOUS_SELECTOR = "ambiguous_selector"   // tap·long_press의 표식 → 오류(+candidates, 외부 글)
    const val CLAUDE_APP_FOREGROUND = "claude_app_foreground" // 맨 앞이 Claude 앱이라 화면을 못 읽음(+message·hint)
    const val TICKET_NOT_FOUND = "ticket_not_found"       // phone_status(ticket)의 표 번호가 없거나 만료

    // ── 넘겨주기(핑퐁, docs/spec-handoff.md 5.3) ──
    const val HANDOFF_PENDING = "handoff_pending"         // 사람 차례: 넘겨주기 중 다른 도구·진행 중 start·소유자 아닌 기기의 wait
    const val HANDOFF_CANCELLED = "handoff_cancelled"     // 사람이 [그만할래요]를 누름
    const val HANDOFF_TIMEOUT = "handoff_timeout"         // 15분 안에 사람이 끝내지 않음
    const val HANDOFF_COOLDOWN = "handoff_cooldown"       // [그만할래요]·Claude의 finish 뒤 60초 안의 start

    // ── alpha.6 ──
    const val CAPTURE_BLOCKED = "capture_blocked"         // 화면 저장: 앱이 스크린샷을 막은 화면(FLAG_SECURE) - 저장하지 않음

    val ALL: Set<String> = setOf(
        DENIED_BY_POLICY, APPROVAL_DENIED, APPROVAL_TIMEOUT, APPROVAL_PENDING, LOCKED, STOPPED_BY_USER, HIDDEN_SCREEN,
        BLOCKLIST_UNCONFIRMED, RATE_LIMITED, BUSY, UNKNOWN_COMMAND, PERMISSION_MISSING, INTERNAL_ERROR,
        PLAN_REJECTED, PLAN_DISABLED, PLAN_COOLDOWN, PAUSED_BY_USER,
        SCOPE_DENIED, READ_ONLY_MODE, BAD_ARGS, SETTINGS_COOLDOWN, SETTINGS_LIMIT, SETTING_NOT_REQUESTABLE,
        ACCESSIBILITY_OFF, NO_TARGET_WINDOW, STALE_SCREEN, NOT_EDITABLE, ACTION_FAILED, APP_NOT_FOUND, APP_BLOCKED, TARGET_CHANGED, PRESS_BY_XY, LOOK_FIRST,
        SCREENSHOT_FAILED, NO_INPUT_FOCUS, IME_UNAVAILABLE, SELECTOR_NOT_FOUND, INVALID_ARGS, RANGE_TOO_LONG, CLOCK_APP_MISSING,
        NO_WRITABLE_CALENDAR, NO_MEDIA_SESSION, VOLUME_BLOCKED, CAMERA_IN_USE, NOTIFICATION_GONE, TOOL_FAILED, POLICY_ERROR,
        INTENT_NOT_ALLOWED, EXTRAS_REJECTED, DATA_NOT_ALLOWED, AMBIGUOUS_TARGET,
        APP_AMBIGUOUS, AMBIGUOUS_SELECTOR, CLAUDE_APP_FOREGROUND, TICKET_NOT_FOUND,
        HANDOFF_PENDING, HANDOFF_CANCELLED, HANDOFF_TIMEOUT, HANDOFF_COOLDOWN,
        CAPTURE_BLOCKED,
    )

    /** 넘겨주기 코드 4개: 작은 창 "막힘(④)" 표시를 만들지 않는다(⑥ 표시가 따로 있다). */
    val HANDOFF_CODES: Set<String> = setOf(HANDOFF_PENDING, HANDOFF_CANCELLED, HANDOFF_TIMEOUT, HANDOFF_COOLDOWN)
}

/**
 * 사람이 승인 창에서 [거절]과 함께 고른 이유(V-FR-043). `approval_denied`의 `detail`에 `reason=<코드>` 한 조각으로만 실린다 — 자유 입력은 받지 않으므로
 * 아래 닫힌 목록 밖의 값은 만들 수도 보낼 수도 없다. 만드는 쪽 :safety(승인 창), 설명하는 쪽 :mcp. 칩을 안 고르면 `detail`은 없다(옛 꼴 그대로).
 */
object DenyReasons {
    const val WRONG_RECIPIENT = "wrong_recipient"   // 받는 사람이 다름
    const val AMOUNT_TOO_HIGH = "amount_too_high"   // 금액이 큼
    const val NOT_NOW = "not_now"                   // 지금은 안 함
    const val OTHER_WAY = "other_way"               // 다른 방법으로

    val ALL: Set<String> = setOf(WRONG_RECIPIENT, AMOUNT_TOO_HIGH, NOT_NOW, OTHER_WAY)
    const val DETAIL_PREFIX = "reason="

    /** `approval_denied`의 detail 문자열. 목록 밖의 값이면 null(detail을 싣지 않는다). */
    fun detail(reason: String?): String? = reason?.takeIf { it in ALL }?.let { DETAIL_PREFIX + it }
}

/**
 * phone_status의 `block_reason`: 화면 도구가 막혀 있을 때 "왜"를 알려 주는 닫힌 값 목록(옛 `BlockReasons` 그대로).
 * 패키지 이름·화면 글은 담지 않는다. 만드는 쪽 :safety, 설명하는 쪽 :mcp.
 */
object BlockReasons {
    const val BLOCKLIST_UNCONFIRMED = "blocklist_unconfirmed" // 앱 허용 목록 저장 전 - 모든 화면이 가려진 것으로 본다
    const val NO_PROBE = "no_probe"                           // 화면 상태 제공자가 아직 없음
    const val ACCESSIBILITY_OFF = "accessibility_off"         // 접근성 서비스가 꺼져 있음
    const val NO_WINDOWS = "no_windows"                       // 창 목록을 못 가져왔거나 비어 있음
    const val UNKNOWN_WINDOW = "unknown_window"               // 앱 창인데 어느 앱인지 모름
    const val SCREEN_ERROR = "screen_error"                   // 화면 상태를 읽다 예외
    const val BLOCKED_APP = "blocked_app"                     // 차단(허용 안 된) 앱이 보임(hidden_screen=true)
    const val PROTECTED_SCREEN = "protected_screen"           // 보호 화면(자기 앱·권한·설정 일부)
    const val SYSTEM_UI_COVERING = "system_ui_covering"       // 알림창·생체인증 같은 시스템 UI가 화면 절반 이상을 덮음
    const val NOTICE_PANEL = "notice_panel"                   // 알림창·큰 알림 배너가 떠 있어 차단 앱 알림이 보일 수 있음

    val ALL: Set<String> = setOf(
        BLOCKLIST_UNCONFIRMED, NO_PROBE, ACCESSIBILITY_OFF, NO_WINDOWS, UNKNOWN_WINDOW, SCREEN_ERROR,
        BLOCKED_APP, PROTECTED_SCREEN, SYSTEM_UI_COVERING, NOTICE_PANEL,
    )
}

/**
 * 화면 도구·정책 관문이 거부할 때 싣는 "왜"의 닫힌 값 목록(alpha.5 11번, docs/spec-alpha5.md 5.1). `denied_by_policy`의 `detail`에 `reason=<값>` 한 조각으로만 실리고,
 * `hidden_screen` 결과에는 `reason` 필드로 실린다. 목록 밖의 값은 만들 수도 보낼 수도 없다 - 화면 글·앱 이름·패키지는 어떤 값에도 담기지 않는다.
 * 차단·설치 목록에 따라 결과가 달라지는 거부(런처 이름 누르기·승인 뒤 열기 대상·되튕김 등)는 모두 [POLICY] 하나다. 막힌 앱의 이름은 외부 글이라 이 값이 아니라 따로 된 칸([BlockedInfo.APPS])에 실린다.
 * 만드는 쪽 :safety(값만), 설명하는 쪽 :mcp(고정 영어 문장, 모든 값에 있어야 한다).
 */
object DenyCauses {
    const val NOTICE_PANEL = "notice_panel"
    const val SYSTEM_UI_COVERING = "system_ui_covering"
    const val PROTECTED_SCREEN = "protected_screen"
    const val BLOCKED_APP = "blocked_app"
    /** 화면을 막고 있는 앱을 허용할지 폰이 여쭤봤고, 사용자가 거절했다. */
    const val APP_REFUSED = "app_refused"
    /** 여쭤봤는데 아무도 답하지 않았다. */
    const val APP_NO_ANSWER = "app_no_answer"
    const val UNKNOWN_WINDOW = "unknown_window"
    const val SCREEN_UNAVAILABLE = "screen_unavailable"
    const val OVERLAY_IN_PATH = "overlay_in_path"
    const val OTHER_WINDOW_IN_PATH = "other_window_in_path"
    const val HUMAN_ONLY = "human_only"
    /** 사용자가 설정에서 꺼 둔 일(돈 "안 함", 설치·전화 안 하기). 넘겨주지 말고 멈춰서 알린다. */
    const val TURNED_OFF = "turned_off"
    const val TOOL_DISABLED = "tool_disabled"
    const val SCREENSHOT_OFF = "screenshot_off"
    /** 최근 앱 화면의 사진(다른 앱의 미리보기가 찍힌다). 글로는 읽힌다. */
    const val RECENTS_PHOTO = "recents_photo"
    const val POLICY = "policy"

    val ALL: Set<String> = linkedSetOf(
        NOTICE_PANEL, SYSTEM_UI_COVERING, PROTECTED_SCREEN, BLOCKED_APP, APP_REFUSED, APP_NO_ANSWER, UNKNOWN_WINDOW, SCREEN_UNAVAILABLE, OVERLAY_IN_PATH,
        OTHER_WINDOW_IN_PATH, HUMAN_ONLY, TURNED_OFF, TOOL_DISABLED, SCREENSHOT_OFF, RECENTS_PHOTO, POLICY,
    )
    const val DETAIL_PREFIX = "reason="

    /** `denied_by_policy`의 detail 문자열. 목록 밖의 값이면 null(detail을 싣지 않는다). */
    fun detail(cause: String?): String? = cause?.takeIf { it in ALL }?.let { DETAIL_PREFIX + it }

    private val DETAIL_FORM = Regex("^reason=([a-z_]{1,32})$")

    /** detail 문자열이 정확히 `reason=<목록 안의 값>`이면 그 값, 아니면 null. */
    fun parse(detail: String?): String? = detail?.let { DETAIL_FORM.matchEntire(it)?.groupValues?.get(1) }?.takeIf { it in ALL }
}
