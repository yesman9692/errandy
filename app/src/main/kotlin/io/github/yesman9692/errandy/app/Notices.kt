package io.github.yesman9692.errandy.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** :app이 띄우는 알림은 서버 상태 하나([ServerService]). 권한 안내·주소 바뀜 알림은 :ui(`ErrandyUi`)가 띄운다. */
internal object Notices {
    const val SERVER_CHANNEL = "errandy.server"
    const val SERVER_ID = 1

    fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(SERVER_CHANNEL, io.github.yesman9692.errandy.ui.platform.AppLocale.localized(context).getString(R.string.app_notice_server_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }
}
