package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.tools.screen.PayMatch
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.ShadeSceneKey
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.SendText
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolRegistry
import io.github.yesman9692.errandy.safety.tools.screen.ClickAudit
import org.json.JSONObject

/** [CANCELLED] = 요청한 쪽이 취소함(설계서 7.4 취소 규칙: 창을 닫고 실행하지 않으며 거절로 세지 않는다). */
enum class ApprovalOutcome { APPROVED, DENIED, TIMEOUT, STOPPED, POLICY_BLOCKED, CANCELLED }

/**
 * 계획서 화면의 내용(5.17). 범위 줄·고정 문구·경고는 폰이 직접 만든 글이고, Claude가 쓴 제목·단계는 맨 아래 "참고용" 칸에만 들어간다.
 */
class PlanSheet(
    val scopeLines: List<Text>,
    /** 고정 문구. 화면은 [DEFAULT_FIXED_NOTE]와 같을 때만 두 칸(제목·안내 상자)으로 나눠 그린다 — 글자가 아니라 글 참조값이 같은지로 비교하므로 언어와 무관하다. */
    val fixedNote: Text,
    val warnings: List<Text>,
    val claudeTitle: String,
    val claudeSteps: List<String>,
    /** V-FR-054: 돈·설치·통화 범위 — 창 맨 위에 경고 색 줄로 따로 보인다(폰이 만든 글). */
    val redLines: List<Text> = emptyList(),
    /** 화면(시안 03)이 범위를 종류별 카드로 그릴 때 쓰는 구조. 없으면(시험용 가짜·옛 꼴) 화면이 [scopeLines]를 글로 그린다. 글 필드([scopeLines] 등)와 같은 정보다. */
    val view: PlanView? = null,
    /** 13.3: 시작 지문을 껐는데도 다시 여쭙는 창 — 까닭 한 줄을 더한다. */
    val askingAgain: Boolean = false,
) {
    companion object {
        /** 계획서의 고정 문구(폰이 만든 글). 화면은 이 값과 정확히 같을 때만 해요체 두 칸(제목·안내 상자)으로 나눠 그리고, 다르면 그대로 보인다. */
        val DEFAULT_FIXED_NOTE: Text = TextRef(R.string.safety_sheet_fixed_note)
    }

    /** 평문 변환용 줄들(빈 줄 포함). 한국어 제공자라면 작업 전 한 덩어리 글과 글자까지 같다. */
    fun lines(): List<Text> = buildList {
        if (askingAgain) add(TextRef(R.string.safety_sa_start_again))
        redLines.forEach { add(TextRef(R.string.safety_sheet_warning_line, it)) }
        scopeLines.forEach { add(it) }
        add(Raw("")); add(fixedNote)
        warnings.forEach { add(Raw("")); add(TextRef(R.string.safety_sheet_warning_line, it)) }
        add(Raw("")); add(Raw("----")); add(TextRef(R.string.safety_sheet_claude_note))
        add(Raw(claudeTitle))
        claudeSteps.forEachIndexed { i, st -> add(Raw("${i + 1}. $st")) }
    }

    fun plainText(t: SafetyTexts): String = lines().joinToString("\n") { it.resolve(t) }

    /** 승인 창 구조로(시험용 가짜·기본 구현이 일반 승인 창에 글로 보여 줄 때). */
    fun toPrompt(): ApprovalPrompt = ApprovalPrompt.ofLines(lines())
}

/** 계획서 범위 한 줄의 종류. [high]는 돈·설치·통화(V-FR-054 — 경고 색 카드). */
enum class PlanItemKind(val labelRes: Int, val high: Boolean) {
    PAY(R.string.safety_kind_pay, true), MONEY(R.string.safety_kind_money, true), INSTALL(R.string.safety_kind_install, true), CALL(R.string.safety_kind_call, true),
    SEND(R.string.safety_kind_send, false), POST(R.string.safety_kind_post, false), DELETE(R.string.safety_kind_delete, false);

    fun label(t: SafetyTexts): String = t.get(labelRes)
}

/**
 * 계획서 범위 한 줄. 모두 폰이 만든 값이거나(앱 이름·횟수·금액) Claude가 적은 이름([to] — 화면이 「」 대신 ''와 "Claude가 적은 이름" 칩으로 그린다).
 * [anyRecipient]는 받는 사람 제한 없는 보내기.
 */
data class PlanItem(
    val kind: PlanItemKind,
    val app: String,
    val count: Int,
    val max: MoneyValue? = null,
    val to: String? = null,
    val anyRecipient: Boolean = false,
    /** 승인할(한) 보낼 글 전문(SA-FR-12). 정해지지 않았으면 null. */
    val text: String? = null,
    /** 돈이 나가는 줄(SA-FR-9의 카드). 금융 기본 목록 앱의 `send`도 여기에 든다. */
    val moneyOut: Boolean = false,
) {
    /** 받는 사람·글은 문자열로 새지 않게 한다(SA-FR-21). */
    override fun toString(): String = "PlanItem(kind=$kind, app=$app, count=$count, max=$max, anyRecipient=$anyRecipient)"
}

/** 계획서 범위의 구조(시안 03). [apps]는 허용 앱, [none]은 범위에 없는 종류(결제·보내기·게시·삭제 중). */
data class PlanView(
    val minutes: Int, val items: List<PlanItem>, val apps: List<String>, val none: List<PlanItemKind>,
    /** 허용 앱에 은행 앱이 있다 — "마지막 단추는 직접"을 보인다(SA-FR-96). */
    /** 살아 있는 승인이 있다 — 승인하면 범위가 바뀐다고 보인다(SA-FR-6). */
    val replacing: Boolean = false,
    /** 돈이 나가는 줄의 안내(SA-FR-9). */
    val moneyTap: MoneyTap = MoneyTap.NONE,
)

/** 시작 창에서 돈이 나가는 줄의 마지막 단추를 누가 누르나(SA-FR-9). NONE = 돈이 나가는 줄이 없다. */
enum class MoneyTap { NONE, RANDY, USER, IN_PLAN }

/** 새 계획을 낼 때 시작 창이 필요한가(13.3). [ASK_AGAIN]: 시작 지문은 껐지만 기준 시각에서 60분 안이라 여쭙는다. */
enum class PlanStart { ASK, ASK_AGAIN, NO_WINDOW }

/** 창 없이 발급하려던 결과(13.3). */
enum class NoWindowIssue { ISSUED, NEEDS_WINDOW, REFUSED }

/** 승인 창을 띄우는 쪽(안드로이드 화면). 시험에서는 가짜. */
interface ApprovalPresenter {
    /** 승인 창을 띄우고 사용자의 답을 기다린다. 시간 초과는 구현이 [ApprovalOutcome.TIMEOUT]으로 돌려준다. */
    suspend fun present(prompt: ApprovalPrompt, biometric: Boolean, timeoutMs: Long): ApprovalOutcome
    /**
     * 돈 승인 창(시안 27 안 A). 항상 생체인증이다. [onConfirm]은 사람이 [지문으로 …]을 **누르는 순간** 불러야 한다(그때의 화면이 4절의 기준) -
     * false면 지문을 받지 않고 [MoneyOutcome.CHANGED]로 끝낸다.
     * 기본 구현은 일반 승인 창(시험용 가짜들이 그대로 쓰도록) - 값은 [ApprovalPrompt.money]에 있다.
     */
    suspend fun presentMoney(prompt: ApprovalPrompt, onConfirm: () -> Boolean, timeoutMs: Long): MoneyOutcome {
        val r = present(prompt, true, timeoutMs)
        return if (r == ApprovalOutcome.APPROVED) { if (onConfirm()) MoneyOutcome.APPROVED else MoneyOutcome.CHANGED } else MoneyOutcome.valueOf(r.name)
    }
    /** 계획서 화면(5.17). 항상 생체인증. 기본 구현은 일반 승인 창에 글로 보여 준다(시험용 가짜들이 그대로 쓰도록). */
    suspend fun presentPlan(sheet: PlanSheet, timeoutMs: Long): ApprovalOutcome = present(sheet.toPrompt(), true, timeoutMs)
    /** 설정 변경 창(설계서 3.12). 항상 생체인증. 기본 구현은 일반 승인 창에 글로 보여 준다(시험용 가짜들이 그대로 쓰도록). */
    suspend fun presentSettings(sheet: SettingsSheet, timeoutMs: Long): ApprovalOutcome = present(sheet.toPrompt(), true, timeoutMs)
    /**
     * 방금 끝난 승인 창에서 사람이 [거절]과 함께 고른 이유 코드(V-FR-043, [io.github.yesman9692.errandy.contracts.DenyReasons])를 한 번만 꺼내 준다. 없으면 null.
     * 꺼내면 비운다 — 다음 요청으로 새지 않게. 기본 구현(시험용 가짜들)은 이유가 없다.
     */
    fun takeDenyReason(): String? = null
    /** 방금 끝난 설정 변경 창에서 사람이 고른 앱 허용 기간(alpha.5 16번). 한 번 꺼내면 비운다. 기본 구현(시험용 가짜들)은 고르지 않는다 = null(계속). */
    fun takeAllowScope(): AllowScope? = null
    /** 긴급 정지 등으로 열려 있는 승인 창을 즉시 닫는다(대기 중이던 present는 STOPPED로 끝나야 한다). */
    fun dismiss()
}

sealed class Preflight {
    object Pass : Preflight()
    /** [apps]: 화면을 막은 막힌 앱의 패키지들. 거부를 정한 그 순간의 창에서 모은 것이다. */
    data class Reject(val code: String, val detail: String? = null, val apps: List<String> = emptyList()) : Preflight()
    /** 화면 읽기·스크린샷인데 차단 화면이 보임 -> 내용 없이 hidden_screen만 돌려준다. [cause]는 [io.github.yesman9692.errandy.contracts.DenyCauses] 값(결과의 `reason`). */
    data class HiddenRead(val cause: String, val apps: List<String> = emptyList()) : Preflight()
}

/**
 * 폰의 정책 관문 (spec 5.4·5.6). PC가 무엇을 보냈든 이 관문의 판정이 최종이다.
 * - 규칙의 순서: 차단 목록 확인 → 긴급 정지 → 완전 차단·시스템 보호 → 잠금 → 위험 등급 → 승인.
 * - 도구가 준 risk는 하한으로만 쓴다(올릴 수만 있다). 알림 답장은 어떤 값이 와도 항상 승인.
 * - 이 클래스는 코루틴 라이브러리 없이 표준 라이브러리만 쓴다.
 */
