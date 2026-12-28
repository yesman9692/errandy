package io.github.yesman9692.errandy.app.crash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import io.github.yesman9692.errandy.app.R
import java.io.File

/**
 * 처리 안 된 예외를 앱 내부 저장소(`crash.log`)에 스택 트레이스로 남긴다(이 앱 밖에서는 못 읽는다). 토큰·키는
 * [CrashReport.redact]로 가린다. 기본 처리기는 그대로 이어서 부른다(앱 종료 동작 유지).
 *
 * adb 없이 볼 수 있게: 죽는 순간 알림을 띄우고(알림 권한이 있으면), 다음 실행에서 앱 아이콘 길게 누르기에 "오류 기록"을
 * 둔다. 보는 화면([CrashLogActivity])은 별도 프로세스라 본체가 시작하면서 죽어도 열린다.
 */
object CrashLog {
    private const val FILE = "crash.log"
    private const val CHANNEL = "errandy.crash"
    private const val NOTIFICATION_ID = 4
    private const val SHORTCUT = "crash_log"

    fun install(app: Context, version: String) {
        val file = File(app.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val old = if (file.exists()) file.readText() else ""
                file.writeText(CrashReport.append(old, CrashReport.format(thread.name, error, System.currentTimeMillis(), version)))
                notifyCrash(app)
            } catch (e: Throwable) {
                // 기록 실패가 원래 크래시를 가리면 안 된다
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(app: Context): String? = runCatching { File(app.filesDir, FILE).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    fun clear(app: Context) {
        runCatching { File(app.filesDir, FILE).delete() }
        publishShortcut(app)
    }

    /** 기록이 있으면 앱 아이콘 길게 누르기 메뉴에 "오류 기록"을 두고, 없으면 지운다. */
    fun publishShortcut(app: Context) {
        runCatching {
            val manager = app.getSystemService(ShortcutManager::class.java) ?: return
            if (read(app) == null) {
                manager.removeDynamicShortcuts(listOf(SHORTCUT))
                return
            }
            // 런처가 둘 이상의 활동을 가지지 않으므로 앱의 런처 활동에 붙인다
            val launcher = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component ?: return
            manager.addDynamicShortcuts(
                listOf(
                    ShortcutInfo.Builder(app, SHORTCUT)
                        .setShortLabel(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app).getString(R.string.app_crash_shortcut))
                        .setIcon(Icon.createWithResource(app, android.R.drawable.ic_dialog_alert))
                        .setActivity(launcher)
                        .setIntent(viewIntent(app))
                        .build(),
                ),
            )
        }
    }

    /** 앱 언어가 바뀌었다(FR-006): 바로가기 이름과 알림 채널 이름을 새 언어로 다시 올린다. */
    fun relocalize(app: Context) {
        publishShortcut(app)
        runCatching {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app).getString(R.string.app_crash_channel), existing.importance))
        }
    }

    private fun viewIntent(app: Context) = Intent(app, CrashLogActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    private fun notifyCrash(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app).getString(R.string.app_crash_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, NOTIFICATION_ID, viewIntent(app), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app).getString(R.string.app_crash_notice_title))
                .setContentText(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app).getString(R.string.app_crash_notice_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
