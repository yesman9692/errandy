package io.github.yesman9692.errandy.safety

import android.content.Context

/**
 * 안전 코어가 바깥(:app)에 알리는 고리. 옛 폰비서는 연결 서비스(`ConnectionService`)를 직접 불렀다 —
 * 새 판에서는 :app이 시작 때 이 고리를 채운다(M6 조립). 기본값은 아무것도 하지 않는다(JVM 시험·조립 전).
 */
object SafetyHooks {
    /** 접근성 서비스가 붙거나 주기적으로 깨어날 때: 서버 서비스가 켜져 있어야 하면 켠다(옛 `ConnectionService.ensureStarted`). */
    @Volatile var keepServerAlive: (Context, String) -> Unit = { _, _ -> }

    /** 작업 승인 상태가 바뀔 때: 서버의 포그라운드 알림 글을 고친다(옛 `ConnectionService.refreshNotification`). */
    @Volatile var onPlanStatusChanged: () -> Unit = {}

    /** 직행 도구가 권한이 없어 실패했을 때: 폰에 "눌러서 허용" 안내를 띄운다(옛 `PermissionNudger` — :ui 몫). 도구 결과는 그대로 permission_missing. */
    @Volatile var onPermissionMissing: (Context, String) -> Unit = { _, _ -> }

    /** 정책을 지난(차단 앱 버림·OTP 가림 뒤) 알림이 가는 곳. 기본 = 폰 메모리 알림 보관함(V-FR-019). */
    @Volatile var notificationSink: io.github.yesman9692.errandy.safety.notify.NotificationSink? = null
}
