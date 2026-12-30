package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.MoneyOutcome
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.policy.ApprovalPresenter
import io.github.yesman9692.errandy.safety.policy.PlanSheet
import io.github.yesman9692.errandy.safety.policy.PolicyNotifier
import io.github.yesman9692.errandy.safety.policy.SettingsSheet
import java.util.concurrent.atomic.AtomicBoolean
import io.github.yesman9692.errandy.safety.alert.Attention
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** 승인 요청 하나의 상태. 화면(Activity)은 Intent가 아니라 여기서 내용을 읽는다 — 다른 앱이 가짜 승인 창을 띄우게 할 수 없다. */
object ApprovalBridge {
    private val nextId = java.util.concurrent.atomic.AtomicLong(1)
    class Request(val prompt: ApprovalPrompt, val biometric: Boolean, val cont: Continuation<ApprovalOutcome>, val sheet: PlanSheet? = null, val settings: SettingsSheet? = null) {
        val done = AtomicBoolean(false)
        /** 남은 시간 표시용(설계서 3.8 — 카운트다운). */
        @Volatile var deadlineMs: Long = 0L
        /** 요청마다 다른 번호. 창(Activity)은 자기가 뜬 요청의 번호로만 등록·해제·답한다(0.2.9 L-22). */
        val id: Long = nextId.getAndIncrement()
        /** 창이 뜬 때(남은 시간 막대의 처음 길이를 재는 데 쓴다). */
        val startedMs: Long = System.currentTimeMillis()
        /** 사람이 [거절]과 함께 고른 이유 칩의 코드(V-FR-043, [io.github.yesman9692.errandy.contracts.DenyReasons]). 거절로 끝난 개별 승인 창에서만 쓰인다. */
        @Volatile var denyReason: String? = null
        /** 설정 변경 창에서 사람이 고른 앱 허용 기간(alpha.5 16번). 승인될 때만 쓰인다. */
        @Volatile var allowScope: io.github.yesman9692.errandy.safety.policy.AllowScope? = null
        /** 돈 승인 창만의 결과(자리 없음·값이 달라짐) — [ApprovalOutcome]에 없는 것. */
        @Volatile var moneyOutcome: MoneyOutcome? = null
        /** 돈 승인 창(떠 있는 창)을 닫는 방법. 결과가 정해지면 부른다. */
        @Volatile var closeOverlay: (() -> Unit)? = null
        /** 돈 승인의 지문 단계: 지문 창에 적을 글과, 지문을 안 찍고 돌아왔을 때 창을 다시 띄우는 방법. */
        @Volatile var bio: MoneyBio? = null
    }
    class MoneyBio(val title: String, val subtitle: String?, val description: String, val onShown: () -> Unit, val onFailed: () -> Unit) {
        /** 승인 창이 떠서 지문을 달라고 했다([FingerCover]가 시간이 다 됐을 때 본다). */
        @Volatile var asked = false
    }
    @Volatile var current: Request? = null; private set
    private val main = Handler(Looper.getMainLooper())
    @Volatile var onFinished: (() -> Unit)? = null

    /**
     * 떠 있는 승인 창을 닫는 방법(0.2.8 버그 G). 결과가 정해지면(승인·거절·시간 초과·취소) 창이 스스로 닫혀야 한다. 시간 초과 뒤에도 창이 남으면
     * 그 창이 보호 화면(자기 앱)이라 모든 조작이 막혔다. 창이 뜰 때 등록하고 사라질 때 지운다.
     */
    private val finishers = java.util.concurrent.ConcurrentHashMap<Long, () -> Unit>()

    /** 요청 [r]의 창을 닫는 방법을 등록한다. 새 요청의 창이 옛 요청의 등록을 덮어쓰지 않는다(요청별 키). */
    fun registerFinisher(r: Request, f: () -> Unit) { finishers[r.id] = f }

    /** 자기 요청의 것일 때만 지운다(옛 창의 onDestroy가 새 창의 등록을 지우지 않게). */
    fun unregisterFinisher(r: Request) { finishers.remove(r.id) }

    /** 요청은 둔 채 승인 창만 닫는다. */
    fun closeActivity(r: Request) { finishers.remove(r.id)?.invoke() }

