package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.BlockedInfo
import io.github.yesman9692.errandy.contracts.DenyCauses
import android.content.Context
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.access.Win
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.policy.HereAsk
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.SendText
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.MoneyClaim
import io.github.yesman9692.errandy.safety.policy.AppKinds
import io.github.yesman9692.errandy.safety.policy.ScreenBox
import org.json.JSONObject
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * 화면 조작 설정·정지 상태의 읽기 창구. 정본은 정책 엔진(PolicyRuntime.engine) 하나다 — 저장이 둘이면 어긋나서
 * 정지 단추를 눌러도 직행 도구가 계속 도는 일이 생긴다. 엔진이 아직 없으면 닫힌 쪽(정지로 간주)으로 답한다.
 * 정지 해제·K21·K23 변경은 폰 앱 보안 설정 화면(LevelActivity)에서만 한다.
 */
object ScreenSettings {
    @Suppress("UNUSED_PARAMETER")
    fun isStopped(c: Context): Boolean = PolicyRuntime.engineOrNull?.isStopped() ?: true

    /** 정지 단추: 엔진이 정지 상태 저장 + 열린 승인 창 닫기를 한다. */
    @Suppress("UNUSED_PARAMETER")
    internal fun stopNow(c: Context) { PolicyRuntime.engineOrNull?.stopNow() }

    /** K21 작업 끝나면 Claude 앱 복귀 (기본 켬) */
    @Suppress("UNUSED_PARAMETER")
    fun returnToClaude(c: Context): Boolean = PolicyRuntime.engineOrNull?.knobs?.returnToClaude ?: true

    /** K23 화면 조작 자리: true = 옆 칸 우선 (기본), false = 전면만 */
    @Suppress("UNUSED_PARAMETER")
    fun preferSide(c: Context): Boolean = PolicyRuntime.engineOrNull?.knobs?.sidePreferred ?: true
}
/** 도구 한 번 실행하는 동안의 문맥 */
class ToolCtx(val svc: AgentAccessibilityService, val epoch: Int, val policy: PolicyGate) {
    /** 도구가 사람에게 보일 글(승인 창 요약·말풍선)을 만들 때 쓰는 글 제공자. 부를 때마다 지금 앱 언어로 찾는다. */
    val texts: SafetyTexts = ResSafetyTexts(svc)
    fun guard() {
        if (ScreenRuntime.epoch.get() != epoch || policy.approvalRevoked()) throw ToolException(ErrorCode.STOPPED)
        if (policy.isPaused()) throw ToolException(ErrorCode.PAUSED, io.github.yesman9692.errandy.safety.policy.ErrorDetails.PAUSED)
    }
    fun scene(): Scene = Scene(svc, svc.readWindows(), policy).also {
        if (unknownBefore == null) unknownBefore = it.unknownApp
        it.titledApps // 읽기·밀기 때 본 제목도 기억해 둔다([TitledWindows])
        io.github.yesman9692.errandy.safety.tools.ShadeWait.observe(it.noticePanelOpen, android.os.SystemClock.elapsedRealtime()) // Claude가 연 알림창이 닫혔는지 지켜본다(10번)
    }
    /** 누르기를 실제로 보냈다. [dispatched]와 달리 보내기 직전의 확인에서 멈춘 것은 세지 않는다(응답의 `press`). */
    @Volatile var pressed: Boolean = false
    /** 이 도구가 화면에 동작(누르기·밀기·글자 입력·전역 동작·앱 열기)을 이미 보냈나. 보낸 뒤에는 알림창을 기다리지 않는다 - 같은 동작을 두 번 보내지 않으려는 것이다(10번). */
    @Volatile var dispatched: Boolean = false
    /** 이번 누름이 `does=money`다: 자리 확인이 지나가서 찾은 후보까지 센다(18절). */
    @Volatile var moneyPress: Boolean = false
    /** 20.2: 이번 누름의 x,y 자리 판정은 겹친 것까지 늘 센다(돈·보내기·게시·삭제). */
    @Volatile var strictSpot: Boolean = false
    /** 번호 누름의 자리 확인이 한도에 걸렸다: 좌표를 권하지 않는다. */
    @Volatile var spotCut: Boolean = false
    /** [authorize]가 `true`(가려진 화면)로 끝났을 때의 이유([io.github.yesman9692.errandy.contracts.DenyCauses] 값). 결과의 `reason`이 된다. */
    @Volatile var hiddenCause: String? = null
    /** 그때 화면을 막은 막힌 앱의 패키지들(까닭이 blocked_app일 때). */
    @Volatile var hiddenApps: List<String> = emptyList()
    /** 응답에 싣는 좌표 변환 결과(`coords=image`로 바뀐 화면 좌표) - 도구가 결과에 `screen_xy`로 옮긴다. */
    @Volatile var convertedXy: IntArray? = null
    /** 지금 요청을 보낸 연결 기기 창구 식별자(스크린샷 틀을 기기마다 따로 기억한다). 모르면 "". */
    val channel: String get() = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.commandChannel.orEmpty()
    /** 개발자 옵션·USB·무선 디버깅 켜짐(모르면 null). */
    fun devOptionsOn(): Boolean? = io.github.yesman9692.errandy.safety.policy.DevStatus.isOn { key ->
        android.provider.Settings.Global.getInt(svc.contentResolver, key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
    }
    /** 이 도구가 처음 본 장면에 패키지 모르는 앱 창이 있었나(사후 검사가 "새로 생긴" 창만 감시로 넘기려고) */
    var unknownBefore: Boolean? = null
    /** 설정 계열 화면에서 이 도구가 끝난 뒤 사후 검사를 건너뛸지(홈 동작) */
    var skipPostCheck: Boolean = false
    /** 가장 최근 관문에 낸 Claude의 답(`does`). 없으면 답이 필요 없는 동작이었다. */
    @Volatile var lastDoes: Does? = null
    /** `does=send`로 통과시킬 때 읽은 보낼 칸(누른 뒤 글이 그대로 남았는지 보는 데 쓴다). 글은 기록에 싣지 않는다. */
    @Volatile var sendBefore: SendText? = null
    /** 이 도구가 누르거나 열기 전에 여쭤봐서 사용자가 그 앱을 허용했다. */
    @Volatile var appAllowed: Boolean = false
    val notices: NoticeInfo = LiveNotice(policy)
}

/** 화면 조작 도구 공통 실행기: 한 줄 실행, 정지·잠금·서비스 꺼짐 처리, 오류를 정해진 코드로 변환. */
object ScreenRuntime {
    internal val epoch = AtomicInteger(0)
    private val one = Semaphore(1) // 스레드가 바뀌어도 되는 잠금 (코루틴 재개 대비)
    val typed = TypedTracker()

    /** 정지 단추: 진행 중·대기 중 도구를 취소하고, 다시 켤 때까지 조작을 거부한다. */
    fun emergencyStop(ctx: Context) {
        ScreenSettings.stopNow(ctx)
        epoch.incrementAndGet()
        LaunchWatch.disarm()
    }

    /**
     * 동작 직후 장면을 새로 한 번 읽어 차단 앱이 보이면 그 자리에서 여쭤보고, 여쭤볼 수 없는 앱이면 홈으로 나간다(0.2.7 C-2 ①). 화면이 바뀌기를 기다리지 않는다(0.2.8 M-14): 늦게 뜨는 앱·스플래시 뒤 화면은 이벤트 감시([LaunchWatch])가 잡는다.
     * 동작 전에는 없던 패키지 모르는 앱 창은 되튕기지 않고 감시에 맡긴다(H-5 ①).
     */
    private suspend fun postCheck(svc: AgentAccessibilityService, policy: PolicyGate, tool: String, unknownBefore: Boolean): LaunchWatch.AfterPress? {
        // 가벼운 창 점검(노드 수·조각·위젯 훑기 없음): 동작마다 도는 검사라 싸야 한다(0.2.8 M-14). 못 읽으면 감시에 맡긴다.
        val scene = QuickScene.of(svc.quickWindowPackages())
        if (PostActionGuard.verdict(scene, { policy.isBlockedPackage(it) }, unknownBefore) != PostActionGuard.Verdict.BOUNCE) return null
        PolicyRuntime.engineOrNull?.let { engine ->
            LaunchWatch.askAfterPress(engine, scene.bouncePackages)?.let { LaunchWatch.arm(); return it } // 창이 떠 있던 만큼 감시를 다시 연다
        }
        val gone = scene.bouncePackages.filter { policy.isBlockedPackage(it) }
        LaunchWatch.markBounced(apps = gone)
        svc.global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        LaunchWatch.toast(svc)
        try { policy.check(ActionRequest(tool, null, Risk.BLOCKED, "동작 뒤 차단 앱이 화면에 나타남 - 홈으로 나감")) } catch (_: Exception) {} // i18n:log
        return LaunchWatch.AfterPress(false, DenyCauses.POLICY, gone) // 되튕김의 까닭은 policy 하나로, 어느 앱인지는 blocked_apps로
    }

