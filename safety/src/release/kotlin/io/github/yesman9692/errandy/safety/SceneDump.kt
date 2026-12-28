package io.github.yesman9692.errandy.safety

import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService

/** 공개판: 화면 구조 저장 없음(A6-FR-070은 개발판 전용 - `src/debug/`의 같은 이름 파일). */
internal object SceneDump {
    @Suppress("UNUSED_PARAMETER")
    fun install(svc: AgentAccessibilityService) {}
}

/** 공개판: 상주 알림에 화면 구조 저장 단추를 더하지 않는다(개발판은 `src/debug/`의 같은 이름 객체). */
object DebugDumpAction {
    @Suppress("UNUSED_PARAMETER")
    fun add(b: android.app.Notification.Builder, ctx: android.content.Context) {}
}
