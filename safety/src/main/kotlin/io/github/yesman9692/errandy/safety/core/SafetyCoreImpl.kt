package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.BlockedInfo
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.ImageBlob
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.SafetyCore
import io.github.yesman9692.errandy.safety.policy.HandoffClose
import io.github.yesman9692.errandy.safety.policy.HandoffEvent
import io.github.yesman9692.errandy.safety.policy.HandoffState
import io.github.yesman9692.errandy.safety.policy.LevelStore
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.StatusRules
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.ErrorDetail
import io.github.yesman9692.errandy.safety.tools.HandoffTool
import io.github.yesman9692.errandy.safety.tools.ToolResult
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * 계약 [SafetyCore] 구현(설계서 3.2·3.5). 옛 폰비서의 `Dispatcher.handle`을 그대로 쓰고, 들어오는 길과 나가는 꼴만 바꾼다:
 *  - 창구 식별자 = 인증 층이 정한 주체의 연결 기기 ID(V-FR-014). 인자로 들어온 `ch`는 지운다(판정에 영향 없음).
 *  - 응답 프레임 → [CoreResult]: 스크린샷 `data_b64` → [ImageBlob], 직행 도구의 "코드: 설명" 한 문자열 → code/detail.
 *  - 모든 호출을 작업 기록(V-FR-040)에 남긴다: 공개 도구 이름·결과·나가는 동작 종류·금액만(보낸 글·받는 사람·화면 글 없음).
 * 예외를 던지지 않는다.
 *
 * @param statusExtras phone_status에 덧붙일 기기 값(개발자 옵션·화면 크기·앱 판·접근성/알림 접근 등 — 안드로이드 쪽이 채움). 화면 장면 판정 이유도 여기서.
 */