    suspend fun runTool(name: String, operating: Boolean, policy: PolicyGate, body: suspend (ToolCtx) -> JSONObject): ToolResult {
        val svc = AgentAccessibilityService.instance
            ?: return ToolResult(false, error = ErrorCode.ACCESSIBILITY_OFF)
        val my = epoch.get()
        one.acquireUninterruptibly()
        try {
            if (epoch.get() != my || ScreenSettings.isStopped(svc)) return ToolResult(false, error = ErrorCode.STOPPED)
            if (svc.isLockedOrOff()) return ToolResult(false, error = ErrorCode.LOCKED)
            if (operating) { WorkSession.commandStart(); LaunchWatch.arm() } else WorkSession.touch()
            val ctx = ToolCtx(svc, my, policy)
            var result: ToolResult
            var endCode: String? = null // 작은 창 "막힘" 표정용: 마지막 도구가 오류면 폰이 아는 코드(화면 글 아님)
            var shadeSignal = false
            try {
                result = try {
                    ToolResult(true, body(ctx))
                } catch (e: io.github.yesman9692.errandy.safety.tools.ShadeWaitSignal) {
                    shadeSignal = true // 알림창 때문에만 막혔다: 아무 동작도 보내지 않았다. 기록·막힘 표정 없이 Dispatcher에 넘긴다(10번)
                    policy.noteShadeScene(e.key) // 기다리기 전 장면 열쇠(리뷰 H-1) - Dispatcher가 다시 실행·알림창 닫기 전에 비교한다
                    ToolResult(false, error = io.github.yesman9692.errandy.safety.tools.ShadeWait.SIGNAL_CODE)
                } catch (thrown: ToolException) {
                    val e = if (ctx.appAllowed && !ctx.pressed) NamedPress.afterAllowed(thrown) else thrown
                    endCode = e.code
                    refusal(svc, name, ctx, e)
                } catch (e: Exception) {
                    endCode = ErrorCode.ACTION_FAILED
                    ToolResult(false, JSONObject().put("message", e.javaClass.simpleName), ErrorCode.ACTION_FAILED)
                }
            } finally {
                // 감시는 에이전트 조작 명령 뒤에만 켠다. 정지 단추로 멈췄으면 켜지 않는다(0.2.9 M-18).
                if (operating) { if (epoch.get() == my && !ScreenSettings.isStopped(svc)) LaunchWatch.arm(); WorkSession.commandEnd(endCode) } else WorkSession.readEnded(endCode)
            }
            // 0.2.8 L-10: 도구가 예외로 끝나도 사후 검사는 돈다(눌렀는데 실패로 끝난 동작이 앱을 열었을 수 있다)
            if (shadeSignal) return result // 동작을 보낸 적이 없으니 사후 검사도 없다
            if (operating && !ctx.skipPostCheck && !svc.isKeyguardLockedNow()) { // 잠금 중에는 사후 되튕김도 하지 않는다(0.2.11 M-22)
                val after = try { postCheck(svc, policy, name, ctx.unknownBefore ?: false) } catch (e: Exception) { null }
                after?.cause?.let {
                    return ToolResult(false, JSONObject().put("message", DenyCauses.detail(it)).putOpt(BlockedInfo.APPS, AppNames.forClaude(svc, after.apps))
                        .putOpt(BlockedInfo.PRESS, io.github.yesman9692.errandy.safety.tools.PressNote.after(name, ctx.dispatched, ctx.pressed, result)), ErrorCode.DENIED)
                }
                if ((after?.allowed == true || ctx.appAllowed) && result.ok) result = ToolResult(true, (result.data ?: JSONObject()).put("app_allowed", true))
            }
            if (result.ok) LaunchWatch.takeBounced()?.let { apps -> result.data?.put(LaunchWatch.FLAG, true)?.putOpt(BlockedInfo.BOUNCED_APPS, AppNames.forClaude(svc, apps)) }
            // 가려진 화면 결과에는 이유를 싣는다(11번). 도구가 정한 값이 없으면 목록 의존 거부와 같은 policy로 뭉뚱그린다
            result.data?.takeIf { result.ok && it.optBoolean("hidden_screen", false) && !it.has("reason") }?.put("reason", ctx.hiddenCause ?: DenyCauses.POLICY)
            return result
        } catch (e: ToolException) {
            return ToolResult(false, e.message?.let { JSONObject().put("message", it) }, e.code)
        } catch (e: Exception) {
            return ToolResult(false, JSONObject().put("message", e.javaClass.simpleName), ErrorCode.ACTION_FAILED)
        } finally {
            one.release()
        }
    }

    /** 도구가 정해진 오류로 끝난 결과: 고정 문장, 막힌 앱 때문이면 그 이름과 누르기를 보내지 않았다는 표시. */
    private fun refusal(svc: Context, tool: String, ctx: ToolCtx, e: ToolException): ToolResult {
        val byApp = e.code == ErrorCode.DENIED && (e.blocked.isNotEmpty() || DenyCauses.parse(e.message) == DenyCauses.BLOCKED_APP)
        val press = if (byApp) io.github.yesman9692.errandy.safety.tools.PressNote.refused(tool, ctx.dispatched) else null
        val data = JSONObject().putOpt("message", e.message).putOpt(BlockedInfo.APPS, AppNames.forClaude(svc, e.blocked)).putOpt(BlockedInfo.PRESS, press)
        return ToolResult(false, data.takeIf { it.length() > 0 }, e.code)
    }
}

private const val SHAPE_TTL_MS = 400L
private data class ShapeKey(val winId: Int, val nodes: Int, val l: Int, val t: Int, val r: Int, val b: Int, val cls: String?)
@Volatile private var shapeCache: Triple<ShapeKey, Long, Boolean>? = null

/** 화면 상태 한 장면 (창 목록 + 파생값) */
class Scene(val svc: AgentAccessibilityService, val wins: List<Win>, private val policy: PolicyGate? = null) : SceneFacts {
    /** 차단 앱 이름들(설정 화면 제목 검사용). 정책 관문 없이 만든 장면은 빈 집합. */
    private val blockedLabels: Map<String, Set<String>> by lazy { policy?.let { BlockedLabels.byLabel(svc, it) } ?: emptyMap() }

    /** 앱 창들. 엣지 패널 손잡이 같은 가장자리 조각은 앱 창이 아니다(EdgeOverlay). 조각은 [wins]에는 남아 좌표 제스처가 그 위를 거절한다. */
    val appWins: List<Win> = wins.filter { !it.isSystemUi && it.pkg != null && !it.sliver }
    /** 0.2.21: 허용된 자기 앱 창 번호(표식 확인, 5.18.1). 깃발이 서 있으면 비어 있다. */
    private val ownAllowedIds: Set<Int> by lazy { OwnGuard.allowedIds(wins) }
    fun isOwnAllowed(w: Win): Boolean = w.pkg == SystemProtection.OWN_PACKAGE && w.id in ownAllowedIds
    /** 생체인증 진행·등록 교체 확인 중: 화면 전체가 보호 */
    private val ownFlag: Boolean by lazy { OwnGuard.flagActive() }
    /** 앱 창 패키지 + 런처·엣지 창 안에 들어 있는 다른 패키지의 하위 트리(위젯 등, H-3). 차단 앱이면 화면 전체가 가려진다. */
    override val visiblePackages: List<String> by lazy {
        // 홈 화면 위젯은 금융 기본 목록·K8로 막힌 앱일 때만 화면 전체를 가린다(실기 보완 7). 허용 목록에 없을 뿐인 위젯은 하위 트리만 읽기에서 빠진다(WidgetRules.skipSubtree).
        val foreign = wins.filter { !it.sliver && WidgetRules.scanWindow(it.pkg) }.flatMap { it.widgets.foreignPkgs }.distinct()
        val hiding = WidgetRules.hidingPackages(foreign) { policy?.isWidgetHidingPackage(it) ?: true }
        hiding.forEach { ClickAudit.recordWidgetHide(it) } // 위젯 때문에 가렸다는 것은 폰 로컬 기록에만(응답에는 앱 이름만 실린다)
        (appWins.mapNotNull { it.pkg } + hiding).distinct()
    }

    override val widgetHostPresent: Boolean by lazy {
        wins.filter { !it.sliver && WidgetRules.scanWindow(it.pkg) }.any { WidgetRules.hostPresent(it.pkg, it.widgets) }
    }

    /** 런처·엣지 서비스 창이 가려지지 않고 보이나(0.2.7 M-18 a). 스크린샷이 위젯 감지와 무관하게 위젯 제공 앱을 보고 가릴지 정하는 데 쓴다. */
    override val launcherVisible: Boolean by lazy {
        WidgetRules.launcherShowing(
            wins.filter { !it.sliver && !it.isSystemUi }.map { WidgetRules.scanWindow(it.pkg) to Box(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) },
        )
    }

    /** 조작·읽기 대상 창: Claude 앱과 우리 앱을 뺀 앱 창. Claude 앱이 보이는 동안에는 런처·엣지 서비스 창도 대상이 아니다(0.2.3, 홈 화면 조각을 "지금 화면"으로 돌려주던 버그). */
    val targets: List<Win> = appWins.filter {
        (it.pkg != SystemProtection.OWN_PACKAGE || isOwnAllowed(it)) && !ClaudeApp.isClaude(it.pkg) &&
            !(claudeVisible && EdgeOverlay.isHost(it.pkg))
    }

    /** Claude 앱 창이 화면에 보이나 */
    private val claudeVisible: Boolean get() = appWins.any { ClaudeApp.isClaude(it.pkg) }

    /** 읽을 앱 창이 하나도 없고 Claude 앱만 앞에 있다 -> 읽기·스크린샷은 오류가 아니라 안내로 답한다. 분할 화면의 다른 앱 창은 targets에 남으므로 이 값이 거짓이 된다. */
    val claudeOnly: Boolean get() = targets.isEmpty() && claudeVisible

    fun primary(): Win? = targets.firstOrNull { it.active || it.focused } ?: targets.firstOrNull()
    override val primaryPackage: String? get() = primary()?.pkg

