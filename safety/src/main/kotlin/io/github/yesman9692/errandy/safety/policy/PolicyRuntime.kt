package io.github.yesman9692.errandy.safety.policy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.ui.policy.ActivityApprovalPresenter
import io.github.yesman9692.errandy.safety.ui.policy.BlockListActivity

/** 알림 한 줄 띄우기(승인 대기·새 앱 확인 요청). 채널은 C 전용. */
object PolicyNotifier {
    internal const val CHANNEL = "safety.approval"
    fun post(ctx: Context, id: Int, title: String, text: String, tap: PendingIntent?, fullScreen: Boolean = false, autoCancel: Boolean = true) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ResSafetyTexts(ctx).get(R.string.safety_notif_channel_approval), NotificationManager.IMPORTANCE_HIGH))
        // 전체 화면 인텐트를 쓰는 것이 손이 필요한 창(앱이 직접 진동한다, 21절)이다. 그 밖의 알림은 시스템에 맡긴다
        val channel = if (fullScreen) io.github.yesman9692.errandy.safety.alert.AlertChannel.pick(ctx, nm, CHANNEL) else CHANNEL
        val b = Notification.Builder(ctx, channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text).setAutoCancel(autoCancel)
        if (tap != null) { b.setContentIntent(tap); if (fullScreen) b.setFullScreenIntent(tap, true) }
        try { nm.notify(id, b.build()) } catch (e: SecurityException) { /* 알림 권한 없음: 화면 쪽 경로만 */ }
    }
    fun cancel(ctx: Context, id: Int) { ctx.getSystemService(NotificationManager::class.java)?.cancel(id) }
}

/** 작업 승인 사용 알림(일반 중요도 - 눈에 띄는 팝업이 아니라 알림 목록에 쌓인다). */
object PlanUseNotifier {
    internal const val CHANNEL = "safety.plan_used"
    fun post(ctx: Context, id: Int, title: String, text: String, bigText: String? = null) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ResSafetyTexts(ctx).get(R.string.safety_notif_channel_plan_used), NotificationManager.IMPORTANCE_DEFAULT))
        val b = Notification.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text).setAutoCancel(true)
        if (bigText != null) b.setStyle(Notification.BigTextStyle().bigText(bigText)) // 펼치면 바뀐 줄 전부
        try { nm.notify(id, b.build()) } catch (e: SecurityException) { /* 알림 권한 없음: 기록은 영구 감사 기록에 남는다 */ }
    }
}

/** 새 앱 설치 감지 (FR-028). 의심 앱이면 확인 전까지 차단 취급 + 확인 요청 알림. */
class InstallWatcher(private val ctx: Context, private val engine: () -> PolicyEngine) : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return // 업데이트는 지운 것도 새로 깐 것도 아니다
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (intent.action == Intent.ACTION_PACKAGE_REMOVED) {
            // 앱을 지우면 허용도 지운다(10.4 2번). "보관"(Intent.EXTRA_ARCHIVAL)이거나 다른 프로필에 남았거나 모르면 둔다
            if (!intent.getBooleanExtra("android.intent.extra.ARCHIVAL", false) && InstalledApps.inOtherProfile(ctx, pkg) == false) engine().blockList.forget(listOf(pkg))
            return
        }
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
        val label = InstalledApps.labelOf(ctx, pkg)
        // 설계서 3.7: 새로 설치된 앱은 허용하기 전까지 차단(K34). K34를 끈 경우 금융·의심 앱이 아니면 바로 허용된다.
        if (!engine().blockList.onInstalled(pkg, label, InstalledApps.inOtherProfile(ctx, pkg))) return
        val pi = PendingIntent.getActivity(ctx, 7001, Intent(ctx, BlockListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = ResSafetyTexts(ctx)
        PolicyNotifier.post(ctx, 7001, t.get(R.string.safety_notif_new_app_title, label), t.get(R.string.safety_notif_new_app_text), pi)
    }
}

/**
 * 정책 쪽 전역 조립점. ConnectionService.onCreate()(또는 AgentRuntime 초기화)에서 [init]을 한 번 부른다.
 * 접근성 서비스(A)는 [engine].probe에 화면 상태 제공자를 꽂고, 알림 리스너(B)는 [notifications]를 쓴다.
 */
object PolicyRuntime {
    @Volatile private var inst: Instances? = null

