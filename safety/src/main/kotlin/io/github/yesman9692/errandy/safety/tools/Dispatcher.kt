package io.github.yesman9692.errandy.safety.tools

import io.github.yesman9692.errandy.contracts.BlockedInfo
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.Preflight
import io.github.yesman9692.errandy.safety.policy.ToolNames
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * 명령 분배기: 받은 명령 → 도구 조회 → 전역 관문(preflight) → 실행 → 결과 프레임.
 *
 * 역할 분담(중요): 동작별 위험 판정과 승인은 도구가 policy.check()/requestApproval()로 직접 한다.
 * Dispatcher는 도구 대신 승인 창을 띄우지 않는다. 여기서는 전역 검사만 한다:
 * 차단 목록 미확인 · 긴급 정지 · 승인 중 거부 · 잠금 · 차단/보호 화면 · 한 번에 한 명령.
 *
 * 이 파일은 코루틴 라이브러리 없이 표준 라이브러리만 쓴다. 호출은 메인 스레드가 아닌 [executor]에서 한다.
 */
class Dispatcher(
    private val engine: PolicyEngine,
    private val lookup: (String) -> PhoneTool? = { name ->
        val c = ToolNames.canonical(name)
        ToolRegistry.get(name) ?: ToolRegistry.get("phone_$c") ?: ToolRegistry.get(c)
    },
    /** 감사 한 줄(명령 종류·결과 코드만; 화면·알림 내용은 절대 넣지 않는다 — K16). */
    private val audit: (String) -> Unit = {},
    /** 알려진 명령이 들어올 때마다(거부되는 것 포함) 부른다. "작업 중" 조용한 시간(K21 복귀 타이머)을 다시 세는 데 쓴다(0.2.5 F). */
    private val onActivity: () -> Unit = {},
    /**
     * 명령이 오류로 끝났을 때(사전 거절 포함 - 읽기 전용·속도 제한·정책 거부·승인 거절 등) 그 코드를 알린다. 작은 창의 "막힘" 표정이 쓴다(실기 피드백 9번).
     * 코드만 넘긴다(화면·알림 글 없음). 승인 창이 떠 있는 동안 들어온 명령([ErrorCodes.APPROVAL_PENDING])과 동시 실행 거절([ErrorCodes.BUSY])은 알리지 않는다.
     */
    private val onBlocked: (String) -> Unit = {},
    /** 알림창 기다림(alpha.5 10번)의 바깥 세계. 없으면(기본·시험) 기다리지 않고 지금처럼 바로 거부한다. */
    private val shade: ShadeEnv? = null,
    /** 읽기가 줄에서 기다린 시간을 재는 시계(ms). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val slot = Any()
    /** 실행 자리: [IDLE]·[READING](읽기만 하는 명령)·[OPERATING](그 밖). 한 번에 하나만 돈다. [slot]을 잡고 읽고 쓴다. */
    private var running = IDLE
    /** 차례를 기다리는 읽기(온 순서). [slot]을 잡고 읽고 쓴다. */
    private val waiting = ArrayDeque<Any>()

    companion object {
        private const val IDLE = 0
        private const val READING = 1
        private const val OPERATING = 2
        /** 읽기끼리 겹쳤을 때 앞의 것을 기다리는 한도. 글 기다리기의 최대(30초)보다 길고 표 번호를 주는 40초보다 짧다. 앱을 허용할지 여쭤보는 동안은 세지 않는다. */
        const val READ_WAIT_MS = 35_000L
        /** 함께 기다리는 읽기의 최대 수. 넘으면 busy. */
        const val MAX_WAITING_READS = 3
        private const val READ_POLL_MS = 30L
        /** 막힌 앱이 화면을 막아서 거부한 까닭들. */
        private val APP_CAUSES = setOf(DenyCauses.BLOCKED_APP, DenyCauses.APP_REFUSED, DenyCauses.APP_NO_ANSWER)
        /** 막힌 앱이 사라지거나 허용된 뒤, 하지 않은 누르기에 붙는 고정 글. */
        const val HERE_STALE = "The app that covered the screen is allowed or gone now. The press was not made. Read the screen again."
        /** 응답 프레임의 작업 기록용 칸(결과 밖). */
        const val OUT_KIND = "_out_kind"
        const val OUT_AMOUNT = "_out_amount"
        const val OUT_CURRENCY = "_out_currency"
        /** 창 없이 시작한 계획의 종류·횟수·금액(작업 기록용, 결과 밖). */
        const val NO_WINDOW_PLAN = "_no_window_plan"
        /** 지문을 받고 누른 결과의 고정 글(SA-FR-155 ㉯). */
        const val MONEY_NOTE = "The approved button was tapped. This may not be the last step. Read the screen to check. If a confirmation, password or next step is showing, it isn't done: continue. Signs that it is done: a receipt or an order number. A step label such as 'Complete' alone is not enough. If it is done, you don't need to tap OK/Confirm there; if you do, answer does=none for that tap and it won't ask for a fingerprint. Go back or home with phone_navigate, or open the next app if work remains; otherwise wrap up. If you can't tell whether it is done, don't tap the pay or send button again: read the screen again or ask the user."
        /** PC가 실어 보내도 무시하는 인자. "안전함" 표시 같은 것으로 판정을 바꿀 수 없다(AC-207). */
        val STRIPPED_ARGS = setOf("risk", "safe", "is_safe", "trusted", "approved", "approve", "skip_approval", "no_approval",
            "bypass", "auto_approve", "policy", "danger", "dangerous", "confirmed")
    }

    /** 이 이름의 명령을 Dispatcher가 처리하나(M1의 ping·status 분기에서 먼저 확인하는 용도). */
    fun knows(name: String): Boolean = lookup(name) != null

    /** 메인 스레드 밖에서 실행하고 끝나면 onDone으로 응답 객체를 준다. SessionHandler는 이것을 호출하고 곧바로 돌아오면 된다. */
    fun handleAsync(cmd: JSONObject, executor: Executor, onDone: (JSONObject) -> Unit) {
        executor.execute {
            val completion = Continuation<JSONObject>(EmptyCoroutineContext) { r ->
                onDone(r.getOrElse { resp(cmd.optInt("id", -1), ToolResult(false, error = ErrorCodes.INTERNAL_ERROR)) })
            }
            val block: suspend () -> JSONObject = { handle(cmd) }
            block.startCoroutine(completion)
        }
    }

    /** 응답 프레임 {"type":"resp","id","ok","result"|"error"}를 돌려준다. 절대 예외를 던지지 않는다. */
    suspend fun handle(cmd: JSONObject): JSONObject {
        val id = cmd.optInt("id", -1)
        val name = cmd.optString("cmd")
        val tool = lookup(name) ?: return resp(id, ToolResult(false, error = ErrorCodes.UNKNOWN_COMMAND))
        val args = sanitize(cmd.optJSONObject("args"))
        val canon = ToolNames.canonical(tool.name)
        val finish = canon == ToolNames.FINISH
        val channel = cmd.optString("ch").takeIf { it.length in 1..64 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } } ?: ""
        // 넘겨주기(docs/spec-handoff.md): wait 되풀이와 사람 차례 중 거부되는 호출은 "마지막 명령"이 아니다 — 작은 창 닫힘·감시·작업 승인 5분 시계를 건드리지 않는다(H-FR-009).
        // (진행 중인지 보는 것이 시간 초과를 끝내기도 한다.) phone_finish는 늘 센다.
        val quiet = !finish && ((canon == ToolNames.HANDOFF && args.optString("action", "start") == "wait") || engine.handoff.isActive)
        if (!quiet) try { onActivity() } catch (_: Throwable) {}
        // 작업 승인(5.17): 명령이 올 때마다 5분 무명령 시계를 다시 세고, phone_finish는 어느 창구가 불렀든 작업 승인을 끝낸다. 창구 식별자는 명령 최상위 값(도구 인자 밖).
        if (finish || !quiet) engine.onCommandArrived(finish, channel)
        val clientName = cmd.optString("client").takeIf { it.isNotBlank() }?.take(80)

        // 승인 창이 떠 있는 동안 들어온 명령은 기다리지 않고 즉시 거부(큐에 쌓였다가 승인 직후 실행되는 우회를 막는다).
        // 막힌 앱을 허용할지 여쭤보는 창만 다르다: 화면을 보기만 하는 명령은 창이 닫힐 때까지 기다렸다가 관문부터 지난다. 누르기·입력은 그 창에서도 바로 거부한다.
        if (engine.isApprovalPending && !(engine.isAppAskPending && canon in ToolNames.ASK_WAITING_READS)) return resp(id, ToolResult(false, error = ErrorCodes.APPROVAL_PENDING))
        val lastAsk = engine.hereLast
        acquire(canon)?.let { return resp(id, ToolResult(false, error = it)) }
        // 기다리는 사이 닫힌 여쭤보는 창의 답. 답 없이 닫혔으면 이 명령으로 곧바로 또 여쭤보지 않는다
        val ended = engine.hereLast?.takeIf { it !== lastAsk }
        val mayAsk = ended?.result != PolicyEngine.HereResult.NO_ANSWER
        var sentOk = false
        var endError: String? = null
        try {
            engine.resetCommandState()
            engine.beginCommand(channel, clientName)
            // 창을 기다리던 읽기는 거절·시간 초과를 바로 받는다. 창이 닫히는 동안의 화면(보호 화면·모르는 창)으로 관문을 다시 돌지 않는다
            ended?.takeIf { canon in ToolNames.SCREEN_READ && (it.result == PolicyEngine.HereResult.REFUSED || it.result == PolicyEngine.HereResult.NO_ANSWER) && !engine.isStopped() && !engine.isPaused() }
                ?.let { a -> refuse(id, tool, Preflight.HiddenRead(a.cause ?: DenyCauses.BLOCKED_APP, a.apps))?.let { return it } }
            gate(id, tool, args, mayAsk)?.let { return it }
            engine.shadeArmed = shade != null // 10번: 알림창 기다림은 이번 명령의 첫 실행에서만(다시 실행은 끈다). 명령 상태라 다른 명령·연결에 새지 않는다(리뷰 M-3)
            var result = runTool(tool, args)
            if (!result.ok && result.error == ShadeWait.SIGNAL_CODE) {
                // 10번: 알림창 때문에만 막혔고 동작은 보내지 않았다. 기다렸다가 **같은 명령을 preflight부터** 다시 한 번(관문 전부 새 장면으로). 두 번째는 기다리지 않는다.
                engine.shadeArmed = false
                val key = engine.shadeKey // 기다리기 전 장면 열쇠(리뷰 H-1). 없으면 같은 화면인지 알 수 없다 = 닫힌 쪽
                val outcome: ShadeWaiter.Outcome = when {
                    shade == null -> ShadeWaiter.Outcome.StillBlocked
                    key == null -> ShadeWaiter.Outcome.SceneChanged
                    else -> ShadeWaiter(shade).run(key)
                }
                if (outcome is ShadeWaiter.Outcome.Interrupted) {
                    // 기다리는 중 정지·일시정지: 다시 실행하지 않고 관문이 그 거부(stopped_by_user·paused_by_user)를 그대로 낸다
                    gate(id, tool, args)?.let { return it }
                    return resp(id, ToolResult(false, error = if (outcome.kind == ShadeWaiter.Interrupt.PAUSED) ErrorCodes.PAUSED_BY_USER else ErrorCodes.STOPPED_BY_USER))
                }
                engine.returnUnpressed() // 알림창 때문에 보내지 않은 첫 실행에서 센 것
                engine.resetCommandState()
                gate(id, tool, args)?.let { return it } // 차단 앱이 앞에 와 있으면 지금처럼 그 거부가 먼저다
                // 다시 실행 직전에도 같은 화면인지 본다. 다르면(다른 앱·홈·창 변화) 도구를 다시 실행하지 않고 stale_screen으로 끝낸다
                if (shade != null && (outcome is ShadeWaiter.Outcome.SceneChanged || key == null || !key.matchesShape(shade.sceneKey()))) {
                    result = ToolResult(false, JSONObject().put("message", ShadeWait.STALE_DETAIL), ErrorCodes.STALE_SCREEN)
                } else {
                    engine.shadeResume = key // 다시 실행한 관문이 지문까지(좌표 명령) 지금 장면과 비교한다
                    result = runTool(tool, args)
                }
            }
            if (mayAsk && blockedByApp(canon, result)) {
                // 도는 중에 막힌 앱을 만났다(화면 관문·기다리기). 여쭤보고, 허용하면 화면을 보는 명령만 관문부터 한 번 더 지난다. 누르기는 하지 않고 새로 읽게 한다
                engine.shadeArmed = false
                val answer = engine.askHereFull()
                val cause = answer.cause
                if (engine.isStopped()) result = ToolResult(false, error = ErrorCodes.STOPPED_BY_USER)
                else if (cause != null) {
                    // 이름은 새 까닭을 정할 때 본 앱의 것. 못 모았으면 처음 거부의 것을 그대로 둔다. press는 처음 거부가 적은 값(도는 중의 입력에는 없다)
                    val names = names(answer.apps) ?: result.data?.optJSONArray(BlockedInfo.APPS)
                    result = if (canon in ToolNames.SCREEN_READ) hiddenResult(cause, names)
                        else ToolResult(false, JSONObject().put("message", DenyCauses.detail(cause)).putOpt(BlockedInfo.APPS, names).putOpt(BlockedInfo.PRESS, result.data?.opt(BlockedInfo.PRESS)), ErrorCodes.DENIED_BY_POLICY)
                }
                else if (canon !in ToolNames.SCREEN_READ) result = ToolResult(false, JSONObject().put("message", HERE_STALE), ErrorCodes.STALE_SCREEN)
                else {
                    engine.resetCommandState()
                    gate(id, tool, args)?.let { return it }
                    result = runTool(tool, args)
                }
            }
            // 누르기가 실패했거나 결과를 모르면 그 지문의 통과는 남기지 않는다(SA-FR-127)
            if (result.ok && result.data?.optBoolean("done", true) != false) {
                // SA-FR-155 ㉯: 지문을 받고 실제로 누르거나 입력 완료를 한 결과에만 싣는다
                if (engine.moneyApproved && result.data?.optBoolean("submitted", true) != false) result = ToolResult(true, (result.data ?: JSONObject()).put("money_note", MONEY_NOTE))
            }
            engine.shadeArmed = false
            engine.shadeResume = null
            // 설계서 7.4 취소 규칙: 요청이 취소돼 승인 창이 닫혔으면 실행하지 않았다 — 결과 대신 취소를 올려 보낸다(거절로 세지 않음)
            if (engine.lastOutcome == ApprovalOutcome.CANCELLED && !engine.closedByApp) { audit("${tool.name} -> cancelled"); throw kotlin.coroutines.cancellation.CancellationException("cancelled") }
            result = normalize(result)
            endError = result.error
            sentOk = result.ok && result.data?.optBoolean("done", true) != false
            // 11번: 가려진 읽기 결과도 마지막 거부(last_block)에 남긴다(작은 창 막힘 표시는 지금처럼 따로)
            if (result.ok && result.data?.optBoolean(ErrorCodes.HIDDEN_SCREEN, false) == true) engine.noteBlock(ErrorCodes.HIDDEN_SCREEN, result.data?.optString("reason"))
            engine.lastPlanUse?.let { use -> if (result.ok) result = ToolResult(true, (result.data ?: JSONObject()).put("plan_used", use)) } // 작업 승인으로 나간 동작(종류·금액 수준만 - AC-262)
            // 실기 보완 2: 이 동작을 어떻게 승인했는지 낱말만 알린다(individual·plan). 이미 같은 이름의 키가 있는 결과(설정 변경 등)는 건드리지 않는다
            engine.lastApproval?.let { how -> if (result.ok && result.data?.has("approval") != true) result = ToolResult(true, (result.data ?: JSONObject()).put("approval", how)) }
            // 넘겨주기: 아무도 기다리지 않을 때 끝난 [다 했어요]는 소유 기기의 다음 정상 결과에 한 번 실린다(H-FR-010). 이 값이 승인을 뜻하지는 않는다(H-AC-013).
            if (result.ok && canon != ToolNames.HANDOFF) engine.handoff.takeDone(channel)?.let { f ->
                result = ToolResult(true, (result.data ?: JSONObject()).put("handoff_result", "done")
                    .also { o -> if (f.by == "auto") o.put("handoff_by", "auto"); f.answer?.let { o.put("handoff_answer", it) }; if (f.index >= 0) o.put("handoff_index", f.index)
                        if (f.id == engine.handoffNoteId) o.put("handoff_note", io.github.yesman9692.errandy.safety.tools.HandoffTool.NOTE) })
            }
            engine.escapeNote?.let { audit("ESCAPE ${tool.name} from=$it -> ${if (result.ok) "ok" else result.error}") } // 막힌 화면에서 홈·앱 열기가 통과한 기록(0.2.5)
            if (result.ok && engine.hasUnresolvedApproval()) audit("WARN approval_bypass_suspected ${tool.name}")
            audit("${tool.name} -> ${if (result.ok) "ok" else result.error}")
            if (!result.ok && (result.error ?: "") !in ErrorCodes.HANDOFF_CODES && canon != ToolNames.HANDOFF) {
                val code = result.error ?: ErrorCodes.INTERNAL_ERROR
                // 11번: 거부할 때 정한 이유를 그대로 싣는다(화면을 다시 판정하지 않는다). 화면 도구의 고정 문장 detail이 정확히 reason=<닫힌 값>일 때만
                engine.noteBlock(code, if (code == ErrorCodes.DENIED_BY_POLICY && (tool is io.github.yesman9692.errandy.safety.tools.screen.ScreenTool || tool is FixedErrorDetail)) DenyCauses.parse(result.data?.optString("message")) else null)
                try { onBlocked(code) } catch (_: Throwable) {}
            }
            // 0.2.21: 오류 설명(detail)은 화면 도구가 만든 고정 문장만 싣는다(직행 도구의 메시지는 보내지 않는다)
            val fixedDetail = tool is io.github.yesman9692.errandy.safety.tools.screen.ScreenTool || tool is FixedErrorDetail
            // 거절 이유 칩(V-FR-043): 사람이 거절(시간 초과·정지·정책 차단 아님)하며 고른 닫힌 목록의 코드만 detail로 — 앱·화면 글은 들어갈 길이 없다
            val denyDetail = if (!result.ok && result.error == ErrorCodes.APPROVAL_DENIED && engine.lastOutcome == ApprovalOutcome.DENIED) io.github.yesman9692.errandy.contracts.DenyReasons.detail(engine.lastDenyReason) else null
            val frame = resp(id, result, denyDetail ?: if (fixedDetail && !result.ok) result.data?.optString("message") else null)
            // 작업 기록(V-FR-040)용 나가는 동작 종류·금액 — 실행 잠금 안에서 읽어 응답과 함께 넘긴다(검수 L-3). 결과(result) 밖이라 Claude에게 가지 않는다
            if (result.ok) engine.lastNoWindowPlan?.let { frame.put(NO_WINDOW_PLAN, noWindowLines(it)) }
            if (result.ok) engine.lastOutbound?.let { (k, m) -> frame.put(OUT_KIND, k.name.lowercase()); m?.let { frame.put(OUT_AMOUNT, it.amount.toPlainString()).put(OUT_CURRENCY, it.currency) } }
            return frame
        } finally {
            engine.shadeArmed = false // 어떤 길로 끝나도 알림창 기다림 켜짐을 남기지 않는다
            engine.shadeResume = null
            engine.commandEnded(failed = !sentOk)
            io.github.yesman9692.errandy.safety.tools.screen.SeenShot.afterCommand(canon, endError) // 27절 B: 조작이 있었으면 본 사진은 옛것
            synchronized(slot) { running = IDLE }
        }
    }

    /**
     * 실행 자리를 잡는다(null = 잡았다). 읽기 전용 명령이 다른 읽기와 겹치면 거절하지 않고 **온 순서대로** 기다린다(한 번에 하나는 그대로).
     * 누르기·밀기·입력처럼 화면을 바꾸는 것은 기다리지도, 기다려 주지도 않는다(busy). 기다리는 읽기가 있으면 새치기도 하지 않는다.
     * 예외 하나: 도는 누르기가 막힌 앱을 허용할지 여쭤보는 중이면 화면을 보는 명령은 그 누르기가 끝나기를 기다린다.
     */
    private suspend fun acquire(canon: String): String? {
        val read = canon in ToolNames.QUEUED_READS
        val me = Any()
        synchronized(slot) {
            val asking = engine.isAppAskPending
            if (running == IDLE && waiting.isEmpty() && !engine.isApprovalPending) { running = if (read) READING else OPERATING; return null }
            if (!read) return if (engine.isApprovalPending) ErrorCodes.APPROVAL_PENDING else ErrorCodes.BUSY
            if (running == OPERATING && !asking) return ErrorCodes.BUSY
            if (waiting.size >= MAX_WAITING_READS) return ErrorCodes.BUSY
            waiting.addLast(me)
        }
        try {
            var waited = 0L
            var last = clock()
            while (true) {
                if (engine.isStopped()) return ErrorCodes.STOPPED_BY_USER
                val asking = engine.isAppAskPending
                if (engine.isApprovalPending && !asking) return ErrorCodes.APPROVAL_PENDING
                if (!asking) synchronized(slot) {
                    if (running == IDLE && waiting.first() === me && !engine.isApprovalPending) { waiting.removeFirst(); running = READING; return null }
                }
                val now = clock()
                if (!asking) waited += now - last
                last = now
                if (waited >= READ_WAIT_MS) return ErrorCodes.BUSY
                delay(READ_POLL_MS) // 서버 스레드를 잡고 자지 않는다
            }
        } finally {
            synchronized(slot) { waiting.remove(me) } // 취소돼도 뒤의 읽기를 막지 않는다
        }
    }

    /**
     * 막힌 앱이 화면에 있어서 끝난 결과인가. 앞의 누르기가 나간 뒤의 거부는 다른 까닭으로 온다.
     * 가려진 결과는 화면을 보기만 하는 명령일 때만 센다 - 다른 도구를 다시 실행하면 같은 동작이 두 번 나갈 수 있다.
     */
    private fun blockedByApp(canon: String, r: ToolResult): Boolean =
        if ((r.ok || r.error == ErrorCodes.HIDDEN_SCREEN) && canon !in ToolNames.SCREEN_READ) false
        else if (r.ok) r.data?.optBoolean(ErrorCodes.HIDDEN_SCREEN, false) == true && r.data.optString("reason") == DenyCauses.BLOCKED_APP
        else if (r.error == ErrorCodes.HIDDEN_SCREEN) (DenyCauses.parse(r.data?.optString("message")) ?: DenyCauses.BLOCKED_APP) == DenyCauses.BLOCKED_APP
        else r.error == ErrorCodes.DENIED_BY_POLICY && DenyCauses.parse(r.data?.optString("message")) == DenyCauses.BLOCKED_APP

    /** 막힌 앱의 이름 칸. 앱이 정한 외부 글이라 고정 글(`message`)에 섞지 않는다. 없으면 null. */
    private fun names(apps: List<String>): JSONArray? = if (apps.isEmpty()) null else JSONArray(engine.namesForClaude(apps))

    private fun hiddenResult(cause: String, names: JSONArray?): ToolResult =
        ToolResult(true, JSONObject().put(ErrorCodes.HIDDEN_SCREEN, true).put("reason", cause).putOpt(BlockedInfo.APPS, names))

    /**
     * 전역 관문(preflight): 거부면 응답 프레임, 통과면 null. 알림창 기다림 뒤의 다시 실행도 같은 길을 탄다.
     * [ask]면 막힌 앱 때문에 막혔을 때 그 자리에서 여쭤본다: 허용하면 화면을 보는 명령은 관문을 한 번 더 지나고, 누르기는 하지 않고 `stale_screen`이다.
     */
    private suspend fun gate(id: Int, tool: PhoneTool, args: JSONObject, ask: Boolean = false): JSONObject? {
        var first = engine.preflight(tool.name, tool.tier, args)
        // 22.1: 잠겼다는 거절이면 한 번 깨워 보고, 성공하면 관문을 처음부터 다시 지난다(정지·일시정지·넘겨주기·승인·보기만은 잠금보다 앞에서 거절된다)
        if (first is Preflight.Reject && first.code == ErrorCodes.LOCKED && engine.wake?.wakeToWork() == true) first = engine.preflight(tool.name, tool.tier, args)
        val read = ToolNames.canonical(tool.name) in ToolNames.SCREEN_READ
        val blocked = (first as? Preflight.HiddenRead)?.cause == DenyCauses.BLOCKED_APP || (first as? Preflight.Reject)?.let { it.code == ErrorCodes.DENIED_BY_POLICY && DenyCauses.parse(it.detail) == DenyCauses.BLOCKED_APP } == true
        // 자리를 잡은 뒤에 이벤트 감시가 창을 띄웠으면 화면을 보는 명령은 그 답을 함께 기다린다
        val joined = first is Preflight.Reject && first.code == ErrorCodes.APPROVAL_PENDING && engine.isAppAskPending && read
        val seen = (first as? Preflight.HiddenRead)?.apps ?: (first as? Preflight.Reject)?.apps.orEmpty()
        fun stop(cause: String, apps: List<String>) = if (read) Preflight.HiddenRead(cause, apps) else Preflight.Reject(ErrorCodes.DENIED_BY_POLICY, DenyCauses.detail(cause), apps)
        if (ask && (blocked || joined)) {
            val answer = engine.askHereFull()
            first = when {
                engine.isStopped() -> Preflight.Reject(ErrorCodes.STOPPED_BY_USER)
                answer.cause != null -> stop(answer.cause, answer.apps.ifEmpty { seen })
                read -> engine.preflight(tool.name, tool.tier, args)
                else -> Preflight.Reject(ErrorCodes.STALE_SCREEN, HERE_STALE)
            }
        } else if (blocked) {
            // 여쭤보지 않는 명령도 이미 받은 답이 있으면 그 까닭을 준다
            first = stop(engine.hereAsk.causeOf(seen), seen)
        }
        return refuse(id, tool, first)
    }

    /** 관문의 판정을 응답 프레임으로(통과면 null). 막힘 기록과 작은 창 표시도 여기서 남긴다. */
    private fun refuse(id: Int, tool: PhoneTool, pf: Preflight): JSONObject? {
        when (pf) {
            is Preflight.Reject -> {
                audit("${tool.name} -> ${pf.code}")
                if (pf.code !in ErrorCodes.HANDOFF_CODES) { engine.noteBlock(pf.code, DenyCauses.parse(pf.detail)); try { onBlocked(pf.code) } catch (_: Throwable) {} } // 넘겨주기 코드는 막힘(④) 표시를 만들지 않는다
                // 막힌 앱 때문에 멈춘 누르기·입력은 아무것도 하지 않았다고 알린다
                val press = if (DenyCauses.parse(pf.detail) in APP_CAUSES) PressNote.atGate(tool.name) else null
                return resp(id, ToolResult(false, JSONObject().putOpt(BlockedInfo.APPS, names(pf.apps)).putOpt(BlockedInfo.PRESS, press), pf.code), pf.detail)
            }
            is Preflight.HiddenRead -> {
                audit("${tool.name} -> hidden_screen")
                engine.noteBlock(ErrorCodes.HIDDEN_SCREEN, pf.cause); try { onBlocked(ErrorCodes.HIDDEN_SCREEN) } catch (_: Throwable) {} // 차단 앱 화면을 읽으려던 것도 작은 창에 알린다(막힘 안내, H-FR-024)
                return resp(id, hiddenResult(pf.cause, names(pf.apps)))
            }
            Preflight.Pass -> return null
        }
    }

    private suspend fun runTool(tool: PhoneTool, args: JSONObject): ToolResult = try {
        tool.run(args, engine)
    } catch (c: kotlin.coroutines.cancellation.CancellationException) {
        throw c
    } catch (t: Throwable) {
        ToolResult(false, error = ErrorCodes.INTERNAL_ERROR) // 예외 내용(화면 글 등)은 밖으로 보내지 않는다
    }

    private fun normalize(r: ToolResult): ToolResult {
        if (!r.ok && r.error == ErrorCodes.HIDDEN_SCREEN) {
            // 리뷰 L-2: 이유(reason)를 잃지 않는다. 도구가 data.message에 실은 고정 문장 reason=<닫힌 값>이 있으면 그것, 없으면 정책 관문(check)이 이 코드를 내는 유일한 갈래인 blocked_app
            val cause = DenyCauses.parse(r.data?.optString("message")) ?: DenyCauses.BLOCKED_APP
            return hiddenResult(cause, r.data?.optJSONArray(BlockedInfo.APPS))
        }
        if (!r.ok && engine.isStopped() && r.error != ErrorCodes.BLOCKLIST_UNCONFIRMED) return ToolResult(false, error = ErrorCodes.STOPPED_BY_USER)
        if (!r.ok && r.error == ErrorCodes.APPROVAL_DENIED) {
            return when (engine.lastOutcome) {
                ApprovalOutcome.TIMEOUT -> ToolResult(false, error = ErrorCodes.APPROVAL_TIMEOUT)
                ApprovalOutcome.STOPPED -> ToolResult(false, error = ErrorCodes.STOPPED_BY_USER)
                ApprovalOutcome.POLICY_BLOCKED -> ToolResult(false, error = ErrorCodes.DENIED_BY_POLICY)
                else -> r
            }
        }
        return r
    }

    private fun sanitize(a: JSONObject?): JSONObject {
        val out = JSONObject()
        if (a == null) return out
        val it = a.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k.trim().lowercase() in STRIPPED_ARGS) continue
            out.put(k, a.get(k))
        }
        return out
    }

    private fun resp(id: Int, r: ToolResult, detail: String? = null): JSONObject {
        val o = JSONObject().put("type", "resp").put("id", id).put("ok", r.ok)
        if (r.ok) o.put("result", r.data ?: JSONObject()) else {
            o.put("error", r.error ?: ErrorCodes.INTERNAL_ERROR)
            // 0.2.21: 폰이 만든 고정 문장의 짧은 설명(화면 글·앱 이름 없음)을 함께 보낸다. 없으면 필드를 두지 않는다.
            ErrorDetail.clean(detail)?.let { o.put("detail", it) }
            // 막힌 앱의 이름과 누르기가 나갔는지는 detail과 따로 된 칸으로 보낸다(이름은 외부 글)
            r.data?.optJSONArray(BlockedInfo.APPS)?.takeIf { it.length() > 0 }?.let { o.put(BlockedInfo.APPS, it) }
            r.data?.optString(BlockedInfo.PRESS)?.takeIf { it in BlockedInfo.PRESS_VALUES }?.let { o.put(BlockedInfo.PRESS, it) }
        }
        return o
    }
}

