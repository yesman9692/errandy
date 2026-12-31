package io.github.yesman9692.errandy.contracts

// ── 2. 안전 코어 입구 — 구현 :safety, 호출 :mcp ──

/**
 * 안전 코어가 아는 내부 명령 이름(옛 폰비서의 canonical 이름, "phone_" 없음) + 새 것 3개(`notifications`·`settings_get`·`settings_request`).
 * `status`는 여기 없다: 상태는 [SafetyCore.status]로만 묻는다(전역 관문을 거치지 않아야 정지 중에도 답한다).
 * 공개 도구 → 내부 명령 대응은 설계서 4.2·4.2.1. 인자·결과의 꼴은 시험 고정물 `golden/<명령>/` 기준 예시 파일.
 */
object InternalCommands {
    const val NOTIFICATIONS = "notifications"                // 새: 폰 알림 보관함 조회(V-FR-019)
    const val READ_SCREEN = "read_screen"
    const val SCREENSHOT = "screenshot"
    const val WAIT = "wait"
    const val TAP = "tap"
    const val LONG_PRESS = "long_press"
    const val GESTURE = "gesture"
    const val TYPE = "type"
    const val SCROLL = "scroll"
    const val GLOBAL = "global"
    const val OPEN_APP = "open_app"
    const val ACTIVE_NOTIFICATIONS = "active_notifications"
    const val REPLY_NOTIFICATION = "reply_notification"
    const val PLAN = "plan"
    const val FINISH = "finish"
    const val ALARM_SET = "alarm_set"
    const val ALARM_DISMISS = "alarm_dismiss"
    const val TIMER_SET = "timer_set"
    const val CALENDAR_LIST = "calendar_list"
    const val CALENDAR_ADD = "calendar_add"
    const val CONTACTS_SEARCH = "contacts_search"
    const val MEDIA = "media"
    const val VOLUME = "volume"
    const val FLASHLIGHT = "flashlight"
    const val DND = "dnd"
    const val INTENT = "intent"
    const val INTENT_LIST = "intent_list"
    const val SETTINGS_GET = "settings_get"                  // 새(3.12): 지금 단계·손잡이 값 읽기
    const val SETTINGS_REQUEST = "settings_request"          // 새(3.12): 비서의 설정 변경 요청 → 조이기는 바로, 느슨하게는 폰 생체 창

    const val HANDOFF = "handoff"                            // 새(핑퐁): 사람만 풀 수 있는 곳에서 조작권을 사람에게 넘기고, 풀리면 이어받기
    const val CAPTURE = "capture"                            // alpha.6(18번): 지금 화면을 폰이 찍어 갤러리(Pictures/Errandy)에 PNG로 저장(공개 도구 phone_navigate action=capture)

    val ALL: Set<String> = setOf(
        NOTIFICATIONS, READ_SCREEN, SCREENSHOT, WAIT, TAP, LONG_PRESS, GESTURE, TYPE, SCROLL, GLOBAL, OPEN_APP,
        ACTIVE_NOTIFICATIONS, REPLY_NOTIFICATION, PLAN, FINISH, ALARM_SET, ALARM_DISMISS, TIMER_SET,
        CALENDAR_LIST, CALENDAR_ADD, CONTACTS_SEARCH, MEDIA, VOLUME, FLASHLIGHT, DND, INTENT, INTENT_LIST,
        SETTINGS_GET, SETTINGS_REQUEST, HANDOFF, CAPTURE,
    )
}

/** 안전 코어에 넘기는 호출 하나. [argsJson]은 JSON 객체 글(인자가 없으면 "{}"). 창구 식별자는 [principal]의 clientId. */
data class CoreCall(val principal: Principal, val command: String, val argsJson: String)

sealed interface CoreResult {
    /** 정상. [json]은 JSON 객체 글. 스크린샷이면 JPEG 바이트는 [image]로, 나머지 필드(width·masked 등)는 [json]에 남는다. */
    data class Ok(val json: String, val image: ImageBlob? = null) : CoreResult
    /**
     * 오류. [code]는 [ErrorCodes]의 값. [detail]은 폰(안전 코어)이 만든 짧은 설명(160자 이하) 또는 null:
     * 고정 문장, 인자 검사 이유(어느 인자가 왜 — Claude가 보낸 값 일부를 되돌려 적을 수 있음), 권한·예외 종류 이름까지.
     * ⛔ 화면 글·알림 글·앱 이름·받는 사람 같은 폰 밖에서 온 글은 넣지 않는다(그래서 :mcp는 detail을 외부 글 머리말 없이 싣는다).
     * 옛 앱의 직행 도구는 "코드: 설명" 한 문자열로 보냈다 — 새 판은 code와 detail로 나눈다(기준 예시 파일이 그 꼴).
     *
     * [blockedApps]는 화면을 막은(또는 누르려던) 막힌 앱의 이름이다. 앱이 스스로 붙인 **외부 글**이라 [detail]과 따로 두고, :mcp는 외부 글 묶음 안에만 싣는다.
     * [press]는 이 호출의 누르기가 나갔나([BlockedInfo.NOT_SENT]·[BlockedInfo.SENT]). 누르기가 아니거나 알 수 없으면 null.
     */
    data class Err(val code: String, val detail: String? = null, val blockedApps: List<String> = emptyList(), val press: String? = null) : CoreResult
}

/** 막힌 앱 때문에 막힌 응답에 싣는 칸과 값. */
object BlockedInfo {
    /** 화면을 막은(또는 누르려던) 막힌 앱의 이름 목록. */
    const val APPS = "blocked_apps"
    /** 홈으로 되튕긴 앱의 이름 목록(`bounced_blocked_app:true`와 함께). */
    const val BOUNCED_APPS = "bounced_apps"
    const val PRESS = "press"
    /** 관문에서 멈춰 아무것도 누르거나 입력하지 않았다. */
    const val NOT_SENT = "not_sent"
    /** 누르기는 나갔고, 그 직후 막힌 앱이 떴다. */
    const val SENT = "sent"
    val PRESS_VALUES: Set<String> = setOf(NOT_SENT, SENT)
}

/** 스크린샷 JPEG(가로 1080 이하, V-FR-018). */
class ImageBlob(val jpeg: ByteArray, val width: Int, val height: Int) {
    override fun toString(): String = "ImageBlob(${width}x$height, ${jpeg.size}B)"
}

/** 운영 모드 손잡이 K30(V-FR-032). 첫 설치 기본 = READ_ONLY. */
enum class OperatingMode { READ_ONLY, FULL }

interface SafetyCore {
    /**
     * 옛 `Dispatcher.handle`과 같은 순서로 처리한다(인자 거르기 → 전역 관문 → 도구 실행 → 결과 정리).
     * 사람 승인을 기다리는 동안 일시 중단된다(개별 최대 K18, 계획 120초 + 여유). 예외를 던지지 않는다.
     */
    suspend fun call(call: CoreCall): CoreResult

    /** phone_status 내용(JSON 객체 글). 정지·일시정지 중에도 답한다. 차단 앱은 드러내지 않는다. 꼴은 `golden/status/`. */
    fun status(principal: Principal): String

    fun operatingMode(): OperatingMode

    /** 그 주체의 작업 승인을 즉시 없앤다(V-FR-012). */
    fun onClientRevoked(clientId: ClientId)

    /** 모든 작업 승인을 없앤다(V-FR-034). */
    fun onServerStopped()
}