    /** 창 목록(맨 위부터)에서 만든 장면 열쇠. 지문은 대상 창(Claude·자기 앱 제외) 전부의 글자·자리 해시를 합친 것이다(못 읽음·글자 0개면 모름 = null). */
    override fun shadeKey(withFingerprint: Boolean): io.github.yesman9692.errandy.safety.tools.ShadeSceneKey {
        val targetIds = targets.map { it.id }.toSet()
        val sw = wins.map { io.github.yesman9692.errandy.safety.tools.ShadeWin(it.id, it.pkg, it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION, it.sliver, it.isSystemUi, it.id in targetIds) }
        return io.github.yesman9692.errandy.safety.tools.ShadeSceneKey.of(sw, withFingerprint) { w ->
            wins.firstOrNull { it.id == w.id }?.let { NodeReader.signature(it) }?.let { io.github.yesman9692.errandy.safety.tools.WinPrint(it.hashCode(), it.size) }
        }
    }

    /** 앱 창인데 내용을 못 읽어 어느 앱인지 모르는 경우: 차단 앱일 수 있으니 차단과 같게 취급한다 */
    override val unknownApp: Boolean = wins.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.pkg == null && !it.sliver }

    /** L-28: 패키지를 모르는 앱 아닌 창(오버레이 등). 작은 조각이어도 센다 - 스크린샷에만 쓰는 값이라 엣지 손잡이처럼 패키지를 아는 런처 창은 걸리지 않는다. */
    override val unknownOverlay: Boolean = EdgeOverlay.hasUnknownOverlay(wins.map { it.pkg to (it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) })

    /** 알림창·생체인증처럼 화면 절반 이상을 덮는 시스템 UI 창이 활성 상태 */
    override val systemUiCovering: Boolean = run {
        val (w, h) = svc.displaySize()
        wins.any { it.isSystemUi && (it.active || it.focused) && it.bounds.width().toLong() * it.bounds.height() >= w.toLong() * h / 2 }
    }

    /** 시스템 보호 화면(5.4 1b)이 보이는가 */
    /** 알림창(상단 패널)·큰 알림 배너가 떠 있나. 크기만 보는 어림 판정이라 [실기 확인] — 모르면 열려 있다고 본다. */
    override val noticePanelOpen: Boolean by lazy {
        val (w, h) = svc.displaySize()
        NoticeExposure.panelLike(wins.filter { it.isSystemUi }.map { Box(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }, w, h)
    }

    /** 시스템 보호 화면(5.4 1b)이 보이는가 */
    /** 최근 앱 화면인가: 추적 표시(0.2.7 H-4)·클래스·모양 중 하나. 이름만 읽히고, 사진은 막고, 허용한 앱의 카드만 눌린다([RecentsCards]). */
    override val recentsScreen: Boolean by lazy {
        recentsTracked || shapeRecents || appWins.any { SystemProtection.showsRecents(it.pkg, AgentAccessibilityService.lastClassOf(it.pkg)) }
    }

    /** 최근 앱 추적 표시. 이 장면의 창 목록으로 앱이 앞에 있는 것이 확인되면 푼다([Recents.showing]). */
    private val recentsTracked: Boolean by lazy { Recents.showing(svc, wins) }

    /**
     * 런처 창의 노드 모양이 최근 앱 화면 같은가(0.2.9 M-17, 보수적). 매 호출마다 훑지 않게 같은 창은 짧게 기억한다.
     */
    private val shapeRecents: Boolean by lazy {
        val (dw, dh) = svc.displaySize()
        // 화면 클래스가 홈이면 작업 카드 표지만 본다(실측 클래스: com.sec.android.app.launcher.Launcher)
        appWins.filter { SystemProtection.isLauncherPackage(it.pkg) }.any { w ->
            // 0.2.10 L-23: 기억 키에 창 번호뿐 아니라 장면 변화(노드 수·영역·화면 클래스)를 넣는다
            val key = ShapeKey(w.id, w.nodeCount, w.bounds.left, w.bounds.top, w.bounds.right, w.bounds.bottom, AgentAccessibilityService.lastClassOf(w.pkg))
            val cached = shapeCache
            if (cached != null && cached.first == key && System.currentTimeMillis() - cached.second < SHAPE_TTL_MS) cached.third
            else RecentsShape.looks(NodeReader.shapeNodes(w), w.pkg, dw, dh, RecentsState.isHomeClass(AgentAccessibilityService.lastClassOf(w.pkg))).also { shapeCache = Triple(key, System.currentTimeMillis(), it) }
        }
    }

    override val protectedHit: Boolean by lazy { systemUiCovering || protectedHitExceptSystemUi }


    /** 시스템 UI 덮음 갈래를 뺀 보호 화면 판정: 자기 앱 표식·보호 패키지·설정 머리글·개발자 옵션 지문. 알림창 기다림이 "알림창 때문에만 막혔나"를 가르는 데 쓴다. */
    override val protectedHitExceptSystemUi: Boolean get() = protectedBranch != null

    /** 보호 화면 판정이 걸린 갈래 이름(폰 로컬 기록 전용 - PC로 가는 응답에는 없다, alpha.5 FR-015). 걸리지 않았으면 null. 첫 번째로 걸린 갈래 하나. */
    override val protectedBranch: String? by lazy {
        if (ownFlag) return@lazy "own_flag"
        val extra = setOf(svc.getString(io.github.yesman9692.errandy.safety.R.string.a_a11y_label).lowercase())
        appWins.firstNotNullOfOrNull { w ->
            when {
                SystemProtection.isProtectedPackage(w.pkg) && !isOwnAllowed(w) -> "protected_package"
                w.pkg == SystemProtection.SETTINGS_PACKAGE &&
                    SystemProtection.isProtectedSettings(svc.settingsHeaders(w), AgentAccessibilityService.lastClassOf(w.pkg), extra) -> "settings_header"
                // M-16 ①: 설정 앱 창의 노드 글자에 개발자 옵션 전용 낱말이 있으면(제목·클래스 목록에 없는 하위 화면 포함) 보호 화면
                SystemProtection.isSettingsPackage(w.pkg) && SystemProtection.hasDevFingerprint(svc.windowTexts(w)) -> "dev_fingerprint"
                // 0.2.8 M-9: 디지털 웰빙·Google Play 서비스(GMS) 설정 창도 같은 머리글 보호(결제 수단·구독·앱 타이머 제목)
                // 제목에 막힌 앱 이름이 있는 화면은 읽히고, 누르기와 입력만 관문이 거부한다([blockedAppsInTitle])
                LaunchSurfaces.isSettingsLike(w.pkg) && headerProtected(w) -> "settings_like_header"
                else -> null
            }
        }
    }

    private fun headerProtected(w: Win): Boolean =
        w.pkg?.trim()?.lowercase() != SystemProtection.SETTINGS_PACKAGE && SystemProtection.isProtectedSettings(svc.settingsHeaders(w), null)

    override fun blockedAppsInTitle(pkg: String?): List<String> =
        titledApps.filter { it.first == pkg }.flatMap { it.second }.distinct()

    /** 이 폰의 앱 이름들. 설정 앱 자신의 이름은 제목으로도 쓰이므로 뺀다. */
    private fun appNamesExcept(pkg: String): Set<String> =
        try { launchableApps(svc).filter { it.first != pkg }.map { LauncherAllow.normLabel(it.second) }.toSet() } catch (e: Exception) { emptySet() }

    /** 설정 계열 창의 패키지와, 그 제목에 지금 있거나 전에 있었던 막힌 앱들. */
    internal val titledApps: List<Pair<String, List<String>>> by lazy {
        val gate = policy ?: return@lazy emptyList()
        appWins.mapNotNull { w ->
            val p = w.pkg?.takeIf { LaunchSurfaces.isSettingsLike(it) } ?: return@mapNotNull null
            // 이미 아는 창이면 앱 이름을 모두 읽어 견주지 않는다(장면마다 부른다)
            val named = if (TitledWindows.shared.knows(w.id, p)) LaunchSurfaces.namedApps(svc.settingsHeaders(w), blockedLabels)
            else LaunchSurfaces.titledApps(svc.settingsTexts(w), blockedLabels) { appNamesExcept(p) }
            p to TitledWindows.shared.look(w.id, p, named, gate::isBlockedPackage)
        }
    }

    /** Claude에게 가는 화면 읽기 결과용 앱 이름: 이름을 모르면 영어 고정 글(로캘을 타지 않음). */
    fun appLabel(pkg: String?): String = AppNames.labelForClaude(svc, pkg)
    /** 폰 화면(승인 창·요약)용 앱 이름: 이름을 모르면 앱 언어 글. */
    fun approvalLabel(pkg: String?): String = AppNames.label(svc, pkg)
    override fun displayLabel(pkg: String?): String? = pkg?.let { approvalLabel(it) }
    override fun isFront(pkg: String?): Boolean = pkg == null || targets.any { it.pkg == pkg && (it.active || it.focused) }

    /** 이 장면이 화면 도구를 막는 이유([io.github.yesman9692.errandy.safety.policy.BlockReasons] 값). 막지 않으면 null. phone_status의 block_reason용. */
    fun blockReason(policy: PolicyGate, notices: NoticeInfo): String? = SceneBlock.reason(this, policy::isBlockedPackage, noticePanelOpen, notices, systemUiCovering, protectedHit)
}

/** 장면이 막히는 이유를 고르는 순서 규칙(순수 함수). 가장 구체적인 이유를 먼저. */
object SceneBlock {
    fun reason(
        scene: SceneFacts, isBlocked: (String) -> Boolean, noticePanelOpen: Boolean, notices: NoticeInfo,
        systemUiCovering: Boolean, protectedHit: Boolean,
    ): String? = when {
        scene.unknownApp -> BlockReasons.UNKNOWN_WINDOW
        scene.visiblePackages.any(isBlocked) -> BlockReasons.BLOCKED_APP
        noticePanelOpen && notices.activeBlocked() != false -> BlockReasons.NOTICE_PANEL
        systemUiCovering -> BlockReasons.SYSTEM_UI_COVERING
        protectedHit -> BlockReasons.PROTECTED_SCREEN
        else -> null
    }
}

object AppNames {
    /** 화면 읽기 결과(Claude에게 가는 글)에서 앱을 모를 때의 이름 — 영어 고정(M4). */
    const val UNKNOWN_FOR_CLAUDE = "Unknown app"