/** 막힌 앱 때문에 끝난 누르기가 실제로 나갔는지([BlockedInfo.PRESS]의 값, 모르거나 해당 없으면 null). 읽기·밀어 넘기기·홈·앱 열기에는 싣지 않는다. */
object PressNote {
    /** 관문에서 멈췄다: 도구를 실행하지 않았다. */
    fun atGate(tool: String): String? = ToolNames.canonical(tool).let { if (it in ToolNames.CLICK || it == ToolNames.TYPE) BlockedInfo.NOT_SENT else null }

    /** 도구가 도는 중에 거부됐다. [dispatched]: 화면에 무엇이든 보내기 시작했다. 입력은 글이 이미 들어갔을 수 있어 싣지 않는다. */
    fun refused(tool: String, dispatched: Boolean): String? = if (ToolNames.canonical(tool) in ToolNames.CLICK && !dispatched) BlockedInfo.NOT_SENT else null

    /** 끝난 직후 막힌 앱이 떴다. [pressed]: 누르기를 실제로 보냈다. 입력은 입력 완료까지 보낸 것만 누르기로 본다. */
    fun after(tool: String, dispatched: Boolean, pressed: Boolean, r: ToolResult): String? = when (ToolNames.canonical(tool)) {
        in ToolNames.CLICK -> if (pressed) BlockedInfo.SENT else refused(tool, dispatched)
        ToolNames.TYPE -> if (r.ok && r.data?.optBoolean("enter_sent", false) == true) BlockedInfo.SENT else null
        else -> null
    }
}

