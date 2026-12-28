package io.github.yesman9692.errandy.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.yesman9692.errandy.ui.core.Nudge
import io.github.yesman9692.errandy.ui.core.NudgeLimiter
import io.github.yesman9692.errandy.ui.platform.ResUiTexts
import io.github.yesman9692.errandy.ui.screens.ChecklistActivity
import io.github.yesman9692.errandy.ui.screens.ClientsActivity
import io.github.yesman9692.errandy.ui.screens.ConnectActivity
import io.github.yesman9692.errandy.ui.screens.HomeActivity

/**
 * :app(M6)이 쓰는 :ui의 공개 진입점. 화면은 구현을 `(application as UiServicesProvider).uiServices`에서 받으므로
 * :app의 `Application`이 [io.github.yesman9692.errandy.contracts.UiServicesProvider]를 구현하기만 하면 된다.
 * 런처(MAIN/LAUNCHER)와 아이콘은 :ui 매니페스트에 있다.
 */
object ErrandyUi {
    /** 알림 채널 id(설계서 7.3: 모듈 앞머리). */
    const val CHANNEL_SETUP = "ui.setup"
    /** 새 기기 연결 알림 전용(소리·화면 위 표시). */
    const val CHANNEL_NEW_DEVICE = "ui.newdevice"
    private const val ID_NUDGE = 7101
    private const val ID_ADDRESS = 7102
    private const val ID_REVOKE_FAILED = 7103
    private val limiter = NudgeLimiter(10 * 60_000L, System::currentTimeMillis)

    fun homeIntent(context: Context): Intent = Intent(context, HomeActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun checklistIntent(context: Context): Intent = Intent(context, ChecklistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** "새 주소 복사하고 claude.ai 열기"가 맨 위에 있는 연결 화면(V-FR-050). */
    fun reconnectIntent(context: Context): Intent = Intent(context, ConnectActivity::class.java)
        .putExtra(ConnectActivity.EXTRA_RECONNECT, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /**
     * 앱 언어가 바뀌었을 때 :app이 부른다(FR-006, docs/spec-i18n.md 5.7): 이 모듈의 알림 채널 이름을 새 언어로 바꾼다(이미 있는 채널만 — 같은 id로 다시 만들면 이름만 바뀐다).
     * 화면(액티비티)은 안드로이드가 다시 만들고, 이미 뜬 알림 글은 옛 언어 그대로 둔다(수용).
     */
    fun onLocaleChanged(context: Context) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val existing = nm.getNotificationChannel(CHANNEL_SETUP) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SETUP, ResUiTexts(context.applicationContext).get(R.string.ui_notice_channel), existing.importance))
        } catch (_: Exception) { /* 이름이 한 번 옛 언어로 남을 뿐이다 */ }
    }

    /** 안전 코어 `SafetyHooks.onPermissionMissing`에 그대로 꽂는다. 같은 항목은 10분에 한 번. */
    fun onPermissionMissing(context: Context, permission: String) {
        val key = Nudge.keyFor(permission) ?: return
        val t = ResUiTexts(context.applicationContext)
        val message = Nudge.messageFor(t, key) ?: return
        if (!limiter.tryAcquire(key)) return
        post(context, ID_NUDGE + key.ordinal * 10, t.get(R.string.ui_notice_permission_title), message, checklistIntent(context))
    }

    /** 빠른 터널 주소가 바뀌었을 때 :app이 부른다(`ErrandyTunnelController.addUrlChangeListener`). */
    fun notifyAddressChanged(context: Context) {
        val t = ResUiTexts(context.applicationContext)
        post(context, ID_ADDRESS, t.get(R.string.ui_notice_address_title), t.get(R.string.ui_notice_address_text), reconnectIntent(context))
    }

    /** 화면을 떠난 사이 만들어진 토큰의 연결을 지우지 못했을 때(L-3). :ui 안에서만 쓴다. */
    internal fun notifyRevokeFailed(context: Context) {
        val t = ResUiTexts(context.applicationContext)
        post(
            context, ID_REVOKE_FAILED, t.get(R.string.ui_notice_revoke_title), t.get(R.string.ui_notice_revoke_text),
            Intent(context, ClientsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * 새 기기가 연결됐을 때 :app이 부른다(HR-FR-9~11, 시안 25). 기기가 새로 등록된 때 한 번이고, 이미 있는 기기가 다시 붙거나 토큰을 갱신할 때는 부르지 않는다.
     * 소리가 나고 화면 위에 뜨는 별도 채널, 기기마다 알림 하나, 저절로 사라지지 않는다. 알림 권한이 꺼져 있어도 "방금 연결" 표시는 남는다(HR-FR-12).
     * 잠금 화면은 폰 설정을 따르고 내용을 숨기게 돼 있으면 제목만 보인다.
     */
    fun onClientAdded(context: Context, client: io.github.yesman9692.errandy.contracts.ConnectedClient) {
        val app = context.applicationContext
        try { newDeviceMarks(app).add(client.id.value) } catch (_: Exception) {}
        // Claude에 등록한 주소를 적어 둔다("주소가 바뀌었어요" 카드가 견준다)
        if (io.github.yesman9692.errandy.ui.core.ConnectScreen.isClaudeAi(client)) try {
            val channel = (app as io.github.yesman9692.errandy.contracts.UiServicesProvider).uiServices.serverSetup.channelState()
            (channel as? io.github.yesman9692.errandy.contracts.ChannelState.Up)?.publicBaseUrl?.let { io.github.yesman9692.errandy.ui.platform.Prefs(app).claudeUrl = it }
        } catch (_: Exception) {}
        val t = ResUiTexts(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(app))
        val n = io.github.yesman9692.errandy.ui.core.NewDevice.notice(t, client)
        try {
            val nm = app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_NEW_DEVICE, t.get(R.string.ui_newdev_channel), NotificationManager.IMPORTANCE_HIGH))
            val id = io.github.yesman9692.errandy.ui.core.NewDevice.NOTIFICATION_ID
            val tag = io.github.yesman9692.errandy.ui.core.NewDevice.notificationTag(client.id.value)
            val open = Intent(app, ClientsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(app, tag.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val hidden = Notification.Builder(app, CHANNEL_NEW_DEVICE).setSmallIcon(R.drawable.ui_ic_stat).setContentTitle(n.title).build()
            nm.notify(
                tag, id,
                Notification.Builder(app, CHANNEL_NEW_DEVICE)
                    .setSmallIcon(R.drawable.ui_ic_stat)
                    .setContentTitle(n.title)
                    .setContentText(n.text)
                    .setStyle(Notification.BigTextStyle().bigText(n.expanded))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(hidden)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build(),
            )
        } catch (_: Exception) {
            // 알림 권한이 없으면 조용히 넘어간다 — 표시는 이미 남겼다
        }
    }

    internal fun newDeviceMarks(context: Context) = io.github.yesman9692.errandy.ui.core.NewDevice.Marks(
        { io.github.yesman9692.errandy.ui.platform.Prefs(context.applicationContext).newDeviceIds },
        { io.github.yesman9692.errandy.ui.platform.Prefs(context.applicationContext).newDeviceIds = it },
    )

    private fun post(context: Context, id: Int, title: String, text: String, open: Intent) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SETUP, ResUiTexts(context.applicationContext).get(R.string.ui_notice_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val pi = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(
                id,
                Notification.Builder(context, CHANNEL_SETUP)
                    .setSmallIcon(R.drawable.ui_ic_stat)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build(),
            )
        } catch (_: Exception) {
            // 알림 권한이 없으면 조용히 넘어간다
        }
    }
}
