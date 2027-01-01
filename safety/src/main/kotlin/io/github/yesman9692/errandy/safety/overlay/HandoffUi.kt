package io.github.yesman9692.errandy.safety.overlay

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.safety.access.AccessibilityAutoResumeProbe
import io.github.yesman9692.errandy.safety.alert.Attention
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.policy.AutoResumeGuard
import io.github.yesman9692.errandy.safety.policy.AutoResumeWatch
import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.safety.policy.HandoffClose
import io.github.yesman9692.errandy.safety.policy.HandoffEvent
import io.github.yesman9692.errandy.safety.policy.HandoffState
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.ScreenVerdict
import io.github.yesman9692.errandy.safety.tools.screen.ClaudeApp
import io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch
import io.github.yesman9692.errandy.safety.tools.screen.ScreenSettings
import io.github.yesman9692.errandy.safety.text.SafetyAppLocale
import java.util.concurrent.Executors

/** 자원(`handoff_strings.xml`)에서 문구를 받는 [HandoffStrings]. */
internal class ResStrings(private val ctx: Context) : HandoffStrings {
    // 자원 패키지 이름은 실행 중 값이다(applicationId·접미사와 다를 수 있다 — SafetyWiring이 자기 앱 표식을 구하는 방식과 같다)
    private val pkg: String = try { ctx.resources.getResourcePackageName(io.github.yesman9692.errandy.safety.R.string.h_title) } catch (_: Exception) { ctx.packageName }
    private fun id(name: String): Int = ctx.resources.getIdentifier(name, "string", pkg)
    override fun get(name: String): String = id(name).takeIf { it != 0 }?.let { SafetyAppLocale.localized(ctx).getString(it) } ?: ""
    override fun fmt(name: String, n: Int): String = id(name).takeIf { it != 0 }?.let { SafetyAppLocale.localized(ctx).getString(it, n) } ?: ""
}

/**
 * 넘겨주기의 화면 쪽 연결(docs/spec-handoff.md 5.1): 폰 상태([HandoffState])의 시작·끝을 듣고 카드·알림·감시·Claude 앱 복귀로 옮긴다.
 * 사람이 누르는 [pressDone]·[pressCancel]은 카드 단추와 알림 단추가 같이 쓴다 — **Claude의 어떤 도구도 여기에 닿지 않는다**(S4: 조작 도구는 사람 차례 동안 전부 거부된다).
 * [다 했어요]는 상태만 풀 뿐 어떤 승인도 만들지 않는다(S2).
 */