    /** Claude 쪽 앱 이름 상한(글자 수). */
    const val CLAUDE_LABEL_MAX = 60

    /**
     * Claude에게 가는 앱 이름은 설치된 앱이 정한 외부 글이다 - 머리줄 `# App: ...`·`app`·`current_app`에 들어가므로
     * 줄바꿈·줄 구분(U+2028·2029·0085)·제어·서식 문자를 공백으로, 큰따옴표를 작은따옴표로 바꾸고 길이를 제한해 틀 줄을 흉내 내지 못하게 한다(M-4).
     */
    fun sanitizeForClaude(raw: String): String =
        io.github.yesman9692.errandy.safety.direct.DirectArgs.display(raw, CLAUDE_LABEL_MAX)
            .replace(Regex("\\s+"), " ").replace('"', '\'').ifEmpty { UNKNOWN_FOR_CLAUDE }

    fun labelForClaude(ctx: Context, pkg: String?): String = if (pkg == null) UNKNOWN_FOR_CLAUDE else sanitizeForClaude(label(ctx, pkg))

    /** 응답의 이름 칸(`blocked_apps`·`bounced_apps`). 없으면 null = 칸을 두지 않는다. */
    fun forClaude(ctx: Context, pkgs: Collection<String>): org.json.JSONArray? =
        if (pkgs.isEmpty()) null else org.json.JSONArray(pkgs.distinct().map { labelForClaude(ctx, it) })

    /** 폰 화면에 보일 앱 이름(승인 창·요약): 모르면 앱 언어의 "알 수 없는 앱". */
    fun label(ctx: Context, pkg: String?): String {
        if (pkg == null) return ctx.getString(io.github.yesman9692.errandy.safety.R.string.safety_app_unknown)
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }
}

/**
 * 관문에 묻는 한 건. 뜻은 화면 글로 짐작하지 않는다 - 누르는 도구는 Claude의 답([does])을 받아 넘긴다.
 * [amount]·[to]는 Claude가 적은 값이다(돈 창에 보이고 계획과 견준다).
 */
class Auth(
    val action: ScreenAction,
    val tool: String,
    val scene: SceneFacts,
    val pkg: String?,
    val summary: String,
    val label: String? = null,
    val globalName: String? = null,
    val does: Does? = null,
    val amount: String? = null, val value: MoneyValue? = null,
    val to: String? = null,
) {
    /** 누를 단추의 자리와 이름(돈 창이 글자 대조에서 단추 안 글을 빼고 자리를 피하는 데 쓴다). */
    var buttonBox: ScreenBox? = null
    var names: List<String> = emptyList()
    /** 누르는 창의 글 읽기(돈이라고 답한 누름에서만 부른다). null이면 못 읽음. */
    var textScene: (() -> TextScene?)? = null
    /** 보낼 칸 읽기(`does=send`에서만). */
    var composeRead: (() -> SendText)? = null
    /** 돈 창에서 [지문으로 …]을 누른 순간, 누를 요소가 아직 같은 요소인가. 모르면 null(같다고 본다). */
    var pressStillSame: (() -> Boolean)? = null
    /** 설정 계열 화면에서 누르는 자리와 같은 줄의 글([NodeReader.rowNames]). */
    var rowNames: List<String> = emptyList()
    /** 최근 앱 화면에서 눌리는 요소의 이름들. 없으면 [names]와 [label]을 본다. */
    var cardNames: List<String>? = null
    /** 최근 앱 화면에서 카드를 넘기는 밀기다(누르기가 아니다). */
    var turnsCards: Boolean = false
    /** 화면을 위아래로 미는 획이다([GestureShape.scrolls]). */
    var scrolls: Boolean = false
    /** 짧은 누르기(요소·좌표)일 때만: 막힌 앱을 여는 누르기인지 볼 것. */
    var opening: OpeningPress? = null
    /** Claude가 연 알림창만 닫는 `back`이다(아래 앱은 뒤로 가지 않는다). 알림창 때문에 막힌 화면에서도 된다. */
    var closesShade: Boolean = false

    /** 같은 동작을 새로 읽은 장면 [now]에서 묻는다. */
    fun at(now: SceneFacts): Auth = Auth(action, tool, now, pkg, summary, label, globalName, does, amount, value, to).also {
        it.buttonBox = buttonBox; it.names = names; it.textScene = textScene; it.composeRead = composeRead; it.pressStillSame = pressStillSame
        it.rowNames = rowNames; it.cardNames = cardNames; it.turnsCards = turnsCards; it.scrolls = scrolls; it.opening = opening; it.closesShade = closesShade
    }

    /** 좌표로 나가는 동작(좌표 탭·밀기·방향 스크롤·글자 입력·뒤로)은 알림창 기다림 뒤 같은 화면인지 창 지문까지 본다(리뷰 H-1). 번호 누르기는 낡은 번호표 검사(verifyHandle)가 따로 있다. */
    val needsSceneFingerprint: Boolean get() = when (action) {
        ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE, ScreenAction.SCROLL, ScreenAction.TYPE, ScreenAction.TYPE_SUBMIT -> true
        ScreenAction.GLOBAL -> globalName == "back"
        else -> false
    }
}

/**
 * 승인 없이 실행되는 클릭·밀기·입력 완료의 폰 로컬 감사 기록(spec 5.4.5 1번 보완책). 단추 이름은 40자로 자르고 인증번호 가리기 규칙을 적용한다. PC로는 보내지 않는다.
 * 기록 저장소는 직행 도구 기록과 분리된 고리다([sink]는 PolicyRuntime이 꽂는다).
 */
object ClickAudit {
    @Volatile var sink: ((String) -> Unit)? = null
    @Volatile var redact: (String) -> String = { it }
    private val CLICKISH = setOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE, ScreenAction.TYPE_SUBMIT)
    private val widgetHideAt = HashMap<String, Long>()

    /** 시험용: 위젯 가림 기록의 60초 중복 제거 상태를 비운다. */
    internal fun resetWidgetHideThrottleForTest() { synchronized(widgetHideAt) { widgetHideAt.clear() } }

    /**
     * 실기 보완 7: 홈 화면 위젯 때문에 화면 전체를 가린 이유(어느 패키지)를 폰 로컬 기록에만 남긴다. 같은 패키지는 60초에 한 번만(판정이 자주 불린다).
     * 응답에는 막힌 앱의 이름(`blocked_apps`)만 실리고, 위젯 때문이라는 것은 싣지 않는다.
     */
    /** alpha.6 A6-FR-031: 화면 저장 한 건. 앱 이름·파일 이름만(화면 글은 없다). 폰 로컬 기록에만. */
    fun recordCapture(appLabel: String, file: String) {
        val s = sink ?: return
        val app = try { redact(appLabel) } catch (e: Exception) { "" }.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(40)
        s("CAPTURE app=$app file=${file.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(40)}")
    }

    fun recordWidgetHide(pkg: String, now: Long = System.currentTimeMillis()) {
        val s = sink ?: return
        synchronized(widgetHideAt) {
            val last = widgetHideAt[pkg]
            if (last != null && now - last < 60_000L) return
            widgetHideAt[pkg] = now
            if (widgetHideAt.size > 64) widgetHideAt.keys.retainAll { (widgetHideAt[it] ?: 0L) >= now - 60_000L }
        }
        s("SCREEN_HIDDEN_BY_WIDGET pkg=${pkg.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").take(80)}")
    }

    private val protectedBranchAt = HashMap<String, Long>()

    /** 시험용: 보호 갈래 기록의 중복 제거 상태를 비운다. */
    internal fun resetProtectedBranchThrottleForTest() { synchronized(protectedBranchAt) { protectedBranchAt.clear() } }

    /** alpha.5 11번(FR-015): 보호 화면 거부가 어느 갈래에서 걸렸는지 폰 로컬 기록에만. 같은 갈래는 10초에 한 번만(판정이 자주 불린다). 이 이름은 PC로 가는 응답·작업 기록에 넣지 않는다. */
    fun recordProtectedBranch(branch: String, now: Long = System.currentTimeMillis()) {
        val s = sink ?: return
        synchronized(protectedBranchAt) {
            val last = protectedBranchAt[branch]
            if (last != null && now - last < 10_000L) return
            protectedBranchAt[branch] = now
        }
        s("PROTECTED_BRANCH branch=${branch.replace(Regex("[^a-z_]"), "_").take(32)}")
    }

    @Volatile var lastRefusalBlocked: Boolean = false

    /** 실기 보완 6: 거절된 앱 열기의 실제 사유와 앱 이름(폰 로컬 기록 전용 - PC로 가는 응답·작업 기록과 별개). [query]는 Claude가 준 이름이라 정리해서 40자만 남긴다. */
    fun recordRefusedOpen(query: String, reason: String, appLabel: String?) {
        // 막힘 안내(④ 강화)용: 거절이 차단·보호·미허용 때문인지(설치 안 됨·직전 앱 없음은 아님). 사유 글자는 폰 안에만 있다
        lastRefusalBlocked = reason == OpenRefusal.BLOCKED_POLICY || reason == OpenRefusal.PROTECTED || reason == OpenRefusal.NOT_ALLOWED
        // SA-FR-123: 다음 넘겨주기 카드의 첫 줄에 쓸 폰 거절 까닭(폰 안에서만 쓴다 - Claude 응답에는 넣지 않는다, 가려 둔 금융 앱인지가 새지 않게)
        PolicyRuntime.engineOrNull?.let { e ->
            val why = when (reason) {
                OpenRefusal.BLOCKED_POLICY -> io.github.yesman9692.errandy.safety.policy.HandoffWhy.FINANCIAL_HIDDEN
                OpenRefusal.NOT_ALLOWED -> io.github.yesman9692.errandy.safety.policy.HandoffWhy.BLOCKED
                OpenRefusal.PROTECTED -> io.github.yesman9692.errandy.safety.policy.HandoffWhy.PROTECTED
                else -> null
            }
            if (why != null) try { e.noteHandoffRefusal(e.commandChannel, why) } catch (_: Exception) {}
        }
        val s = sink ?: return
        fun clean(t: String?) = try { redact(t.orEmpty()) } catch (e: Exception) { "" }.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(40)
        s("OPEN_APP_REFUSED reason=$reason query=${clean(query)}" + (appLabel?.let { " app=${clean(it)}" } ?: ""))
    }

    /** [result]: 승인 창을 거친 탭이면 그 결과(approved·denied·timeout), 승인 없이 통과했으면 null. 단추 이름·Claude의 답(`does`)만 남긴다. */
    fun record(a: Auth, result: String? = null) {
        val s = sink ?: return
        if (a.action !in CLICKISH) return
        val name = try { redact(a.label.orEmpty()) } catch (e: Exception) { "" }.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(40)
        s("CLICK app=${a.pkg} does=${a.does?.wire ?: "-"} name=$name" + (result?.let { " result=$it" } ?: ""))
    }
}

