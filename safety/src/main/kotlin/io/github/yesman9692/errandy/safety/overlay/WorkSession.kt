package io.github.yesman9692.errandy.safety.overlay

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.yesman9692.errandy.safety.text.appString
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.tools.screen.ClaudeApp
import io.github.yesman9692.errandy.safety.tools.screen.ScreenRuntime
import io.github.yesman9692.errandy.safety.tools.screen.ScreenSettings
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * "작업 중" 상태 관리 (5.9, FR-023, FR-030).
 * 첫 조작 명령이 오면 떠 있는 창을 띄우고, phone_finish 또는 마지막 명령 뒤 5분(작업 승인 중 10분) 조용하면 끝낸다
 * (시간 초과로 닫을 때는 졸린 눈 안내만 보이고 Claude 앱으로 되돌리지 않는다).
 * 화면 읽기만 하는 동안에는 창을 띄우지 않는다. 차단 앱 되튕김 감시 창은 작은 창 수명과 따로 "도구 실행 중 또는 마지막 명령 뒤 90초"다([guardWindowOpen]).
 */
/**
 * 사용자가 직접 다른 앱으로 옮겼는지 가르는 규칙(순수 함수, 0.2.5 실기 E).
 * 에이전트 자신이 연 앱과 그 앱 안의 창 전환(권한 창·카메라 안의 다른 화면 등)은 사용자 전환이 아니다.
 */
object SwitchRules {
    /** 에이전트가 앱을 연(open_app·phone_intent·시계 요청) 직후 이 시간 안에 뜨는 창은 그 흐름의 일부로 본다. */
    const val LAUNCH_FOLLOW_MS = 15_000L

    /** 어느 앱이 떠도 전환으로 치지 않는 패키지: 시스템 UI·안드로이드 시스템·우리 앱·런처·엣지 서비스·권한/설치 창 */
    private val NEUTRAL: Set<String> = setOf(
        SystemProtection.SYSTEM_UI_PACKAGE, "android", SystemProtection.OWN_PACKAGE,
        "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.samsung.android.permissioncontroller",
    ) + io.github.yesman9692.errandy.safety.tools.screen.EdgeOverlay.HOST_PACKAGES

    fun neutral(pkg: String, imePackages: Set<String>): Boolean =
        pkg in NEUTRAL || pkg in imePackages || ClaudeApp.isClaude(pkg)

    /**
     * @param agentPackages 이번 작업에서 에이전트가 연·조작한 앱들
     * @param sinceAgentLaunchMs 에이전트가 마지막으로 앱을 연 뒤 지난 시간(연 적 없으면 Long.MAX_VALUE)
     */
    fun isUserSwitch(pkg: String, agentPackages: Set<String>, imePackages: Set<String>, sinceAgentLaunchMs: Long): Boolean {
        if (neutral(pkg, imePackages)) return false
        if (pkg in agentPackages) return false
        if (sinceAgentLaunchMs < LAUNCH_FOLLOW_MS) return false
        return true
    }
}

object WorkSession {
    /**
     * 마지막 명령 뒤 이만큼 조용하면 작업을 끝내고 Claude 앱으로 돌아온다(K21).
     * 0.2.5: 30초 -> 90초(모델이 화면 글을 읽고 생각하는 사이 복귀가 먼저 일어나 다음 scroll이 stale_screen으로 실패). 2026-12-18: 90초 -> 5분 — 가만히 있을 때 작은 창이
     * "생각 중"·"답 기다림(60초부터)"을 보일 시간을 주려는 사용자 결정. 화면 도구뿐 아니라 어떤 명령이 와도 이 시간을 다시 센다.
     */
    private const val IDLE_MS = OverlayMachine.CLOSE_AFTER_MS
    /** 작업 승인(5.17)이 살아 있는 동안은 10분 무명령이 작업 끝의 기준이다(D13, 5분 → 10분). */
    private const val PLAN_IDLE_MS = OverlayMachine.CLOSE_AFTER_PLAN_MS
    private fun idleMs(): Long = if (io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.peekPlan() != null) PLAN_IDLE_MS else IDLE_MS
    private const val USER_SWITCH_GRACE_MS = 2_500L

    private val main = Handler(Looper.getMainLooper())
    private var svc: AgentAccessibilityService? = null
    private var overlay: AgentOverlay? = null

