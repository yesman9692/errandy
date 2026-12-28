package io.github.yesman9692.errandy.safety.direct

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.yesman9692.errandy.safety.notify.PhoneNotificationListener

/** 직행 도구·알림 리스너용 권한 목록과 설정 화면 인텐트. 권한을 안 주는 것이 그 도구를 끄는 방법이다(5.13). */
object DirectPermissions {
    /** 실행 중 요청하는 권한(캘린더 2 + 연락처 1). 알람 설정 권한은 설치 때 자동 부여. */
    val RUNTIME = arrayOf(
        android.Manifest.permission.READ_CALENDAR,
        android.Manifest.permission.WRITE_CALENDAR,
        android.Manifest.permission.READ_CONTACTS,
    )

    fun notificationAccessGranted(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(ctx, PhoneNotificationListener::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun dndAccessGranted(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    fun notificationAccessIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun dndAccessIntent() = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
