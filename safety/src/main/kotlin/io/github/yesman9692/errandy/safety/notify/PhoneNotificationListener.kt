package io.github.yesman9692.errandy.safety.notify

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 알림 접근 서비스(FR-016). 받은 알림은 NotifyHub 의 정책 파이프라인으로 넘기고,
 * 완전 차단 앱의 알림은 거기서 버려진다(앱 이름·시각도 PC 로 가지 않는다).
 */
class PhoneNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        io.github.yesman9692.errandy.safety.SafetyWiring.init(applicationContext) // 알림 서비스가 프로세스를 먼저 깨워도 정책 관문·전달 통로가 먼저 붙게
        NotifyHub.attach(this)
    }

    override fun onListenerDisconnected() {
        NotifyHub.attach(null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching { NotifyHub.onPosted(applicationContext, sbn) }
    }
}