    /** 작업이 켜져 있나. 켜지고 꺼지는 순간(false<->true)마다 작업 번호를 만들고 지운다 - 임시 허용("이번 작업만")이 이 번호에 묶인다(alpha.5 16번). 모든 `active = ...`가 이 한 곳을 지난다. */
    @Volatile var active = false
        private set(v) {
            val was = field
            field = v
            if (v && !was) taskLedger()?.taskStarted() else if (!v && was) taskLedger()?.taskEnded()
        }
    private fun taskLedger(): io.github.yesman9692.errandy.safety.policy.TaskLedger? = try { io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.tasks } catch (_: Throwable) { null }
    /** 넘겨주기(사람 차례, docs/spec-handoff.md) 중인가: 닫힘 시계·사용자 전환 판정·막힘 표시가 멈춘다. */
    @Volatile private var handoffOn = false
    private var card: HandoffCardOverlay? = null
    /** 넘겨주기를 phone_finish로 거둔 직후의 작업 끝은 Claude 앱으로 돌아가지 않는다(H-AC-016). */
    @Volatile private var noReturnNext = false
    @Volatile private var userSwitched = false
    @Volatile private var stoppedThisTask = false
    @Volatile var openedSplit = false
    @Volatile private var lastAgentPackage: String? = null
    private val agentPackages = java.util.concurrent.CopyOnWriteArraySet<String>()
    @Volatile private var lastAgentLaunch = 0L
    @Volatile private var lastCommandEnd = 0L
    private val running = AtomicInteger(0)
    /** 작은 창이 "지금 무슨 상태인지"(일하는 중·생각 중·답 기다림·오류·끝)를 정하는 상태기계(실기 피드백 9번). 폰이 아는 사실만 쓴다. */
    private val machine = OverlayMachine { SystemClock.elapsedRealtime() }
    /** 도구가 돌지 않는 동안 1초마다 상태를 다시 정해 작은 창에 반영한다(시간이 지나 생각 중→답 기다림으로 바뀌는 것). */
    private val moodTick = object : Runnable {
        override fun run() {
            if (!active || stoppedThisTask) return
            applyMood()
            if (running.get() == 0) main.postDelayed(this, MOOD_TICK_MS)
        }
    }
    private const val MOOD_TICK_MS = 1_000L
    private val idleTask = Runnable {
        if (handoffOn) return@Runnable // 사람 차례 동안은 5분·10분 닫힘 시계를 세지 않는다(H-FR-009)
        // 0.2.21: 일시정지 중에는 작업 끝(창 닫기·Claude 앱 복귀)을 미룬다. 정지 단추는 그대로 있다.
        if (io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.isPaused() == true) main.postDelayed(this.idleTaskRef, 15_000L)
        else Thread({ finish(returnToClaude = true, timedOut = true) }, "agent-finish").start() // 시간 초과로 닫음: "다 했어요"가 아니다
    }
    private val idleTaskRef: Runnable get() = idleTask
    /** "다 했어요"를 보여 준 뒤 창 닫기(디자인 정본: 3초). 그사이 명령이 돌면 닫지 않는다. */
    private const val DONE_MS = 3_000L
    /** 시간 초과 안내는 글이 길어 조금 더 보인다. */
    private const val TIMEOUT_SHOW_MS = 5_000L
    private val hideAfterDone = Runnable { if (running.get() == 0) { overlay?.hide(); overlay = null } }
    private val hideAfterStop = Runnable { overlay?.hide(); overlay = null; active = false }
    /** 놀란 눈을 푸는 시간(검수 L-2). 글이 바뀔 때 바로 풀지 않는다 — 되튕김 직후 정책 쪽이 창 글을 다시 쓰면 놀란 눈이 안 보인다. */
    private const val BLOCKED_MS = 5_000L
    private val clearBlocked = Runnable {
        val s = svc ?: return@Runnable
        val e = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull
        val fallback = if (e?.isPaused() == true) s.appString(R.string.a_overlay_paused) else lastBody.ifEmpty { s.appString(R.string.a_overlay_working) }
        overlay?.clearBlocked(s.appString(R.string.a_overlay_blocked), fallback)
    }

    fun attach(s: AgentAccessibilityService) {
        svc = s
    }

    /** 지금 상태에 맞는 표정·점·말풍선 글을 작은 창에 반영한다. 메인 스레드. */
    private fun applyMood() {
        val o = overlay ?: return
        val s = svc ?: return
        val mood = machine.mood()
        if (mood == Mood.WAITING_REPLY) o.goHome() // 마지막 명령 뒤 60초: 비킨 자리에서 돌아온다
        val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull
        val texts = ResSafetyTexts(s)
        val planLine = engine?.let { io.github.yesman9692.errandy.safety.policy.PlanStatusLine.of(texts, it) }
        val strings = ResStrings(s)
        val guide = if (mood == Mood.ERROR) machine.guideKey()?.let { HandoffGuide.text(it, strings) } else null // 사람이 풀 수 있는 막힘: 이유 / 할 일 두 줄·60초
        o.setMood(mood, OverlayTexts.compose(texts, mood, lastBody, planLine, machine.errorReason(), s.appString(R.string.a_overlay_done), guardOpen = machine.guardWindowOpen(), guide = guide))
    }

    fun detach() {
        main.removeCallbacks(moodTick)
        main.post { main.removeCallbacks(hideAfterDone); main.removeCallbacks(hideAfterStop); main.removeCallbacks(handoffTick); main.removeCallbacks(endAfterHandoff); card?.hide(); card = null; overlay?.hide(); overlay = null }
        svc = null
        active = false
        main.post { TutorialTip.serviceGone() }
    }

    /** 작은 창이나 넘겨주기 카드가 화면에 있나(돌아오는 작은 창은 함께 뜨지 않는다). 메인 스레드. */
    fun windowShown(): Boolean = overlay != null || card != null