class SafetyCoreImpl(
    private val engine: PolicyEngine,
    private val dispatcher: Dispatcher,
    private val levels: LevelStore,
    private val activity: ActivityLog?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val statusExtras: (JSONObject) -> Unit = {},
    /** 튜토리얼의 ✓ 판정. 결과를 읽기만 한다. */
    private val tutorial: io.github.yesman9692.errandy.safety.tutorial.TutorialTracker? = null,
) : SafetyCore {

    init {
        // 작업 기록(V-FR-040): 넘겨주기 시작(사유 코드)과 끝(결과·걸린 초)만 한 줄씩. Claude가 쓴 말(ask)은 싣지 않는다(H-FR-027).
        engine.addHandoffListener { e ->
            val log = activity ?: return@addHandoffListener
            when (e) {
                is HandoffEvent.Started -> log.append(ActivityEntry(clock(), e.active.ownerName, "phone_handoff", "start:${e.active.reason}", null, null))
                is HandoffEvent.Ended -> log.append(ActivityEntry(clock(), e.ended.active.ownerName, "phone_handoff",
                    "end:${e.ended.close.name.lowercase()}:${e.ended.tookS}s" + handoffLogSuffix(e.ended), null, null))
            }
        }
    }

    override suspend fun call(call: CoreCall): CoreResult {
        tutorial?.commandStarting() // 돌아오는 작은 창이 떠 있으면 일을 시작하기 전에 뗀다
        return try { dispatch(call) } finally { tutorial?.commandFinished() }
    }

    private suspend fun dispatch(call: CoreCall): CoreResult {
        var out: Pair<String, MoneyValue?>? = null
        var noWindow: org.json.JSONArray? = null
        val handoffCall = call.command == InternalCommands.HANDOFF
        val res = try {
            val frame = run(call)
            if (frame == null) CoreResult.Err(ErrorCodes.UNKNOWN_COMMAND) else {
                noWindow = frame.optJSONArray(Dispatcher.NO_WINDOW_PLAN)
                if (frame.has(Dispatcher.OUT_KIND)) out = frame.optString(Dispatcher.OUT_KIND) to MoneyValue.parse(frame.optString(Dispatcher.OUT_AMOUNT), frame.optString(Dispatcher.OUT_CURRENCY))
                val r = toCoreResult(call.command, frame)
                // 넘겨주기: 실행 잠금은 이미 놓았다. 여기서(잠금 밖) 최대 wait_s초만 결과를 기다린다(H-FR-002·003).
                if (handoffCall && r is CoreResult.Ok && isWaiting(r)) awaitHandoff(call) else r
            }
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            // 설계서 7.4 취소 규칙: 창은 닫혔고 실행하지 않았다. 기록 = 취소(거절로 세지 않음). 넘겨주기 wait가 끊겨도 넘겨주기 상태는 그대로다(H-FR-011).
            if (!handoffCall) try { log(call, "cancelled", null) } catch (_: Throwable) {}
            throw c
        } catch (t: Throwable) { CoreResult.Err(ErrorCodes.INTERNAL_ERROR) }
        if (!handoffCall) try { log(call, outcomeOf(res), if (res is CoreResult.Ok) out else null) } catch (_: Throwable) {}
        try { noWindow?.let { logNoWindow(call, it) } } catch (_: Throwable) {}
        try { tutorial?.commandEnded(call.command, call.argsJson, (res as? CoreResult.Ok)?.takeIf { outcomeOf(it) == "ok" }?.json) } catch (_: Throwable) {}
        return res
    }

    private fun isWaiting(r: CoreResult.Ok): Boolean = try { JSONObject(r.json).optString("handoff") == "waiting" } catch (_: Exception) { false }

    /** 넘겨주기 [start]·[wait]가 최대 wait_s(기본 25, 상한 30)초까지 끝남 신호를 기다린 뒤 지금 상태를 낸다. 기다리는 동안 어떤 잠금도 쥐지 않는다. */
    private suspend fun awaitHandoff(call: CoreCall): CoreResult {
        val args = try { JSONObject(call.argsJson) } catch (_: Exception) { JSONObject() }
        val waitS = HandoffTool.waitSOf(args)?.takeIf { it > 0 } ?: io.github.yesman9692.errandy.contracts.HandoffActions.WAIT_S_DEFAULT
        val owner = call.principal.clientId.value
        val hs = engine.handoff
        val startedNs = System.nanoTime() // 기다림은 실제 시간으로 잰다(주입 시계는 시험에서 멈춰 있을 수 있다)
        hs.waiterEnter()
        try {
            while (true) {
                val sig = hs.changeSignal() // 상태를 보기 전에 잡는다 — 그 뒤의 변화를 놓치지 않는다
                val cur = hs.current() ?: break
                if (cur.owner != owner) break
                val remain = minOf(waitS * 1000L - (System.nanoTime() - startedNs) / 1_000_000L, hs.leftS(cur) * 1000L + 50L) // 15분 시간 초과도 제때 알아챈다
                if (remain <= 0) { hs.expireIfDue(); break }
                withTimeoutOrNull(remain) { sig.await() }
            }
        } finally { hs.waiterLeave() }
        // 기다리는 중 정지 단추가 눌렸다: 넘겨주기는 결과 없이 지워졌으니 none이 아니라 stopped_by_user를 알린다(H-FR-020)
        if (engine.isStopped()) return CoreResult.Err(ErrorCodes.STOPPED_BY_USER)
        return toCore(HandoffTool.render(engine, owner))
    }

    private fun toCore(r: ToolResult): CoreResult =
        if (r.ok) CoreResult.Ok((r.data ?: JSONObject()).toString())
        else CoreResult.Err(r.error ?: ErrorCodes.INTERNAL_ERROR, ErrorDetail.clean(r.data?.optString("message")))

    private suspend fun run(call: CoreCall): JSONObject? {
        if (call.command !in InternalCommands.ALL) return null
        val args = try { if (call.argsJson.isBlank()) JSONObject() else JSONObject(call.argsJson) } catch (e: Exception) {
            return JSONObject().put("ok", false).put("error", ErrorCodes.BAD_ARGS).put("detail", "Arguments must be a JSON object")
        }
        args.remove("ch") // 창구 식별자는 주체에서만(V-FR-014)
        val cmd = JSONObject().put("id", 1).put("cmd", call.command).put("args", args)
            .put("ch", call.principal.clientId.value).put("client", call.principal.displayName)
        return dispatcher.handle(cmd)
    }

    override fun status(principal: Principal): String {
        tutorial?.commandStarting()
        return try { statusNow(principal) } finally { tutorial?.commandFinished() }
    }

    private fun statusNow(principal: Principal): String = try {
        val s = engine.statusJson()
        s.put("mode", if (engine.knobs.readOnly) "read_only" else "full")
        s.put("level", io.github.yesman9692.errandy.contracts.SafetyLevels.nameOf(levels.current()))
        s.put("customized", JSONArray(levels.customized().toList()))
        try { statusExtras(s) } catch (_: Exception) {}
        try { s.put("last_out", engine.lastOutJson(principal.clientId.value) ?: JSONObject.NULL) } catch (_: Exception) {}
        // 넘겨주기 상태(소비하지 않는다): 진행 중이면 누구에게나 waiting, 끝난 결과는 소유 기기에게만, 아무것도 없으면 none
        try { s.put("handoff", handoffStatus(principal.clientId.value)) } catch (_: Exception) {}
        StatusRules.enforceConsistency(s)
        s.toString().also { try { tutorial?.statusAnswered() } catch (_: Throwable) {} }
    } catch (t: Throwable) {
        // 상태는 어떤 경우에도 답한다(닫힌 쪽 값으로)
        JSONObject().put("stopped", true).put("error", ErrorCodes.INTERNAL_ERROR).toString()
    }

    /** 작업 기록(A6-FR-015·046): 묻기는 "답: yes·no·choice:n·self"(글 없음), 저절로 이어감은 by=auto. 선택지·질문 글은 싣지 않는다. */
    private fun handoffLogSuffix(e: HandoffState.Ended): String =
        (if (e.active.reason == io.github.yesman9692.errandy.contracts.HandoffReasons.CONFIRM) ":confirm" else "") +
            (e.answer?.let { a -> ":answer=" + a + if (e.index >= 0) ":${e.index + 1}" else "" } ?: "") + (if (e.by == "auto") ":auto" else "")

    private fun handoffStatus(owner: String): JSONObject = when (val v = engine.handoff.view(owner)) {
        is HandoffState.View.Waiting -> JSONObject().put("state", "waiting").put("left_s", v.leftS)
        is HandoffState.View.Result -> JSONObject().put("state", when (v.finished.close) {
            HandoffClose.DONE -> "done"; HandoffClose.CANCELLED -> "cancelled"; else -> "timeout" })
            .also { o -> if (v.finished.close == HandoffClose.DONE) { v.finished.answer?.let { o.put("answer", it) }; if (v.finished.index >= 0) o.put("index", v.finished.index) } }
        HandoffState.View.None -> JSONObject().put("state", "none")
    }

    override fun operatingMode(): OperatingMode = if (engine.knobs.readOnly) OperatingMode.READ_ONLY else OperatingMode.FULL

    override fun onClientRevoked(clientId: ClientId) { tutorial?.seen(); engine.onClientRevoked(clientId.value) }

    override fun onServerStopped() { tutorial?.seen(); engine.onServerStopped() }


    /** 13.3: 지문 없이 시작한 계획은 종류·횟수·금액마다 한 줄씩 남긴다. */
    private fun logNoWindow(call: CoreCall, lines: org.json.JSONArray) {
        val log = activity ?: return
        for (i in 0 until lines.length()) {
            val o = lines.getJSONObject(i)
            log.append(ActivityEntry(
                atMs = clock(), clientName = call.principal.displayName, action = "phone_plan",
                outcome = "nobio:" + o.getInt("count"), outKind = o.getString("kind"), money = MoneyValue.parse(o.optString("amount"), o.optString("currency")),
            ))
        }
    }

    private fun log(call: CoreCall, outcome: String, out: Pair<String, MoneyValue?>?) {
        val log = activity ?: return
        val args = try { JSONObject(call.argsJson) } catch (_: Exception) { JSONObject() }
        log.append(ActivityEntry(
            atMs = clock(), clientName = call.principal.displayName,
            action = PublicTools.of(call.command, args),
            outcome = outcome, outKind = out?.first, money = out?.second,
        ))
    }


    companion object {
        private fun isMarkerOnly(r: CoreResult.Ok): Boolean = try {
            val o = JSONObject(r.json); o.optBoolean("plan_rejected") || o.optBoolean("ambiguous") || o.optBoolean("ambiguous_selector") || o.optBoolean(ErrorCodes.HIDDEN_SCREEN)
        } catch (_: Exception) { false }
        /** 작업 기록의 결과 글자. 설정에서 꺼 둔 일로 멈춘 것은 따로 보인다(기획 7.7). */
        internal fun outcomeOf(res: CoreResult): String = when (res) { is CoreResult.Ok -> if (isMarkerOnly(res)) "ok_marker" else "ok"; is CoreResult.Err -> if (res.code == ErrorCodes.DENIED_BY_POLICY && res.detail == DenyCauses.detail(DenyCauses.TURNED_OFF)) DenyCauses.TURNED_OFF else res.code }
        private fun names(a: org.json.JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
        /** 옛 응답 프레임 → 계약 결과. 순수 함수(시험 대상). */
        fun toCoreResult(command: String, frame: JSONObject): CoreResult {
            if (frame.optBoolean("ok")) {
                val r = frame.optJSONObject("result") ?: JSONObject()
                if (command == InternalCommands.SCREENSHOT && r.has("data_b64")) {
                    val bytes = try { Base64.getDecoder().decode(r.optString("data_b64")) } catch (e: Exception) { return CoreResult.Err(ErrorCodes.SCREENSHOT_FAILED) }
                    r.remove("data_b64")
                    return CoreResult.Ok(r.toString(), ImageBlob(bytes, r.optInt("width"), r.optInt("height")))
                }
                return CoreResult.Ok(r.toString())
            }
            val raw = frame.optString("error").ifEmpty { ErrorCodes.INTERNAL_ERROR }
            var code = raw
            var detail: String? = if (frame.has("detail")) frame.optString("detail") else null
            // 옛 직행 도구는 "코드: 설명" 한 문자열로 보냈다 — 앞의 코드가 알려진 코드일 때만 나눈다
            val i = raw.indexOf(':')
            if (i > 0) {
                val head = raw.substring(0, i).trim()
                if (head in ErrorCodes.ALL) { code = head; if (detail == null) detail = raw.substring(i + 1).trim() }
            }
            if (code !in ErrorCodes.ALL) { code = ErrorCodes.INTERNAL_ERROR; detail = null } // 알 수 없는 코드는 내보내지 않는다
            return CoreResult.Err(code, ErrorDetail.clean(detail), names(frame.optJSONArray(BlockedInfo.APPS)), frame.optString(BlockedInfo.PRESS).takeIf { it in BlockedInfo.PRESS_VALUES })
        }
    }
}

/** 내부 명령 → 공개 도구 이름(설계서 4.2의 역대응 — 작업 기록 V-FR-040용). */
object PublicTools {
    fun of(command: String, args: JSONObject = JSONObject()): String = when (command) {
        InternalCommands.READ_SCREEN, InternalCommands.SCREENSHOT, InternalCommands.WAIT -> "phone_screen"
        InternalCommands.TAP, InternalCommands.LONG_PRESS -> "phone_tap"
        InternalCommands.GESTURE -> if (args.optString("kind") == "swipe") "phone_swipe" else "phone_tap"
        InternalCommands.TYPE -> "phone_type"
        InternalCommands.SCROLL -> "phone_swipe"
        InternalCommands.GLOBAL, InternalCommands.OPEN_APP, InternalCommands.CAPTURE -> "phone_navigate"
        InternalCommands.NOTIFICATIONS, InternalCommands.ACTIVE_NOTIFICATIONS -> "phone_notifications"
        InternalCommands.REPLY_NOTIFICATION -> "phone_reply"
        InternalCommands.PLAN -> "phone_plan"
        InternalCommands.FINISH -> "phone_finish"
        InternalCommands.ALARM_SET, InternalCommands.ALARM_DISMISS, InternalCommands.TIMER_SET -> "phone_alarm"
        InternalCommands.CALENDAR_LIST, InternalCommands.CALENDAR_ADD -> "phone_calendar"
        InternalCommands.CONTACTS_SEARCH -> "phone_contacts"
        InternalCommands.MEDIA, InternalCommands.VOLUME, InternalCommands.FLASHLIGHT, InternalCommands.DND -> "phone_device"
        InternalCommands.INTENT, InternalCommands.INTENT_LIST -> "phone_intent"
        InternalCommands.SETTINGS_GET, InternalCommands.SETTINGS_REQUEST -> "phone_settings"
        InternalCommands.HANDOFF -> "phone_handoff"
        else -> "unknown"
    }
}
