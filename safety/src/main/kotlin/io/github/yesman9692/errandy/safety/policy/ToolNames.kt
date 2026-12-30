package io.github.yesman9692.errandy.safety.policy

/**
 * 도구 이름 분류. 비교는 항상 [canonical] ("phone_" 접두 제거·소문자)로 해서 도구 쪽이 접두를 붙이든 말든 같게 본다.
 * 새 도구가 생겨도 여기에 없으면 "일반 화면 도구"(옆 칸·전면 계층)로 취급되어 가장 엄격한 검사를 받는다.
 */
object ToolNames {
    fun canonical(name: String?): String = (name ?: "").trim().lowercase().removePrefix("phone_")

    /** 화면 내용을 돌려주는 도구 — 차단 화면이면 내용 없이 hidden_screen만. */
    val SCREEN_READ = setOf("read_screen", "screenshot", "status", "wait", "capture")
    /** 화면도 폰 상태도 바꾸지 않는 읽기 - 서로 겹치면 busy 대신 차례로 답한다. */
    val QUEUED_READS = setOf("read_screen", "screenshot", "wait", "active_notifications", "notifications",
        "contacts_search", "calendar_list", "intent_list", "settings_get")
    /** 막힌 앱을 허용할지 여쭤보는 창이 떠 있는 동안 거절하지 않고 기다리게 하는 읽기(화면을 보기만 한다). */
    val ASK_WAITING_READS = setOf("read_screen", "screenshot", "wait")
    /** 요소를 누르는 계열 — "글자 입력 뒤 클릭"·전화·설치 앱 규칙의 대상. */
    val CLICK = setOf("tap", "long_press", "gesture")
    /** 직행 도구 중 쓰는(상태를 바꾸는) 것 — K22 "전부 승인"의 대상. */
    val DIRECT_WRITE = setOf("alarm_set", "timer_set", "calendar_add", "media", "volume", "flashlight", "dnd", "intent")
    /**
     * 위험 등급과 손잡이(K1·K22)에 관계없이 항상 폰 승인을 받는 직행 도구. 알람 끄기(울릴 시각이 지나야 알 수 있어 사실상 되돌릴 수 없음, M-15).
     * phone_intent는 항목 등급이 HIGH일 때만 항상 승인이라 여기 넣지 않고 엔진이 따로 본다.
     */
    val ALWAYS_APPROVE = setOf("alarm_dismiss")
    const val INTENT = "intent"
    const val REPLY = "reply_notification"
    const val TYPE = "type"
    const val FINISH = "finish"
    const val GLOBAL = "global"
    const val OPEN_APP = "open_app"
    /** 계획 미리 승인(5.17). 화면을 읽지도 건드리지도 않는 직행 등급으로 등록한다. */
    const val PLAN = "plan"
    /** 새(설계서 3.12·V-FR-019): 폰 알림 보관함 조회·설정 읽기는 읽기, 설정 변경 요청은 계획서처럼 화면을 건드리지 않는 직행 등급. */
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS_GET = "settings_get"
    const val SETTINGS_REQUEST = "settings_request"
    const val SCROLL = "scroll"
    /** 새(핑퐁, docs/spec-handoff.md): 사람만 풀 수 있는 곳에서 조작권을 사람에게 넘기는 도구. 화면을 읽지도 건드리지도 않는 직행 등급이다. */
    const val HANDOFF = "handoff"

    /**
     * 운영 모드 `read_only`(K30, V-FR-032)에서도 되는 내부 명령 = 권한 묶음 "보기"(설계서 4.3): 읽기 + 보려고 하는 이동(앱 열기·뒤로·홈·최근 앱·알림창·방향 스크롤).
     * 설정 변경 요청도 보기다(적용은 사람이 폰에서 하므로). 이 밖의 모든 명령(모르는 이름 포함)은 `read_only_mode`로 거부한다.
     */
    val VIEW = setOf("read_screen", "screenshot", "wait", GLOBAL, OPEN_APP, SCROLL, NOTIFICATIONS, "active_notifications",
        "contacts_search", "calendar_list", "intent_list", SETTINGS_GET, SETTINGS_REQUEST, FINISH, HANDOFF)

    /** 뒤로 가는 phone_global 인자인가 (최근 앱 화면에서 홈과 함께 되는 조작, 0.2.7 H-4). 홈과 같은 규칙: 값이 하나라도 뒤로가 아니면 아니다. */
    fun isBackAction(args: org.json.JSONObject): Boolean {
        val vals = listOf("action", "button", "key", "type", "which", "name")
            .map { args.optString(it, "").trim().lowercase() }.filter { it.isNotEmpty() }
        return vals.isNotEmpty() && vals.all { it == "back" || it == "뒤로" }
    }

    /** 홈으로 나가는 phone_global 인자인가 (가려진 화면에서 되는 유일한 조작). */
    fun isHomeAction(args: org.json.JSONObject): Boolean {
        // 여러 키에 서로 다른 값이 있으면(예: action=back, name=home) 홈으로 보지 않는다 — 값이 하나라도 홈이 아니면 거부.
        val vals = listOf("action", "button", "key", "type", "which", "name")
            .map { args.optString(it, "").trim().lowercase() }.filter { it.isNotEmpty() }
        return vals.isNotEmpty() && vals.all { it == "home" || it == "홈" }
    }
}