    /** 조작 명령 시작: 창이 없으면 띄우고 문구를 바꾼다. 명령이 도는 동안은 "조용한 시간"을 세지 않는다. */
    fun commandStart() {
        running.incrementAndGet()
        main.removeCallbacks(idleTask)
        main.removeCallbacks(moodTick)
        main.post { main.removeCallbacks(endAfterHandoff) } // 넘겨주기 끝 문구를 보이는 중에 다음 명령이 오면 작업 세션을 닫지 않는다
        if (!active) machine.reset() // 화면 저장 장수는 작은 창을 다시 열어도 0으로 돌리지 않는다 - 작업 단위(phone_finish)로만(검수 L-3)
        machine.toolStarted()
        // 새 작업이 시작되면 지난 작업의 말풍선 글을 비운다(안 비우면 첫 note가 오기 전 "'앱' 열기" 같은 옛 글이 잠깐 보인다, 실사용 26번)
        if (!active) { userSwitched = false; stoppedThisTask = false; agentPackages.clear(); lastAgentLaunch = 0L; lastBody = "" }
        active = true
        taskLedger()?.taskStarted() // 리뷰 L-8: active가 이미 true인데 엔진이 번호를 지운 경우(넘겨주기 중 phone_finish 등) 새 명령이 번호를 새로 만든다. 번호가 있으면 아무 일도 안 한다.
        val s = svc ?: return
        main.post {
            askingFingerprint = false // 지문 창의 끝 알림을 놓쳤어도 다음 명령에서 푼다
            main.removeCallbacks(hideAfterDone); main.removeCallbacks(hideAfterStop) // 옛 작업의 닫기 예약이 새 작업의 창(정지 단추)을 지우지 않게
            if (overlay == null) overlay = AgentOverlay(s, { stopPressed() }, { pausePressed() })
            if (overlay?.isShown != true) overlay?.show(s.appString(R.string.a_overlay_working))
            else overlay?.resume(s.appString(R.string.a_overlay_working))
            overlay?.setPaused(io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.isPaused() == true)
        }
    }

    /** [errorCode]: 마지막 도구가 오류로 끝났으면 폰이 아는 코드(작은 창 막힘 표정·사유에 쓴다), 아니면 null. */
    fun commandEnd(errorCode: String? = null) {
        lastCommandEnd = SystemClock.elapsedRealtime()
        machine.toolEnded(errorCode)
        if (running.decrementAndGet() <= 0) {
            running.set(0)
            main.removeCallbacks(idleTask)
            if (active) {
                main.postDelayed(idleTask, idleMs())
                main.removeCallbacks(moodTick); main.post(moodTick) // 바로 한 번 반영하고 1초마다 다시 정한다
            }
        }
    }

    /** 작업이 꺼져 있는 읽기 명령이 알림창을 기다리는 동안 작은 창만 임시로 띄웠나(리뷰 M-4: 이때 작업 번호를 만들지 않는다). */
    @Volatile private var shadeOnlyOverlay = false

    /**
     * 알림창 기다림(alpha.5 10번): 기다리는 동안 작은 창이 "일하는 중"으로 [text]를 보인다(알림창 위로 보이는지는 실기 R-3). 끝나면 [shadeWaitEnd].
     * 이미 작업 중이거나 조작 명령이면(조작 명령은 시작할 때 이미 작업을 켰다) 지금처럼 이어 간다. **작업이 꺼져 있는 읽기 명령**이면 작업을 켜지 않는다 -
     * "읽기는 작업을 켜지 않는다"(5.7)이고 "이번 작업만" 허용이 읽기에 이어받히면 안 된다(리뷰 M-4). 이때는 작은 창만 잠깐 띄웠다가 걷는다.
     */
    fun shadeWaitBegin(text: String) {
        if (active) { commandStart(); note(text); return }
        val s = svc ?: return
        shadeOnlyOverlay = true
        main.post {
            if (!shadeOnlyOverlay) return@post
            if (overlay == null) overlay = AgentOverlay(s, { stopPressed() }, { pausePressed() })
            if (overlay?.isShown != true) overlay?.show(text) else overlay?.setText(text)
        }
    }
    fun shadeWaitText(text: String) {
        if (shadeOnlyOverlay) { main.post { if (shadeOnlyOverlay) overlay?.setText(text) }; return }
        note(text)
    }
    fun shadeWaitEnd() {
        if (shadeOnlyOverlay) {
            shadeOnlyOverlay = false
            main.post { if (!active) { overlay?.hide(); overlay = null } } // 그사이 작업이 켜졌으면(다시 실행한 조작 명령) 창은 그대로 둔다
            return
        }
        commandEnd(null)
    }

    /** 막힌 앱을 허용할지 여쭤보는 창이 떴다(null)·닫혔다(결과). 앱 이름은 적지 않는다. */
    fun hereAsk(result: io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult?) {
        val s = svc ?: return
        if (result == null) { main.post { afterAsk.opened() }; shadeWaitBegin(s.appString(R.string.safety_overlay_here_wait)); return }
        main.post { afterAsk.closed(); returnAfterAsk() }
        shadeWaitEnd()
        when (result) {
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.REFUSED, io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.NO_ANSWER -> note(s.appString(R.string.safety_overlay_here_no))
            else -> note("")
        }
    }

    /** Dispatcher가 알리는 오류 결과(사전 거절 포함). 작은 창이 떠 있는 작업 중일 때만 반영한다. */
    fun commandBlocked(errorCode: String) {
        if (!active || handoffOn) return
        val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull
        // 막힘 안내(④ 강화): 폰이 아는 이유만 — 엔진이 거부할 때 정해 둔 이유(alpha.5 FR-016: 거부 뒤에 화면을 다시 판정하지 않는다), 앱 열기 거절은 차단·미허용일 때만
        val reason = engine?.lastBlockReason
        if (reason == io.github.yesman9692.errandy.contracts.DenyCauses.APP_REFUSED || reason == io.github.yesman9692.errandy.contracts.DenyCauses.APP_NO_ANSWER) {
            svc?.let { note(it.appString(R.string.safety_overlay_here_no)) } // 여쭤본 답이다. 일반 막힘 글로 덮지 않는다
            return
        }
        machine.failed(errorCode, reason, io.github.yesman9692.errandy.safety.tools.screen.ClickAudit.lastRefusalBlocked)
        if (running.get() == 0) { main.removeCallbacks(moodTick); main.post(moodTick) }
    }

