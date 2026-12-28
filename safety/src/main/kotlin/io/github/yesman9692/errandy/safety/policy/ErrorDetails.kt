package io.github.yesman9692.errandy.safety.policy

/** 오류 응답의 `detail`에 쓰는 고정 문장(화면 글·앱 이름 없음, 5.18.5). 완전 차단 앱 때문인 거부에는 쓰지 않는다. */
object ErrorDetails {
    const val NO_NODES = "This window cannot be read through accessibility. It is not the same as a protected screen - try a screenshot or coordinate gestures, or a person may need to tap it"
    /** 읽기 전용 모드 거부(설계서 4.2 비고·V-AC-017): 도구 목록은 그대로라 Claude가 쓰기 도구를 부를 수 있다 — 올리는 방법을 알려 준다. */
    const val READ_ONLY = "Read-only mode: only viewing and navigating work. If the user raises the trust level on the phone (or switches to full mode), it works from the next call without reconnecting"
    const val PAUSED = "Paused. The user can tap Resume on the floating window, or it resumes automatically after 10 minutes"
}