/**
 * 앱 열기가 거절된 실제 사유(실기 보완 6). Claude에게는 `app_not_found`(없음)와 `app_blocked`(있지만 허용 안 함)만 답하고(2026-12-26 결정), 왜 허용이 안 되는지는 나누지 않는다.
 * 이 사유는 폰 로컬 기록([ClickAudit.recordRefusedOpen])에만 남는다.
 */
object OpenRefusal {
    const val NOT_INSTALLED = "not_installed"
    const val BLOCKED_POLICY = "blocked_policy"
    const val PROTECTED = "protected"
    const val NOT_ALLOWED = "not_allowed"
    const val NO_LAST_APP = "no_last_app"

    /**
     * @param matchedPkg 이름이 맞았지만 열 수 없는 앱으로 걸러진 패키지(없으면 null = 맞는 앱이 없음).
     * @param isProtected 시스템 보호 앱인가, @param isFinancialDefault 금융·결제·인증 기본 목록 앱인가.
     */
    fun reason(matchedPkg: String?, isProtected: (String) -> Boolean, isFinancialDefault: (String) -> Boolean): String = when {
        matchedPkg == null -> NOT_INSTALLED
        isProtected(matchedPkg) -> PROTECTED
        isFinancialDefault(matchedPkg) -> BLOCKED_POLICY
        else -> NOT_ALLOWED // 허용 목록에 없는 앱(새로 설치돼 아직 고르지 않은 앱 포함)
    }
}

private val READ_ACTIONS = setOf(ScreenAction.STATUS, ScreenAction.READ_SCREEN, ScreenAction.SCREENSHOT, ScreenAction.CAPTURE)
/** 개발자 옵션 입구 차단(M-16 ②)이 보는 동작: 요소 누르기·길게 누르기·좌표 누르기. 좌표 제스처 밀기는 요소를 누르지 않는다. */
private val ENTRANCE_ACTIONS = setOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE)

/** 제목에 막힌 앱 이름이 있는 설정 화면에서 거부하는 동작. */
private val TITLE_TOUCHES = setOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP, ScreenAction.TYPE, ScreenAction.TYPE_SUBMIT)

private fun denyCode(reason: String): String = when (reason) {
    ErrorCode.LOCKED, ErrorCode.STOPPED, ErrorCode.APPROVAL_DENIED, ErrorCode.APPROVAL_TIMEOUT, ErrorCode.DENIED, io.github.yesman9692.errandy.contracts.ErrorCodes.PLAN_COOLDOWN,
    // 까닭 없는 denied_by_policy로 뭉개지 않는다: 원래 코드가 나가야 Claude가 안내(next)대로 한다
    io.github.yesman9692.errandy.contracts.ErrorCodes.PAUSED_BY_USER, io.github.yesman9692.errandy.contracts.ErrorCodes.RATE_LIMITED,
    io.github.yesman9692.errandy.contracts.ErrorCodes.APPROVAL_PENDING, io.github.yesman9692.errandy.contracts.ErrorCodes.READ_ONLY_MODE,
    io.github.yesman9692.errandy.contracts.ErrorCodes.BLOCKLIST_UNCONFIRMED -> reason
    else -> ErrorCode.DENIED
}

/** 화면 상태 중 관문이 보는 값만 모은 것. 실제 구현은 [Scene], 시험은 가짜로 같은 관문 코드를 탄다. */
interface SceneFacts {
    val visiblePackages: List<String>
    /** 알림창 기다림용 장면 열쇠(리뷰 H-1). 기본은 보이는 패키지만(창 번호를 모르는 가짜 장면); 실제 장면은 창 목록으로 만든다. */
    fun shadeKey(withFingerprint: Boolean): io.github.yesman9692.errandy.safety.tools.ShadeSceneKey =
        io.github.yesman9692.errandy.safety.tools.ShadeSceneKey(visiblePackages.toSet(), emptySet(), null, withFingerprint, null) // 창을 모르는 가짜 장면: 지문은 모름(null) - 지문을 요구하면 일치하지 않는다
    val unknownApp: Boolean
    val protectedHit: Boolean
    /** 알림창·생체인증 같은 시스템 UI 창이 화면 절반 이상을 덮나(alpha.5). 기본 false. */
    val systemUiCovering: Boolean get() = false
    /** [protectedHit]에서 시스템 UI 덮음 갈래를 뺀 보호 화면 판정(alpha.5 10번). 기본: 덮음이 아닌 보호 화면이 있나 = [protectedHit]이 덮음 때문만이 아닐 때. */
    val protectedHitExceptSystemUi: Boolean get() = protectedHit && !systemUiCovering
    /** 보호 화면 판정이 걸린 갈래 이름(폰 로컬 기록 전용, alpha.5 FR-015). 모르거나 시스템 UI 덮음뿐이면 null. */
    val protectedBranch: String? get() = null
    val primaryPackage: String?
    /** 알림창이 내려와 있거나 큰 알림 배너가 보임(차단 앱 알림이 화면에 있을 수 있는 자리) */
    val noticePanelOpen: Boolean
    /**
     * 패키지를 모르는 "앱이 아닌" 창(오버레이 등)이 화면에 있나(L-28). 시스템 UI 패키지 창이나 패키지를 아는 런처(엣지 손잡이) 창은 해당하지 않는다.
     * 읽기·앞 앱 판정은 이 값을 보지 않고, 스크린샷만 가려진 화면으로 답한다(사진에는 읽기 도구가 못 보는 창이 찍힐 수 있다).
     */
    val unknownOverlay: Boolean get() = false
    /** 런처·엣지 창에 위젯 호스트(또는 열린 엣지 패널)가 있나(H-3). 스크린샷이 위젯 제공 앱을 보고 가릴지 정한다. */
    val widgetHostPresent: Boolean get() = false
    /** 런처·엣지 창이 가려지지 않고 보이나(0.2.7 M-18 a). 위젯 호스트 감지와 무관하다. */
    val launcherVisible: Boolean get() = false
    /** 최근 앱 화면인가(0.2.7 H-4). 사진과 허용한 앱의 카드가 아닌 누르기를 막는다. */
    val recentsScreen: Boolean get() = false
    /**
     * 되튕김(감시·사후 검사) 대상 패키지: 차단 앱의 "앱 창(TYPE_APPLICATION, 액티비티)"만 센다(0.2.10). 오버레이·시스템 유형의 작은 창(예: 홈에 늘 떠 있는 삼성월렛 쓸어올리기 힌트)은 되튕김 대상이 아니다.
     * 가림(hidden_screen)은 [visiblePackages]를 그대로 쓰므로 오버레이 창에도 계속 적용된다. 기본값은 [visiblePackages](닫힌 쪽).
     */
    val bouncePackages: List<String> get() = visiblePackages
    /** [pkg]가 설정 계열 화면이고 그 창의 제목에 막힌 앱 이름이 있거나 있었으면 그 앱들의 패키지. */
    fun blockedAppsInTitle(pkg: String?): List<String> = emptyList()
    /** 승인 창 첫 줄에 보일 앱 이름(실기 보완 4). 모르면 null(그때는 패키지 이름을 보인다). */
    fun displayLabel(pkg: String?): String? = null
    /** [pkg] 앱 창이 앞(활성·초점)에 있나. 승인 창이 닫힌 뒤 앱이 앞으로 돌아왔는지 본다(9.4 ②). 가짜 장면은 늘 true. */
    fun isFront(pkg: String?): Boolean = true
}

/**
 * 장면이 막힌 "왜"를 고르는 순서 규칙(순수 함수, docs/spec-alpha5.md 5.1): [SceneBlock.reason]과 같은 순서이고, 던지는 자리와 `hidden_screen` 결과의 `reason`이 같은 값을 쓴다.
 * 값은 닫힌 목록([DenyCauses])뿐이다 - 앱 이름·패키지·화면 글은 담지 않는다.
 */
