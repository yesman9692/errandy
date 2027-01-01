package io.github.yesman9692.errandy.safety

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import io.github.yesman9692.errandy.safety.access.AccessibilityScreenProbe
import io.github.yesman9692.errandy.safety.direct.AndroidDirectLog
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectSettings
import io.github.yesman9692.errandy.safety.direct.IntentRuntime
import io.github.yesman9692.errandy.safety.notify.NotifyHub
import io.github.yesman9692.errandy.safety.notify.NotifyWiring
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.tools.direct.DirectToolRegistrar
import io.github.yesman9692.errandy.safety.tools.screen.ClaudeApp
import io.github.yesman9692.errandy.safety.tools.screen.ScreenTools

/**
 * 안전 코어 몫의 조립(옛 폰비서 `AppWiring`에서 안전 코어 부분만). 서비스·화면 어디가 먼저 프로세스를 깨워도 같은 결과가 되도록 멱등.
 * 순서: 정책 엔진(허용 목록 저장 전 = 전부 거부) → 화면 상태 제공자 → 도구 등록 → 알림 통로.
 * 누가 언제 부를지(:app의 `Application`)는 M6이 엮는다. 접근성·알림 서비스도 스스로 부른다(먼저 깨어나도 관문이 먼저 붙게).
 */
object SafetyWiring {
    @Volatile private var done = false

