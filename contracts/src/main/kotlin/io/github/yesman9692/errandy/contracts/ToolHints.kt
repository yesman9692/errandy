package io.github.yesman9692.errandy.contracts

/**
 * Claude에게 보이는 안내 문구 속 도구 이름의 단일 출처(실기 시험 보완 10번).
 * 안전 코어 안의 등록 이름(`phone_read_screen`·`phone_open_app` 등 정책 키)은 내부용이고, Claude가 부를 수 있는 이름은 공개 도구 16개뿐이다.
 * 오류 문장·안내 문장에 도구 이름을 적을 때는 여기 상수를 쓴다(시험이 [PUBLIC_TOOL_NAMES]와 :mcp의 도구 목록이 같은지, 상수가 그 안에 있는지 확인한다).
 */
object ToolHints {
    /** 공개 도구 17개(:mcp `Tools.ALL`과 같아야 하며 :mcp 시험이 확인). */
    val PUBLIC_TOOL_NAMES: Set<String> = linkedSetOf(
        "phone_status", "phone_screen", "phone_tap", "phone_type", "phone_swipe", "phone_navigate",
        "phone_notifications", "phone_reply", "phone_plan", "phone_finish", "phone_alarm", "phone_calendar",
        "phone_contacts", "phone_device", "phone_intent", "phone_settings", "phone_handoff",
    )

    /** 앱을 여는 길. */
    const val OPEN_APP = "phone_navigate action=open_app"
    /** 직전 앱으로 돌아가는 길. */
    const val OPEN_LAST_APP = "$OPEN_APP app=\"last\""
    /** 화면을 (다시) 읽는 길. */
    const val READ_SCREEN = "phone_screen"
    /** 칸에 글을 넣는 길: 먼저 눌러 초점을 주고 focused로 입력. */
    const val FOCUS_THEN_TYPE = "tap the field with phone_tap to give it focus, then phone_type target=focused"

    /** 문구 속에서 `phone_` 이름을 뽑는 규칙(시험용). */
    val NAME_REGEX = Regex("phone_[a-z_]+")

    /** 공개 안내 문구 상수 전체(시험이 이름을 검사한다). */
    val ALL_TEXTS: List<String> = listOf(OPEN_APP, OPEN_LAST_APP, READ_SCREEN, FOCUS_THEN_TYPE)
}
