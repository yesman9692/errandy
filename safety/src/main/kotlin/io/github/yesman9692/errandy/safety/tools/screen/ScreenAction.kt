package io.github.yesman9692.errandy.safety.tools.screen

/** 화면 도구가 하는 동작의 종류. 뜻(돈·보내기 등)은 폰이 정하지 않고 Claude가 `does`로 답한다. */
enum class ScreenAction {
    STATUS, READ_SCREEN, SCREENSHOT,
    /** alpha.6: 화면을 갤러리에 저장(`phone_navigate action=capture`). 읽기와 같은 관문을 지나지만 파일을 쓴다. */
    CAPTURE,
    TAP, LONG_PRESS, TYPE, TYPE_SUBMIT, SCROLL,
    GESTURE_TAP, GESTURE_SWIPE, GLOBAL, OPEN_APP,
}