object SceneCause {
    /** 보호 화면의 이유: 시스템 UI 덮음 때문**만**이면 system_ui_covering(곧 걷힐 수 있다), 다른 보호 갈래가 함께 있으면 protected_screen(사람이 해야 한다). */
    fun protectedCause(f: SceneFacts): String = if (f.systemUiCovering && !f.protectedHitExceptSystemUi) DenyCauses.SYSTEM_UI_COVERING else DenyCauses.PROTECTED_SCREEN

    fun of(f: SceneFacts, isBlocked: (String) -> Boolean, notices: NoticeInfo): String = when {
        f.unknownApp -> DenyCauses.UNKNOWN_WINDOW
        f.visiblePackages.any(isBlocked) -> DenyCauses.BLOCKED_APP
        noticeHides(f, notices) -> DenyCauses.NOTICE_PANEL
        f.protectedHit -> protectedCause(f)
        else -> DenyCauses.POLICY
    }
}

/** 관문이 "알림창 때문에만 막혔으면 기다려도 되나"를 묻는 곳. 기본(없음)은 기다리지 않고 지금처럼 바로 거부한다. */
fun interface ShadeGate { fun canWait(): Boolean }

/** [blocked]: 그 까닭을 정하게 한 막힌 앱의 패키지들. */
internal fun deniedBy(cause: String, blocked: List<String> = emptyList()): ToolException = ToolException(ErrorCode.DENIED, DenyCauses.detail(cause), blocked)

/** 이 장면을 막은 막힌 앱의 패키지들(까닭이 blocked_app일 때 응답에 이름을 싣는다). */
internal fun blockedIn(scene: SceneFacts, policy: PolicyGate): List<String> = scene.visiblePackages.filter { policy.isBlockedPackage(it) }.distinct()
/** [cause]가 막힌 앱 때문일 때만 [blockedIn]. 모르는 창·알림창 때문이면 이름을 싣지 않는다. */
internal fun blockedFor(cause: String?, scene: SceneFacts, policy: PolicyGate): List<String> = if (cause == DenyCauses.BLOCKED_APP) blockedIn(scene, policy) else emptyList()

/** 알림 리스너가 아는 것 중 관문에 필요한 두 가지. 알림 내용은 보지 않고 "차단 앱 것이 있나"만 안다. */
interface NoticeInfo {
    /** 지금 떠 있는 알림 중 완전 차단 앱의 것이 있나. 리스너가 없어 모르면 null. */
    fun activeBlocked(): Boolean?
    /** 최근 [withinMs] 안에 차단 앱 알림이 올라왔나(폰 안에서만 쓰는 값, PC로 보내지 않는다). */
    fun blockedRecently(withinMs: Long): Boolean
    /** 알림 리스너가 붙어 있나. 끊겼으면 차단 앱 알림이 떠 있는지 알 수 없어 스크린샷을 가린다(0.2.7 M-1). */
    fun listenerConnected(): Boolean = true
}

class LiveNotice(private val policy: PolicyGate) : NoticeInfo {
    override fun activeBlocked(): Boolean? = io.github.yesman9692.errandy.safety.notify.NotifyHub.activePackages()?.any { policy.isBlockedPackage(it) }
    override fun blockedRecently(withinMs: Long): Boolean =
        io.github.yesman9692.errandy.safety.notify.NotifyHub.recentPackages(withinMs).any { policy.isBlockedPackage(it) }
    override fun listenerConnected(): Boolean = io.github.yesman9692.errandy.safety.notify.NotifyHub.listenerConnected()
}

/** 알림창이 내려와 있고 차단 앱 알림이 있을 수 있으면(모르면 있다고 본다) 그 화면은 가려진 화면이다(M-11). */
internal fun noticeHides(scene: SceneFacts, notices: NoticeInfo): Boolean = scene.noticePanelOpen && notices.activeBlocked() != false

internal const val SCREENSHOT_NOTICE_WINDOW_MS = 10_000L

/** 사진이 가려진 까닭이 잠깐인가: 리스너는 붙어 있고 최근 알림 때문이다(그 시간이 지나면 풀린다). 리스너가 끊긴 것은 잠깐이 아니다. */
internal fun recentNoticeOnly(notices: NoticeInfo): Boolean = notices.listenerConnected() && notices.blockedRecently(SCREENSHOT_NOTICE_WINDOW_MS)

/** 가려진 화면 결과의 "잠깐 뒤 다시" 표식(:mcp가 안내 글을 고른다). 어느 앱인지·무엇 때문인지는 싣지 않는다. */
internal const val RETRY_SOON = "retry_soon"

/**
 * 실행 전 관문. 순서: 완전 차단 -> 시스템 보호 -> (알림창 기다림·같은 화면 확인) -> 정책 관문 -> 승인.
 * 뜻(돈·보내기 등)은 화면 글이 아니라 Claude의 답([Auth.does])이 정한다.
 * @return true면 "가려진 화면"이라 호출자가 hidden_screen만 돌려줘야 한다(읽기류만). 조작류는 예외로 거부.
 */
suspend fun ToolCtx.authorize(a: Auth): Boolean {
    // 막힌 앱 이름을 누르는 것은 미리 거부한다(까닭은 policy, 맞아떨어진 막힌 앱의 이름을 함께). 여는 누르기면 거절하기 전에 여쭤본다
    return NamedPress.authorize(
        a, phoneApps(a.scene),
        ask = { pkg -> if (noticeHides(a.scene, notices)) PolicyEngine.HereAnswer(PolicyEngine.HereResult.AS_BEFORE, DenyCauses.BLOCKED_APP, listOf(pkg)) else askFirst(pkg, a.tool, a.pkg) },
        back = { backInFront(a.pkg) },
        refused = { note -> try { policy.check(ActionRequest(a.tool, a.pkg, Risk.BLOCKED, note)) } catch (_: Exception) {} },
    ) { now ->
        val shade = ShadeGate { io.github.yesman9692.errandy.safety.tools.ShadeWait.canWait(policy.shadeWaitArmed(), dispatched, android.os.SystemClock.elapsedRealtime()) }
        fillReaders(now)
        authorizeWithHook(policy, now, notices, ::guard, texts, { j -> lastDoes = j.does; sendBefore = j.sendBefore }, { scene() }, shade, { hiddenCause = it; hiddenApps = blockedFor(it, now.scene, policy) })
    }
}

/** 누르거나 열기 전에 막힌 앱 [pkg]를 여쭤본다. 창이 떴으면 [front] 앱의 화면이 돌아올 때까지 잠깐 기다린다 - 뒤따르는 읽기가 닫히는 창을 보지 않게 거절이어도 기다린다. */
internal suspend fun ToolCtx.askFirst(pkg: String, tool: String, front: String?): PolicyEngine.HereAnswer {
    val answer = PolicyRuntime.engineOrNull?.askBefore(pkg, tool) ?: return PolicyEngine.HereAnswer(PolicyEngine.HereResult.AS_BEFORE, DenyCauses.BLOCKED_APP, listOf(pkg))
    guard() // 창이 떠 있는 사이의 정지·일시정지
    when (answer.result) {
        PolicyEngine.HereResult.ALLOWED, PolicyEngine.HereResult.CLEARED -> appAllowed = true
        PolicyEngine.HereResult.REFUSED, PolicyEngine.HereResult.NO_ANSWER -> backInFront(front)
        else -> {}
    }
    return answer
}

/** 여쭤보는 창이 닫히고 [front] 앱이 앞으로 돌아온 새 장면. [FRONT_WAIT_MS] 안에 안 돌아오면 null. [front]를 모르면 창이 닫힌 것만 본다. */
internal suspend fun ToolCtx.backInFront(front: String?): Scene? {
    val start = System.nanoTime()
    while (true) {
        val s = scene()
        val clear = !s.unknownApp && !s.protectedHit
        if (clear && s.isFront(front)) return s
        if ((System.nanoTime() - start) / 1_000_000 >= FRONT_WAIT_MS) return s.takeIf { clear && front != null && FrontReturn.proceedWithoutFocus(s.visiblePackages, front) }
        kotlinx.coroutines.delay(100)
        guard()
    }
}

/** 이 창으로 허용하지 않는 앱인가(은행·결제·인증 앱, 보호 앱). */
internal fun ToolCtx.neverAsked(pkg: String): Boolean =
    SystemProtection.isProtectedPackage(pkg) || HereAsk.neverHere(pkg, PolicyRuntime.engineOrNull?.appLabel?.invoke(pkg))

private fun ToolCtx.phoneApps(scene: SceneFacts): PhoneApps = object : PhoneApps {
    override fun blocked() = BlockedLabels.byLabel(svc, policy)
    override fun openCards() = openAppNames(this@phoneApps)
    override fun launchable() = launchableApps(svc)
    override fun isBlocked(pkg: String) = policy.isBlockedPackage(pkg)
    override fun never(pkg: String) = neverAsked(pkg)
    override fun settingsHome(pkg: String?): Boolean {
        if (pkg == null || !SystemProtection.isSettingsPackage(pkg)) return false
        if ((scene as? Scene)?.appWins?.count { it.pkg == pkg } != 1) return false // 창이 둘이면 마지막 클래스가 어느 창의 것인지 모른다
        val home = try { svc.packageManager.resolveActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).setPackage(pkg), 0)?.activityInfo } catch (_: Exception) { null }
        return LaunchSurfaces.isSettingsHome(AgentAccessibilityService.lastClassOf(pkg), home?.name, home?.targetActivity)
    }
}

/** 대상 앱 창을 지금 장면에서 다시 찾는다(낡은 노드를 들고 있지 않게 부를 때마다). */
internal fun ToolCtx.targetWin(pkg: String?): io.github.yesman9692.errandy.safety.access.Win? = scene().let { sc -> sc.targets.firstOrNull { it.pkg == pkg } }

