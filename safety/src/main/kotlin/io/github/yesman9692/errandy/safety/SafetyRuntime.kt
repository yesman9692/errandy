package io.github.yesman9692.errandy.safety

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.ConsentPresenter
import io.github.yesman9692.errandy.contracts.PendingConsent
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.safety.ui.policy.ActivityTokenConfirmer
import io.github.yesman9692.errandy.safety.ui.policy.TokenConfirmActivity
import io.github.yesman9692.errandy.contracts.SafetyCore
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.contracts.SafetyStatusReader
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.core.DeviceChecks
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import io.github.yesman9692.errandy.safety.core.SafetyCoreImpl
import io.github.yesman9692.errandy.safety.core.SafetyStatusReaderImpl
import io.github.yesman9692.errandy.safety.notify.NotifyHub
import io.github.yesman9692.errandy.safety.policy.DevStatus
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.ui.policy.ActivityConsentPresenter
import org.json.JSONObject

/**
 * :safety가 밖(:app 조립, M6)에 공개하는 "만드는 함수"(설계서 7.3 — 누가 누구를 부를지는 :app이 엮는다).
 * 모두 같은 프로세스 안 하나의 안전 코어를 가리킨다(멱등). 처음 부를 때 [SafetyWiring.init]으로 안전 코어를 조립한다.
 */
object SafetyRuntime {
    @Volatile private var core: SafetyCore? = null
    @Volatile private var reader: SafetyStatusReader? = null
    @Volatile private var log: FileActivityLog? = null
    @Volatile private var consent: ActivityConsentPresenter? = null
    @Volatile private var tokenConfirm: TokenConfirmer? = null
    @Volatile private var tutorialTracker: io.github.yesman9692.errandy.safety.tutorial.TutorialTracker? = null

    @Synchronized fun tutorial(ctx: Context): io.github.yesman9692.errandy.safety.tutorial.TutorialTracker {
        tutorialTracker?.let { return it }
        val app = ctx.applicationContext
        SafetyWiring.init(app)
        return io.github.yesman9692.errandy.safety.tutorial.TutorialTracker(android.os.SystemClock::elapsedRealtime) { io.github.yesman9692.errandy.safety.tutorial.AndroidTutorialApps.read(app) }.also {
            tutorialTracker = it
            io.github.yesman9692.errandy.safety.overlay.TutorialTip.install(it)
        }
    }

    @Synchronized fun activityLog(ctx: Context): ActivityLog =
        log ?: FileActivityLog(java.io.File(ctx.applicationContext.filesDir, "activity.log")).also { log = it }

    @Synchronized fun safetyCore(ctx: Context): SafetyCore {
        core?.let { return it }
        val app = ctx.applicationContext
        SafetyWiring.init(app)
        return SafetyCoreImpl(PolicyRuntime.engine, PolicyRuntime.dispatcher, PolicyRuntime.levels, activityLog(app),
            statusExtras = { o -> AndroidStatusExtras.put(app, o) }, tutorial = tutorial(app)).also { core = it }
    }

    @Synchronized fun statusReader(ctx: Context): SafetyStatusReader {
        reader?.let { return it }
        val app = ctx.applicationContext
        SafetyWiring.init(app)
        return SafetyStatusReaderImpl(PolicyRuntime.engine, PolicyRuntime.levels, AndroidDeviceChecks(app),
            onEmergencyStop = { try { io.github.yesman9692.errandy.safety.overlay.WorkSession.stopFromApp() } catch (_: Exception) {} }).also { reader = it }
    }

    @Synchronized fun tokenConfirmer(ctx: Context): TokenConfirmer =
        tokenConfirm ?: ActivityTokenConfirmer(ctx.applicationContext).also { tokenConfirm = it; TokenConfirmActivity.confirmer = it }

    fun consentPresenter(ctx: Context): ConsentPresenter = consent(ctx)

    /** 기다리는 연결 요청의 남은 시간과 창 열기(:ui의 띠). */
    fun pendingConsent(ctx: Context): PendingConsent = consent(ctx)

    @Synchronized private fun consent(ctx: Context): ActivityConsentPresenter =
        consent ?: ActivityConsentPresenter(ctx.applicationContext).also { consent = it }