/** 오류 응답의 짧은 설명 다듬기(순수 함수): 제어문자 제거, 공백 정리, [MAX]자 이하(옛 160자 — 영어 안내문이 더 길어 300자로, mcp `Packer.MAX_DETAIL`과 같다). 빈 값이면 null. */
object ErrorDetail {
    const val MAX = 300
    fun clean(raw: String?): String? {
        val t = (raw ?: "").replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return null
        return if (t.length > MAX) t.substring(0, MAX) else t
    }
}

/** 창 없이 시작한 계획의 줄들: 종류·횟수·금액 한도만(받는 분·보낼 글은 싣지 않는다). */
internal fun noWindowLines(s: io.github.yesman9692.errandy.safety.policy.PlanSpec): org.json.JSONArray {
    val out = org.json.JSONArray()
    fun add(kind: String, count: Int, max: io.github.yesman9692.errandy.contracts.MoneyValue? = null) { out.put(org.json.JSONObject().put("kind", kind).put("count", count).apply { max?.let { put("amount", it.amount.toPlainString()).put("currency", it.currency) } }) }
    if (s.payPkg != null) add("pay", s.payCount, s.payMax)
    if (s.moneyPkg != null) add("money", s.moneyCount, s.moneyMax)
    if (s.installPkg != null) add("install", s.installCount)
    if (s.call.isNotEmpty()) add("call", s.call.sumOf { it.count })
    if (s.send.isNotEmpty()) add("send", s.send.sumOf { it.count })
    if (s.postPkg != null) add("post", s.postCount)
    if (s.deletePkg != null) add("delete", s.deleteCount)
    return out
}