/** [Auth]에 읽기 기본값을 채운다: 보낼 칸·창 글을 대상 앱 창에서 부를 때마다 새로 읽는다. */
internal fun ToolCtx.fillReaders(a: Auth) {
    if (a.composeRead == null) a.composeRead = { ComposeText.read(targetWin(a.pkg)) }
    if (a.textScene == null) a.textScene = { WindowText.read(scene().targets, a.pkg, null) }
}

/** 관문이 낸 결과 중 도구가 뒤에 쓰는 것. */
class Judged(val does: Does?, val sendBefore: SendText?)

/**
 * 돈 승인 창을 띄우고 기다린다. 창이 떠 있는 동안 1초마다 대상 앱이 앞에 있는지 보고(사라지면 창을 닫는다),
 * 지문 뒤에는 누를 요소가 그대로인지 한 번 더 본다(다르면 지문을 받지 않고 `target_changed`).
 */
internal suspend fun askMoney(policy: PolicyGate, a: Auth, prompt: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt, rescene: () -> SceneFacts): io.github.yesman9692.errandy.safety.tools.ApprovalResult {
    var left = false
    // [지문으로 …]을 누른 뒤 지문 창이 떠 있는 동안은 대상 앱이 지문 창에 가려 창 목록에서 빠진다 - 그때는 감시를 쉰다.
    val fingerprintUp = java.util.concurrent.atomic.AtomicBoolean(false)
    val outcome = kotlinx.coroutines.coroutineScope {
        val waiting = async {
            policy.requestMoneyApproval(prompt) { (a.pressStillSame?.invoke() ?: true).also { fingerprintUp.set(it) } }
        }
        val watch = launch {
            while (true) {
                kotlinx.coroutines.delay(MONEY_READ_MS)
                if (a.pkg == null) continue
                val here = a.pkg in rescene().visiblePackages
                if (fingerprintUp.get()) continue // 한 번 쉬면 이 돈 창이 끝날 때까지 다시 켜지 않는다(지문 창이 앱을 가리기 전의 틈에 "돌아왔다"로 잘못 읽지 않게)
                if (!here) { left = true; policy.noteClosedByApp(); waiting.cancel(); break }
            }
        }
        try { waiting.await() } catch (e: kotlinx.coroutines.CancellationException) {
            if (!left) throw e
            io.github.yesman9692.errandy.safety.policy.MoneyOutcome.CHANGED
        } finally { watch.cancel() }
    }
    return when (outcome) {
        io.github.yesman9692.errandy.safety.policy.MoneyOutcome.APPROVED -> io.github.yesman9692.errandy.safety.tools.ApprovalResult.APPROVED
        io.github.yesman9692.errandy.safety.policy.MoneyOutcome.TIMEOUT -> io.github.yesman9692.errandy.safety.tools.ApprovalResult.TIMEOUT
        io.github.yesman9692.errandy.safety.policy.MoneyOutcome.CHANGED -> throw ToolException(ErrorCode.TARGET_CHANGED, MONEY_CHANGED_DETAIL)
        else -> io.github.yesman9692.errandy.safety.tools.ApprovalResult.DENIED
    }
}

private const val MONEY_READ_MS = 1_000L
/** 9.4 ②: 승인 창이 닫힌 뒤 대상 앱이 앞으로 돌아오길 기다리는 한도. */
internal const val FRONT_WAIT_MS = 1_500L
/** 9.4 ②: 1.5초 뒤에도 초점이 없을 때의 판정. 승인 창(우리 앱 창)이 없고 대상 앱 창이 보이면 진행(분할 화면). 화면 글은 보지 않는다. */
internal object FrontReturn {
    fun proceedWithoutFocus(visible: List<String>, pkg: String): Boolean =
        pkg in visible && io.github.yesman9692.errandy.safety.policy.ProtectedScreens.OWN_PACKAGE !in visible
}
/** 돈 누름을 하지 않은 까닭 글의 머리. 글 넣기의 submit이 다른 말로 바꾸지 않는 표지다. */
internal const val MONEY_DETAIL_PREFIX = "Not pressed: "
internal const val APPROVAL_CLOSED_DETAIL = MONEY_DETAIL_PREFIX + "the phone closed the approval window (the screen turned or the window could not be shown); the user did not refuse. Read the screen again and press again. If this happens twice in a row, stop and tell the user."
internal const val MONEY_CHANGED_DETAIL = MONEY_DETAIL_PREFIX + "the screen or the button changed while the user was deciding. Read the screen again and press again."

/** 돈이라고 답한 누름의 돈 창에 보일 값: Claude가 적은 글과, 창을 띄우기 전에 화면에서 찾았는지. 막는 데 쓰지 않는다 - 못 읽어도 창은 뜬다. */
private fun moneyClaimOf(a: Auth): MoneyClaim {
    fun clean(s: String?) = s?.trim()?.takeIf { it.isNotEmpty() }
    val amount = clean(a.amount)
    val to = clean(a.to)
    val scene = try { a.textScene?.invoke() } catch (e: Exception) { null }
    if (scene == null || scene.noNodes) return MoneyClaim(amount, to, buttonBox = a.buttonBox, buttonLabel = a.names.firstOrNull())
    val k = PayMatch.check(scene, amount, to, a.buttonBox, a.names)
    return MoneyClaim(
        amount, to, amountFound = k.amount.hits.isNotEmpty(), toFound = k.to.hits.isNotEmpty(),
        amountBoxes = k.amountBoxes, toBoxes = k.toBoxes, buttonBox = a.buttonBox, buttonLabel = a.names.firstOrNull(),
    )
}

suspend fun authorizeWith(policy: PolicyGate, a: Auth, notices: NoticeInfo, guard: () -> Unit, texts: SafetyTexts, rescene: () -> SceneFacts): Boolean =
    authorizeWithHook(policy, a, notices, guard, texts, null, rescene)

/** [authorizeWith] + 알림창 기다림 신호([shade])와 가려진 화면 이유 받기([onHidden]). 시험이 10번·11번 관문 동작을 가짜 장면으로 확인하는 길이다. */
suspend fun authorizeWithShade(policy: PolicyGate, a: Auth, notices: NoticeInfo, guard: () -> Unit, texts: SafetyTexts,
                               shade: ShadeGate?, onHidden: ((String) -> Unit)?, rescene: () -> SceneFacts): Boolean =
    authorizeWithHook(policy, a, notices, guard, texts, null, rescene, shade, onHidden)

/**
 * [authorizeWith] + 판정 결과를 받는 훅.
 * [shade]가 있고 이 관문이 "알림창 때문에만" 막혔으면 거부하지도 기록하지도 않고 [io.github.yesman9692.errandy.safety.tools.ShadeWaitSignal]을 던진다(10번 - Dispatcher가 기다렸다 다시 실행).
 * [onHidden]은 가려진 화면(`true` 반환)의 이유를 받는다(11번).
 */