    /** 계약 `SafetyScreens.open`(구현 :app)이 쓸 인텐트. 안전 코어 화면은 모두 exported=false라 이 앱만 연다. */
    fun screenIntent(ctx: Context, screen: SafetyScreen): Intent {
        val cls = when (screen) {
            SafetyScreen.LEVEL -> io.github.yesman9692.errandy.safety.ui.policy.LevelActivity::class.java
            SafetyScreen.APP_ACCESS -> io.github.yesman9692.errandy.safety.ui.policy.BlockListActivity::class.java
            SafetyScreen.POLICY_SETTINGS -> io.github.yesman9692.errandy.safety.ui.policy.LevelActivity::class.java
            SafetyScreen.INTENT_LIST -> io.github.yesman9692.errandy.safety.ui.policy.IntentListActivity::class.java
        }
        return Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private class AndroidDeviceChecks(private val app: Context) : DeviceChecks {
    private var installed: Set<String>? = null
    private var packageSequence = 0

    /**
     * 화면에 보이는 앱 개수에만 쓴다(앱 차단 판단과 무관). 이 사용자의 앱은 전체를 훑으므로 기억해 두고, 설치·삭제·갱신됐다고 안드로이드가
     * 알릴 때만 다시 읽는다(검수 L-3). 다른 프로필의 앱은 앱 고르기와 같은 길로 그때그때 더한다. 허용 목록과 같은 이름 모양(소문자)으로 맞춘다.
     */
    @Synchronized override fun listedPackages(): Set<String>? = try {
        val changed = app.packageManager.getChangedPackages(packageSequence)
        if (changed != null) packageSequence = changed.sequenceNumber
        val own = installed.takeIf { changed == null } ?: run {
            val codeless = io.github.yesman9692.errandy.safety.policy.InstalledApps.codeless(app)
            @Suppress("DEPRECATION")
            app.packageManager.getInstalledApplications(0).map { it.packageName }.filter { it !in codeless }.toSet().also { installed = it }
        }
        val profiles = io.github.yesman9692.errandy.safety.policy.InstalledApps.otherProfilePackages(app)
        if (own.isEmpty()) null else (own + profiles).mapNotNull { io.github.yesman9692.errandy.safety.policy.PackageNames.normalize(it) }.toSet()
    } catch (_: Exception) { null }
    override fun accessibilityOn(): Boolean = AgentAccessibilityService.instance != null
    override fun notificationAccessOn(): Boolean = NotifyHub.listenerConnected()
    override fun screenLockSet(): Boolean = (app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure
}

/** phone_status에 덧붙이는 기기 값(옛 연결 계층 `AgentRuntime.statusJson`의 안전 코어 몫). 연결 시간·키 수준은 MCP 층이 붙인다. */
internal object AndroidStatusExtras {
    fun put(app: Context, o: JSONObject) {
        val e = PolicyRuntime.engineOrNull
        if (e != null && !o.has("block_reason")) io.github.yesman9692.errandy.safety.tools.screen.ScreenTools.sceneBlockReason(e)?.let { (why, apps) ->
            o.put("block_reason", why); if (apps.isNotEmpty()) o.put(io.github.yesman9692.errandy.contracts.BlockedInfo.APPS, org.json.JSONArray(e.namesForClaude(apps)))
        }
        io.github.yesman9692.errandy.safety.tools.screen.ScreenTools.launcherDiagnostics()?.let { d ->
            val old = o.optString("block_window", ""); o.put("block_window", if (old.isEmpty()) d else "$old | $d")
        }
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.takeBounced()?.let { apps ->
            o.put(io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.FLAG, true).putOpt(io.github.yesman9692.errandy.contracts.BlockedInfo.BOUNCED_APPS, io.github.yesman9692.errandy.safety.tools.screen.AppNames.forClaude(app, apps))
        }
        DevStatus.put(o) { key -> android.provider.Settings.Global.getInt(app.contentResolver, key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } }
        AgentAccessibilityService.instance?.displaySize()?.let { (w, h) -> o.put("screen_width", w).put("screen_height", h) }
        val version = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName } catch (_: Exception) { "?" }
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        o.put("app", "errandy").put("version", version).put("model", Build.MODEL).put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("battery_unrestricted", pm.isIgnoringBatteryOptimizations(app.packageName))
            .put("accessibility", AgentAccessibilityService.instance != null)
            .put("notification_listener", NotifyHub.listenerConnected())
    }
}