    private class Instances(
        val engine: PolicyEngine, val dispatcher: Dispatcher, val notifications: NotificationPolicy, val store: KeyValueStore,
        val levels: LevelStore, val limiter: SettingsRequestLimiter, val applier: SettingsApplier,
        val notificationStore: io.github.yesman9692.errandy.safety.notify.NotificationStore,
    )

    @Synchronized
    fun init(ctx: Context) {
        if (inst != null) return
        val app = ctx.applicationContext
        val store = SharedPrefsStore(app)
        SafetyBootstrap.migrate(store) // 손잡이를 읽기 전에(SA-FR-61·102)
        val knobs = KnobSettings(store)
        // 임시 허용(alpha.5 16번): 작업 번호는 elapsedRealtime 기준 5분 대기, 부팅 횟수·오늘 끝 시각은 읽을 때 판정한다(타이머는 보조)
        val tempAllow = TempAllowStore(
            store, TaskLedger({ android.os.SystemClock.elapsedRealtime() }), System::currentTimeMillis, { android.os.SystemClock.elapsedRealtime() },
            { android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } },
        )
        val tempSweeper = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "temp-allow-sweep").apply { isDaemon = true } }
        tempAllow.scheduler = { delayMs, run -> tempSweeper.schedule({ try { run() } catch (_: Exception) {} }, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val bl = BlockListStore(store, tempAllow)
        val engine = PolicyEngine(store, knobs, bl, ActivityApprovalPresenter(app), elapsed = android.os.SystemClock::elapsedRealtime)
        // 임시 허용이 끝나 다시 막았다: 폰 로컬 기록 한 줄(앱 이름은 폰 안에서만 푼다 - PC로 가는 기록이 아니다)
        bl.tempGrantedAudit = { pkgs, scope ->
            val t = ResSafetyTexts(app)
            val word = t.get(if (scope == AllowScope.TASK) R.string.safety_settings_allow_for_task else R.string.safety_settings_allow_for_today)
            for (p in pkgs) engine.planAudit("TEMP_GRANTED " + t.get(R.string.safety_audit_temp_granted, InstalledApps.labelOf(app, p), word))
        }
        bl.tempExpiredAudit = { gone ->
            val t = ResSafetyTexts(app)
            for (p in gone) engine.planAudit("TEMP_EXPIRED " + t.get(R.string.safety_audit_temp_expired, InstalledApps.labelOf(app, p)))
        }
        val levels = LevelStore(knobs)
        // 새 설치: 숨은 기본값 없이 가장 조심 쪽(단계 1 지켜보기)부터. 온보딩 2-1단계에서 고르면 그 단계로(느슨해지는 쪽은 생체인증, 3.11)
        SafetyBootstrap.ensureLevel(store, knobs)
        knobs.onChanged = { if (it == Knob.K5) engine.wake?.release(); engine.endPlan(PlanEnd.SETTINGS) } // 손잡이가 바뀌면 작업 승인도 끝낸다(5.17)
        // 폰 기록: PLAN_ISSUED·PLAN_USED·PLAN_ENDED(종류·앱 수·금액·사유 수준만)를 logcat과 앱 쪽 영구 감사 기록(직행 도구와 같은 기록 체계)에 남긴다(0.2.17 C-1, K16)
        // 0.2.18 M-2·M-5: 직행 도구 기록(200건 고리)과 분리된 전용 파일 - 읽기 도구를 많이 불러도 밀려나지 않는다. 승인 없이 실행된 클릭의 이름도 같은 곳에 남는다.
        // 0.2.19 M-3: 작업 승인 기록(PLAN_*·EXEMPT)은 클릭 기록과 다른 파일 - 클릭을 아무리 많이 눌러도 밀려나지 않는다(최근 30일·2,000줄까지)
        val auditLog = PlanAuditLog(java.io.File(app.filesDir, "plan_audit.log"), keep = 2000, maxAgeMs = 30L * 24 * 3600 * 1000)
        val clickLog = PlanAuditLog(java.io.File(app.filesDir, "click_audit.log"), keep = 2000, maxAgeMs = 30L * 24 * 3600 * 1000)
        engine.planAudit = {
            // 리뷰 L-6: 임시 허용 줄은 앱 이름이 들어 있어 logcat에는 머리 낱말만 찍는다(전체 줄은 폰 로컬 감사 파일에만)
            android.util.Log.i("SafetyAudit", if (it.startsWith("TEMP_")) it.substringBefore(' ') else it)
            auditLog.record(it)
        }
        // 0.2.21 M-1: 느슨해진 변경은 영구 감사 기록(plan_audit.log)에 줄마다, 폰 알림은 적용 한 번에 하나. 사람이 나중에라도 알아챌 길.
        val looseSeq = java.util.concurrent.atomic.AtomicInteger(0)
        LooseningAudit.sink = { text ->
            val line = text.resolve(ResSafetyTexts(app)) // 쓴 시점의 앱 언어 글 그대로 남긴다(5.9)
            android.util.Log.i("SafetyAudit", "LOOSEN $line")
            auditLog.record("LOOSEN $line")
        }
        // 알림은 적용 한 번에 하나(기록은 위에서 줄마다)
        LooseningAudit.notice = { lines ->
            val t = ResSafetyTexts(app)
            val (short, full) = LooseningAudit.noticeText(t, lines)
            PlanUseNotifier.post(app, 7400 + looseSeq.getAndIncrement() % 50, t.get(LooseningAudit.noticeTitle(lines)), short, full.takeIf { lines.size > 1 })
        }
        knobs.onLoosened = { k, from, to -> LooseningAudit.report(LooseningAudit.knobChange(k, from, to)) }
        io.github.yesman9692.errandy.safety.tools.screen.ClickAudit.redact = { s ->
            val k7 = io.github.yesman9692.errandy.safety.notify.NotifyWiring.settingsFor(knobs)
            if (k7.redactOtp) (io.github.yesman9692.errandy.safety.notify.NotificationRedactor.redact(s, k7.strictSixDigit) ?: s) else s
        }
        io.github.yesman9692.errandy.safety.tools.screen.ClickAudit.sink = { clickLog.record(it) }
        // 작업 승인으로 나간 동작마다 폰 알림 한 줄(heads-up 아님, 쌓인다): 앱·종류·금액만 - 받는 사람·보낸 글은 넣지 않는다(FR-063)
        val planNotifySeq = java.util.concurrent.atomic.AtomicInteger(0)
        engine.onPlanUsed = { pkg, kind, amount ->
            val label = InstalledApps.labelOf(app, pkg)
            val t = ResSafetyTexts(app)
            val text = if (amount != null) t.get(R.string.safety_notif_plan_used_amount, kind.label(t), t.money(amount), label) else t.get(R.string.safety_notif_plan_used, kind.label(t), label)
            PlanUseNotifier.post(app, 7300 + planNotifySeq.getAndIncrement() % 50, t.get(R.string.safety_notif_plan_used_title), text)
        }
        engine.onHereAsk = { io.github.yesman9692.errandy.safety.overlay.WorkSession.hereAsk(it) }
        engine.onPlanChanged = { io.github.yesman9692.errandy.safety.overlay.WorkSession.planChanged(engine); io.github.yesman9692.errandy.safety.SafetyHooks.onPlanStatusChanged() }
        inst = Instances(engine, Dispatcher(engine, audit = { android.util.Log.i("SafetyAudit", it) }, onActivity = { io.github.yesman9692.errandy.safety.overlay.WorkSession.touch() }, onBlocked = { io.github.yesman9692.errandy.safety.overlay.WorkSession.commandBlocked(it) },
            shade = io.github.yesman9692.errandy.safety.tools.screen.AndroidShadeEnv(engine)), NotificationPolicy(store, knobs, bl), store,
            levels, SettingsRequestLimiter { System.currentTimeMillis() }, SettingsApplier(knobs, bl),
            io.github.yesman9692.errandy.safety.notify.NotificationStore())
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package") }
        val watcher = InstallWatcher(app) { engine }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(watcher, filter, Context.RECEIVER_EXPORTED) else app.registerReceiver(watcher, filter)
        // 0.2.10: 잠겨 있던 프로필(보안 폴더 등)이 열리거나 사용 가능해지면 그 프로필의 앱을 다시 훑는다
        val profileFilter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            if (Build.VERSION.SDK_INT >= 31) { addAction(Intent.ACTION_PROFILE_ACCESSIBLE); addAction(Intent.ACTION_PROFILE_AVAILABLE) }
        }
        val profileWatcher = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                // 0.2.11 L-30: 수신기는 메인 스레드에서 돈다. 앱 전체 훑기는 백그라운드로 옮긴다(ANR 방지).
                val pending = goAsync()
                profileScan.execute {
                    try {
                        io.github.yesman9692.errandy.safety.tools.screen.BlockedLabels.invalidate()
                        reconcileInstalledApps(app, engine)
                    } catch (_: Exception) {
                    } finally { try { pending.finish() } catch (_: Exception) {} }
                }
            }
        }
        try { if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(profileWatcher, profileFilter, Context.RECEIVER_EXPORTED) else app.registerReceiver(profileWatcher, profileFilter) } catch (_: Exception) {}
        promptFirstScanIfNeeded(app)
        reconcileInstalledApps(app, engine)
        watchHelperScreens(app)
    }

    /** 이 폰의 보조 화면을 찾아 두고, 앱이 설치·삭제·업데이트될 때 다시 찾는다. 찾는 동안에는 고정 목록만 쓴다. */
    private fun watchHelperScreens(app: Context) {
        fun find() = profileScan.execute {
            val before = HelperScreens.found
            HelperScreens.refresh(app)
            if (HelperScreens.found != before) io.github.yesman9692.errandy.safety.tools.screen.BlockedLabels.invalidate()
        }
        find()
        val f = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package") }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, intent: Intent) = find() }
        try { if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f) } catch (_: Exception) {}
    }

    private val profileScan = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "profile-scan").apply { isDaemon = true } }

    /** 앱이 꺼져 있던 동안 설치된 의심 앱 확인(M-8). 새 의심 앱이 있으면 폰에 알림. */
    private fun reconcileInstalledApps(app: Context, engine: PolicyEngine) {
        try { android.util.Log.i("SafetyProfile", "other-profile app scan " + InstalledApps.profileSummary(app)) } catch (_: Exception) {}
        try { InstalledApps.presentPackages(app)?.let { engine.blockList.forgetMissing(it) } } catch (_: Exception) {}
        val fresh = try { engine.blockList.reconcileInstalled(InstalledApps.all(app)) } catch (e: Exception) { return }
        if (fresh.isEmpty()) return
        val pi = PendingIntent.getActivity(app, 7001, Intent(app, BlockListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = ResSafetyTexts(app)
        PolicyNotifier.post(app, 7001, t.plural(R.plurals.safety_notif_new_apps_title, fresh.size), t.get(R.string.safety_notif_new_apps_text), pi)
    }

    val engine: PolicyEngine get() = inst?.engine ?: error("PolicyRuntime.init 먼저")
    /** 초기화 전에도 안전하게 읽어야 하는 곳(정지 단추·설정 읽기)용. 없으면 null — 호출자는 닫힌 쪽(정지·거부)으로 처리한다. */
    val engineOrNull: PolicyEngine? get() = inst?.engine
    val dispatcher: Dispatcher get() = inst?.dispatcher ?: error("PolicyRuntime.init 먼저")
    val notifications: NotificationPolicy get() = inst?.notifications ?: error("PolicyRuntime.init 먼저")
    val levels: LevelStore get() = inst?.levels ?: error("PolicyRuntime.init 먼저")
    val settingsLimiter: SettingsRequestLimiter get() = inst?.limiter ?: error("PolicyRuntime.init 먼저")
    val settingsApplier: SettingsApplier get() = inst?.applier ?: error("PolicyRuntime.init 먼저")
    /** 폰 메모리 알림 보관함(V-FR-019). */
    val notificationStore: io.github.yesman9692.errandy.safety.notify.NotificationStore get() = inst?.notificationStore ?: error("PolicyRuntime.init 먼저")
    /** 폰 안 정책 저장소(PC로 나가지 않는다). phone_intent 허용 목록도 여기에 둔다. */
    val store: KeyValueStore get() = inst?.store ?: error("PolicyRuntime.init 먼저")

    /** "Claude가 다룰 앱을 골라 주세요" 알림. 첫 저장이 끝나면 지운다. */
    const val FIRST_SCAN_NOTIF_ID = 7000

    /** 차단 목록 첫 확인을 안 했으면 알림으로 화면을 열게 한다(등록 직후·앱 첫 실행, FR-027). */
    fun promptFirstScanIfNeeded(ctx: Context) {
        if (engine.blockList.isReady) { PolicyNotifier.cancel(ctx, FIRST_SCAN_NOTIF_ID); return }
        val pi = PendingIntent.getActivity(ctx, 7000, Intent(ctx, BlockListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = ResSafetyTexts(ctx)
        PolicyNotifier.post(ctx, FIRST_SCAN_NOTIF_ID, t.get(R.string.safety_notif_first_scan_title), t.get(R.string.safety_notif_first_scan_text), pi)
    }
}