    /** 읽기 도구(작은 창을 띄우지 않는 도구)가 끝났다: 마지막 도구 시각·결과 코드만 갱신한다. */
    fun readEnded(errorCode: String?) {
        if (!active) return
        machine.toolEnded(errorCode)
        if (running.get() == 0) { main.removeCallbacks(moodTick); main.post(moodTick) }
    }

    /** 읽기 명령: 창은 띄우지 않지만 이미 작업 중이면 조용한 시간을 다시 센다 */
    fun touch() {
        if (handoffOn) return // 사람 차례 동안은 "마지막 명령"이 아니다
        if (active) machine.activity()
        if (active && running.get() == 0) {
            main.removeCallbacks(idleTask)
            main.postDelayed(idleTask, idleMs())
        }
    }

    /**
     * 작업 승인이 생기거나 쓰이거나 없어졌다(5.17): 떠 있는 창에 "작업 승인 중 · 남은 ○분 · 결제 ○회 남음"을 보여 주고, 조용한 시간 기준을 다시 잡는다.
     * 승인이 끝나면(사유는 폰 기록에 있다) 창 문구를 일반으로 돌린다. 끌 수 없는 정지 단추는 그대로 창에 있다.
     */
    fun planChanged(engine: io.github.yesman9692.errandy.safety.policy.PolicyEngine) {
        note(if (engine.peekPlan() != null) lastBody else svc?.appString(R.string.safety_overlay_plan_ended) ?: "")
        if (active && running.get() == 0 && !handoffOn) { main.removeCallbacks(idleTask); main.postDelayed(idleTask, idleMs()) }
    }

    /**
     * 앱 언어가 바뀌었다(FR-006, 5.7): 단추 글과 고정 문구는 바로 새 언어로 다시 그린다. 말풍선의 "지금 동작" 한 줄([lastBody])은 옛 언어 그대로 둔다
     * — 다음 동작부터 새 언어(수용).
     */
    fun onLocaleChanged() {
        main.post {
            val o = overlay ?: return@post
            o.relabel()
            applyMood()
        }
    }

    /** 방금 한 동작 한 줄 — 폰이 직접 만든 문구만 넣는다 */
    @Volatile private var lastBody = ""

    /** 떠 있는 창 문구. 작업 승인이 살아 있으면 앞에 "작업 승인 중 · 남은 ○분 · …" 줄을 붙여 다음 동작 문구가 덮어쓰지 못하게 한다(0.2.18 M-3). */
    fun note(text: String) {
        lastBody = text
        // 말풍선 글(승인 범위 사용 횟수 줄 + 지금 상태)은 상태에 맞게 한 곳에서 만든다 - 실기 보완 8 · 실기 피드백 9번
        main.post { applyMood() }
    }

    /** 차단 앱에서 홈으로 튕겼다 — 창이 떠 있을 때만 놀란 눈. 아무 스레드에서나. */
    fun showBlocked() {
        val s = svc ?: return
        main.post {
            overlay?.showBlocked(s.appString(R.string.a_overlay_blocked))
            main.removeCallbacks(clearBlocked); main.postDelayed(clearBlocked, BLOCKED_MS)
        }
    }

    /** 승인 창이 뜨고 닫힐 때(눈만 바뀐다 — 승인 판정과 무관). */
    fun approvalWaiting(on: Boolean) {
        main.post { overlay?.setWaiting(on) }
    }

    fun setAgentPackage(pkg: String?) {
        if (pkg != null) { lastAgentPackage = pkg; agentPackages.add(pkg); io.github.yesman9692.errandy.safety.tools.screen.LastApp.note(pkg) }
    }

    /** 에이전트가 앱을 열었다(open_app·phone_intent·시계 요청). 이 직후 15초 안에 뜨는 창과 [pkg]는 그 흐름의 일부다(사용자 전환 아님). */
    fun noteAgentLaunch(pkg: String?) {
        lastAgentLaunch = SystemClock.elapsedRealtime()
        setAgentPackage(pkg)
    }

    /** 에이전트가 화면 흐름 중이다(작업 중). 직행 도구 뒤 자동 복귀가 이 흐름을 끊지 않게 하는 데 쓴다. */
    fun isWorking(): Boolean = active

    /**
     * 차단 앱 되튕김 감시(LaunchGuard)가 "작업 중"으로 볼 때: 도구 실행 중이거나 마지막 명령 뒤 90초 이내. 작은 창이 떠 있는 시간(5분)과 **따로**다 —
     * 작은 창이 "손대셔도 돼요"라고 말하는 동안(= 이 창이 닫힌 뒤) 사람이 연 차단 앱을 되튕기지 않는다.
     */
    fun guardWindowOpen(): Boolean = active && machine.guardWindowOpen()

    /** 사람이 직접 다른 앱으로 옮겼다고 기록됐나(0.2.8 H-5: 사람이 연 차단 앱 창은 이벤트 감시가 되튕기지 않는다). */
    fun userSwitchedNow(): Boolean = userSwitched