object HandoffUi {
    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "handoff-ui").apply { isDaemon = true } }
    @Volatile private var app: Context? = null
    @Volatile private var installed = false
    private val ticker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "autoresume-watch").apply { isDaemon = true } }
    @Volatile private var watch: AutoResumeWatch? = null
    @Volatile private var tickFuture: java.util.concurrent.ScheduledFuture<*>? = null
    /** [pressDone]이 정한 끝 처리(그 직후 들어오는 끝남 알림이 문구·복귀를 고르는 데 쓴다). */
    @Volatile private var pendingStep: DoneStep? = null

    /** 한 번만(멱등). SafetyWiring이 부른다. */
    @Synchronized fun install(ctx: Context, engine: PolicyEngine) {
        if (installed) return
        installed = true
        val a = ctx.applicationContext
        app = a
        Attention.init(a)
        engine.addHandoffListener { e ->
            when (e) {
                is HandoffEvent.Started -> onStarted(a, e.active)
                is HandoffEvent.Ended -> onEnded(a, engine, e.ended)
            }
        }
        // 저절로 이어 가기(alpha.6 5.3): `auth`·`login` 넘겨주기 동안 1초마다 창 번호·구조 열쇠(글자 없음)만 보고, 새 화면이 2초 그대로이면 끝낸다
        watch = AutoResumeWatch(engine.handoff, AccessibilityAutoResumeProbe, System::currentTimeMillis).also { w ->
            w.onAutoEnding = { start, at, pins -> engine.autoGuard = AutoResumeGuard(start, at, pins) { AccessibilityAutoResumeProbe.sample(System.currentTimeMillis())?.snap } }
            w.onAutoAborted = { engine.autoGuard = null }
        }
        // 묻기 카드에서 [직접 할게요]: 같은 넘겨주기가 사람 차례 카드·알림으로 바뀐다(시간은 이어 센다, A6-FR-008)
        engine.handoff.onModeChanged = { act ->
            val model = HandoffCards.model(act.reason, act.ask, engine.handoff.leftS(act), ResStrings(a), act.choices, asking = false, why = act.why)
            HandoffNotice.show(a, model)
            WorkSession.handoffModeChanged(model)
        }
        // reason=locked: 잠금이 풀리면 단추 없이 끝난다(D10). 접근성이 꺼져 있어도 되도록 서비스와 따로 듣는다. 방송을 흉내 낸 다른 앱을 막으려고 실제 잠금 상태를 다시 본다.
        try {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    val locked = try { (c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked } catch (_: Exception) { true }
                    if (!locked) unlocked(engine)
                }
            }
            val f = IntentFilter(Intent.ACTION_USER_PRESENT)
            if (android.os.Build.VERSION.SDK_INT >= 33) a.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else a.registerReceiver(r, f)
        } catch (_: Exception) {}
        // 개정 1 M-6: "화면이 잠기거나 꺼지면 작업 승인 끝"을 접근성 서비스와 따로도 듣는다. 접근성을 끈 채 알림 단추로 끝내는 정식 경로(D7)에서도 넘겨주기 중 잠금이 작업 승인을 끝내게 한다(멱등).
        try {
            val off = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) engine.onScreenOffOrLocked() }
            }
            val f2 = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (android.os.Build.VERSION.SDK_INT >= 33) a.registerReceiver(off, f2, Context.RECEIVER_EXPORTED) else a.registerReceiver(off, f2)
        } catch (_: Exception) {}
    }

    private fun unlocked(engine: PolicyEngine) {
        // L-9: 끝내기(기록·알림이 도는 사이) 전에 조용한 틈을 먼저 건다. reason=locked일 때만 이 끝이 DONE이다
        val hs = engine.handoff
        if (hs.current()?.reason == HandoffReasons.LOCKED) LaunchWatch.onHumanDone(claudeWaiting = hs.hasRecentWaiter())
        hs.onUnlocked()
    }

    private fun onStarted(ctx: Context, a: HandoffState.Active) {
        // 감시(LaunchWatch)는 90초 작업 창만 상태 기준으로 꺼지고, 마지막 조작 뒤 10초 창·잠금 해제 검사 표시는 그대로 둔다(개정 1 H-1)
        val engine = PolicyRuntime.engineOrNull
        val model = HandoffCards.model(a.reason, a.ask, engine?.handoff?.leftS(a) ?: HandoffState.TIMEOUT_MS / 1000, ResStrings(ctx), a.choices, asking = a.mode == HandoffState.Mode.ASKING, why = a.why)
        HandoffNotice.show(ctx, model)
        WorkSession.handoffStarted(model)
        Attention.start("handoff") // 사람 차례 카드·질문 카드(21절)
        if (a.reason == HandoffReasons.AUTH || a.reason == HandoffReasons.LOGIN) startWatch(a)
        // 22.1: "깨워서 조작"이면 풀어 달라는 넘겨주기에서 화면만 켠다. 잠기기 전이었으면 해제 방송이 오지 않을 수 있어 여기서 끝낸다
        if (a.reason == HandoffReasons.LOCKED) pool.execute {
            try {
                val e = PolicyRuntime.engineOrNull ?: return@execute
                val open = kotlinx.coroutines.runBlocking { e.wake?.wakeToAsk() == true }
                if (open && e.handoff.current()?.id == a.id) unlocked(e)
            } catch (_: Exception) {}
        }
    }

    private fun startWatch(a: HandoffState.Active) {
        val w = watch ?: return
        tickFuture?.cancel(false)
        pool.execute { try { w.begin(a) } catch (_: Exception) {} } // 시작 때의 모습(창 번호·구조 열쇠)을 적어 둔다 - 화면 읽기는 메인 스레드 밖에서
        tickFuture = ticker.scheduleWithFixedDelay({ try { w.tick() } catch (_: Exception) {} }, 1, 1, java.util.concurrent.TimeUnit.SECONDS)
    }

    private fun onEnded(ctx: Context, engine: PolicyEngine, e: HandoffState.Ended) {
        HandoffNotice.cancel(ctx)
        Attention.stop("handoff")
        tickFuture?.cancel(false); tickFuture = null
        var step = DoneStep.NONE
        if (e.close == HandoffClose.DONE) {
            // 저절로 이어 갔다(by=auto): 받을 Claude가 있어서 끝낸 것이니 Claude 앱을 앞으로 가져오지 않고 화면도 건드리지 않는다(A6-FR-044)
            step = if (e.by == "auto") DoneStep.NONE else pendingStep ?: if (engine.handoff.hasRecentWaiter()) DoneStep.NONE else DoneStep.BRING_CLAUDE // 잠금 해제로 끝났을 때도 같은 규칙
            pendingStep = null
            if (HandoffDoneRules.bringClaudeToFront(step, ScreenSettings.returnToClaude(ctx))) pool.execute { try { ClaudeApp.returnToFront(ctx) } catch (_: Exception) {} }
        }
        // 개정 1 M-2·M-10: 모든 출구에서 홈 전환·끝 문구가 끝날 틈(3초) 동안 90초 작업 창을 미루고, 기다리는 Claude가 없으면 다음 조작 명령이 켤 때까지 켜지 않는다.
        // [다 했어요]는 pressDone·잠금 해제 수신기가 끝내기 전에 이미 같은 값을 걸어 두었다(L-9, 같은 값을 다시 걸어도 멱등).
        LaunchWatch.onHumanDone(claudeWaiting = HandoffDoneRules.claudeWaitingAfter(e.close, step))
        var key = HandoffDoneRules.endTextKey(e.close, step)
        if (key == "h_end_done" && e.answer != null && e.answer != io.github.yesman9692.errandy.contracts.HandoffAnswers.SELF) key = "h_end_answered" // 묻기 답: "알겠어요, 이어서 할게요"
        WorkSession.handoffEnded(e.close, key?.let { ResStrings(ctx).get(it) })
    }

    /** [다 했어요](카드·알림). 다른 스레드에서 화면 상태를 읽어야 해서 따로 돌린다. */
    fun pressDone(ctx: Context) {
        pool.execute {
            try {
                val engine = PolicyRuntime.engineOrNull ?: return@execute
                val hs = engine.handoff
                if (!hs.isActive) return@execute
                // 직접 하기로 하신 막힌 앱이면 조용히 홈으로 나간다. 그 밖에는(패턴을 푼 뒤 나온 Play 서비스 등) 화면에 그대로 두고 다음 명령에서 여쭤본다
                val byHand = hs.current()?.reason == HandoffReasons.BLOCKED_APP
                val step = HandoffDoneRules.step(hs.hasRecentWaiter(), blockedAppFront(engine) && (byHand || !engine.staysAfterHandoff()))
                // "막힌 앱"을 직접 하기로 하신 것이면, 지금 앞에 있는 그 앱을 허용할지 이번 작업 동안 여쭤보지 않는다(홈으로 나가기 전에 적는다)
                if (byHand) engine.noteHandledByHand()
                pendingStep = step
                // L-9: 끝내기(기록·알림·홈 전환이 도는 사이) 전에 조용한 틈을 먼저 건다
                LaunchWatch.onHumanDone(claudeWaiting = HandoffDoneRules.claudeWaitingAfter(HandoffClose.DONE, step))
                // 차단 앱이 앞이면 토스트·표시 없이 조용히 홈으로 한 번 나간다(감시가 곧 켜져도 방금 일을 마친 사용자를 튕기지 않게, D5)
                val wentHome = step == DoneStep.HOME_QUIET && AgentAccessibilityService.instance?.global(AccessibilityService.GLOBAL_ACTION_HOME) == true
                if (!hs.done("user", screenHome = wentHome)) pendingStep = null
            } catch (_: Exception) { pendingStep = null }
        }
    }

    /**
     * 묻기 카드의 답(alpha.6): [code]는 [HandoffState.ANSWER_YES]·[HandoffState.ANSWER_NO]·선택지 번호. 사람 손으로만 들어온다.
     * 답은 승인이 아니다 - 이 길은 정책 엔진을 부르지 않고 넘겨주기 상태에 닫힌 값과 번호만 남긴다(A6-FR-014).
     */
    fun pressAnswer(code: Int) {
        pool.execute {
            try {
                val engine = PolicyRuntime.engineOrNull ?: return@execute
                val hs = engine.handoff
                if (!hs.isActive) return@execute
                // 답을 받을 Claude가 기다리고 있으면 화면·Claude 앱을 건드리지 않는다. 없으면 [다 했어요]와 같이 Claude 앱을 앞으로 가져온다(끝 문구는 "알겠어요, 이어서 할게요")
                val step = HandoffDoneRules.step(hs.hasRecentWaiter(), false)
                pendingStep = step
                LaunchWatch.onHumanDone(claudeWaiting = HandoffDoneRules.claudeWaitingAfter(HandoffClose.DONE, step))
                if (!hs.answer(code)) pendingStep = null
            } catch (_: Exception) { pendingStep = null }
        }
    }

    /** 묻기 카드의 [직접 할게요]. */
    fun pressSelf() { pool.execute { try { PolicyRuntime.engineOrNull?.handoff?.selfTakeOver() } catch (_: Exception) {} } }

    /** [그만할래요]: 넘겨주기와 작업 승인이 끝난다(긴급 정지는 아니다 — 새 명령은 받는다). */
    fun pressCancel() {
        pool.execute { try { PolicyRuntime.engineOrNull?.handoff?.cancel() } catch (_: Exception) {} }
    }

    private fun blockedAppFront(engine: PolicyEngine): Boolean = try {
        val a = engine.assessScreen()
        a.verdict == ScreenVerdict.Hidden && a.reason == BlockReasons.BLOCKED_APP
    } catch (_: Exception) { false }
}