suspend fun authorizeWithHook(
    policy: PolicyGate, a: Auth, notices: NoticeInfo, guard: () -> Unit, texts: SafetyTexts, onJudged: ((Judged) -> Unit)?, rescene: () -> SceneFacts,
    shade: ShadeGate? = null, onHidden: ((String) -> Unit)? = null,
): Boolean {
    val isHome = a.action == ScreenAction.GLOBAL && a.globalName == "home"
    if (a.action in ENTRANCE_ACTIONS && SystemProtection.isDevEntrance(a.pkg, a.label)) throw deniedBy(DenyCauses.HUMAN_ONLY) // M-16 ②
    val unknown = a.scene.unknownApp
    val visibleBlocked = a.scene.visiblePackages.any { policy.isBlockedPackage(it) }
    val noticeBlocks = noticeHides(a.scene, notices)
    val blocked = unknown || visibleBlocked || noticeBlocks
    // Claude가 연 알림창을 닫는 뒤로: 막는 것이 알림창뿐일 때만 나가는 동작으로 본다(차단 앱·모르는 창·다른 보호 화면은 그대로 막는다)
    val closingShade = a.closesShade && !unknown && !visibleBlocked && !a.scene.protectedHitExceptSystemUi
    // 0.2.5: 가려진·보호·모르는 화면에서도 홈과 앱 열기는 된다. 둘 다 그 화면을 읽지도 조작하지도 않고 빠져나가거나 다른 앱을 띄울 뿐이다.
    // 열려는 앱이 차단·보호 앱이면 아래 정책 관문(check)과 도구의 앱 찾기가 그대로 막는다.
    val leaving = isHome || a.action == ScreenAction.OPEN_APP || closingShade
    // 10번: 알림창(알림 노출 또는 시스템 UI 덮음) 때문에만 막혔고 아직 동작을 보내지 않았다면 거부하지 않고 기다린다. 기록(차단 화면)·K19·막힘 표시보다 먼저 던진다.
    if (!leaving && shade != null && (noticeBlocks || a.scene.systemUiCovering) &&
        io.github.yesman9692.errandy.safety.tools.ShadeRules.shadeOnly(unknown, visibleBlocked, noticeBlocks, a.scene.systemUiCovering, a.scene.protectedHitExceptSystemUi) &&
        shade.canWait()
    ) throw io.github.yesman9692.errandy.safety.tools.ShadeWaitSignal(a.scene.shadeKey(withFingerprint = a.needsSceneFingerprint))
    if (blocked && !leaving) {
        val cause = if (unknown) DenyCauses.UNKNOWN_WINDOW else if (visibleBlocked) DenyCauses.BLOCKED_APP else DenyCauses.NOTICE_PANEL
        if (a.action in READ_ACTIONS) { onHidden?.invoke(cause); return true }
        // 기록용으로 관문에도 알린다. 결과가 허용이어도 차단 앱은 거부한다.
        try { policy.check(ActionRequest(a.tool, a.pkg, Risk.BLOCKED, "차단 화면")) } catch (_: Exception) {} // i18n:log
        throw deniedBy(cause, blockedFor(cause, a.scene, policy))
    }
    if (a.scene.protectedHit && !leaving) {
        // 11번 FR-015: 어느 갈래에서 걸렸는지는 폰 로컬 기록에만 남긴다(응답·PC로 가는 작업 기록에는 이유 값뿐)
        ClickAudit.recordProtectedBranch(a.scene.protectedBranch ?: if (a.scene.systemUiCovering) "system_ui_covering" else "unknown")
        throw deniedBy(SceneCause.protectedCause(a.scene))
    }
    // 막힌 앱의 "앱 정보" 같은 설정 화면은 읽기만 된다. [강제 중지]·[삭제]에는 앱 이름이 없어 이름 대조로는 걸리지 않는다. 밀기는 되고, 누르기가 되는 밀기는 GESTURE_TAP으로 온다
    if (a.action in TITLE_TOUCHES) a.scene.blockedAppsInTitle(a.pkg).takeIf { it.isNotEmpty() }?.let { apps ->
        try { policy.check(ActionRequest(a.tool, a.pkg, Risk.BLOCKED, "막힌 앱의 설정 화면")) } catch (_: Exception) {} // i18n:log
        throw deniedBy(DenyCauses.POLICY, apps)
    }
    // 최근 앱 화면에는 다른 앱의 미리보기가 찍힌다. 글로는 읽힌다(이름만)
    if ((a.action == ScreenAction.SCREENSHOT || a.action == ScreenAction.CAPTURE) && a.scene.recentsScreen) { onHidden?.invoke(DenyCauses.RECENTS_PHOTO); return true }
    // 스크린샷은 직전 10초 안에 차단 앱 알림이 올라왔으면 가려진 화면으로 본다(배너가 이미 사라졌어도 사진엔 남을 수 있다, M-11). 차단 목록·알림에 따라 달라지므로 이유는 policy 하나
    if ((a.action == ScreenAction.SCREENSHOT || a.action == ScreenAction.CAPTURE) && (notices.blockedRecently(SCREENSHOT_NOTICE_WINDOW_MS) || !notices.listenerConnected())) { onHidden?.invoke(DenyCauses.POLICY); return true }

    // 리뷰 H-1: 알림창을 기다린 뒤 다시 실행한 것이면 지금 장면이 기다리기 전과 같아야 한다(다른 앱·홈·창 변화·좌표 명령은 창 지문까지). 다르면 이 동작은 나가지 않는다.
    policy.shadeResumeKey()?.let { before ->
        if (!leaving) {
            if (!before.matches(a.scene.shadeKey(before.withFingerprint))) throw ToolException(ErrorCode.STALE, io.github.yesman9692.errandy.safety.tools.ShadeWait.STALE_DETAIL)
            policy.clearShadeResume() // 비교는 다시 실행의 첫 관문 1회뿐(리뷰 M-5): 통과하면 지운다 - 이 도구 자신의 누르기·입력 때문에 바뀐 화면을 "기다리는 사이 바뀜"으로 보지 않는다
        }
    }

    ScreenRuntime.typed.onVisible(a.scene.visiblePackages.toSet())
    val does = a.does
    // 보내기라고 답한 누름은 보낼 칸을 지금 읽어 둔다(누른 뒤 글이 그대로 남았는지 보려고). 못 읽으면 읽지 못한 것으로 둔다.
    val sendBefore = if (does == Does.SEND) (try { a.composeRead?.invoke() } catch (e: Exception) { null } ?: SendText.Unreadable) else null
    onJudged?.invoke(Judged(does, sendBefore))
    val read = a.action in READ_ACTIONS
    val req = ActionRequest(
        a.tool, if (isHome) null else a.pkg, if (read) Risk.READ else Risk.LOW_WRITE, a.summary,
        does = does,
        value = if (does == Does.MONEY) a.value else null,
        recipient = a.to?.trim()?.takeIf { it.isNotEmpty() },
        grantable = !AppKinds.isRoutinePackage(a.pkg),
        appLabel = if (isHome) null else try { a.scene.displayLabel(a.pkg) } catch (e: Exception) { null },
        preview = if (does == Does.SEND || does == Does.POST) ScreenRuntime.typed.previewFor(a.pkg, TypedTracker.PreviewStyle(redact = ClickAudit.redact, markPartial = { texts.get(R.string.safety_preview_partial, it) })) else null,
        submit = a.action == ScreenAction.TYPE_SUBMIT,
        moneyRead = if (does == Does.MONEY) { { moneyClaimOf(a) } } else null,
    )
    guard()
    when (val d = policy.check(req)) {
        Decision.Allow -> ClickAudit.record(a) // 승인 없이 실행되는 클릭의 이름과 Claude의 답을 폰 로컬 기록에 남긴다
        is Decision.Deny -> { val code = denyCode(d.reason); throw if (d.detail != null) ToolException(code, d.detail) else if (code == ErrorCode.DENIED && d.cause != null) deniedBy(d.cause, d.apps) else ToolException(code) }
        is Decision.NeedApproval -> {
            val res = if (d.prompt.money != null) askMoney(policy, a, d.prompt, rescene) else policy.requestApproval(d.prompt, d.biometric)
            // 폰 로컬 기록에만(PC로 가는 작업 기록 ActivityEntry와 별개): 승인·거절·시간 초과된 탭의 단추 이름과 Claude의 답. 받는 사람·보낼 글은 남기지 않는다
            ClickAudit.record(a, when (res) {
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.APPROVED -> "approved"
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.TIMEOUT -> "timeout"
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.DENIED -> "denied"
            })
            guard()
            when (res) {
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.APPROVED -> {}
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.TIMEOUT -> throw ToolException(ErrorCode.APPROVAL_TIMEOUT)
                io.github.yesman9692.errandy.safety.tools.ApprovalResult.DENIED ->
                    // 사용자가 거절한 것이 아니라 앱이 창을 닫았으면 거절로 알리지 않는다(누르지 않았다는 사실과 까닭)
                    throw if (policy.approvalClosedByApp()) ToolException(ErrorCode.TARGET_CHANGED, APPROVAL_CLOSED_DETAIL) else ToolException(ErrorCode.APPROVAL_DENIED)
            }
            // 9.4 ②: 승인 창이 닫힌 뒤 대상 앱 창이 앞으로 돌아올 때까지 최대 1.5초 기다린다.
            // 시간이 지나도 초점이 없지만 승인 창이 사라졌고 대상 앱 창이 화면에 보이면(분할 화면) 막지 않는다. 승인 창이 남았거나 대상 창이 없을 때만 누르지 않는다
            if (!leaving && a.pkg != null) {
                val start = System.nanoTime()
                while (true) {
                    val f = rescene()
                    if (f.isFront(a.pkg)) break
                    if ((System.nanoTime() - start) / 1_000_000 >= FRONT_WAIT_MS) {
                        if (FrontReturn.proceedWithoutFocus(f.visiblePackages, a.pkg)) break
                        throw ToolException(ErrorCode.TARGET_CHANGED, "The app did not come back to the front after the approval window closed. Read the screen and try again")
                    }
                    kotlinx.coroutines.delay(100)
                    guard()
                }
            }
            // 승인을 기다리는 동안 화면이 바뀌었으면 실행하지 않는다
            // (L-31) 막힌 화면에서 나가는 앱 열기는 화면 재확인을 건너뛰므로, 대상 앱이 그 사이 차단·보호 앱이 됐는지는 반드시 다시 본다
            if (a.action == ScreenAction.OPEN_APP && a.pkg != null && (policy.isBlockedPackage(a.pkg) || (SystemProtection.isProtectedPackage(a.pkg) && a.pkg != SystemProtection.OWN_PACKAGE))) throw deniedBy(DenyCauses.POLICY)
            val now = rescene()
            if (now.visiblePackages.toSet() != a.scene.visiblePackages.toSet() ||
                (!leaving && (now.visiblePackages.any { policy.isBlockedPackage(it) } || now.protectedHit || noticeHides(now, notices)))
            ) throw ToolException(ErrorCode.STALE, "The screen changed during approval")
        }
    }
    return false
}

abstract class ScreenTool(
    final override val name: String,
    private val operating: Boolean,
) : PhoneTool {
    override val tier: Tier = Tier.SIDE
    protected abstract suspend fun exec(c: ToolCtx, args: JSONObject): JSONObject
    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult =
        ScreenRuntime.runTool(name, operating, policy) { exec(it, args) }

    /** 가려진 화면 결과. [cause]가 없으면 [ToolCtx.hiddenCause](관문이 정한 값)와 그때의 막힌 앱, 그것도 없으면 policy(11번). [apps]는 [cause]를 정한 장면의 막힌 앱들. */
    protected fun hidden(c: ToolCtx, cause: String? = null, apps: List<String> = if (cause == null) c.hiddenApps else emptyList()): JSONObject =
        JSONObject().put("hidden_screen", true).put("reason", (cause ?: c.hiddenCause)?.takeIf { it in DenyCauses.ALL } ?: DenyCauses.POLICY)
            .putOpt(BlockedInfo.APPS, AppNames.forClaude(c.svc, apps))
    /** 방금 본 장면이 막혀서 버리는 결과. 까닭과 이름을 같은 장면에서 정한다. */
    protected fun hidden(c: ToolCtx, scene: SceneFacts): JSONObject = SceneCause.of(scene, c.policy::isBlockedPackage, c.notices).let { hidden(c, it, blockedFor(it, scene, c.policy)) }
}