    /** 스크린샷 찍는 동안 창을 잠시 숨긴다 */
    fun captureHidden(hidden: Boolean) {
        main.post { overlay?.setCaptureHidden(hidden); card?.setCaptureHidden(hidden); TutorialTip.setCaptureHidden(hidden) }
    }

    /**
     * 화면 저장(alpha.6 A6-FR-024): Errandy 창(작은 창·손잡이·카드)을 모두 숨기고, **메인 스레드가 숨김을 끝냈다고 알린 뒤** true를 돌려준다.
     * [timeoutMs] 안에 알림이 없으면 false(찍지 않는다). 메인 스레드에서 부르지 말 것.
     */
    fun captureHiddenAwait(timeoutMs: Long): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) { overlay?.setCaptureHidden(true); card?.setCaptureHidden(true); TutorialTip.setCaptureHidden(true); return true }
        val latch = CountDownLatch(1)
        main.post { overlay?.setCaptureHidden(true); card?.setCaptureHidden(true); TutorialTip.setCaptureHidden(true); latch.countDown() }
        return latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /** 화면을 갤러리에 저장했다(A6-FR-030): 작은 창 말풍선에 3초(금융 앱이면 5초 + "다 쓰면 지워 주세요"). */
    fun captureSaved(financial: Boolean) {
        val s = svc ?: return
        val text = s.appString(if (financial) R.string.cap_saved_fin else R.string.cap_saved)
        val ms = if (financial) 5_000L else 3_000L
        note(text)
        main.post { overlay?.setText(text); main.postDelayed({ if (lastBody == text) { note(""); overlay?.setText(s.appString(R.string.a_overlay_working)) } }, ms) }
    }

    /** 한 획 경로(선분)가 떠 있는 창 위를 실제로 지나가나(0.2.15). 시작·끝·중간 어디든 겹치면 true. */
    fun overlayCrosses(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        if (overlay == null && card == null && !TutorialTip.isShown()) return false
        val check = {
            val rects = listOfNotNull(overlay?.screenRect(), card?.screenRect(), TutorialTip.screenRect())
            rects.any { r -> io.github.yesman9692.errandy.safety.tools.screen.SegmentRect.intersects(x1, y1, x2, y2, r[0], r[1], r[2], r[3]) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return check()
        val latch = CountDownLatch(1)
        var res = false
        main.post { res = check(); latch.countDown() }
        latch.await(500, TimeUnit.MILLISECONDS)
        return res
    }

    // ---- 작은 창 비키기(17.1) ----
    /** 떠 있는 Errandy 창의 네모(열쇠 = 그 창). 작은 창이 피한다. 메인 스레드에서만 만진다. */
    private val cards = LinkedHashMap<Any, io.github.yesman9692.errandy.safety.tools.screen.Box>()
    private val softCards = LinkedHashMap<Any, List<io.github.yesman9692.errandy.safety.tools.screen.Box>>()
    private var askingFingerprint = false

    /** 창이 붙었거나 크기가 바뀌었거나([box]) 사라졌다(null). [soft]는 되도록 피하는 것(돈 창의 테두리 친 값). */
    fun avoid(key: Any, box: io.github.yesman9692.errandy.safety.tools.screen.Box?, soft: List<io.github.yesman9692.errandy.safety.tools.screen.Box> = emptyList()) {
        main.post {
            if (box == null) { cards.remove(key); softCards.remove(key); returnAfterAsk(); return@post }
            cards[key] = box; softCards[key] = soft
            stepAside()
        }
    }

    /** Errandy 창·지문 창에 맞춰 자리를 다시 본다. 메인 스레드. */
    private fun stepAside() {
        val o = overlay ?: return
        if (!o.isShown) return
        val area = o.usableArea()
        // 지문 창은 시스템 창이라 어디까지 덮는지 모른다: 쓸 수 있는 맨 위만 남긴다
        val bio = if (askingFingerprint) listOf(io.github.yesman9692.errandy.safety.tools.screen.Box(area.left, area.top + o.largestSize().second + 40, area.right, area.bottom)) else emptyList()
        val got = if (askingFingerprint) o.dodge(null, bio) else o.dodge(null, cards.values.toList(), softCards.values.flatten())
        if (got == AgentOverlay.Dodge.FINGER) main.postDelayed({ stepAside() }, 1_100L)
    }

    fun fingerprint(on: Boolean) {
        main.post { askingFingerprint = on; if (on) stepAside() else returnAfterAsk() }
    }

    private val afterAsk = ReturnAfterAsk()
    /** 여쭤보는 창이 닫혔고 피할 창이 남지 않았으면 원래 자리로. 손가락이 닿아 있으면 조금 뒤에 다시. 메인 스레드. */
    private fun returnAfterAsk() {
        if (!afterAsk.now(cards.size, askingFingerprint)) return
        if (overlay?.goHome() != false) afterAsk.done() else main.postDelayed({ returnAfterAsk() }, 1_100L)
    }

    /** 돈 창처럼 나중에 뜬 Errandy 오버레이 위로 작은 창을 올린다. */
    fun raiseOverlay() { main.post { overlay?.takeIf { it.isShown }?.raise() } }

    /** 승인 창 카드가 작은 창 자리를 남겨야 하는 높이(px). 안 떠 있으면 0. 메인 스레드. */
    fun overlayReserve(): Int {
        val o = overlay?.takeIf { it.isShown } ?: return 0
        return o.largestSize().second + (OverlayDodge.MARGIN_DP * 2 * (svc?.resources?.displayMetrics?.density ?: 0f)).toInt()
    }

    /**
     * 누르거나 밀기 전에 작은 창에게 비켜 달라고 한다. 이미 비어 있으면 아무것도 하지 않는다. 옮긴 뒤에는 실제 위치를 다시 읽고 한 프레임 더 기다린다.
     * false = 못 비켰다(자리 없음, 0.5초 안에 답 없음, 손가락이 1.5초 넘게 닿아 있음) - 누르지 않는다. 메인 스레드에서 부르지 말 것.
     */
    fun dodge(x1: Int, y1: Int, x2: Int, y2: Int, keyboard: List<io.github.yesman9692.errandy.safety.tools.screen.Box>): Boolean {
        if (overlay == null) return true
        val path = intArrayOf(x1, y1, x2, y2)
        val until = SystemClock.elapsedRealtime() + 1_500L
        while (true) {
            var got: AgentOverlay.Dodge? = null
            val asked = CountDownLatch(1)
            main.post { got = overlay?.dodge(path, cards.values.toList(), keepOff = keyboard) ?: AgentOverlay.Dodge.CLEAR; asked.countDown() }
            if (!asked.await(500, TimeUnit.MILLISECONDS)) return false
            when (got) {
                AgentOverlay.Dodge.CLEAR -> return true
                AgentOverlay.Dodge.MOVED -> {
                    var clear = false
                    val seen = CountDownLatch(1)
                    main.postDelayed({
                        val r = overlay?.screenRect()
                        clear = r == null || !io.github.yesman9692.errandy.safety.tools.screen.SegmentRect.intersects(x1, y1, x2, y2, r[0], r[1], r[2], r[3])
                        main.postDelayed({ seen.countDown() }, 32L)
                    }, 32L)
                    return seen.await(400, TimeUnit.MILLISECONDS) && clear
                }
                AgentOverlay.Dodge.FINGER -> { if (SystemClock.elapsedRealtime() >= until) return false; Thread.sleep(100) }
                else -> return false
            }
        }
    }

    fun overlayContains(x: Int, y: Int): Boolean {
        if (overlay == null && card == null && !TutorialTip.isShown()) return false
        val hit = { (overlay?.contains(x, y) ?: false) || (card?.contains(x, y) ?: false) || TutorialTip.contains(x, y) }
        if (Looper.myLooper() == Looper.getMainLooper()) return hit()
        val latch = CountDownLatch(1)
        var r = false
        main.post { r = hit(); latch.countDown() }
        latch.await(500, TimeUnit.MILLISECONDS)
        return r
    }

    /** 사용자가 작업 중 직접 다른 앱으로 옮겼는지 감지 (명령이 끝난 지 잠시 뒤에 낯선 앱 창이 뜬 경우) */
    fun onWindowStateChanged(pkg: String) {
        if (!active || running.get() > 0 || handoffOn) return // 사람 차례 동안 사람이 앱을 옮기는 것은 전환 기록이 아니다(H-FR-019)
        if (SystemClock.elapsedRealtime() - lastCommandEnd < USER_SWITCH_GRACE_MS) return
        val now = SystemClock.elapsedRealtime()
        val since = if (lastAgentLaunch == 0L) Long.MAX_VALUE else now - lastAgentLaunch
        if (SwitchRules.isUserSwitch(pkg, agentPackages, imePackages(), since)) {
            userSwitched = true
        } else if (!SwitchRules.neutral(pkg, imePackages()) && pkg !in agentPackages) {
            agentPackages.add(pkg) // 열기 직후에 뜬 창은 그 흐름의 일부로 기억한다(같은 앱의 다음 창 전환도 전환이 아니다)
        }
    }

    /** 켜진 키보드(IME) 앱 패키지들. 키보드 창 이벤트는 사용자 전환이 아니다. 못 읽으면 빈 집합. */
    private fun imePackages(): Set<String> {
        val s = svc ?: return emptySet()
        return try {
            val imm = s.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.enabledInputMethodList.map { it.packageName }.toSet()
        } catch (e: Exception) { emptySet() }
    }

    /** 떠 있는 창의 일시정지/재개 단추(0.2.21, 5.18.6). 일시정지는 10분 뒤 자동으로 풀린다. */
    private fun pausePressed() {
        val e = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return
        if (e.isPaused()) setPaused(false, e) else setPaused(true, e, "user")
    }

    /** 전화 자동 일시정지·해제에서도 부른다. 메인 스레드. */
    fun setPaused(paused: Boolean, e: io.github.yesman9692.errandy.safety.policy.PolicyEngine, by: String = "user") {
        main.removeCallbacks(autoResume)
        val s = svc
        if (paused) {
            e.pauseNow(by)
            main.postDelayed(autoResume, e.PAUSE_MAX_MS + 500)
            overlay?.setPaused(true)
            if (s != null) overlay?.setText(s.appString(R.string.a_overlay_paused))
        } else {
            e.resumeFromPause()
            overlay?.setPaused(false)
            overlay?.setText(if (lastBody.isNotEmpty()) lastBody else (s?.appString(R.string.a_overlay_working) ?: ""))
        }
    }

    private val autoResume = Runnable {
        val e = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return@Runnable
        if (!e.isPaused()) { e.resumeFromPause(); overlay?.setPaused(false); overlay?.setText(lastBody.ifEmpty { svc?.appString(R.string.a_overlay_working) ?: "" }) }
    }

    /** Errandy 홈의 긴급 정지(계약 SafetyStatusReader.emergencyStop) — 떠 있는 창의 정지 단추와 같은 처리(접근성 서비스가 없으면 엔진 정지만). */
    fun stopFromApp() { main.post { if (svc != null) stopPressed() } }

    /** 떠 있는 창의 정지 단추 (FR-023): 진행 중·대기 중 명령 취소, 폰 앱에서 다시 켤 때까지 거부 */
    private fun stopPressed() {
        val s = svc ?: return
        stoppedThisTask = true
        TutorialTip.drop()
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.disarm()
        ScreenRuntime.emergencyStop(s)
        main.removeCallbacks(idleTask)
        main.removeCallbacks(moodTick)
        main.removeCallbacks(hideAfterDone); main.removeCallbacks(hideAfterStop)
        overlay?.showStopped(s.appString(R.string.a_overlay_stopped))
        main.postDelayed(hideAfterStop, 4000)
    }

    /**
     * 작업 끝: 옆 칸 닫기 → 창 닫기 → Claude 앱 복귀(K21).
     * 사용자가 직접 다른 앱으로 옮겼거나 정지를 눌렀다면 복귀하지 않는다. 메인 스레드에서 부르지 말 것.
     */
    fun finish(returnToClaude: Boolean, timedOut: Boolean = false): JSONObject {
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.onWorkFinished() // 0.2.10 H-7: 작업이 끝나도 감시는 마지막 조작 뒤 10초 그대로(늦게 열리는 차단 앱을 놓치지 않는다)
        val s = svc
        main.removeCallbacks(idleTask)
        main.removeCallbacks(moodTick)
        if (!timedOut) machine.finished() // phone_finish로 끝: 작은 창은 "다 했어요"(아래). 시간 초과로 닫을 때는 끝난 것이 아니므로 DONE이 아니다.
        val out = JSONObject()
        if (s == null) return out.put("overlay_closed", false)
        var sideClosed = false
        if (openedSplit) {
            val appWins = s.readWindows().count { !it.isSystemUi && it.pkg != null }
            if (appWins >= 2) {
                sideClosed = s.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) // [확인 필요] 실기
                Thread.sleep(500)
            }
            openedSplit = false
        }
        val wasActive = active
        if (timedOut && wasActive) main.post { TutorialTip.drop() } // 조용해서 끝난 작업은 "됐어요"가 아니다
        val latch = CountDownLatch(1)
        main.post {
            val o = overlay
            if (o != null && o.isShown && wasActive && !stoppedThisTask) {
                val kind = if (timedOut) CloseKind.TIMEOUT else CloseKind.DONE
                o.goHome()
                o.showClosing(kind, OverlayTexts.closeText(ResSafetyTexts(s), kind, s.appString(R.string.a_overlay_done)))
                main.removeCallbacks(hideAfterDone)
                main.postDelayed(hideAfterDone, if (timedOut) TIMEOUT_SHOW_MS else DONE_MS)
            } else { o?.hide(); overlay = null }
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
        active = false
        out.put("overlay_closed", true).put("side_closed", sideClosed)

        // 사용자가 옮긴 것으로 기록됐어도 지금 앞에 있는 앱이 에이전트가 연 앱·중립 창이면 사용자가 데려간 것이 아니다(0.2.5 E)
        if (userSwitched) {
            val fg = try { io.github.yesman9692.errandy.safety.access.AccessibilityScreenProbe.foregroundPackage() } catch (e: Exception) { null }
            if (fg != null && (fg in agentPackages || SwitchRules.neutral(fg, imePackages()))) userSwitched = false
        }
        val noReturn = noReturnNext; noReturnNext = false
        val skip = ReturnRules.skipReason(returnToClaude && !noReturn, returnToClaude && !noReturn && ScreenSettings.returnToClaude(s), timedOut, wasActive, userSwitched, stoppedThisTask)
        if (skip != null) out.put("returned", false).put("reason", skip)
        else {
            val why = ClaudeApp.returnToFront(s)
            out.put("returned", why == null)
            if (why != null) out.put("reason", why)
        }
        return out
    }

    /**
     * phone_finish 도구 경로. 소유 기기의 finish는 [HandoffState.onFinished]가 이미 넘겨주기를 거둔 뒤에 오므로 여기서는 넘겨주기가 없다.
     * 넘겨주기가 아직 진행 중이면 다른 기기의 finish다: 작업 승인은 이미 끝났고(엔진), 사람 차례 화면(카드·은행 앱)은 건드리지 않는다(개정 1 M-5).
     */
    fun finishFromTool(): JSONObject {
        io.github.yesman9692.errandy.safety.tools.screen.CaptureLedger.reset() // 새 작업에서는 화면 저장이 다시 10장(A6-FR-029)
        if (!HandoffFinishRules.touchesScreen(io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.handoff?.isRunning == true)) {
            return JSONObject().put("overlay_closed", false).put("returned", false).put("reason", "handoff_active")
        }
        return finish(returnToClaude = true)
    }

    // ---------------- 넘겨주기(사람 차례 ⑥, docs/spec-handoff.md 5.2) ----------------

    /** 사람 차례 동안 1초마다: 15분이 지났는지 보고(시간 초과는 상태가 스스로 끝난다) 카드의 남은 분을 고친다. */
    private val handoffTick = object : Runnable {
        override fun run() {
            if (!handoffOn) return
            val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return
            engine.handoff.expireIfDue()
            val a = engine.handoff.current() ?: return // 끝났다면 끝남 알림이 이미 정리한다
            val s = svc
            if (s != null) card?.updateLeft(HandoffCards.model(a.reason, a.ask, engine.handoff.leftS(a), ResStrings(s), a.choices, asking = a.mode == io.github.yesman9692.errandy.safety.policy.HandoffState.Mode.ASKING, why = a.why))
            main.postDelayed(this, 1_000L)
        }
    }

    /** 그만·시간 초과 뒤 끝 문구를 보여 준 다음 작업 세션을 닫는다(Claude 앱으로 돌아가지 않는다 — 사람이 거절했거나 떠났다). 그사이 새 명령이 돌면 닫지 않는다. */
    private val endAfterHandoff = Runnable {
        if (handoffOn || running.get() > 0) return@Runnable
        card?.hide(); card = null
        overlay?.hide(); overlay = null
        active = false
    }

    /** 넘겨주기 시작: 작은 창 대신 카드를 띄운다(작은 창이 없어도 작업 세션을 시작한다). 접근성이 꺼져 있으면 카드 없이 알림만 동작한다(H-FR-016). */
    internal fun handoffStarted(model: HandoffCardModel) {
        handoffOn = true
        noReturnNext = false
        main.post {
            main.removeCallbacks(idleTask); main.removeCallbacks(moodTick); main.removeCallbacks(hideAfterDone); main.removeCallbacks(hideAfterStop); main.removeCallbacks(endAfterHandoff)
            main.removeCallbacks(handoffTick); main.postDelayed(handoffTick, 1_000L) // 접근성이 꺼져 카드가 없어도 15분 시간 초과는 제때 끝낸다
            val s = svc ?: return@post
            if (!active) { machine.reset(); userSwitched = false; stoppedThisTask = false; agentPackages.clear(); lastAgentLaunch = 0L }
            active = true
            overlay?.setHandoffHidden(true)
            card?.hide()
            card = HandoffCardOverlay(s, { HandoffUi.pressDone(s) }, { HandoffUi.pressCancel() }, { stopPressed() }, { HandoffUi.pressAnswer(it) }, { HandoffUi.pressSelf() }).also { it.show(model) }
        }
    }

    /** 묻기 카드에서 [직접 할게요]를 눌러 사람 차례 모양으로 바뀌었다: 카드를 새 모양으로 다시 띄운다(A6-FR-008). */
    internal fun handoffModeChanged(model: HandoffCardModel) {
        main.post {
            val s = svc ?: return@post
            if (!handoffOn) return@post
            card?.hide()
            card = HandoffCardOverlay(s, { HandoffUi.pressDone(s) }, { HandoffUi.pressCancel() }, { stopPressed() }, { HandoffUi.pressAnswer(it) }, { HandoffUi.pressSelf() }).also { it.show(model) }
        }
    }

    /**
     * 넘겨주기 끝. [text]는 카드에 잠깐 보일 끝 문구(없으면 카드를 바로 닫는다).
     * 다 했어요 = 그 시각이 "마지막 명령"이라 90초 감시·5/10분 닫힘 시계를 다시 센다(H-FR-019). 그만·시간 초과 = 문구 뒤 작업 세션 종료. 정지·finish·끊김 = 카드 바로 닫기.
     */
    internal fun handoffEnded(close: io.github.yesman9692.errandy.safety.policy.HandoffClose, text: String?) {
        handoffOn = false
        main.post {
            main.removeCallbacks(handoffTick)
            userSwitched = false // 사람 차례 동안 옮긴 앱 기록은 지운다
            noReturnNext = close == io.github.yesman9692.errandy.safety.policy.HandoffClose.FINISHED
            overlay?.setHandoffHidden(false)
            val c = card
            val showText = close.result && text != null && c != null && c.isShown
            if (showText) {
                c!!.showEnding(text!!)
            } else { c?.hide(); card = null }
            when (close) {
                io.github.yesman9692.errandy.safety.policy.HandoffClose.DONE -> {
                    machine.toolEnded(null) // 이 시각이 마지막 명령
                    if (active && running.get() == 0) { main.removeCallbacks(idleTask); main.postDelayed(idleTask, idleMs()); main.removeCallbacks(moodTick); main.post(moodTick) }
                    if (showText) main.postDelayed({ if (card === c) { c?.hide(); card = null } }, HandoffCards.END_SHOW_MS)
                }
                io.github.yesman9692.errandy.safety.policy.HandoffClose.CANCELLED, io.github.yesman9692.errandy.safety.policy.HandoffClose.TIMEOUT -> {
                    main.postDelayed(endAfterHandoff, if (showText) (if (close == io.github.yesman9692.errandy.safety.policy.HandoffClose.TIMEOUT) HandoffCards.END_SHOW_TIMEOUT_MS else HandoffCards.END_SHOW_MS) else 0L)
                }
                io.github.yesman9692.errandy.safety.policy.HandoffClose.DISCONNECTED, io.github.yesman9692.errandy.safety.policy.HandoffClose.SERVER_STOPPED -> main.post(endAfterHandoff)
                else -> {} // STOPPED(정지 표시가 따로 있다)·FINISHED(phone_finish가 작은 창을 닫는다)
            }
        }
    }
}