    @Synchronized
    fun init(context: Context) {
        if (done) return
        val app = context.applicationContext
        // 자기 앱 패키지·뷰 id 앞부분은 실행 중 값(설계서 6.1) — 옛 폰비서는 고정 문자열이었다
        val resPkg = try { app.resources.getResourcePackageName(R.id.own_screen) } catch (_: Exception) { app.packageName }
        io.github.yesman9692.errandy.safety.policy.OwnIdentity.configure(app.packageName, resPkg)
        PolicyRuntime.init(app)
        val engine = PolicyRuntime.engine
        engine.blockList.onChanged = { why -> io.github.yesman9692.errandy.safety.tools.screen.BlockedLabels.invalidate(); engine.onAllowListChanged(why) }
        engine.appLabel = { io.github.yesman9692.errandy.safety.policy.InstalledApps.labelOf(app, it) }
        engine.appWindows = { io.github.yesman9692.errandy.safety.access.AgentAccessibilityService.instance?.quickWindowPackages()?.filter { it.second }?.mapNotNull { it.first } }
        val devOptionsOn = { io.github.yesman9692.errandy.safety.policy.DevStatus.isOn { key -> android.provider.Settings.Global.getInt(app.contentResolver, key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } } }
        engine.devOptionsOn = devOptionsOn
        engine.probe = AccessibilityScreenProbe
        AccessibilityScreenProbe.deviceLocked = { isDeviceLocked(app) }

        engine.wake = io.github.yesman9692.errandy.safety.policy.WakeControl(
            io.github.yesman9692.errandy.safety.access.ScreenWaker(app),
            { engine.knobs.get(io.github.yesman9692.errandy.safety.policy.Knob.K5) == "wake" },
            android.os.SystemClock::elapsedRealtime,
        )

        // K33(설계서 3.10): 비서가 Errandy 설정 화면을 직접 누르기 — 끔이면 자기 앱 창 전부 보호
        io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.selfUi = { engine.knobs.selfUi }
        ScreenTools.registerAll()
        // 넘겨주기(핑퐁, docs/spec-handoff.md): 상태는 엔진이 갖고, 감시는 그 상태가 켜져 있는 동안 꺼진다(H-FR-008)
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.handoffActive = { engine.handoff.isRunning }
        io.github.yesman9692.errandy.safety.tools.ToolRegistry.register(io.github.yesman9692.errandy.safety.tools.HandoffTool(engine))
        io.github.yesman9692.errandy.safety.overlay.HandoffUi.install(app, engine)
        val directEnv = DirectEnv(
            context = app,
            settings = object : DirectSettings { override fun calendarId(): Long? = SafetyPrefs.calendarId(app) },
            log = AndroidDirectLog(app),
            onPermissionMissing = { name -> try { SafetyHooks.onPermissionMissing(app, name) } catch (_: Exception) {} },
            afterForeignUi = {
                if (!io.github.yesman9692.errandy.safety.overlay.WorkSession.isWorking()) {
                    val fg = try { AccessibilityScreenProbe.foregroundPackage() } catch (e: Exception) { null }
                    if (engine.knobs.returnToClaude && fg != null && !ClaudeApp.isClaude(fg) && fg != app.packageName) ClaudeApp.returnToFront(app)
                }
            },
        )
        DirectToolRegistrar.registerAll(directEnv, IntentRuntime.allowList(), { isDeviceLocked(app) })
        io.github.yesman9692.errandy.safety.tools.ToolRegistry.register(
            io.github.yesman9692.errandy.safety.tools.PlanTool(engine, io.github.yesman9692.errandy.safety.tools.AndroidPlanResolver(app, engine)))
        // 새 내부 명령(설계서 3.12·V-FR-019): 설정 읽기·변경 요청, 폰 알림 보관함 조회
        io.github.yesman9692.errandy.safety.tools.ToolRegistry.register(io.github.yesman9692.errandy.safety.tools.SettingsGetTool(engine, PolicyRuntime.levels))
        io.github.yesman9692.errandy.safety.tools.ToolRegistry.register(io.github.yesman9692.errandy.safety.tools.SettingsRequestTool(
            engine, PolicyRuntime.levels, PolicyRuntime.settingsApplier, PolicyRuntime.settingsLimiter,
            devOptionsOn,
            io.github.yesman9692.errandy.safety.tools.AndroidAppRefResolver(app, engine)))
        io.github.yesman9692.errandy.safety.tools.ToolRegistry.register(
            io.github.yesman9692.errandy.safety.tools.direct.StoredNotificationsTool({ PolicyRuntime.notificationStore }, { NotifyWiring.settingsFor(engine.knobs) }, { PolicyRuntime.notifications.isPicked(it) && !io.github.yesman9692.errandy.safety.policy.HelperScreens.isHelper(it) }))
        if (SafetyHooks.notificationSink == null) SafetyHooks.notificationSink = PolicyRuntime.notificationStore
        // 허용 목록 판정에서 빠지는 시스템 구성 요소: 설치된 키보드·기본 런처는 기기마다 다르다
        io.github.yesman9692.errandy.safety.policy.SystemComponents.runtimeExtra = { RuntimeSystemPackages.of(app) }
        // 런처인지 가리는 데만 쓴다(허용 목록에는 더하지 않는다)
        io.github.yesman9692.errandy.safety.tools.screen.SystemProtection.deviceLaunchers = { RuntimeSystemPackages.launchers(app) }
        io.github.yesman9692.errandy.safety.policy.OwnIdentity.setCoexistProtected(CoexistDefaults.packages())

        val locked = { isDeviceLocked(app) }
        val gate = NotifyWiring.Gate(engine, PolicyRuntime.notifications, locked)
        NotifyHub.install(
            context = app,
            gate = { gate },
            sink = { SafetyHooks.notificationSink },
            settings = { NotifyWiring.settingsFor(engine.knobs) },
        )
        done = true
    }

    /** 잠금(키가드)이거나 화면이 꺼져 있는가. */
    fun isDeviceLocked(app: Context): Boolean {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        return km.isKeyguardLocked || !pm.isInteractive
    }
}

/** 안전 코어 안에서만 쓰는 작은 설정 저장소(비밀 아님). */
object SafetyPrefs {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("safety_direct", Context.MODE_PRIVATE)
    fun calendarId(c: Context): Long? = prefs(c).getLong("calendar_id", -1L).takeIf { it >= 0 }
    fun setCalendarId(c: Context, id: Long?) {
        prefs(c).edit().apply { if (id == null) remove("calendar_id") else putLong("calendar_id", id) }.apply()
    }
}