    fun begin(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long, cont: Continuation<ApprovalOutcome>, sheet: PlanSheet? = null, settings: SettingsSheet? = null) {
        val r = Request(prompt, biometric, cont, sheet, settings)
        r.deadlineMs = System.currentTimeMillis() + timeoutMs
        current = r
        Attention.start("approval:${r.id}") // 개별 승인·시작 계획·돈 창·설정 변경이 모두 여기를 지난다(21절)
        try { io.github.yesman9692.errandy.safety.overlay.WorkSession.approvalWaiting(true) } catch (_: Throwable) {}
        main.postDelayed({ complete(r, ApprovalOutcome.TIMEOUT) }, timeoutMs)
    }

    /** 승인 창(ApprovalActivity)이 화면에 떠 있는 동안 true. 승인 뒤 도구가 화면을 다시 읽기 전에 사라졌는지 확인하는 데 쓴다. */
    @Volatile var activityShowing = false

    /** 대기 중이던 도구는 이 실행기에서 이어서 실행한다. 메인 스레드에서 이어 가면 제스처·스크린샷 완료를 메인 스레드에서 기다리다 시간 초과가 난다. */
    private val resumer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "approval-resume").apply { isDaemon = true } }
    internal var goneWaitMs = 2_000L

    fun complete(r: Request, outcome: ApprovalOutcome) {
        if (!r.done.compareAndSet(false, true)) return
        Attention.stop("approval:${r.id}")
        if (current === r) current = null
        if (current == null) try { io.github.yesman9692.errandy.safety.overlay.WorkSession.approvalWaiting(false) } catch (_: Throwable) {}
        onFinished?.invoke()
        try { r.closeOverlay?.invoke() } catch (_: Exception) {}
        try { finishers.remove(r.id)?.invoke() } catch (_: Exception) {}
        resumer.execute {
            // 승인 창은 자기 앱 창이라 보호 화면이다. 창이 아직 남아 있으면 승인 직후의 화면 재확인이 "차단 화면으로 바뀜"으로 오판한다 - 사라질 때까지 잠깐 기다린다.
            if (outcome == ApprovalOutcome.APPROVED || r.prompt.money != null) {
                val until = System.currentTimeMillis() + goneWaitMs
                while (activityShowing && System.currentTimeMillis() < until) Thread.sleep(25)
                Thread.sleep(150) // 창 제거가 접근성 창 목록에 반영되는 시간
            }
            r.cont.resume(outcome)
        }
    }

    /** 거절하며 고른 이유 코드를 남긴다(닫힌 목록 밖의 값은 버린다). 결과는 [complete]와 같다. */
    fun deny(r: Request, reason: String?) {
        r.denyReason = reason?.takeIf { it in io.github.yesman9692.errandy.contracts.DenyReasons.ALL }
        complete(r, ApprovalOutcome.DENIED)
    }

    fun completeCurrent(outcome: ApprovalOutcome) { current?.let { complete(it, outcome) } }
}

class ActivityApprovalPresenter(private val app: Context) : ApprovalPresenter {
    @Volatile private var lastRequest: ApprovalBridge.Request? = null

    init { Attention.init(app) }

    /** 방금 끝난 개별 승인 창에서 사람이 고른 거절 이유(한 번만, 꺼내면 비운다). 계획서·설정 변경 창엔 칩이 없다. */
    override fun takeDenyReason(): String? { val r = lastRequest; lastRequest = null; return r?.denyReason }

    @Volatile private var lastSettingsRequest: ApprovalBridge.Request? = null
    /** 방금 끝난 설정 변경 창에서 사람이 고른 앱 허용 기간(한 번만, 꺼내면 비운다). */
    override fun takeAllowScope(): io.github.yesman9692.errandy.safety.policy.AllowScope? { val r = lastSettingsRequest; lastSettingsRequest = null; return r?.allowScope }