class PolicyEngine(
    private val store: KeyValueStore,
    val knobs: KnobSettings,
    val blockList: BlockListStore,
    private val presenter: ApprovalPresenter,
    @Volatile var probe: ScreenProbe? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val toolLookup: (String) -> PhoneTool? = { lookupRegistered(it) },
    /** 시험용: 승인 대기 시간을 강제로 바꾼다. */
    var approvalTimeoutOverrideMs: Long? = null,
    /** 폰 시각을 바꿔도 흔들리지 않는 시계(SA-FR-126 ㉯). 앱은 elapsedRealtime을 준다. */
    private val elapsed: () -> Long = clock,
) : PolicyGate {

    private companion object {
        const val K_STOPPED = "engine.stopped"
        const val K_DISABLED = "k22.disabled"
        const val PLAN_MIN_WAIT_MS = 120_000L
        const val WINDOW_COOLDOWN_MS = 60_000L
        const val ENDED_MEMORY_MS = 30 * 60_000L
        const val APPROVAL_INDIVIDUAL = "individual"
        const val APPROVAL_PLAN = "plan"
        /** K35가 막는 종류(설치·전화). 돈은 K36이 따로 정한다. */
        val INSTALL_CALL_KINDS = setOf(OutKind.INSTALL, OutKind.CALL)
        /** 지문이 늘 필요한 종류(돈·설치·전화, 계정 탈퇴·해지). */
        val HIGH_OUT_KINDS = setOf(OutKind.PAY, OutKind.MONEY, OutKind.INSTALL, OutKind.CALL)
        const val RATE_WINDOW_MS = 60_000L
        /** phone_status.last_block를 남기는 시간(alpha.5 11번). */
        const val LAST_BLOCK_TTL_MS = 10 * 60_000L

        fun lookupRegistered(name: String): PhoneTool? {
            val c = ToolNames.canonical(name)
            return ToolRegistry.get(name) ?: ToolRegistry.get("phone_$c") ?: ToolRegistry.get(c)
        }
    }

    /** 작업 번호 장부(alpha.5 16번): 임시 허용 "이번 작업만"이 묶이는 번호. 작은 창의 작업이 켜지고 꺼지는 때([io.github.yesman9692.errandy.safety.overlay.WorkSession])와 phone_finish·정지가 갱신한다. */
    val tasks: TaskLedger get() = blockList.temp.tasks

    private val lock = Any()
    private var approvalPending = false
    /** [approvalPending]인 창이 막힌 자리의 여쭤보는 창이다. */
    private var appAsk = false
    private val rateTimes = ArrayDeque<Long>()
    private var lastNeed: Need? = null

    private class Need(
        val screenBound: Boolean, var resolved: Boolean = false,
        val kind: OutKind? = null, val target: String? = null, val value: MoneyValue? = null, val countsForPlan: Boolean = false,
        /** 개별 승인한 보내기가 계획 줄의 것인지 맞춰 보는 값. */
        val recipient: String? = null, val sendText: SendText? = null,
        /** 돈이 나가는 일(Claude의 답 money). */
        val money: Boolean = false,
    )

    @Volatile private var approvedAt: Pair<String, Long>? = null
    override fun approvalRevoked(): Boolean = approvedAt?.let { (ch, born) -> generation(ch) != born } == true

    // 아래는 모두 [planLock]으로 지킨다
    /** 작업 세대 번호(SA-FR-51): 승인이 끝나는 일이 생길 때마다 승인이 없어도 오른다. */
    private var generationAll = 0L
    private val generationOf = HashMap<String, Long>()
    private var handoffPkg: String? = null
    /** 돈 단추를 넘긴 넘기기의 번호. 그 [다 했어요] 결과에만 안내 글을 싣는다(SA-FR-155). */
    @Volatile var handoffNoteId = -1L
        private set
    /** 이번 명령에서 돈이 나가는 일에 지문을 받았다(SA-FR-155 ㉯). */
    @Volatile var moneyApproved = false
        private set
    /** SA-FR-56: 끝난 까닭만 연결 기기별로. 보이는 글에만 쓰고 판정에는 쓰지 않는다. */
    private val endedOf = HashMap<String, Pair<PlanEndCause, Long>>()
    /** SA-FR-22: 입력 뒤 첫 누르기로 센 보내기(돌려줄 수 있는 것). */
    @Volatile private var typedSend: Triple<PlanGrant, Int, String>? = null
    /** 중간 창에서 멈춘 뒤 60초(SA-FR-39). */
    @Volatile private var windowCooldownUntil = 0L

    // ---------------- 작업 승인(PlanGrant, 5.17) ----------------
    /** 폰 기록(PLAN_ISSUED·PLAN_USED·PLAN_ENDED)이 가는 곳. 보낸 글·받는 사람·계획서 글은 넘기지 않는다. */
    @Volatile var planAudit: (String) -> Unit = {}
    /** 작업 승인이 생기거나 쓰이거나 없어질 때 부른다(떠 있는 창 표시 갱신용). */
    @Volatile var onPlanChanged: (() -> Unit)? = null
    @Volatile private var plan: PlanGrant? = null
    /** 지금 처리 중인 명령의 창구 식별자(Dispatcher가 명령마다 세운다 - 명령 최상위 값이라 도구 인자로 흉내 낼 수 없다). */
    @Volatile var commandChannel: String = ""
    /** 이번 명령에서 작업 승인으로 통과한 동작(도구 응답의 plan_used로 나간다). */
    @Volatile var lastPlanUse: JSONObject? = null; private set
    /**
     * 이번 명령의 동작이 어떻게 승인됐는지(실기 보완 2): "individual"(폰에서 개별 승인) · "plan"(작업 승인 범위 안).
     * 승인 없이 통과했으면 null. 개별 승인이 있었으면 그것이 우선한다. 응답에는 이 낱말만 나간다(받는 사람·글 없음).
     */
    @Volatile var lastApproval: String? = null; private set
    private fun noteApproval(kind: String) { if (lastApproval == null || kind == APPROVAL_INDIVIDUAL) lastApproval = kind }
    private val planDenials = ArrayDeque<Long>()
    @Volatile private var planCooldownUntil = 0L
    /** 개별 승인(또는 작업 승인)으로 방금 실행한 나가는 동작 - 같은 동작의 확인 창을 다시 묻지 않는 30초 규칙(5.4.2). */
    /** 작업 승인으로 동작이 나갈 때마다 부른다(폰 알림용 - 종류·금액 수준만, 받는 사람·보낸 글은 넘기지 않는다). 0.2.17 C-1 */
    @Volatile var onPlanUsed: ((pkg: String, kind: OutKind, value: MoneyValue?) -> Unit)? = null

    /** 살아 있는 작업 승인. 수명·5분 무명령이 지났으면 여기서 없앤다(게으른 판정). */
    fun livePlan(): PlanGrant? {
        val p = plan ?: return null
        val now = clock()
        // SA-FR-151: 보기만(K30)으로 바꾸면 살아 있던 작업 승인도 효력이 없다. (K27은 없앴다)
        if (knobs.planMinutes == null) { endPlanIf(p, PlanEnd.SETTINGS); return null }
        if (!p.aliveAt(now)) { endPlanIf(p, p.expiryReason(now)); return null }
        return p
    }
    fun hasPlan(): Boolean = livePlan() != null

    /**
     * 작업 승인을 **읽기만** 한다(만료·설정 때문에 이미 효력이 없으면 null). [livePlan]과 달리 승인을 없애거나 기록 파일을 쓰지 않으므로 메인 스레드(작은 창 글)에서 불러도 된다.
     * 실제 소멸은 다음 명령이 [livePlan]·[onCommandArrived]를 부를 때 일어난다.
     */
    fun peekPlan(): PlanGrant? {
        val p = plan ?: return null
        if (knobs.planMinutes == null || !p.aliveAt(clock())) return null
        return p
    }

    /** 살아 있는 작업 승인의 남은 시간(초). 없으면 0. 읽기 전용([peekPlan]). */
    fun planSecondsLeft(): Long = peekPlan()?.secondsLeft(clock()) ?: 0L

    /** 이미 읽은 그 승인 [p]의 남은 시간(초). 읽은 뒤 승인이 바뀌어도 같은 승인 기준으로 구한다(L-6). */
    fun planSecondsLeft(p: PlanGrant): Long = p.secondsLeft(clock())

    private val planLock = Any()

    init { knobs.onStartAskOff = { synchronized(planLock) { askSince = null } } }

    // ---------------- 넘겨주기(핑퐁, docs/spec-handoff.md) ----------------
    /** 넘겨주기 상태. 폰이 갖고, 관문(preflight)·감시(LaunchWatch)·작은 창이 읽는다. */
    val handoff = HandoffState { clock() }
    private class Refusal(val channel: String, val why: HandoffWhy, val at: Long)
    @Volatile private var refusal: Refusal? = null
    /** 폰이 [channel]의 동작을 방금 거절한 까닭을 적어 둔다(다음 넘겨주기 카드의 첫 줄, SA-FR-123). null이면 지운다. */
    fun noteHandoffRefusal(channel: String, why: HandoffWhy?) { refusal = why?.let { Refusal(channel, it, clock()) } }
    private fun noteBlockedRefusal(pkg: String) =
        noteHandoffRefusal(commandChannel, if (blockList.isFinancialBlocked(pkg)) HandoffWhy.FINANCIAL_HIDDEN else HandoffWhy.BLOCKED)
    fun handoffRefusal(channel: String): HandoffWhy? = refusal?.takeIf { it.channel == channel && clock() - it.at in 0 until HandoffWhy.REFUSAL_MS }?.why
    private val handoffListeners = java.util.concurrent.CopyOnWriteArrayList<(HandoffEvent) -> Unit>()
    /** 넘겨주기 시작·끝을 듣는다(작은 창 카드·알림·작업 기록). 잠금 밖에서 불린다. */
    fun addHandoffListener(l: (HandoffEvent) -> Unit) { handoffListeners += l }
    private fun fireHandoff(e: HandoffEvent) { for (l in handoffListeners) try { l(e) } catch (_: Exception) {} }

    init {
        handoff.onStarted = { a ->
            wake?.release() // 사람 차례: 켜 두기를 놓는다
            val at = PackageNames.normalize(try { probe?.foregroundPackage() } catch (e: Exception) { null })
            handoffPkg = at
            val money = a.reason == io.github.yesman9692.errandy.contracts.HandoffReasons.FINAL_STEP
            handoffNoteId = if (money) a.id else -1L
            // 작업 승인의 5분 무명령 시계를 멈춘다(절대 만료·잠금 종료는 그대로, H-FR-009)
            plan?.freezeIdle()
            planAudit("HANDOFF_STARTED reason=${a.reason}")
            notifyStateChanged()
            fireHandoff(HandoffEvent.Started(a))
        }
        handoff.onEnded = { e ->
            when (e.close) {
                // [다 했어요]·잠금 해제: 그 시각을 마지막 명령으로 삼아 5분 시계를 다시 센다. 어떤 승인도 새로 생기지 않는다(S2)
                HandoffClose.DONE -> plan?.unfreezeIdle(clock())
                // 사람이 떠났거나 거절: 작업 승인도 끝낸다
                HandoffClose.CANCELLED -> endPlan(PlanEnd.HANDOFF_CANCELLED)
                HandoffClose.TIMEOUT -> endPlan(PlanEnd.HANDOFF_TIMEOUT)
                else -> plan?.unfreezeIdle(clock()) // 정지·finish·끊김은 호출한 쪽이 작업 승인을 따로 끝낸다
            }
            planAudit("HANDOFF_ENDED ${e.close.name.lowercase()} took=${e.tookS}s")
            notifyStateChanged()
            fireHandoff(HandoffEvent.Ended(e))
        }
    }

    /** 저절로 이어 가기가 끝난 뒤 60초 동안 시작 때의 화면으로 돌아오면 보호 화면으로 보는 막이(A6-FR-043). 메모리에만, 60초 뒤 버린다. */
    @Volatile var autoGuard: AutoResumeGuard? = null

    /** 지금 [channel]의 작업 세대 번호. 창을 띄우기 전에 읽어 두고 발급·실행 때 비교한다(SA-FR-52·53). */
    fun generation(channel: String): Long = synchronized(planLock) { generationLocked(channel) }
    private fun generationLocked(channel: String): Long = generationAll + (generationOf[channel] ?: 0L)

    /** 승인이 끝나는 일이 생겼다: 번호를 올리고 그 승인에 딸린 통과(결제 지문·방금 승인)를 지운다. [planLock] 안에서만 부른다. */
    private fun bumpLocked(channel: String? = null) {
        if (channel == null) generationAll++ else generationOf[channel] = (generationOf[channel] ?: 0L) + 1
    }

    private fun rememberLocked(channel: String, reason: String) {
        val cause = when (reason) {
            PlanEnd.SCREEN_OFF, PlanEnd.LOCKED -> PlanEndCause.SCREEN_OFF
            PlanEnd.IDLE -> PlanEndCause.IDLE
            PlanEnd.EXPIRED -> PlanEndCause.EXPIRED
            PlanEnd.SETTINGS -> PlanEndCause.SETTINGS
            PlanEnd.INDIVIDUAL_DENIED -> PlanEndCause.WINDOW_STOPPED
            PlanEnd.INDIVIDUAL_TIMEOUT -> PlanEndCause.WINDOW_TIMEOUT
            PlanEnd.PLAN_DENIED -> PlanEndCause.NEW_PLAN_REFUSED
            PlanEnd.HANDOFF_CANCELLED -> PlanEndCause.HANDOFF_CANCELLED
            PlanEnd.HANDOFF_TIMEOUT -> PlanEndCause.HANDOFF_TIMEOUT
            else -> null
        }
        if (cause == null) endedOf.remove(channel) else endedOf[channel] = cause to clock()
    }

    /** 그 기기에 보일 "끝난 까닭". 30분이 지나면 없다(SA-FR-57). */
    private fun endedCause(channel: String): PlanEndCause? = synchronized(planLock) {
        val (cause, at) = endedOf[channel] ?: return@synchronized null
        if (clock() - at >= ENDED_MEMORY_MS) { endedOf.remove(channel); null } else cause
    }

    /**
     * 작업 승인을 발급한다. [generation]을 주면 **같은 잠금 안에서** 번호를 비교해 다르거나 정지 중이면 발급하지 않고 false(SA-FR-52).
     */
    fun issuePlan(g: PlanGrant, generation: Long? = null): Boolean {
        var refused = false
        val old = synchronized(planLock) {
            if (generation != null && (generation != generationLocked(g.channel) || isStopped())) { refused = true; null }
            else swapLocked(g)
        } // 바꿔치기를 한 번에(다른 스레드가 끼어 옛 승인을 두 번 끝내거나 새 승인을 지우지 않게)
        if (refused) return false
        announceIssued(old, g, "")
        return true
    }

    private fun swapLocked(g: PlanGrant): PlanGrant? { val o = plan; plan = g; endedOf.remove(g.channel); askSince = clock(); return o }

    private fun announceIssued(old: PlanGrant?, g: PlanGrant, note: String) {
        if (old != null) planAudit("PLAN_ENDED ${PlanEnd.REPLACED}")
        planAudit("PLAN_ISSUED ${g.issuedSummary()}$note")
        try { onPlanChanged?.invoke() } catch (_: Exception) {}
        notifyStateChanged()
    }

    // ---- 13.3: 시작 창이 필요한가. 기준 시각 = 계획이 시작됐거나 창이 승인 말고 다른 것으로 끝난 때. 폰 전체에 하나, 메모리에만 ----
    private var askSince: Long? = null // [planLock]으로 지킨다

    fun planStartAsk(): PlanStart = synchronized(planLock) { planStartAskLocked() }

    private fun planStartAskLocked(): PlanStart {
        if (knobs.get(Knob.K37) != "off") return PlanStart.ASK
        if (knobs.get(Knob.K38) == "off") return PlanStart.NO_WINDOW
        val since = askSince ?: return PlanStart.NO_WINDOW
        // 시계가 뒤로 갔으면(차가 음수) 60분 안으로 본다
        return if (clock() - since < PLAN_MAX_MINUTES * 60_000L) PlanStart.ASK_AGAIN else PlanStart.NO_WINDOW
    }

    private fun stampAskSince() = synchronized(planLock) { askSince = clock() }

    /** K37 끔: 창과 지문 없이 발급한다. 시작 창이 거치던 정지·승인 창 대기·세대 번호 확인과 창이 필요한지를 한 잠금 안에서 본다. */
    fun issuePlanWithoutWindow(g: PlanGrant, generation: Long): NoWindowIssue {
        val old = synchronized(planLock) {
            if (generation != generationLocked(g.channel) || isStopped() || isApprovalPending) return NoWindowIssue.REFUSED
            if (planStartAskLocked() != PlanStart.NO_WINDOW) return NoWindowIssue.NEEDS_WINDOW
            swapLocked(g)
        }
        announceIssued(old, g, " bio=off")
        lastNoWindowPlan = g.spec
        return NoWindowIssue.ISSUED
    }

    /** 이번 명령에서 창 없이 시작한 계획(작업 기록 "지문 없이 시작"용). */
    @Volatile var lastNoWindowPlan: PlanSpec? = null; private set

    /** 작업 승인을 없앤다. 승인이 없어도 번호는 올린다(SA-FR-51). 어느 쪽에서 불러도 안전. */
    fun endPlan(reason: String) {
        synchronized(planLock) { // 읽고 비우기를 한 번에: 동시에 둘이 불러도 기록·알림은 한 번만
            bumpLocked()
            val o = plan; plan = null
            if (o != null) rememberLocked(o.channel, reason)
            if (reason == PlanEnd.FINISH || reason == PlanEnd.STOPPED || reason == PlanEnd.SERVER_STOPPED) endedOf.clear()
            o
        } ?: return
        afterPlanEnded(reason)
    }

    /**
     * 작업 승인이 **내가 읽은 그 승인([expected])일 때만** 없앤다(L-5). 읽은 뒤 다른 스레드가 새 승인을 발급(`issuePlan`)했으면 새 승인을 지우지 않는다 —
     * 만료·권한 판정은 옛 승인에 대한 것이기 때문이다. 확인과 비우기가 한 잠금 안이라 사이에 끼어들 수 없다.
     */
    fun endPlanIf(expected: PlanGrant, reason: String): Boolean {
        val ended = synchronized(planLock) {
            if (plan === expected) { plan = null; bumpLocked(); rememberLocked(expected.channel, reason); true } else false
        }
        if (ended) afterPlanEnded(reason)
        return ended
    }

    private fun afterPlanEnded(reason: String) {
        planAudit("PLAN_ENDED $reason")
        try { onPlanChanged?.invoke() } catch (_: Exception) {}
        notifyStateChanged()
    }

    /** 상태(정지·일시정지·작업 승인·설정)가 바뀌면 부른다 — 홈 화면 등 [io.github.yesman9692.errandy.contracts.SafetyStatusReader] 듣는 쪽용. */
    private val stateListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun addStateListener(l: () -> Unit) { stateListeners += l }
    fun removeStateListener(l: () -> Unit) { stateListeners -= l }
    fun notifyStateChanged() { for (l in stateListeners) try { l() } catch (_: Exception) {} }

    /** Dispatcher가 알려진 명령이 들어올 때마다 부른다. phone_finish는 어느 창구가 불렀든 작업 승인을 끝낸다(조이는 쪽). */
    fun onCommandArrived(finish: Boolean, channel: String = "") {
        wake?.onCommand(finish)
        if (finish) tasks.taskEnded() // 임시 허용("이번 작업만")은 어느 연결 기기의 phone_finish로든 끝난다(alpha.5 16번). 작은 창·접근성 상태와 무관하게 엔진이 직접 지운다
        if (finish) handoff.onFinished(channel) // phone_finish는 그 기기의 넘겨주기도 거둔다(Claude 앱 복귀는 하지 않는다 — 호출한 쪽이 알아서)
        if (finish) { // phone_finish는 조이는 쪽: 어느 승인이든 끝내고(조건 없이) 떠 있는 승인 창도 닫는다(SA-FR-54)
            val open = isApprovalPending
            endPlan(PlanEnd.FINISH)
            if (open) presenter.dismiss()
            return
        }
        val p = plan ?: return
        if (!p.touch(clock())) endPlanIf(p, p.expiryReason(clock()))
    }

    /** 실행 잠금을 잡은 명령이 시작될 때(Dispatcher) - 이 명령의 창구 식별자를 세운다. 다른 명령이 겹쳐 들어와도 실행 중인 명령의 값을 덮어쓰지 않는다. */
    fun beginCommand(channel: String, clientName: String? = null) { commandChannel = channel; commandClientName = clientName; lastNoWindowPlan = null; lastPlanUse = null; lastOutbound = null; typedSend = null; dropCounted(); lastOuts.commandStarted() }

    /** 지금 명령을 보낸 연결 기기의 이름(설정 변경 창의 "비서의 요청 — 연결 기기 ○○"용, 인증 층이 정한 값). */
    @Volatile var commandClientName: String? = null; private set

    /** 이번 명령에서 실제로 허락된 나가는 동작(작업 기록 V-FR-040용 — 종류·금액만). 개별 승인 통과 또는 작업 승인 사용. */
    @Volatile var lastOutbound: Pair<OutKind, MoneyValue?>? = null; private set

    /** 연결 기기가 끊겼다: 그 기기가 받은 작업 승인을 즉시 없앤다(V-FR-012). 다른 기기의 작업 승인은 그대로. */
    fun onClientRevoked(channel: String) {
        handoff.onClientRevoked(channel) // 소유 기기 연결이 끊기면 넘겨주기와 카드가 끝난다(H-FR-020)
        lastOuts.remove(channel)
        synchronized(planLock) { bumpLocked(channel); endedOf.remove(channel) }
        val p = plan ?: return; if (p.channel == channel) endPlanIf(p, PlanEnd.CLIENT_REVOKED)
    }

    // ---- phone_status의 last_out(16.3) ----
    private val lastOuts = LastOutLog { clock() }
    /** 27.4: 이 명령에서 계획에서 센 것. 누르기를 보내기 직전([notePressing])에 놓고, 그때까지 남아 있으면 되돌린다. */
    private class Counted(val grant: PlanGrant, val kind: OutKind, val pkg: String, val undo: () -> Unit)
    private val counted = ArrayList<Counted>()
    private fun hold(p: PlanGrant, kind: OutKind, pkg: String, undo: () -> Unit) = synchronized(counted) { counted.add(Counted(p, kind, pkg, undo)) }
    private fun dropCounted() = synchronized(counted) { counted.clear() }

    /** 누르기를 보내지 않은 것이 확실할 때만 부른다. 계획이 그사이 끝났거나 바뀌었으면 되돌리지 않는다. */
    fun returnUnpressed() {
        val back = synchronized(counted) { counted.toList().also { counted.clear() } }
        var returned = false
        synchronized(planLock) {
            for (c in back) {
                if (plan !== c.grant) continue
                c.undo()
                returned = true
                planAudit("PLAN_RETURNED kind=${c.kind.name} app=${c.pkg} left=${c.grant.remainingJson(clock())}")
            }
        }
        if (returned) { lastPlanUse = null; typedSend = null; try { onPlanChanged?.invoke() } catch (_: Exception) {} }
    }

    /** 27.3: does=none 누름에 창이 뜨는 것은 K1이 "전부"이거나 자동화 앱 안일 때뿐이다([check]의 조건과 같이 고친다). */
    override fun plainPressAsksNothing(pkg: String): Boolean = knobs.get(Knob.K1) == "outbound" && !AppKinds.isRoutinePackage(PackageNames.normalize(pkg))
    override fun notePressing() { dropCounted(); lastOuts.pressing(lastApproval) }
    override fun notePressed() = lastOuts.pressed()
    /** Dispatcher가 명령이 끝날 때(어떤 길이든) 부른다. */
    fun commandEnded(failed: Boolean = true) {
        if (failed) returnUnpressed() else dropCounted() // 성공이라 답한 명령은 되돌리지 않는다(닫힌 쪽)
        lastOuts.commandEnded(lastApproval)
    }
    fun lastOutJson(channel: String): JSONObject? = lastOuts.json(channel)

    /** 서버가 꺼졌다(사람이 끄기·통로 전환·앱 종료): 살아 있는 작업 승인이 모두 없어진다(V-FR-034). */
    fun onServerStopped() { handoff.onServerStopped(); endPlan(PlanEnd.SERVER_STOPPED) }

    /** 계획서 화면에서 거절·시간 초과됐다: 옛 작업 승인도 없어지고, 60초(10분 안에 3번이면 10분) 새 계획서를 받지 않는다. */
    fun notePlanDenied() {
        val now = clock()
        endPlan(PlanEnd.PLAN_DENIED)
        planDenials.addLast(now)
        while (planDenials.isNotEmpty() && now - planDenials.first() > 10 * 60_000L) planDenials.removeFirst()
        planCooldownUntil = now + if (planDenials.size >= 3) 10 * 60_000L else 60_000L
    }
    /** 시작 창 거절의 대기(SA-FR-7)나 중간 창에서 멈춘 대기(SA-FR-39) 중인가. */
    fun planCooldownActive(): Boolean = clock().let { it < planCooldownUntil || it < windowCooldownUntil }

    override fun refundSend(pkg: String?) {
        val (grant, line, p) = typedSend ?: return
        if (PackageNames.normalize(pkg) != p || plan !== grant) return
        typedSend = null
        grant.refundSend(line)
        try { onPlanChanged?.invoke() } catch (_: Exception) {}
    }

    /** 폰 화면 잠금·꺼짐 방송에서 부른다(다시 풀어도 살아나지 않는다). */
    fun onScreenOffOrLocked() = endPlan(PlanEnd.SCREEN_OFF)
    fun deviceLockedNow(): Boolean = isLocked()
    /** "깨워서 조작"(K5 wake, 22.1). 없으면(조립 전) 깨우지 않는다. */
    @Volatile var wake: WakeControl? = null

    /** 잠긴 것이 아니라 화면을 못 읽는 순간이다(거절은 그대로, 까닭만 다르게 말한다). */
    fun unreadableOnly(): Boolean = try { probe?.unreadableButUnlocked() == true } catch (e: Exception) { false }

    /** 가장 최근 승인 결과 — 도구가 Boolean만 받으므로 Dispatcher가 approval_denied/timeout/stopped를 구분하는 데 쓴다. */
    @Volatile var lastOutcome: ApprovalOutcome? = null; private set
    /**
     * 가장 최근 개별 승인 창의 거절 이유(V-FR-043). **거절(DENIED)로 끝났고 닫힌 목록 안의 코드일 때만** 값이 있다(시간 초과·정지·취소·정책 차단에는 없다).
     * 승인 요청이 시작될 때마다, 그리고 도구 실행 시작 때마다([resetCommandState]) 비운다 — 창 없이 거절되는 길(승인 대기 중 중복)에 앞의 이유가 새지 않게.
     */
    @Volatile var lastDenyReason: String? = null; private set
    /** [individual]: 개별 승인 창만 이유 칩이 있다. 계획서·설정 변경 창이 보낸 이유는 꺼내서 버린다(칩이 없는 창 — 새지도 남지도 않게). */
    private fun recordDenyReason(outcome: ApprovalOutcome, individual: Boolean) {
        val picked = try { presenter.takeDenyReason() } catch (_: Exception) { null } // 꺼내면 비워진다 — 결과와 상관없이 항상 꺼내 새지 않게
        lastDenyReason = if (individual && outcome == ApprovalOutcome.DENIED) picked?.takeIf { it in io.github.yesman9692.errandy.contracts.DenyReasons.ALL } else null
    }
    fun clearLastOutcome() { lastOutcome = null }

    /**
     * 방금 끝난 설정 변경 창에서 사람이 고른 앱 허용 기간(alpha.5 16번). 승인된 창에서만 값이 있고 없으면 null(= 계속, 옛 창 그대로). 기간은 **사람만** 고른다 - MCP 인자가 없다.
     */
    @Volatile var lastAllowScope: AllowScope? = null; private set

    // ---------------- 긴급 정지 ----------------
    fun isStopped(): Boolean = try { store.getString(K_STOPPED) == "1" } catch (e: StoreCorruptException) { true }

    /** 정지 단추. 열린 승인 창을 닫고, 폰 앱에서 [resumeFromStop]을 부를 때까지 조작을 거부한다. */
    fun stopNow() {
        store.putString(K_STOPPED, "1")
        wake?.release()
        tasks.taskEnded() // 정지는 작업 끝이다(임시 허용이 끝난다, alpha.5 16번)
        resumeFromPause()
        handoff.onStopped()
        endPlan(PlanEnd.STOPPED)
        presenter.dismiss()
        notifyStateChanged()
    }

    /** 열려 있는 승인 창을 닫는다. 대기 중이던 요청은 DENIED로 끝난다(긴급 정지 단추용). */
    override fun cancelApprovals() { presenter.dismiss() }

    /** 폰 앱 화면(사용자 손)에서만 부른다. PC 명령 경로에는 연결하지 않는다. */
    fun resumeFromStop() { store.putString(K_STOPPED, "0"); notifyStateChanged() }

    // ---------------- 일시정지(0.2.21, 5.18.6): 긴급 정지와 별개. 메모리 상태 + 만료 시각. 정지 해제와 달리 떠 있는 창 단추·자동 해제로 풀린다 ----------------
    /** 일시정지 자동 해제(결정 D22): 10분 */
    val PAUSE_MAX_MS: Long get() = 10 * 60 * 1000L
    @Volatile private var pausedUntilMs = 0L
    @Volatile private var pausedBy: String? = null
    override fun isPaused(): Boolean = pausedUntilMs > clock()
    fun pausedByName(): String? = if (isPaused()) pausedBy else null
    fun pauseLeftSeconds(): Long = if (isPaused()) ((pausedUntilMs - clock() + 999) / 1000) else 0L
    /** @param by "user"(떠 있는 창 단추) 또는 "call"(전화 중 자동). 승인 창은 건드리지 않는다. */
    fun pauseNow(by: String, ms: Long = PAUSE_MAX_MS) { pausedBy = by; pausedUntilMs = clock() + ms; notifyStateChanged() }
    fun resumeFromPause() { val was = pausedUntilMs != 0L; pausedUntilMs = 0L; pausedBy = null; if (was) notifyStateChanged() }

    val isApprovalPending: Boolean get() = synchronized(lock) { approvalPending }
    /** 지금 떠 있는 승인 창이 막힌 자리의 "앱을 허용할까요?" 창인가. */
    val isAppAskPending: Boolean get() = synchronized(lock) { approvalPending && appAsk }

    // ---------------- 막힌 자리에서 여쭤보기 ----------------
    /** 이번 작업에서 받은 답의 기억과 여쭤볼 조건. */
    val hereAsk = HereAsk(tasks) { blockList.isBlocked(it) }
    /** 폰이 읽은 앱 이름(없으면 패키지 이름). 조립이 채운다. */
    @Volatile var appLabel: (String) -> String = { it }
    /** 개발자 옵션·USB 디버깅 켜짐(모르면 null). 조립이 채운다. 금융 앱 경고 창의 한 줄에만 쓴다. */
    @Volatile var devOptionsOn: () -> Boolean? = { null }

    /** 지금 보이는 창 가운데 앱 창 유형의 패키지들(모르면 null). 조립이 채운다. 창에 적는 글을 고르는 데만 쓴다. */
    @Volatile var appWindows: () -> Collection<String>? = { null }
    /** 적을 앱이 하나이고 다른 앱 위에 뜬 작은 창인가. */
    private fun floating(apps: List<AppRef>): Boolean {
        val on = try { appWindows() } catch (_: Exception) { null } ?: return false
        return apps.size == 1 && on.none { PackageNames.normalize(it) == PackageNames.normalize(apps[0].pkg) }
    }

    /** 앱 허용 목록이 바뀌었다. 막힌 자리에서 허용한 것만 하던 계획을 남긴다. */
    fun onAllowListChanged(why: AllowChange) { if (why != AllowChange.HERE) endPlan(PlanEnd.SETTINGS) }

    /** 창을 띄우지 않고 지금 어떻게 할지만 본다. 화면을 못 읽으면 지금까지처럼. */
    fun hereDecision(): HereAsk.Decision = decideOn(windowsOrNull())

    private fun situation(wins: List<WindowInfo>) =
        HereAsk.Situation(wins, halted = !blockList.isReady || isStopped() || isPaused() || isLocked(), handoff = handoff.isRunning, approvalOpen = isApprovalPending)

    private fun decideOn(wins: List<WindowInfo>?): HereAsk.Decision =
        if (wins == null) HereAsk.Decision.AsBefore else hereAsk.decide(situation(wins))

    /** 넘겨주기가 끝나면 지금 앞에 있는 막힌 앱을 그대로 둘 것인가(여쭤보거나 막기만 한다). 아니면 지금까지처럼 홈으로. */
    fun staysAfterHandoff(): Boolean = windowsOrNull()?.let { hereAsk.decide(situation(it).copy(handoff = false)) != HereAsk.Decision.AsBefore } ?: false

    /** 지금 막고 있는 앱에 대해 Claude에게 줄 까닭(닫힌 값). */
    fun hereCause(): String = windowsOrNull()?.let { hereAsk.cause(it) } ?: DenyCauses.BLOCKED_APP

    /** "막힌 앱" 넘겨주기를 [다 했어요]로 끝냈다. */
    fun noteHandledByHand() { windowsOrNull()?.let { hereAsk.noteDoneByHand(it) } }

    private fun windowsOrNull(): List<WindowInfo>? = try { probe?.windows() } catch (_: Exception) { null }

    /** [askHere]의 끝. [CLEARED]는 기다리는 사이 막힌 앱이 사라진 것, [LEFT]·[AS_BEFORE]는 여쭤보지 않은 것이다. */
    enum class HereResult { ALLOWED, REFUSED, NO_ANSWER, CLEARED, LEFT, AS_BEFORE }

    /** 여쭤보는 창이 뜨고(null) 닫힐 때(결과) 불린다. 작은 창의 글에만 쓴다. */
    @Volatile var onHereAsk: ((HereResult?) -> Unit)? = null
    private fun fireHereAsk(r: HereResult?) { try { onHereAsk?.invoke(r) } catch (_: Exception) {} }
    /** 여쭤본 결과 하나. [cause]는 거부할 까닭(닫힌 값)이고 허용됐거나 막힌 앱이 사라졌으면 null, [apps]는 그 까닭을 정할 때 본 막힌 앱의 패키지들. */
    class HereAnswer(val result: HereResult, val cause: String? = null, val apps: List<String> = emptyList())
    /** 마지막으로 닫힌 여쭤보는 창의 결과. 그 창을 기다리던 읽기가 같은 답을 바로 받게 Dispatcher가 앞뒤를 비교한다. */
    @Volatile var hereLast: HereAnswer? = null; private set

    /** 떠 있거나 곧 뜰 여쭤보기. [before]: 막힌 앱이 화면에 나오기 전에([askBefore]) 여쭤본 것이다. [apps]: 창에 적은 앱(정하기 전에는 비어 있다). */
    private class HereFlight(val before: Boolean, @Volatile var apps: List<String> = emptyList()) { val done = kotlinx.coroutines.CompletableDeferred<HereAnswer>() }
    private var hereFlight: HereFlight? = null
    private fun joinOrStart(mine: HereFlight): HereFlight? = synchronized(lock) { hereFlight ?: run { hereFlight = mine; null } }

    /**
     * 화면을 막고 있는 앱을 허용할지 여쭤보고 답을 기다린다. 이미 여쭤보는 중이면 같은 답을 함께 기다린다(신호가 겹쳐도 창은 하나).
     * 허용되는 것은 창에 적힌 앱뿐이고, 계획은 끝나지 않는다. 승인 결과 칸([lastOutcome] 등)은 건드리지 않는다.
     */
    suspend fun askHere(): HereResult = askHereFull().result

    /** [askHere]와 같고, 거부할 까닭과 막힌 앱도 함께 준다. */
    suspend fun askHereFull(): HereAnswer {
        val mine = HereFlight(before = false)
        while (true) {
            val other = joinOrStart(mine) ?: break
            val answer = other.done.await()
            if (!other.before) return answer // 누르기 전 여쭤보기의 답은 지금 화면의 답이 아니다: 끝난 뒤 화면을 다시 본다
        }
        return fly(mine, HereAnswer(HereResult.LEFT, DenyCauses.BLOCKED_APP)) { askHereOnce(mine) }
    }

    /**
     * 막힌 앱 [pkg]를 [tool]로 누르거나 열기 전에 여쭤보고 답을 기다린다. 창·기억·횟수는 [askHere]와 같다.
     * 이미 여쭤보는 중이면 바로 그 앱일 때만 같은 답을 기다린다. 까닭이 blocked_app이면 여쭤보지 않은 것이라 부르는 쪽이 지금까지의 거절을 쓴다.
     */
    suspend fun askBefore(pkg: String, tool: String): HereAnswer {
        val asNow = HereAnswer(HereResult.AS_BEFORE, DenyCauses.BLOCKED_APP, listOf(pkg))
        val mine = HereFlight(before = true, apps = listOf(pkg))
        joinOrStart(mine)?.let { other ->
            return if (other.apps.map { PackageNames.normalize(it) } == listOf(PackageNames.normalize(pkg))) other.done.await() else asNow
        }
        return fly(mine, asNow) {
            val wins = windowsOrNull()
            when (if (wins == null || toolDisabled(ToolNames.canonical(tool))) HereAsk.Decision.AsBefore else hereAsk.decideApp(pkg, situation(wins))) {
                is HereAsk.Decision.Ask -> showHere(listOf(pkg), asNow, before = true)
                HereAsk.Decision.Clear -> HereAnswer(HereResult.CLEARED)
                HereAsk.Decision.Leave -> HereAnswer(HereResult.LEFT, hereAsk.causeOf(listOf(pkg)), listOf(pkg))
                HereAsk.Decision.AsBefore -> asNow
            }
        }
    }

    private suspend fun fly(mine: HereFlight, unanswered: HereAnswer, ask: suspend () -> HereAnswer): HereAnswer {
        var out = unanswered
        try {
            out = ask()
            return out
        } finally {
            synchronized(lock) { hereFlight = null }
            mine.done.complete(out)
        }
    }

    private suspend fun askHereOnce(mine: HereFlight): HereAnswer {
        // 까닭과 이름은 여쭤보지 않기로 정한 바로 그 창들에서 함께 모은다
        fun left(w: List<WindowInfo>?) = HereAnswer(HereResult.LEFT, w?.let { hereAsk.cause(it) } ?: DenyCauses.BLOCKED_APP, w?.let { blockingApps(it) }.orEmpty())
        fun skip(d: HereAsk.Decision, w: List<WindowInfo>?): HereAnswer? = when (d) {
            is HereAsk.Decision.Ask -> null
            HereAsk.Decision.Clear -> HereAnswer(HereResult.CLEARED)
            HereAsk.Decision.Leave -> left(w)
            HereAsk.Decision.AsBefore -> HereAnswer(HereResult.AS_BEFORE, DenyCauses.BLOCKED_APP, w?.let { blockingApps(it) }.orEmpty())
        }
        windowsOrNull().let { w -> skip(decideOn(w), w) }?.let { return it }
        kotlinx.coroutines.delay(HereAsk.SETTLE_MS) // 스쳐 가는 창에는 여쭤보지 않는다. 그동안에도 관문은 막혀 있다
        val wins = windowsOrNull()
        val d = decideOn(wins)
        skip(d, wins)?.let { return it }
        mine.apps = (d as HereAsk.Decision.Ask).pkgs
        return showHere(mine.apps, left(wins), before = false)
    }

    /** 허용할지 여쭤보는 창을 띄우고 답을 적는다. [unanswered]는 답이 아닌 끝(정지·창을 못 띄움)에 줄 결과. */
    private suspend fun showHere(pkgs: List<String>, unanswered: HereAnswer, before: Boolean): HereAnswer {
        val apps = pkgs.map { p -> appLabel(p).let { AppRef(p, it, blockList.isFinancial(p), SuspiciousAppScanner.evaluate(p, it).suspicious) } }
        val devOn = try { devOptionsOn() == true } catch (_: Exception) { false }
        val task = hereAsk.currentTask()
        synchronized(lock) {
            if (approvalPending) return unanswered
            approvalPending = true; appAsk = true
        }
        val asked = apps.map { it.pkg }
        var out = unanswered
        fireHereAsk(null)
        try {
            val outcome = try { presenter.presentSettings(SettingsSheet.here(apps, knobs.readOnly, commandClientName, !before && floating(apps), devOn), approvalTimeoutOverrideMs ?: knobs.approvalTimeoutMs) }
                catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { ApprovalOutcome.POLICY_BLOCKED }
            val scope = try { presenter.takeAllowScope() } catch (_: Exception) { null } // 꺼내면 비워진다
            try { presenter.takeDenyReason() } catch (_: Exception) {}
            if (isStopped()) return out
            out = when (outcome) {
                ApprovalOutcome.APPROVED -> {
                    // 기간은 사람이 고른 값. 값이 비면 가장 좁은 "이번 작업만"
                    blockList.allowVerified(apps, scope ?: AllowScope.TASK, AllowChange.HERE)
                    LooseningAudit.report(TextRef(io.github.yesman9692.errandy.safety.R.string.safety_settings_allow_app, apps.joinToString(", ") { it.label }))
                    HereAnswer(HereResult.ALLOWED)
                }
                ApprovalOutcome.DENIED -> { hereAsk.noteRefused(asked, task); HereAnswer(HereResult.REFUSED, DenyCauses.APP_REFUSED, asked) }
                ApprovalOutcome.TIMEOUT -> { hereAsk.noteTimeout(asked, task); HereAnswer(HereResult.NO_ANSWER, DenyCauses.APP_NO_ANSWER, asked) }
                else -> out // 정지·취소·창을 못 띄움: 답이 아니다
            }
            return out
        } finally {
            // 창이 닫혔다고 알리기 전에 남긴다: 기다리던 읽기가 옛 답을 보지 않게. 누르기 전 여쭤보기는 막힌 앱이 화면에 없으므로 남기지 않는다 - 기다리던 읽기는 평소대로 읽는다
            if (!before) hereLast = out
            synchronized(lock) { approvalPending = false; appAsk = false }
            fireHereAsk(out.result)
        }
    }

    // ---------------- 화면 판정 ----------------
    /** 화면 판정과 그 이유. [reason]은 [BlockReasons] 값(열림이면 null). [detail]은 진단용(창 모양, 보호 화면이면 보호 창의 패키지/클래스). */
    /** [apps]: 막힌 앱 때문이면 그 판정에 걸린 앱 전부의 패키지. */
    class ScreenAssessment(val verdict: ScreenVerdict, val reason: String? = null, val detail: String? = null, val apps: List<String> = emptyList())

    /** 이 창 때문에 화면 전체를 막나. 홈 화면 위젯은 금융 기본 목록·K8로 막힌 앱일 때만(실기 보완 7). */
    private fun blocksScreen(w: WindowInfo): Boolean = if (w.widget) blockList.isFinancialBlocked(w.pkg) else blockList.isBlocked(w.pkg)
    private fun blockingApps(wins: List<WindowInfo>): List<String> =
        wins.filter { blocksScreen(it) }.mapNotNull { it.pkg }.distinctBy { PackageNames.normalize(it) ?: it }

    /** 막힌 앱의 이름들(Claude에게 가는 칸에 싣는 값). 앱마다 하나씩이라 이름이 같은 앱이 둘이면 둘 다 있다. 이름을 모르면 패키지 이름. */
    fun namesForClaude(pkgs: Collection<String>): List<String> = pkgs.distinctBy { PackageNames.normalize(it) ?: it }
        .map { io.github.yesman9692.errandy.safety.tools.screen.AppNames.sanitizeForClaude(try { appLabel(it) } catch (_: Exception) { it }) }

    fun assessScreen(): ScreenAssessment {
        if (!blockList.isReady) return ScreenAssessment(ScreenVerdict.Hidden, BlockReasons.BLOCKLIST_UNCONFIRMED) // 확인 전에는 모든 화면이 차단
        val p = probe ?: return ScreenAssessment(ScreenVerdict.Unavailable, BlockReasons.NO_PROBE)
        val wins = try { p.windows() } catch (e: ScreenUnavailable) {
            return ScreenAssessment(ScreenVerdict.Unavailable, e.message ?: BlockReasons.SCREEN_ERROR, e.detail)
        } catch (e: Exception) { return ScreenAssessment(ScreenVerdict.Unavailable, BlockReasons.SCREEN_ERROR) }
        // 실기 보완 7: 홈 화면 위젯 패키지는 금융 기본 목록·K8로 막힌 앱일 때만 화면 전체를 가린다(허용 목록에 없을 뿐인 위젯은 읽기에서만 빠진다). 일반 창은 그대로 허용 목록으로 본다.
        wins.firstOrNull { blocksScreen(it) }?.let {
            if (it.widget) it.pkg?.let { p -> ClickAudit.recordWidgetHide(p) } // 위젯 때문이라는 것은 폰 로컬 기록에만. 응답의 block_reason은 그대로 blocked_app 하나
            return ScreenAssessment(ScreenVerdict.Hidden, BlockReasons.BLOCKED_APP, apps = blockingApps(wins))
        }
        wins.firstOrNull { ProtectedScreens.isProtected(it) }?.let {
            return ScreenAssessment(ScreenVerdict.Protected, BlockReasons.PROTECTED_SCREEN, "${it.pkg}/${it.className}")
        }
        autoGuard?.let { g ->
            if (clock() - g.endedAt > AutoResumeRules.GUARD_MS) autoGuard = null // 60초가 지나면 열쇠·창 정보를 버린다
            else {
                val cur = try { g.snapshotNow() } catch (_: Exception) { null }
                // 표본이 없거나 화면을 못 읽으면 막는 쪽으로 간다(닫힌 쪽, 60초 안, 재심사 H-4)
                if (cur == null || AutoResumeRules.protectedAfterAuto(g.start, cur, g.endedAt, clock(), g.pinKeys)) return ScreenAssessment(ScreenVerdict.Protected, BlockReasons.PROTECTED_SCREEN)
            }
        }
        return ScreenAssessment(ScreenVerdict.Open)
    }

    fun screenVerdict(): ScreenVerdict = assessScreen().verdict

    /** 지금 보이는 자기 앱 창이 하나 이상이고 전부 허용 화면인가(깃발이 서 있으면 합성 보호 창이 끼어 false). */
    private fun ownScreenAllowedNow(): Boolean = try {
        val own = probe?.windows()?.filter { PackageNames.normalize(it.pkg) == ProtectedScreens.OWN_PACKAGE } ?: emptyList()
        own.isNotEmpty() && own.all { it.ownAllowed }
    } catch (e: Exception) { false }

    private fun isLocked(): Boolean = try { probe?.isLockedOrOff() ?: true } catch (e: Exception) { true }

    // ---------------- Dispatcher용 사전 검사 ----------------
    private fun tierOf(canon: String): Tier = toolLookup(canon)?.tier ?: Tier.FULL // 모르면 가장 엄격하게

    private fun ratePermit(): Boolean {
        val limit = knobs.ratePerMinute ?: return true
        synchronized(lock) {
            val now = clock()
            while (rateTimes.isNotEmpty() && now - rateTimes.first() >= RATE_WINDOW_MS) rateTimes.removeFirst()
            if (rateTimes.size >= limit) return false
            rateTimes.addLast(now)
            return true
        }
    }

    /** 모든 명령이 실행 전에 거치는 전역 관문. 동작별 위험 판정은 도구가 [check]로 묻는다. */
    fun preflight(toolName: String, tier: Tier, args: JSONObject): Preflight {
        val n = ToolNames.canonical(toolName)
        if (!blockList.isReady) return Preflight.Reject(ErrorCodes.BLOCKLIST_UNCONFIRMED)
        if (n == ToolNames.FINISH) return Preflight.Pass // 떠 있는 창을 닫는 무해한 동작 — 정지·잠금·가림 중에도 허용
        if (isStopped()) return Preflight.Reject(ErrorCodes.STOPPED_BY_USER)
        // 넘겨주기(docs/spec-handoff.md H-FR-029·031·007·032): 정지 뒤, 잠금·화면 판정 앞.
        // wait는 일시정지·읽기 전용이어도 기다림이 끊기지 않게 통과, start는 일시정지·승인 창에 거부. 나머지 도구는 사람 차례 동안 읽기까지 전부 거부한다.
        if (n == ToolNames.HANDOFF) {
            if (args.optString("action", "start") == "wait") return Preflight.Pass
            if (isPaused()) return Preflight.Reject(ErrorCodes.PAUSED_BY_USER, ErrorDetails.PAUSED)
            if (isApprovalPending) return Preflight.Reject(ErrorCodes.APPROVAL_PENDING)
            return Preflight.Pass // 읽기 전용·보기 묶음에서도 된다. 한 번에 하나·쿨다운은 도구가 가른다
        }
        if (handoff.isActive) return Preflight.Reject(ErrorCodes.HANDOFF_PENDING)
        handoff.takeFailure(commandChannel)?.let { f -> // 전달 못 한 취소·시간 초과: 이 호출은 실행하지 않고 그 오류만 한 번
            return Preflight.Reject(if (f.close == HandoffClose.CANCELLED) ErrorCodes.HANDOFF_CANCELLED else ErrorCodes.HANDOFF_TIMEOUT)
        }
        if (isPaused()) return Preflight.Reject(ErrorCodes.PAUSED_BY_USER, ErrorDetails.PAUSED)
        if (isApprovalPending) return Preflight.Reject(ErrorCodes.APPROVAL_PENDING)
        // 운영 모드 읽기 전용(K30, V-FR-032): 보기 묶음(4.3) 밖의 명령은 화면·잠금 판정 전에 거부한다. 모르는 명령도 쓰기로 본다.
        // SA-FR-151: 보기만이면 작업 승인 요청은 plan_disabled
        if (knobs.readOnly && n !in ToolNames.VIEW) return Preflight.Reject(if (n == ToolNames.PLAN) ErrorCodes.PLAN_DISABLED else ErrorCodes.READ_ONLY_MODE, ErrorDetails.READ_ONLY)
        // 속도 제한(K19)은 check() 안에서 센다 — 여기서도 세면 두 번 센다.
        if (tier == Tier.DIRECT) return Preflight.Pass // 화면을 건드리지 않는 직행 도구: 잠금·화면 판정 무관(5.13)
        if (probe == null) return deniedPreflight(DenyCauses.SCREEN_UNAVAILABLE)
        if (isLocked()) endPlan(PlanEnd.LOCKED) // 사람이 자리를 뜬 뒤 남은 허가가 가장 위험하다: 화면이 잠기거나 꺼진 것을 본 순간 작업 승인을 없앤다(방송을 놓쳐도 닫힌 쪽)
        if (isLocked()) return if (unreadableOnly()) deniedPreflight(DenyCauses.SCREEN_UNAVAILABLE) else Preflight.Reject(ErrorCodes.LOCKED)
        val a = assessScreen()
        // 0.2.5: 가려진·보호·모르는 창 화면에서도 홈과 앱 열기만은 허용한다(그 화면을 읽지도 조작하지도 않고 빠져나가거나 다른 앱을 띄울 뿐이다).
        // 열려는 앱이 차단·보호 앱이면 도구의 앱 찾기와 check()가 막는다. 그 밖의 동작(뒤로·최근 앱·탭·입력·읽기·스크린샷)은 그대로 막는다.
        val escape = (n == ToolNames.GLOBAL && ToolNames.isHomeAction(args)) || n == ToolNames.OPEN_APP
        return when (a.verdict) {
            ScreenVerdict.Open -> Preflight.Pass
            ScreenVerdict.Hidden ->
                if (n in ToolNames.SCREEN_READ) Preflight.HiddenRead(DenyCauses.BLOCKED_APP, a.apps)
                else if (escape) markEscape("hidden")
                else deniedPreflight(DenyCauses.BLOCKED_APP, a.apps)
            ScreenVerdict.Protected ->
                if (escape) markEscape("protected")
                else deniedPreflight(DenyCauses.PROTECTED_SCREEN)
            // 화면 상태를 못 읽는 경우 중 "앱 창인데 어느 앱인지 모름"만 허용한다. 접근성 꺼짐·창 목록 실패 같은 나머지는 계속 막는다.
            ScreenVerdict.Unavailable ->
                if (escape && a.reason == BlockReasons.UNKNOWN_WINDOW) markEscape("unknown_window")
                else deniedPreflight(if (a.reason == BlockReasons.UNKNOWN_WINDOW) DenyCauses.UNKNOWN_WINDOW else DenyCauses.SCREEN_UNAVAILABLE)
        }
    }

    private fun deniedPreflight(cause: String, apps: List<String> = emptyList()) = Preflight.Reject(ErrorCodes.DENIED_BY_POLICY, DenyCauses.detail(cause), apps)

    /**
     * 마지막으로 거부·오류가 난 명령의 "화면이 막힌 이유"([BlockReasons] 값, 없으면 null). 작은 창이 막힘 안내 두 줄을 고르는 데 쓴다(H-FR-023).
     * 화면이 막혀서 난 코드(denied_by_policy·hidden_screen)일 때만 채운다. 판단 근거는 폰이 아는 화면 상태뿐이다(화면 글 없음).
     */
    @Volatile var lastBlockReason: String? = null; private set

    /** `phone_status.last_block`용 마지막 거부 하나(10분). [reason]은 [DenyCauses] 값 또는 null. 도구 이름·앱·화면 글은 담지 않는다. */
    private class LastBlock(val code: String, val reason: String?, val at: Long, val channel: String)
    @Volatile private var lastBlock: LastBlock? = null

    /**
     * 거부·오류 응답을 낼 때 Dispatcher가 부른다. [cause]는 **거부할 때 정한** 이유([DenyCauses] 값, 응답의 `reason`과 같다). 거부 뒤에 화면을 다시 판정하지 않는다(alpha.5 FR-016) -
     * 걷힌 뒤에 다시 계산하면 이유가 사라지거나 다른 값이 된다.
     */
    fun noteBlock(code: String, cause: String? = null) {
        val c = cause?.takeIf { it in DenyCauses.ALL }
        lastBlockReason = if (code == ErrorCodes.DENIED_BY_POLICY || code == ErrorCodes.HIDDEN_SCREEN) c else null
        lastBlock = LastBlock(code, c, clock(), commandChannel)
    }

    /** 마지막 거부(10분 안). 없거나 지났으면 null. */
    fun lastBlockJson(): JSONObject? {
        val b = lastBlock ?: return null
        if (b.channel != commandChannel) return null // 리뷰 L-5: 다른 연결 기기의 Claude가 이 기기의 마지막 거부를 보지 않는다
        val ageMs = clock() - b.at
        if (ageMs < 0 || ageMs > LAST_BLOCK_TTL_MS) return null
        val o = JSONObject().put("code", b.code)
        b.reason?.let { o.put("reason", it) }
        return o.put("age_s", ageMs / 1000)
    }

    /** 이번 명령이 막힌 화면에서 나가는 동작으로 통과했다는 표시. check()가 이 표시가 있을 때만 같은 화면 상태를 통과시키고, Dispatcher가 실행 기록에 남긴다. */
    @Volatile var escapeNote: String? = null; private set
    private fun markEscape(from: String): Preflight { escapeNote = from; return Preflight.Pass }

    /** 도구가 끝났는데 승인이 필요하다고 판정된 동작에 승인이 해결되지 않았다면 true (감사 로그용). */
    fun hasUnresolvedApproval(): Boolean = synchronized(lock) { lastNeed?.let { !it.resolved } ?: false }

    /** 이번 명령의 승인 창을 앱이 닫았다(창이 스스로 [ApprovalOutcome.CANCELLED]로 끝났거나 대상 감시가 닫았다). 요청 취소와 구분한다. */
    @Volatile var closedByApp: Boolean = false
    override fun noteClosedByApp() { closedByApp = true }
    override fun approvalClosedByApp(): Boolean = closedByApp
    fun resetCommandState() { closedByApp = false; moneyApproved = false; approvedAt = null; synchronized(lock) { lastNeed = null }; lastOutcome = null; lastDenyReason = null; escapeNote = null; lastApproval = null; shadeArmed = false; shadeKey = null; shadeResume = null }

    // ---- 알림창 기다림의 명령 상태(alpha.5 리뷰 M-3·H-1): 명령이 시작될 때 지워지고 Dispatcher가 명령 안에서만 켠다 ----
    @Volatile var shadeArmed: Boolean = false
    /** 기다림 신호를 던진 첫 실행의 장면 열쇠. */
    @Volatile var shadeKey: ShadeSceneKey? = null
    /** 다시 실행 중이면 첫 실행의 열쇠(관문이 지금 장면과 비교한다). */
    @Volatile var shadeResume: ShadeSceneKey? = null
    override fun shadeWaitArmed(): Boolean = shadeArmed
    override fun noteShadeScene(key: ShadeSceneKey) { shadeKey = key }
    override fun shadeResumeKey(): ShadeSceneKey? = shadeResume
    override fun clearShadeResume() { shadeResume = null }
    override fun isFinancialPackage(pkg: String?): Boolean = blockList.isFinancial(pkg)

    // ---------------- PolicyGate ----------------
    override fun isBlockedPackage(pkg: String?): Boolean = blockList.isBlocked(pkg)
    override fun isWidgetHidingPackage(pkg: String?): Boolean = blockList.isFinancialBlocked(pkg)

    /** 이 앱을 다룰 수 있나(계획서의 앱 검사용) — 앱 허용 목록(설계서 3.7)에 있고 차단이 아님. */
    fun isOperable(pkg: String): Boolean { val p = PackageNames.normalize(pkg) ?: return false; return !blockList.isBlocked(p) }

    private fun toolDisabled(canon: String): Boolean =
        try { canon in (store.getStringSet(K_DISABLED) ?: emptySet()) } catch (e: StoreCorruptException) { true }

    /** K22 "도구별로 끔". 더 조이는 쪽이라 인증 없이. 다시 켜는 것은 [enableTool]을 생체인증 뒤에만. */
    fun disableTool(toolName: String) {
        val cur = try { store.getStringSet(K_DISABLED) ?: emptySet() } catch (e: StoreCorruptException) { emptySet() }
        store.putStringSet(K_DISABLED, cur + ToolNames.canonical(toolName))
    }
    fun enableTool(toolName: String, proof: BiometricProof?): ChangeResult {
        if (proof == null || !proof.consume(clock())) return ChangeResult.NeedBiometric
        val cur = try { store.getStringSet(K_DISABLED) ?: emptySet() } catch (e: StoreCorruptException) { emptySet() }
        store.putStringSet(K_DISABLED, cur - ToolNames.canonical(toolName))
        return ChangeResult.Ok
    }

    override suspend fun check(req: ActionRequest): Decision {
        val n = ToolNames.canonical(req.tool)
        val target = PackageNames.normalize(req.targetPackage)

        if (!blockList.isReady) return Decision.Deny(ErrorCodes.BLOCKLIST_UNCONFIRMED)
        if (n != ToolNames.FINISH && isStopped()) return Decision.Deny(ErrorCodes.STOPPED_BY_USER)
        if (n != ToolNames.FINISH && isPaused()) return Decision.Deny(ErrorCodes.PAUSED_BY_USER)
        if (isApprovalPending) return Decision.Deny(ErrorCodes.APPROVAL_PENDING) // T8: 승인 창이 떠 있는 동안 전부 거부
        if (n != ToolNames.FINISH && !ratePermit()) return Decision.Deny(ErrorCodes.RATE_LIMITED) // K19
        if (toolDisabled(n)) return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.TOOL_DISABLED)
        if (knobs.readOnly && n !in ToolNames.VIEW) return Decision.Deny(ErrorCodes.READ_ONLY_MODE) // 이중 방어(전역 관문이 먼저 막는다)
        if (req.risk == Risk.BLOCKED) return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.POLICY)
        if (target != null) {
            // 0.2.21: 자기 앱은 보호 목록에 그대로 두고, 표식이 확인된 허용 화면이 맨 앞일 때(또는 앱 열기)만 좁게 푼다(5.18.1)
            val ownOk = target == ProtectedScreens.OWN_PACKAGE && (n == ToolNames.OPEN_APP || ownScreenAllowedNow())
            if (blockList.isBlocked(target) || (ProtectedScreens.isProtectedPackage(target) && !ownOk)) {
                if (blockList.isBlocked(target)) noteBlockedRefusal(target) // 까닭은 폰 카드에만 보인다
                return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.POLICY) // 대상 앱이 차단 목록에 따라 달라지므로 한 가지 이유로 뭉뚱그린다(오라클 금지)
            }
        }

        if (n in ToolNames.CLICK) noteHandoffRefusal(commandChannel, null)
        val tier = tierOf(n)
        val screenBound = tier != Tier.DIRECT && n != ToolNames.FINISH
        if (screenBound) {
            if (isLocked()) return if (probe == null || unreadableOnly()) Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.SCREEN_UNAVAILABLE) else Decision.Deny(ErrorCodes.LOCKED)
            val sa = assessScreen()
            val escaping = escapeNote != null && (n == ToolNames.GLOBAL || n == ToolNames.OPEN_APP) // preflight가 홈·앱 열기로 통과시킨 명령만
            when (sa.verdict) {
                ScreenVerdict.Open -> {}
                ScreenVerdict.Hidden ->
                    if (n in ToolNames.SCREEN_READ) return Decision.Deny(ErrorCodes.HIDDEN_SCREEN, DenyCauses.BLOCKED_APP, apps = sa.apps)
                    else if (n != ToolNames.GLOBAL && !(n == ToolNames.OPEN_APP && escaping)) return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.BLOCKED_APP, apps = sa.apps) // global은 Dispatcher가 홈만 통과시킨다
                ScreenVerdict.Protected -> if (!escaping) return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.PROTECTED_SCREEN)
                ScreenVerdict.Unavailable ->
                    if (!(escaping && sa.reason == BlockReasons.UNKNOWN_WINDOW))
                        return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, if (sa.reason == BlockReasons.UNKNOWN_WINDOW) DenyCauses.UNKNOWN_WINDOW else DenyCauses.SCREEN_UNAVAILABLE)
            }
        }
        if ((n == "screenshot" || n == "capture") && !knobs.screenshotAllowed) return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.SCREENSHOT_OFF)

        // ---- 종류 정하기(기획서 5.1): 누르기·밀기·입력은 Claude의 답(does) 그대로다. 앱·화면 글로 바꾸지 않는다 ----
        // 도구 자체가 뜻인 것만 도구가 정한다(phone_reply → 보내기, intent의 종류).
        val does = req.does
        val financial = blockList.isFinancial(target) // 앱 차단과 돈 창 제목("송금"/"결제")에만 쓴다
        val money = does == Does.MONEY
        var risk = req.risk
        var rule: Text? = null
        var forced = false
        var kind: OutKind? = req.kind ?: when (does) {
            Does.MONEY -> if (financial) OutKind.MONEY else OutKind.PAY
            Does.SEND -> OutKind.SEND
            Does.POST -> OutKind.POST
            Does.DELETE -> OutKind.DELETE
            Does.INSTALL -> OutKind.INSTALL
            Does.CALL -> OutKind.CALL
            Does.OTHER -> OutKind.ACCOUNT
            Does.NONE, null -> null
        }
        var noPlan = !req.grantable
        var appNoPlan = false // 앱·도구 단위로 작업 승인과 무관한 것(항상 승인 도구·자동화 앱) - 횟수를 세지 않는다
        if (n == ToolNames.REPLY) { risk = Risk.HIGH; forced = true; kind = OutKind.SEND } // 계획의 send 줄(앱·받는 사람·글·횟수)에 맞을 때만 창 없이(SA-FR-24)
        if (n == "alarm_dismiss") { risk = Risk.HIGH; rule = TextRef(R.string.safety_rule_alarm_dismiss_always); forced = true; noPlan = true; appNoPlan = true }
        // phone_intent로 거는 전화(L-2): 계획의 call 줄(받는 사람 이름·남은 횟수)과 맞으면 다시 묻지 않고 센다. 받는 사람을 적지 않았거나 맞지 않으면 지금처럼 늘 묻는다
        val intentCallInPlan = n == ToolNames.INTENT && req.risk == Risk.HIGH && kind == OutKind.CALL && req.recipient != null && !knobs.installCallBlocked &&
            livePlan()?.takeIf { commandChannel.isNotEmpty() && it.channel == commandChannel }?.evaluate(OutKind.CALL, target, null, req.recipient) is PlanGrant.Eval.Covered
        val alwaysAsk = n in ToolNames.ALWAYS_APPROVE || (n == ToolNames.INTENT && req.risk == Risk.HIGH && !intentCallInPlan)
        if (alwaysAsk) { noPlan = true; appNoPlan = true }
        if (n == ToolNames.INTENT && req.risk == Risk.HIGH && !intentCallInPlan) { risk = Risk.HIGH; rule = TextRef(R.string.safety_rule_intent_high); forced = true }
        // 자동화 앱(루틴·스마트홈 자동화) 안의 누르기: 앱 이름만 보고 안다(결정 D). 작업 승인으로 덮지 못한다.
        if (n in ToolNames.CLICK && AppKinds.isRoutinePackage(target)) {
            risk = Risk.HIGH; rule = rule ?: TextRef(R.string.safety_rule_automation_app); forced = true; noPlan = true; appNoPlan = true
        }
        if (!req.grantable) { risk = Risk.HIGH; forced = true; appNoPlan = true; rule = rule ?: TextRef(R.string.safety_rule_automation_app) }
        if (money) { risk = Risk.HIGH; forced = true }
        // `other`(탈퇴·해지)는 늘 묻는다. 계획으로 덮지 못한다(5.1 8번)
        if (does == Does.OTHER) { risk = Risk.HIGH; forced = true; noPlan = true; appNoPlan = true }
        if (risk == Risk.HIGH && rule == null) rule = if (kind != null) TextRef(R.string.safety_rule_outbound, kind.ref) else TextRef(R.string.safety_rule_risky)

        kind?.let { lastOuts.judging(commandChannel, it) }

        // ---- 5.1 표 2번: 사용자가 꺼 둔 일은 넘겨주지 않고 거부한다 ----
        if ((money && knobs.get(Knob.K36) == "off") || (knobs.installCallBlocked && kind in INSTALL_CALL_KINDS)) {
            return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.TURNED_OFF)
        }

        // ---- 승인 필요 여부 ----
        val k1 = knobs.get(Knob.K1)
        val inputKind = n in ToolNames.CLICK || n == ToolNames.TYPE
        val needApproval: Boolean = when {
            forced -> true
            risk == Risk.HIGH -> true
            kind != null && kind != OutKind.ACCOUNT -> true // 종류가 있는 답(send·post·delete·install·call)은 계획에 있으면 통과, 아니면 묻는다
            risk == Risk.LOW_WRITE && n in ToolNames.DIRECT_WRITE && knobs.get(Knob.K22) == "approve_writes" -> { rule = TextRef(R.string.safety_rule_direct_write_mode); true }
            risk == Risk.LOW_WRITE && inputKind && k1 == "everything" -> { rule = TextRef(R.string.safety_rule_every_click_mode); true }
            else -> false
        }
        if (!needApproval) return Decision.Allow
        if (kind != null && rule == null) rule = TextRef(R.string.safety_rule_outbound, kind.ref)
        // 5.1 표 3번: 거절·시간 초과 뒤 60초 동안은 창 없이 거부한다
        if (kind != null && planCooldownActive()) return Decision.Deny(ErrorCodes.PLAN_COOLDOWN)
        // 5.1 표 4번: 마지막 단추가 "직접 누르기"(2단계)이면 Errandy는 누르지 못한다. 계획은 살아 있다
        if (money && knobs.get(Knob.K36) == "user") {
            noteHandoffRefusal(commandChannel, HandoffWhy.MONEY_BY_USER)
            return Decision.Deny(ErrorCodes.DENIED_BY_POLICY, DenyCauses.HUMAN_ONLY)
        }

        var live = livePlan()
        if (live != null && isLocked()) { endPlan(PlanEnd.LOCKED); live = null }
        val mine = live?.takeIf { commandChannel.isNotEmpty() && it.channel == commandChannel }
        val isClick = n in ToolNames.CLICK

        // 돌려주기는 바로 앞의 보내기만: 새 누름·입력 완료가 오면 옛 기록은 버린다
        if (isClick || req.submit) typedSend = null
        val countable = !appNoPlan && kind in PlanGrant.PLANNABLE
        val eligible = !noPlan
        var planReason: Text? = null
        var out: PlanGrant.Eval.Out? = null
        var cap: MoneyValue? = null
        var mismatch: PlanMismatch? = null
        var limit: MoneyValue? = null
        var plannedTo: String? = null
        val value = req.value

        if (money) {
            // 5.1 표 5번: 늘 돈 지문 창. 계획이 있어도 뜨고, 계획과 다르면 까닭 한 줄만 더 보인다(막지 않는다)
            if (live != null && mine == null) { planReason = TextRef(R.string.safety_plan_out_not_session); mismatch = PlanMismatch.OTHER }
            if (mine != null && kind != null) when (val ev = mine.evaluate(kind, target, value, req.recipient)) {
                is PlanGrant.Eval.Covered -> {
                    cap = mine.capOf(ev.kind, ev.pkg)
                    val wanted = mine.payeeOf(ev.kind)
                    val pressed = PlanGrant.normRecipient(req.recipient)
                    val samePayee = pressed != null && pressed == PlanGrant.normRecipient(wanted)
                    // 13.2: "처음 계획 안이면 바로". 횟수·금액은 Covered가, 받는 분은 여기서 본다(양쪽에 다 있고 같아야 한다)
                    // 금액을 못 읽고 나간 결제가 있으면 남은 금액을 알 수 없어 견줄 수 없다 → 지문 창(검수 M-4)
                    if (samePayee && eligible && !appNoPlan && !mine.uncounted && knobs.get(Knob.K36) == "errandy_in_plan") {
                        hold(mine, ev.kind, ev.pkg, mine.consume(ev))
                        notePlanUse(mine, ev)
                        return Decision.Allow
                    }
                    if (wanted != null && pressed != null && !samePayee) { mismatch = PlanMismatch.OTHER_PAYEE; plannedTo = wanted }
                }
                is PlanGrant.Eval.Out -> {
                    out = ev; planReason = ev.reason
                    mismatch = when (ev.why) {
                        MidReason.OVER_AMOUNT, MidReason.OVER_WITH_SPENT -> PlanMismatch.OVER_LIMIT
                        MidReason.AMOUNT_UNREAD -> PlanMismatch.UNCOUNTABLE
                        MidReason.CURRENCY_DIFFERS -> PlanMismatch.OTHER_CURRENCY
                        else -> PlanMismatch.OTHER
                    }
                    if (mismatch == PlanMismatch.OVER_LIMIT || mismatch == PlanMismatch.OTHER_CURRENCY) PackageNames.normalize(target)?.let { t -> limit = mine.capOf(kind, t) ?: mine.capOf(if (kind == OutKind.PAY) OutKind.MONEY else OutKind.PAY, t) }
                }
            }
        } else if (eligible && kind != null && kind != OutKind.ACCOUNT && live != null) {
            // 5.1 표 6~7번: 계획 안이면 바로 누르고 횟수를 하나 뺀다. 아니면 묻는다
            if (mine == null) planReason = TextRef(R.string.safety_plan_out_not_session)
            else when (val ev = mine.evaluate(kind, target, value, req.recipient, req.sendText)) {
                is PlanGrant.Eval.Covered -> {
                    hold(mine, ev.kind, ev.pkg, mine.consume(ev))
                    if ((isClick || req.submit) && ev.kind == OutKind.SEND) typedSend = Triple(mine, ev.lineIndex, ev.pkg)
                    notePlanUse(mine, ev)
                    return Decision.Allow
                }
                is PlanGrant.Eval.Out -> { out = ev; planReason = ev.reason }
            }
        }

        val biometric = money || biometricFor(kind)
        val labelShown = PromptLines.clean(req.appLabel, 40)
        var moneyAsk: MoneyAsk? = null
        if (money && target != null) {
            val claim = req.money ?: req.moneyRead?.invoke() // 바로 누르는 길에서는 화면을 읽지 않는다
            val showAmount = claim?.amount
            moneyAsk = MoneyAsk(
                kind = if (financial) MoneyAskKind.TRANSFER else MoneyAskKind.PAY,
                appName = labelShown ?: target, packageName = target,
                amount = showAmount, to = claim?.to,
                amountFound = claim?.amountFound == true, toFound = claim?.toFound == true,
                value = value, mismatch = mismatch, limit = limit, plannedTo = plannedTo, planNote = planReason.takeIf { mismatch == PlanMismatch.OTHER },
                amountBoxes = claim?.amountBoxes ?: emptyList(), toBoxes = claim?.toBoxes ?: emptyList(),
                buttonBox = claim?.buttonBox, buttonLabel = claim?.buttonLabel,
            )
        }
        synchronized(lock) {
            lastNeed = Need(isClick, screenBound, kind = kind, target = target, value = value,
                countsForPlan = (countable || money),
                money = money, recipient = req.recipient, sendText = req.sendText)
        }
        // 실기 보완 4: 첫 줄은 패키지 이름이 아니라 앱 이름. 받는 사람·보낼 글은 승인 창에만 보인다(응답·작업 기록에는 싣지 않는다, V-FR-040).
        val title: Text = labelShown?.let { Raw(it) } ?: target?.let { Raw(it) } ?: TextRef(R.string.safety_prompt_current_screen)
        // 요약은 어떤 도구든 한 줄로 만든다 - 줄바꿈·공백류로 받는 사람·내용 줄을 흉내 내지 못하게(M-2·L-3). 칸은 구조로 넘기므로 어떤 글도 다른 칸이 되지 못한다.
        val summaryShown = PromptLines.clean(req.summary, 400) ?: ""
        val who = PromptLines.clean(req.recipient, 60)

        // ---- 중간 창의 까닭(3.3 표): 위에서부터 처음 맞는 것. 판정에는 쓰지 않는다 ----
        val miss = out
        val ended = if (live == null) endedCause(commandChannel) else null
        val reason: MidReason = when {
            !money && (!eligible || kind == null) -> MidReason.ALWAYS_ASK
            mine == null -> if (ended != null) MidReason.PLAN_ENDED else MidReason.NO_PLAN
            miss != null -> miss.why
            money && cap != null -> MidReason.PLANNED_MONEY
            else -> MidReason.ALWAYS_ASK
        }
        val compare = MidCompare(
            reason = reason,
            endCause = if (reason == MidReason.PLAN_ENDED) ended else null,
            approved = mine?.items() ?: emptyList(),
            over = miss?.over, spent = miss?.spent, approvedCurrency = limit?.code, usedCount = miss?.usedCount,
            cap = cap,
            nowText = (req.sendText as? SendText.Read)?.text?.let { if (it.length > 1000) it.take(1000) + "…" else it },
        )
        val prompt = ApprovalPrompt(
            title = title,
            packageName = if (labelShown != null && target != null) (PromptLines.clean(target, 80) ?: "") else null, // 라벨 사칭 대비: 앱 이름 아래 패키지도(L-3)
            summary = Raw(summaryShown),
            kind = kind, value = req.value,
            recipient = who, recipientUnread = who == null && kind == OutKind.SEND && (isClick || n == ToolNames.TYPE),
            content = PromptLines.clean(req.preview, if (n == ToolNames.REPLY) 1000 else 100), // 답장은 보낼 글 전체를 보고 승인한다
            rule = rule, outOfPlan = planReason,
            moneyGuard = money,
            guardAmount = moneyAsk?.amount, guardRecipient = moneyAsk?.to,
            compare = compare, money = moneyAsk,
        )
        return Decision.NeedApproval(prompt, biometric)
    }

    /** 작업 승인으로 통과한 한 건의 기록·알림. */
    private fun notePlanUse(p: PlanGrant, ev: PlanGrant.Eval.Covered) {
        val use = JSONObject().put("kind", ev.kind.name.lowercase()).put("app_count", 1)
        ev.value?.let { use.put("amount", it.amount.toPlainString()).put("currency", it.currency) }
        use.put("remaining", p.remainingJson(clock()))
        lastPlanUse = use
        noteApproval(APPROVAL_PLAN)
        lastOutbound = ev.kind to ev.value
        planAudit("PLAN_USED kind=${ev.kind.name} app=${ev.pkg}" + (ev.value?.let { " amount=${it.amount.toPlainString()}${it.currency}" } ?: "") + " left=${p.remainingJson(clock())}") // 0.2.18 L-2: 남은 횟수
        try { onPlanChanged?.invoke() } catch (_: Exception) {}
        try { onPlanUsed?.invoke(ev.pkg, ev.kind, ev.value) } catch (_: Exception) {}
    }

    /**
     * 승인 방식(K2). 절대 바닥 ②: 결제·돈·설치·통화는 어느 값에서도 생체인증이다(옛 `all_tap` "전부 탭"은 없앴다).
     * 계정 삭제·초기화도 늘 생체(설계서 3.11 "늘 개별 생체" — 3.11 표의 minimum "나머지 탭"과 어긋나 닫힌 쪽을 골랐다). `all_bio`는 전부 생체.
     */
    fun biometricFor(kind: OutKind?): Boolean {
        if (kind in HIGH_OUT_KINDS) return true
        if (kind == OutKind.ACCOUNT) return true // 설계서 3.11: 계정 삭제·초기화는 늘 개별 생체(K2 minimum이어도)
        return when (knobs.get(Knob.K2)) {
            "all_bio" -> true
            else -> kind?.biometric == true
        }
    }

    override suspend fun requestApproval(prompt: ApprovalPrompt, biometric: Boolean): ApprovalResult =
        approve { presenter.present(prompt, biometric, approvalTimeoutOverrideMs ?: knobs.approvalTimeoutMs) }

    override suspend fun requestMoneyApproval(prompt: ApprovalPrompt, onConfirm: () -> Boolean): MoneyOutcome {
        var shown: MoneyOutcome? = null
        val r = approve {
            val o = presenter.presentMoney(prompt, onConfirm, approvalTimeoutOverrideMs ?: knobs.approvalTimeoutMs)
            shown = o
            when (o) {
                MoneyOutcome.APPROVED -> ApprovalOutcome.APPROVED
                MoneyOutcome.DENIED -> ApprovalOutcome.DENIED
                MoneyOutcome.TIMEOUT -> ApprovalOutcome.TIMEOUT
                MoneyOutcome.STOPPED -> ApprovalOutcome.STOPPED
                MoneyOutcome.POLICY_BLOCKED -> ApprovalOutcome.POLICY_BLOCKED
                // 바뀜은 거절이 아니다 - 대기도 작업 승인 종료도 없다
                MoneyOutcome.CANCELLED, MoneyOutcome.CHANGED -> ApprovalOutcome.CANCELLED
            }
        }
        return when {
            r == ApprovalResult.APPROVED -> MoneyOutcome.APPROVED
            shown == MoneyOutcome.CHANGED -> shown!!
            r == ApprovalResult.TIMEOUT -> MoneyOutcome.TIMEOUT
            else -> MoneyOutcome.DENIED
        }
    }

    private suspend fun approve(show: suspend () -> ApprovalOutcome): ApprovalResult {
        lastDenyReason = null
        closedByApp = false
        if (isStopped()) { lastOutcome = ApprovalOutcome.STOPPED; return ApprovalResult.DENIED }
        synchronized(lock) {
            if (approvalPending) { lastOutcome = ApprovalOutcome.DENIED; return ApprovalResult.DENIED }
            approvalPending = true
        }
        var outcome = ApprovalOutcome.DENIED
        val channel = commandChannel
        val born = generation(channel)
        var superseded = false
        try {
            outcome = try {
                show().also { if (it == ApprovalOutcome.CANCELLED) closedByApp = true } // 창이 스스로 취소로 끝남 = 앱이 닫음(요청 취소는 아래 CancellationException)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) { ApprovalOutcome.CANCELLED } catch (e: Exception) { ApprovalOutcome.DENIED }
            if (isStopped()) outcome = ApprovalOutcome.STOPPED
            else if (generation(channel) != born) { outcome = ApprovalOutcome.DENIED; superseded = true } // SA-FR-53·54: 창이 떠 있는 동안 승인이 끝났다
            recordDenyReason(outcome, individual = !superseded)
            val need = synchronized(lock) { lastNeed }
            if (outcome == ApprovalOutcome.APPROVED && need != null && need.screenBound && screenVerdict() != ScreenVerdict.Open) {
                outcome = ApprovalOutcome.POLICY_BLOCKED // 기다리는 사이 화면이 차단·보호 화면으로 바뀜
            }
            if (outcome == ApprovalOutcome.APPROVED && need != null) synchronized(planLock) {
                // 확인과 저장 사이에 정지·phone_finish가 끼어들 수 없게 한 잠금 안에서 다시 본다
                if (generationLocked(channel) != born || isStopped()) { outcome = if (isStopped()) ApprovalOutcome.STOPPED else ApprovalOutcome.DENIED; superseded = true; return@synchronized }
                approvedAt = channel to born
                need.resolved = true
                noteApproval(APPROVAL_INDIVIDUAL)
                if (need.money) moneyApproved = true
                if (need.kind != null) lastOutbound = need.kind to need.value
                if (need.kind != null && need.target != null) {
                    // 범위 밖 동작을 개별 승인으로 실행: 작업 승인은 유지되고, 같은 종류·같은 앱이면 횟수를 센다
                    // 다른 연결 기기의 개별 승인은 이 작업 승인과 무관하다(V-FR-014 — 주체마다 따로)
                    if (need.countsForPlan) livePlan()?.takeIf { it.channel == commandChannel }?.let { g -> g.recordIndividual(need.kind, need.target, need.value, need.recipient, need.sendText)?.let { hold(g, need.kind, need.target, it) } }
                }
            }
            if (outcome != ApprovalOutcome.APPROVED) need?.resolved = true // 거절도 "해결됨" (실행되지 않으므로)
            // 개별 승인 창의 거절·시간 초과는 사람이 "아니오"라고 했거나 자리에 없다는 신호 - 작업 승인도 없앤다(5.17 수명)
            if (!superseded) when (outcome) {
                ApprovalOutcome.DENIED -> { windowCooldownUntil = clock() + WINDOW_COOLDOWN_MS; endPlan(PlanEnd.INDIVIDUAL_DENIED) }
                ApprovalOutcome.TIMEOUT -> { windowCooldownUntil = clock() + WINDOW_COOLDOWN_MS; endPlan(PlanEnd.INDIVIDUAL_TIMEOUT) }
                else -> {}
            }
            return when (outcome) {
                ApprovalOutcome.APPROVED -> ApprovalResult.APPROVED
                ApprovalOutcome.TIMEOUT -> ApprovalResult.TIMEOUT
                else -> ApprovalResult.DENIED // 정지·정책 차단은 lastOutcome으로 Dispatcher가 구분한다
            }
        } finally {
            if (outcome != ApprovalOutcome.APPROVED) stampAskSince() // 13.3: 승인 말고 다른 것으로 끝난 창
            lastOutcome = outcome
            synchronized(lock) { approvalPending = false }
        }
    }

    /**
     * 계획서 화면을 띄우고 답을 기다린다(5.17). 일반 승인 창과 같은 경로라 승인 중 잠금·보호 화면이 그대로 적용된다. 항상 생체인증.
     * 거절·시간 초과면 옛 작업 승인도 없애고 재요청 대기에 들어간다. 승인되면 호출자가 [issuePlan]한다.
     */
    suspend fun requestPlanApproval(sheet: PlanSheet): ApprovalResult {
        lastDenyReason = null
        if (isStopped()) { lastOutcome = ApprovalOutcome.STOPPED; return ApprovalResult.DENIED }
        synchronized(lock) {
            if (approvalPending) { lastOutcome = ApprovalOutcome.DENIED; return ApprovalResult.DENIED }
            approvalPending = true
        }
        var outcome = ApprovalOutcome.DENIED
        val channel = commandChannel
        val born = generation(channel)
        try {
            // 읽을 시간: K18 값과 120초 중 긴 쪽
            val wait = maxOf(approvalTimeoutOverrideMs ?: knobs.approvalTimeoutMs, PLAN_MIN_WAIT_MS)
            outcome = try { presenter.presentPlan(sheet, if (approvalTimeoutOverrideMs != null) approvalTimeoutOverrideMs!! else wait) } catch (e: kotlin.coroutines.cancellation.CancellationException) { ApprovalOutcome.CANCELLED } catch (e: Exception) { ApprovalOutcome.DENIED }
            if (isStopped()) outcome = ApprovalOutcome.STOPPED
            val superseded = outcome != ApprovalOutcome.STOPPED && generation(channel) != born
            if (superseded) outcome = ApprovalOutcome.DENIED
            recordDenyReason(outcome, individual = false)
            if (!superseded && (outcome == ApprovalOutcome.DENIED || outcome == ApprovalOutcome.TIMEOUT)) notePlanDenied()
            if (outcome != ApprovalOutcome.APPROVED) stampAskSince()
            return when (outcome) {
                ApprovalOutcome.APPROVED -> ApprovalResult.APPROVED
                ApprovalOutcome.TIMEOUT -> ApprovalResult.TIMEOUT
                else -> ApprovalResult.DENIED
            }
        } finally {
            lastOutcome = outcome
            synchronized(lock) { approvalPending = false }
        }
    }
    /**
     * 설정 변경 창을 띄우고 답을 기다린다(설계서 3.12). 일반 승인 창과 같은 경로라 승인 중 잠금·보호 화면이 그대로 적용된다. 항상 생체인증.
     * 대기 시간은 K18(기본 60초) — 안 누르면 거절로 센다(호출자가 [SettingsRequestLimiter.end]).
     */
    suspend fun requestSettingsApproval(sheet: SettingsSheet): ApprovalResult {
        lastDenyReason = null; lastAllowScope = null
        if (isStopped()) { lastOutcome = ApprovalOutcome.STOPPED; return ApprovalResult.DENIED }
        synchronized(lock) {
            if (approvalPending) { lastOutcome = ApprovalOutcome.DENIED; return ApprovalResult.DENIED }
            approvalPending = true
        }
        var outcome = ApprovalOutcome.DENIED
        try {
            outcome = try { presenter.presentSettings(sheet, approvalTimeoutOverrideMs ?: knobs.approvalTimeoutMs) } catch (e: kotlin.coroutines.cancellation.CancellationException) { ApprovalOutcome.CANCELLED } catch (e: Exception) { ApprovalOutcome.DENIED }
            if (isStopped()) outcome = ApprovalOutcome.STOPPED
            recordDenyReason(outcome, individual = false)
            val picked = try { presenter.takeAllowScope() } catch (_: Exception) { null } // 꺼내면 비워진다 - 승인됐을 때만 쓴다
            lastAllowScope = if (outcome == ApprovalOutcome.APPROVED) picked else null
            return when (outcome) {
                ApprovalOutcome.APPROVED -> ApprovalResult.APPROVED
                ApprovalOutcome.TIMEOUT -> ApprovalResult.TIMEOUT
                else -> ApprovalResult.DENIED
            }
        } finally {
            lastOutcome = outcome
            synchronized(lock) { approvalPending = false }
        }
    }

    // ---------------- 상태 보고(phone_status용) ----------------
    /** PC에 알려도 되는 상태. 차단 앱이 보이면 hidden_screen과 그 앱의 이름(`blocked_apps`)만 - `foreground`와 `last_block`에는 이름이 없다. 차단 목록 자체는 절대 넣지 않는다. */
    fun statusJson(): JSONObject {
        val o = JSONObject()
        o.put("stopped", isStopped())
        o.put("paused", isPaused())
        pausedByName()?.let { o.put("paused_by", it); o.put("paused_left_s", pauseLeftSeconds()) }
        o.put("blocklist_confirmed", blockList.isReady)
        o.put("locked", isLocked())
        o.put("approval_pending", isApprovalPending)
        val a = assessScreen()
        when (a.verdict) {
            ScreenVerdict.Open -> {
                val fg = try { probe?.foregroundFresh() } catch (e: Exception) { null }
                o.put("hidden_screen", false); o.put("foreground", fg ?: JSONObject.NULL)
                // 0.2.5: Claude 앱만 앞에 있을 때 읽기·스크린샷의 claude_app_foreground 답과 같은 표시를 준다(앱 화면 내용은 여전히 읽지 않는다)
                if (io.github.yesman9692.errandy.safety.tools.screen.ClaudeApp.isClaude(PackageNames.normalize(fg))) o.put("claude_app_foreground", true)
            }
            ScreenVerdict.Hidden -> o.put("hidden_screen", true)
            else -> { o.put("hidden_screen", false); o.put("foreground", JSONObject.NULL) }
        }
        // 막혀 있으면 이유를 알려 준다(0.2.3). 창 모양·보호 창 이름은 block_window에만.
        a.reason?.let { o.put("block_reason", it) }
        if (a.apps.isNotEmpty()) o.put(io.github.yesman9692.errandy.contracts.BlockedInfo.APPS, org.json.JSONArray(namesForClaude(a.apps)))
        a.detail?.let { o.put("block_window", it) }
        livePlan()?.let { o.put("plan", it.remainingJson(clock())) }
        o.put("last_block", lastBlockJson() ?: JSONObject.NULL)
        val k = JSONObject()
        knobs.snapshot().forEach { (id, value) -> k.put(id, value) }
        o.put("knobs", k)
        return o
    }
}
