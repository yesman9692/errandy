package io.github.yesman9692.errandy.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.platform.ResUiTexts

/**
 * 서버를 켜 둔 동안의 포그라운드 서비스: 프로세스를 살려 두고(화면이 꺼져도 응답하게 깨움 잠금), 상태 알림에
 * 주소·긴급 정지·끄기를 보인다. 서버·통로 자체는 [AppGraph]가 갖는다.
 */
class ServerService : Service() {
    private val graph get() = (application as ErrandyApp).graph
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val update = Runnable { if (running) show() }
    private val listener: () -> Unit = { main.removeCallbacks(update); main.post(update) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        Notices.channels(this)
        foreground()
        graph.coordinator.addListener(listener)
        graph.safetyStatus.addListener(listener)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "errandy:server").apply {
            setReferenceCounted(false); acquire()
        }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "errandy:server").apply { setReferenceCounted(false); acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()   // startForegroundService마다 다시 불러야 한다
        when (intent?.action) {
            ACTION_STOP -> graph.turnOffFromOutside()
            ACTION_EMERGENCY_STOP -> graph.safetyStatus.emergencyStop()
            else -> if (graph.config.desiredOn) graph.coordinator.resume() else stopSelf()
        }
        return if (graph.config.desiredOn) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        instance = null
        main.removeCallbacks(update)
        graph.coordinator.removeListener(listener)
        graph.safetyStatus.removeListener(listener)
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        super.onDestroy()
    }

    private fun foreground() {
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(Notices.SERVER_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(Notices.SERVER_ID, notification())
        } catch (e: Exception) {
            Log.w(AppGraph.TAG, "포그라운드로 올리지 못함: ${e.javaClass.simpleName}")
        }
    }

    private fun show() {
        try { getSystemService(NotificationManager::class.java).notify(Notices.SERVER_ID, notification()) } catch (_: Exception) {}
    }

    private fun notification(): Notification {
        val state = graph.coordinator.channelState()
        val stopped = runCatching { graph.safetyStatus.snapshot().stopped }.getOrDefault(false)
        // 글은 부를 때마다 지금 앱 언어로 찾는다(서비스가 떠 있는 동안 언어가 바뀌어도 다음 갱신부터 새 언어)
        val title = io.github.yesman9692.errandy.ui.platform.AppLocale.localized(this).getString(
            when {
                stopped -> R.string.app_server_title_stopped
                state is ChannelState.Up -> R.string.app_server_title_up
                state is ChannelState.Starting -> R.string.app_server_title_starting
                state is ChannelState.Failed -> R.string.app_server_title_failed
                else -> R.string.app_server_title_preparing
            },
        )
        val text = when (state) {
            is ChannelState.Up -> graph.coordinator.address() ?: ""
            is ChannelState.Failed -> Channels.errorText(ResUiTexts(this), state.reason)
            is ChannelState.Starting ->
                io.github.yesman9692.errandy.ui.platform.AppLocale.localized(this).getString(if (state.kind == ChannelKind.CLOUDFLARE_QUICK) R.string.app_server_text_quick_wait else R.string.app_server_text_wait)
            ChannelState.Off -> ""
        }
        val b = Notification.Builder(this, Notices.SERVER_CHANNEL)
            .setSmallIcon(io.github.yesman9692.errandy.ui.R.drawable.ui_ic_stat)
            .setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true)
            // 자기 묶음: 앱의 다른 알림과 자동으로 묶이면 8개 뒤로 밀려 긴급 정지 단추가 안 보인다
            .setGroup("errandy.server")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openHomeIntent(this))
            .addAction(action(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(this).getString(R.string.app_server_action_stop), ACTION_EMERGENCY_STOP, 1))
            .addAction(action(io.github.yesman9692.errandy.ui.platform.AppLocale.localized(this).getString(R.string.app_server_action_off), ACTION_STOP, 2))
        io.github.yesman9692.errandy.safety.DebugDumpAction.add(b, this) // 개발판에서만 [5초 뒤 화면 구조 저장] 단추(공개판은 빈 함수)
        return b.build()
    }

    private fun action(label: String, action: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(this, code, Intent(this, ServerService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, label, pi).build()
    }

    companion object {
        const val ACTION_STOP = "io.github.yesman9692.errandy.action.STOP"
        const val ACTION_EMERGENCY_STOP = "io.github.yesman9692.errandy.action.EMERGENCY_STOP"
        @Volatile var running = false
            private set
        @Volatile private var instance: ServerService? = null

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, ServerService::class.java))
            } catch (e: Exception) {
                Log.w(AppGraph.TAG, "서버 서비스를 켜지 못함: ${e.javaClass.simpleName}")
            }
        }

        /** 상태 알림 글을 다시 그린다. */
        fun refresh() { instance?.listener?.invoke() }
    }
}

/** 부팅·앱 업데이트 뒤: 사람이 켜 둔 상태였으면 다시 켠다(K32). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        (context.applicationContext as ErrandyApp).graph.keepAlive()
    }
}