    override suspend fun present(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long): ApprovalOutcome =
        suspendCancellableCoroutine { cont ->
            ApprovalBridge.onFinished = { PolicyNotifier.cancel(app, NOTIF_ID) }
            ApprovalBridge.begin(prompt, biometric, timeoutMs, cont)
            lastRequest = ApprovalBridge.current
            ApprovalBridge.current?.let { r -> cont.invokeOnCancellation { ApprovalBridge.complete(r, ApprovalOutcome.CANCELLED) } } // 취소 = 창 닫기
            val i = Intent(app, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            try { app.startActivity(i) } catch (e: Exception) { /* 아래 알림이 대신 */ }
            // 백그라운드 실행 제한으로 화면이 안 뜰 때를 대비한 알림(전체 화면 인텐트).
            val pi = PendingIntent.getActivity(app, NOTIF_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val t = ResSafetyTexts(app)
            PolicyNotifier.post(app, NOTIF_ID, t.get(R.string.safety_notif_approval_title), t.get(R.string.safety_notif_approval_text), pi, fullScreen = true)
        }

    /**
     * 돈 승인 창(시안 27): 값은 [ApprovalPrompt.money]. 창은 접근성 오버레이라 뒤의 대상 앱 창이 접근성 창 목록에 남는다. 지문은 늘 받는다.
     * [onConfirm]은 단추를 누른 순간 메인 스레드에서 부른다.
     */
    override suspend fun presentMoney(prompt: ApprovalPrompt, onConfirm: () -> Boolean, timeoutMs: Long): MoneyOutcome {
        val ask = prompt.money ?: return super.presentMoney(prompt, onConfirm, timeoutMs)
        val service = io.github.yesman9692.errandy.safety.access.AgentAccessibilityService.instance ?: return MoneyOutcome.CANCELLED
        var mine: ApprovalBridge.Request? = null
        val o = suspendCancellableCoroutine { cont ->
            ApprovalBridge.completeCurrent(ApprovalOutcome.CANCELLED) // 창이 두 장 겹치지 않게
            ApprovalBridge.onFinished = null
            ApprovalBridge.begin(prompt, true, timeoutMs, cont)
            val r = ApprovalBridge.current ?: return@suspendCancellableCoroutine
            mine = r
            lastRequest = r
            cont.invokeOnCancellation { ApprovalBridge.complete(r, ApprovalOutcome.CANCELLED) }
            Handler(Looper.getMainLooper()).post { PayWindow(service, r, ask, onConfirm).show() }
        }
        return mine?.moneyOutcome ?: MoneyOutcome.valueOf(o.name)
    }

    /** 계획서 화면(5.17): 같은 승인 창 경로(승인 중 잠금·보호 화면 그대로)에 범위·고정 문구·경고·"참고용" 칸을 그린다. 항상 생체인증. */
    override suspend fun presentPlan(sheet: PlanSheet, timeoutMs: Long): ApprovalOutcome =
        suspendCancellableCoroutine { cont ->
            ApprovalBridge.onFinished = { PolicyNotifier.cancel(app, NOTIF_ID) }
            ApprovalBridge.begin(sheet.toPrompt(), true, timeoutMs, cont, sheet)
            ApprovalBridge.current?.let { r -> cont.invokeOnCancellation { ApprovalBridge.complete(r, ApprovalOutcome.CANCELLED) } } // 취소 = 창 닫기
            val i = Intent(app, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            try { app.startActivity(i) } catch (e: Exception) { /* 아래 알림이 대신 */ }
            val pi = PendingIntent.getActivity(app, NOTIF_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val t = ResSafetyTexts(app)
            PolicyNotifier.post(app, NOTIF_ID, t.get(R.string.safety_notif_plan_title), t.get(R.string.safety_notif_plan_text), pi, fullScreen = true)
        }

    /** 설정 변경 창(설계서 3.12): 같은 승인 창 경로에 "비서의 요청 — 연결 기기", "전 → 후", 가장 큰 경고·따로 확인을 그린다. 항상 생체인증. */
    override suspend fun presentSettings(sheet: SettingsSheet, timeoutMs: Long): ApprovalOutcome =
        suspendCancellableCoroutine { cont ->
            ApprovalBridge.onFinished = { PolicyNotifier.cancel(app, NOTIF_ID) }
            ApprovalBridge.begin(sheet.toPrompt(), true, timeoutMs, cont, settings = sheet)
            lastSettingsRequest = ApprovalBridge.current
            ApprovalBridge.current?.let { r -> cont.invokeOnCancellation { ApprovalBridge.complete(r, ApprovalOutcome.CANCELLED) } } // 취소 = 창 닫기
            val i = Intent(app, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            try { app.startActivity(i) } catch (e: Exception) { /* 아래 알림이 대신 */ }
            val pi = PendingIntent.getActivity(app, NOTIF_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val t = ResSafetyTexts(app)
            // 앱을 열어 줄지 여쭐 때는 알림 글도 그렇게 적는다. 앱 이름은 넣지 않는다(잠금 화면에 보일 수 있다)
            val asksApp = sheet.ask != null
            val here = sheet.ask?.here == true
            PolicyNotifier.post(app, NOTIF_ID, t.get(if (here) R.string.safety_here_notif_title else if (asksApp) R.string.safety_notif_ask_title else R.string.safety_notif_settings_title),
                t.get(if (here) R.string.safety_here_notif_text else if (asksApp) R.string.safety_notif_ask_text else R.string.safety_notif_settings_text), pi, fullScreen = true)
        }

    override fun dismiss() { ApprovalBridge.completeCurrent(ApprovalOutcome.DENIED) }

    private companion object { const val NOTIF_ID = 7100 }
}

/**
 * 승인 창(시안 01·02·03·04). 아래에서 올라오는 시트 — 폰이 직접 만든 문구(앱·동작·이유)만 보여 준다. 화면 캡처 금지, 가려진 상태에서의 터치는 무시.
 * 이 창은 보호 화면(자기 앱)이라 비서가 읽거나 누를 수 없다(FR-020). 그림 부품은 [Kit]·[ApprovalViews], 내용 해석은 순수 모델([PromptCard]).
 * 단추 줄은 스크롤 밖 아래 고정, 거절 1 : 승인 2 — 위험 등급이 달라도 자리·색은 같다(L-8). 뒤로 가기는 거절.
 */
class ApprovalActivity : Activity() {
    /** 이 창이 뜬 요청. 단추·뒤로가기는 이 요청에만 적용한다 - 옛 창에서 눌러도 지금 요청을 거부·승인하지 않는다(0.2.9 L-22). */
    private var myRequest: ApprovalBridge.Request? = null
    /** 마지막으로 창이 포커스를 받은 때(승인 단추 첫 입력 무시용, [ApprovalArming]). 벽시계가 아니라 부팅 뒤 흐른 시간(uptime) — 시각을 맞춰도 앞뒤로 튀지 않는다(검수 L-8). */
    private var focusedAt: Long? = null
    private var refresh: (() -> Unit)? = null
    /** [화면 보기]로 창이 비켜난 채 남지 않게(창이 내려가거나 화면이 꺼져 손 뗌이 오지 않아도) 되돌리는 방법. */
    private var resetViewing: (() -> Unit)? = null
    private val armHandler = Handler(Looper.getMainLooper())

    private companion object { const val TALKBACK_VIEW_SEC = 5 }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        armHandler.removeCallbacksAndMessages(null)
        if (hasFocus) {
            focusedAt = android.os.SystemClock.uptimeMillis()
            armHandler.postDelayed({ refresh?.invoke() }, ApprovalArming.DELAY_MS + 20)
        } else focusedAt = null // 포커스를 잃으면 다시 받을 때까지 무장 해제
        refresh?.invoke()
        if (hasFocus) askMoneyFingerprint()
        else if (moneyAsked) myRequest?.bio?.onShown?.invoke() // 지문 창이 위를 덮었다
    }

    private var moneyAsked = false

    override fun onUserInteraction() { super.onUserInteraction(); Attention.touched() }

    /** 돈 승인의 지문 단계: 비교하는 창은 내려갔고 이 창은 투명하다. 지문 창에 같은 두 값을 적는다(PM-FR-8). */
    private fun askMoneyFingerprint() {
        val req = myRequest ?: return
        val bio = req.bio ?: return
        if (moneyAsked || req.done.get()) return
        moneyAsked = true
        bio.asked = true
        BiometricGate.verify(this, bio.title, bio.subtitle, bio.description) { proof ->
            if (req.bio !== bio) return@verify // 이미 접은 지문 단계
            if (proof != null) answer(req, ApprovalOutcome.APPROVED) else { req.bio = null; finish(); bio.onFailed() }
        }
    }

    /** 지문 중에 홈·최근 앱으로 나가면 거절(비교 창이 다른 앱 위에 다시 뜨지 않게). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val req = myRequest ?: return
        if (req.bio != null) answer(req, ApprovalOutcome.DENIED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val req = ApprovalBridge.current
        if (req == null) { finish(); return }
        ApprovalBridge.activityShowing = true
        myRequest = req
        ApprovalBridge.registerFinisher(req) { runOnUiThread { if (!isFinishing) finish() } }
        if (req.prompt.money != null) { window.setDimAmount(0f); if (req.bio == null) finish(); return }
        val kit = Kit(this)
        val sheet = req.sheet
        val settings = req.settings
        // 중간 창(시안 09 ③): 비교 자료가 있는 개별 승인 창은 가운데 창으로 그린다 — 시작 창(보랏빛 아래 시트)과 한눈에 구분된다
        val midCard = if (sheet == null && settings == null) MidCard.from(req.prompt, req.biometric, ResSafetyTexts(this)) else null
        // 결제·송금이 계획대로 갈 때는 호박색이 아니라 보라색 결제·송금 창(시안 21 ③·22 ①, SA-FR-25)
        val moneyCard = if (sheet == null && settings == null) MoneyCard.from(req.prompt, ResSafetyTexts(this)) else null
        if (moneyCard != null) { buildMoney(req, kit, moneyCard); return }
        if (midCard != null) { buildMid(req, kit, midCard); return }
        val card = if (sheet == null && settings == null) PromptCard.from(req.prompt, ResSafetyTexts(this)) else null
        val high = when { settings != null -> settings.bigWarnings.isNotEmpty(); sheet != null -> true; else -> card!!.tier == RiskTier.HIGH }
        val frame = SheetFrame(kit, high)
        if (sheet != null && !sheet.hasHighLine()) ApprovalViews.startBand(kit, frame)
        var reason: String? = null
        var scope: io.github.yesman9692.errandy.safety.policy.AllowScope? = settings?.allowDefault
        var confirms: List<android.widget.CheckBox> = emptyList()
        val ask = settings?.ask
        when {
            ask != null -> ApprovalViews.askApps(kit, frame, settings, ask) { scope = it }
            settings != null -> confirms = ApprovalViews.settings(kit, frame, settings) { scope = it }
            sheet != null -> ApprovalViews.plan(kit, frame, sheet)
            else -> ApprovalViews.individual(kit, frame, card!!, req.biometric) { reason = it }
        }
        val status = kit.tv("", 13.5f, 600, kit.p.warn)
        // 시작 창(시안 09)의 남은 시간 막대는 보랏빛, 나머지 승인 창은 지금처럼
        val timer = if (sheet != null) TimerRow(kit, barColor = kit.p.vio) else TimerRow(kit)
        val fingerprint = settings != null || sheet != null || req.biometric
        val okText = when { ask != null -> getString(R.string.safety_ask_app_yes); settings != null -> getString(R.string.safety_ui_apply_fingerprint); sheet != null -> getString(R.string.safety_sa_start_ok); fingerprint -> getString(R.string.safety_common_approve_fingerprint); else -> getString(R.string.safety_common_approve) }
        val denyText = getString(when { ask != null -> R.string.safety_ask_app_no; sheet != null -> R.string.safety_sa_start_cancel; else -> R.string.safety_common_decline })
        val buttons = ButtonRow(kit, denyText, okText, if (fingerprint) R.drawable.safety_i_finger else null, flatVio = sheet != null, ask = ask != null).also { kit.denyEdge(it.deny) }
        frame.footer.addView(timer.view, kit.lp(bottom = 12))
        frame.footer.addView(status, kit.lp(bottom = 8))
        frame.footer.addView(buttons.view)
        buttons.deny.setOnClickListener { ApprovalBridge.deny(req, reason); finish() }
        // 따로 확인 칸을 모두 체크하기 전에는 승인 단추를 꺼 둔다(눌러도 아무 일 없음) — 누를 때도 한 번 더 확인한다
        // 시트가 뜬(또는 다시 포커스를 받은) 뒤 약 0.5초는 승인 단추를 무시한다(검수 M-1) — 거절·뒤로는 바로
        fun refreshOk() { kit.setEnabledLook(buttons.ok, ApprovalArming.okEnabled(ApprovalArming.armed(focusedAt, android.os.SystemClock.uptimeMillis()), confirms.all { it.isChecked })) }
        refresh = ::refreshOk
        confirms.forEach { it.setOnCheckedChangeListener { _, _ -> refreshOk() } }
        refreshOk()
        buttons.ok.setOnClickListener {
            if (!ApprovalArming.armed(focusedAt, android.os.SystemClock.uptimeMillis())) return@setOnClickListener // 단추가 꺼져 있어도 한 번 더 확인
            if (confirms.any { !it.isChecked }) { status.text = getString(R.string.safety_common_check_confirms); return@setOnClickListener }
            if (!req.biometric) answer(req, ApprovalOutcome.APPROVED)
            else BiometricGate.verify(this@ApprovalActivity, getString(R.string.safety_ui_bio_approve), null) { proof ->
                if (proof != null) { req.allowScope = scope; answer(req, ApprovalOutcome.APPROVED) } else status.text = getString(R.string.safety_common_auth_failed)
            }
        }
        // 남은 시간(설계서 3.8): 시간이 지나면 자동 거절(K18) — 막대 + 글
        val total = (req.deadlineMs - req.startedMs).coerceAtLeast(1L)
        val ticker = object : Runnable {
            override fun run() {
                val leftMs = (req.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
                timer.update(leftMs / 1000, leftMs.toFloat() / total)
                if (!isFinishing && !req.done.get()) timer.view.postDelayed(this, 1000)
            }
        }
        timer.view.post(ticker)
        frame.applyInsets()
        setContentView(frame.root)
        setFinishOnTouchOutside(false)
    }

    /** 중간 창: 가운데 창·큰 [멈추기]·작은 허용(SA-FR-30~36). [멈추기]·뒤로 가기·시간 초과는 모두 거절로 끝난다(멈춤은 정책 쪽이 처리). */
    private fun buildMid(req: ApprovalBridge.Request, kit: Kit, card: MidCard) {
        val frame = MidFrame(kit)
        val parts = ApprovalViews.mid(kit, frame, card)
        fun armed() = ApprovalArming.armed(focusedAt, android.os.SystemClock.uptimeMillis())
        fun refreshAllow() { kit.setEnabledLook(parts.allow, armed()) }
        refresh = ::refreshAllow
        refreshAllow()
        // 창이 뜨고 0.5초 동안은 두 단추 모두 받지 않는다(SA-FR-33) — 손이 가던 자리에 올라온 창을 습관으로 누르지 않게
        parts.stop.setOnClickListener { if (!armed()) return@setOnClickListener; ApprovalBridge.deny(req, null); finish() }
        parts.allow.setOnClickListener {
            if (!armed()) return@setOnClickListener
            if (!req.biometric) answer(req, ApprovalOutcome.APPROVED)
            else BiometricGate.verify(this@ApprovalActivity, getString(R.string.safety_ui_bio_approve), null) { proof ->
                if (proof != null) answer(req, ApprovalOutcome.APPROVED) else { parts.status.text = getString(R.string.safety_common_auth_failed); parts.status.visibility = android.view.View.VISIBLE }
            }
        }
        // [화면 보기](SA-FR-29): 누르고 있는 동안만 창이 비켜난다. 승인 단추는 없고 남은 시간은 계속 흐르며, 이 창이 화면을 덮고 있어 뒤 화면은 눌리지 않는다.
        // 돌아온 뒤 0.5초는 단추를 받지 않는다(SA-FR-33). TalkBack(터치 탐색)이면 누르고 있을 수 없으므로 한 번 누르면 5초 동안 보인다.
        var viewing = false
        var talkBackLeft = 0
        val dim = window.attributes.dimAmount
        val strip = parts.strip
        fun setViewing(on: Boolean) {
            if (viewing == on) return
            viewing = on
            frame.card.alpha = if (on) 0f else 1f
            strip?.show(on, getString(R.string.safety_sa_c_see_release))
            window.setDimAmount(if (on) 0f else dim)
            if (!on) { focusedAt = android.os.SystemClock.uptimeMillis(); talkBackLeft = 0; refreshAllow(); armHandler.postDelayed({ refreshAllow() }, ApprovalArming.DELAY_MS + 20) }
        }
        resetViewing = { setViewing(false) }
        val touchExplore = getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        parts.see?.let { see ->
            if (touchExplore) {
                see.setOnClickListener { if (armed() && !viewing) { talkBackLeft = TALKBACK_VIEW_SEC; setViewing(true) } }
            } else {
                see.setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> { if (armed()) { v.parent?.requestDisallowInterceptTouchEvent(true); setViewing(true) } }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> setViewing(false)
                    }
                    true
                }
            }
        }
        val total = (req.deadlineMs - req.startedMs).coerceAtLeast(1L)
        val ticker = object : Runnable {
            override fun run() {
                val leftMs = (req.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
                val leftSec = leftMs / 1000
                parts.timer.update(leftSec, leftMs.toFloat() / total)
                val t = ResSafetyTexts(this@ApprovalActivity)
                strip?.update(leftSec, leftMs.toFloat() / total, t.plural(R.plurals.safety_sa_auto_stop, leftSec.toInt(), leftSec.toInt()))
                if (viewing && touchExplore) {
                    strip?.setReleaseText(t.plural(R.plurals.safety_sa_c_see_release_tb, talkBackLeft.coerceAtLeast(0), talkBackLeft.coerceAtLeast(0)))
                    if (--talkBackLeft < 0) setViewing(false)
                }
                if (!isFinishing && !req.done.get()) parts.timer.view.postDelayed(this, 1000)
            }
        }
        parts.timer.view.post(ticker)
        frame.applyInsets()
        setContentView(frame.root)
        setFinishOnTouchOutside(false)
    }

    /** 결제·송금 창(시안 21 ③·22 ①, SA-FR-25~27): 보라색 시트, 큰 금액, [멈추기]와 [지문으로 결제·송금]. 멈추기·뒤로 가기·시간 초과는 모두 거절로 끝난다. */
    private fun buildMoney(req: ApprovalBridge.Request, kit: Kit, card: MoneyCard) {
        val frame = MidFrame(kit, sheet = true)
        val parts = ApprovalViews.money(kit, frame, card)
        fun armed() = ApprovalArming.armed(focusedAt, android.os.SystemClock.uptimeMillis())
        fun refreshOk() { kit.setEnabledLook(parts.ok, armed()) }
        refresh = ::refreshOk
        refreshOk()
        parts.stop.setOnClickListener { if (!armed()) return@setOnClickListener; ApprovalBridge.deny(req, null); finish() }
        parts.ok.setOnClickListener {
            if (!armed()) return@setOnClickListener
            if (!req.biometric) answer(req, ApprovalOutcome.APPROVED)
            else BiometricGate.verify(this@ApprovalActivity, getString(R.string.safety_ui_bio_approve), null) { proof ->
                if (proof != null) answer(req, ApprovalOutcome.APPROVED) else { parts.status.text = getString(R.string.safety_common_auth_failed); parts.status.visibility = android.view.View.VISIBLE }
            }
        }
        val total = (req.deadlineMs - req.startedMs).coerceAtLeast(1L)
        val ticker = object : Runnable {
            override fun run() {
                val leftMs = (req.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
                parts.timer.update(leftMs / 1000, leftMs.toFloat() / total)
                if (!isFinishing && !req.done.get()) parts.timer.view.postDelayed(this, 1000)
            }
        }
        parts.timer.view.post(ticker)
        frame.applyInsets()
        setContentView(frame.root)
        setFinishOnTouchOutside(false)
    }

    override fun onPause() {
        resetViewing?.invoke() // 창이 내려가거나 화면이 꺼지면 비켜난 채 남지 않는다
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // 놓친 결과 방송 대비: 이 창의 요청이 이미 끝났으면(시간 초과·취소) 스스로 닫는다
        val mine = myRequest
        if ((mine == null || ApprovalBridge.current !== mine) && !isFinishing) finish()
    }

    override fun onDestroy() {
        armHandler.removeCallbacksAndMessages(null)
        myRequest?.let { ApprovalBridge.unregisterFinisher(it) }
        val cur = ApprovalBridge.current
        if (cur == null || cur === myRequest) ApprovalBridge.activityShowing = false // 새 요청의 창이 떠 있으면 옛 창의 종료가 표시를 끄지 않는다
        super.onDestroy()
    }

    private fun answer(req: ApprovalBridge.Request, o: ApprovalOutcome) { ApprovalBridge.complete(req, o); finish() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { myRequest?.let { answer(it, ApprovalOutcome.DENIED) } ?: finish() }
}
