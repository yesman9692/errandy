package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.SafetyCore
import io.github.yesman9692.errandy.contracts.Scope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import kotlin.coroutines.cancellation.CancellationException

/**
 * :mcp의 손잡이(설계서 7.4.1 `McpOptions` — 조립 :app이 채운다). 시간 값은 시험에서 줄여 돌린다(130초 시험을 실제 시간으로 돌리지 않으려고).
 */
data class McpOptions(
    /** 접근 기록(V-FR-023): 시각·연결 기기 ID·공개 도구·결과 코드만. 본문·토큰·화면 글은 넣지 않는다. 받는 곳은 :app이 정한다. */
    val accessLog: (AccessEntry) -> Unit = {},
    /**
     * V-FR-023 ②: `Host`·`Origin` 거절(403, Host 머리말이 없으면 400)을 한 건씩 쓰지 않고 1분 묶음 한 줄로 — (분 시작 시각, 상태 코드, 경로, 건수).
     * 분이 바뀔 때 넘긴다. 경로는 `/mcp`·`/.well-known/<이름>`·`/oauth/<이름>`·`other`로 좁힌다([RejectCounter]). 401·429·OAuth 실패는 :auth 몫.
     */
    val rejectLog: (minuteStartMs: Long, status: Int, path: String, count: Int) -> Unit = { _, _, _, _ -> },
    /**
     * phone_status에 덧붙일 JSON 객체 글(공개 주소·통로 종류·ngrok 월 사용량 경고 — 설계서 4.2 1행·V-AC-075). :app이 통로 상태로 채운다.
     * 폰 밖 글은 넣지 않는다. 객체가 아니면 무시. `client`·`kind`·`scopes`·`mode`·`pending_tickets` 키는 덮어쓰지 못한다.
     */
    val statusExtra: () -> String? = { null },
    /** serverInfo.version. 비면 "0". */
    val serverVersion: String = "",
    /** 이 시간 안에 끝나면 JSON 한 번으로 답하고, 넘기면 SSE로 바꿔 이 간격마다 진행 알림(V-FR-020, 10초). */
    val progressIntervalMs: Long = 10_000,
    /** 진행 알림을 못 쓰는 클라이언트(progressToken 없음·SSE 못 받음)에게 표 번호를 주는 시각(V-FR-020 대비책, 40초). */
    val ticketAfterMs: Long = 40_000,
    /** phone_status(ticket)가 결과를 기다려 주는 최대 시간. */
    val ticketPollWaitMs: Long = 25_000,
    /** 표 번호 결과를 **호출이 끝난 뒤** 들고 있는 시간(10분). */
    val ticketTtlMs: Long = 10 * 60_000,
    /** 안전 코어가 이 시간 안에 답하지 않으면 internal_error로 끝낸다(코어는 개별 승인 K18 최대 5분 + 여유로 답한다). */
    val maxCallMs: Long = 360_000,
    /** 요청 본문 최대 크기. */
    val maxBodyBytes: Int = 512 * 1024,
)

/** 접근 기록 한 줄(V-FR-023). [outcome] = "ok" · 오류 코드 · "cancelled". */
data class AccessEntry(val atMs: Long, val clientId: String, val tool: String, val outcome: String)

/** JSON-RPC 오류(전송 층이 응답으로 바꾼다). */
internal class RpcError(val code: Int, override val message: String) : Exception(message)

/**
 * MCP 규약 처리(전송과 무관한 부분): initialize·tools/list·tools/call 준비·실행·취소·표 번호.
 * 프로토콜 판 협상은 [Protocol].
 *
 * 취소 규칙(설계서 7.4 SafetyCore.call 주석, 2026-12-17): 클라이언트의 `notifications/cancelled`나 요청 흐름 끊김으로 실행 코루틴을 취소하면
 * 안전 코어가 대기 중인 승인·계획서 창을 닫고 실행하지 않는다. 표 번호로 넘어간 호출은 끊김으로 취소하지 않고, 같은 주체의
 * `notifications/cancelled`(그 요청 id)로만 취소한다.
 */
internal class McpEngine(
    private val core: SafetyCore,
    private val clock: Clock,
    val options: McpOptions,
    private val scope: CoroutineScope,
    /** 실행 중 표는 서버가 갖는다 — 서버를 다시 띄워도(설치마다 새 엔진) 연결 끊기가 모든 호출에 닿게. */
    val inflight: Inflight = Inflight(clock),
    private val packer: Packer = Packer(),
) {
    val tickets = TicketStore(clock, options.ticketTtlMs)
    private val toolDefs: List<ToolDef> = Tools.ALL
    private val toolsByName: Map<String, ToolDef> = toolDefs.associateBy { it.name }
    private val rules = WorkRulesGate()

    /** `initialize`가 왔다: 이 연결 기기의 규칙 블록 상태를 처음으로 돌린다(MCP 세션마다 첫 `phone_status`·`open_app`에 한 번씩, A6-FR-017). 서버는 세션 번호가 없어 연결 기기 단위로 센다. */
    fun noteInitialize(p: Principal) = rules.reset(p.clientId.value)

    fun initializeResult(params: JsonObject?): JsonObject = buildJsonObject {
        put("protocolVersion", Protocol.negotiate((params?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull))
        putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
        putJsonObject("serverInfo") { put("name", SERVER_NAME); put("version", options.serverVersion.ifBlank { "0" }) }
        put("instructions", Texts.instructions())
    }

    /**
     * 도구 목록은 **연결 기기의 권한 묶음으로만** 거른다(설계서 4.2 비고·V-AC-017 갱신). 운영 모드(K30)는 사람이 바꾸면 곧바로 바뀌는데
     * 상태 없는 연결에서는 이미 받은 목록을 고치라고 알릴 길이 없어서, 모드는 호출 때 `read_only_mode`로만 막는다.
     */
    fun toolsList(p: Principal): JsonObject {
        val tools = toolDefs.mapNotNull { t ->
            val (desc, schema) = t.view(p.scopes) ?: return@mapNotNull null
            buildJsonObject {
                put("name", t.name)
                put("description", desc)
                put("inputSchema", schema.json())
                if (t.readOnlyHint) putJsonObject("annotations") { put("readOnlyHint", true) }
            }
        }
        return buildJsonObject { put("tools", JsonArray(tools)) }
    }

    /** tools/call 하나의 준비 결과: 바로 답(검사 실패 등) 또는 실행할 일. */
    sealed interface Prepared {
        val toolName: String
        class Immediate(override val toolName: String, val output: ToolOutput) : Prepared
        class Run(override val toolName: String, val route: ToolRoute) : Prepared
    }

    /** 권한 묶음 → 운영 모드 → 스키마 → 대응 순으로 본다(설계서 3.2 ③). 이름이 없거나 모르는 도구는 [RpcError]. */
    fun prepare(p: Principal, params: JsonObject?): Prepared {
        val name = (params?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw RpcError(-32602, "Missing tool name")
        val tool = toolsByName[name] ?: throw RpcError(-32602, "Unknown tool: ${name.take(64)}")
        val rawArgs = when (val a = params["arguments"]) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> a
            else -> return Prepared.Immediate(name, packer.error(ErrorCodes.BAD_ARGS, "arguments must be an object"))
        }.withoutNulls()
        val need = runCatching { tool.scopeOf(rawArgs) }.getOrDefault(tool.fullScope)
        if (need !in p.scopes) return Prepared.Immediate(name, packer.error(ErrorCodes.SCOPE_DENIED, null))
        if (need != Scope.READ && core.operatingMode() == OperatingMode.READ_ONLY) {
            return Prepared.Immediate(name, packer.error(ErrorCodes.READ_ONLY_MODE, null))
        }
        tool.schema.check(rawArgs)?.let { return Prepared.Immediate(name, packer.error(ErrorCodes.BAD_ARGS, it)) }
        val route = try { tool.map(rawArgs) } catch (e: BadArgs) { return Prepared.Immediate(name, packer.error(ErrorCodes.BAD_ARGS, e.detail)) }
        return Prepared.Run(name, route)
    }

    /**
     * 실행을 서버 범위에서 시작한다. 요청과 떨어져 돌아가므로 끊김 처리는 전송 층이 정한다(취소 규칙 — 클래스 설명).
     * 돌려받은 작업을 취소하면 안전 코어 호출이 취소된다.
     */
    fun start(p: Principal, prepared: Prepared): Deferred<ToolOutput> = when (prepared) {
        is Prepared.Immediate -> CompletableDeferred(prepared.output).also { log(p, prepared.toolName, prepared.output.outcome) }
        is Prepared.Run -> scope.async {
            val out = try {
                withTimeoutOrNull(options.maxCallMs) { run(p, prepared.route) } ?: packer.error(ErrorCodes.INTERNAL_ERROR, "no answer from the phone in time")
            } catch (e: CancellationException) {
                log(p, prepared.toolName, CANCELLED)
                throw e
            } catch (_: Throwable) {
                packer.error(ErrorCodes.INTERNAL_ERROR, null)
            }
            if (!out.quiet) log(p, prepared.toolName, out.outcome)
            withWorkRules(p, prepared.route, out)
        }
    }

    /** 세션 첫 `phone_status`·첫 `open_app`(그리고 `phone_finish` 뒤 첫 `open_app`) 결과에 규칙 블록을 한 번 덧붙인다(A6-FR-017). 오류 결과에는 붙이지 않는다. */
    private fun withWorkRules(p: Principal, route: ToolRoute, out: ToolOutput): ToolOutput {
        val cmd = (route as? ToolRoute.Core)?.command
        val attach = when {
            route is ToolRoute.Status -> rules.takeStatus(p.clientId.value)
            cmd == InternalCommands.OPEN_APP -> !out.isError && rules.takeOpen(p.clientId.value)
            cmd == InternalCommands.FINISH -> { rules.finished(p.clientId.value); false }
            else -> false
        }
        return if (attach) ToolOutput(out.content + ToolOutput.textBlock(Texts.workRules()), out.isError, out.quiet) else out
    }

    private suspend fun run(p: Principal, route: ToolRoute): ToolOutput = when (route) {
        is ToolRoute.Core -> packer.pack(route, callCore(p, route.command, route.args))
        is ToolRoute.WaitThen -> {
            val waitRoute = ToolRoute.Core(InternalCommands.WAIT, route.waitArgs)
            val w = callCore(p, InternalCommands.WAIT, route.waitArgs)
            if (w is CoreResult.Ok && packer.waitNeedsFollowUp(w)) {
                val then = ToolRoute.Core(route.then, JsonObject(emptyMap()))
                packer.packWaitThen(then, w, callCore(p, route.then, then.args))
            } else {
                packer.pack(waitRoute, w)
            }
        }
        is ToolRoute.Status -> status(p, route.ticket)
    }

    private suspend fun callCore(p: Principal, command: String, args: JsonObject): CoreResult {
        val r = try { core.call(CoreCall(p, command, args.toString())) } catch (e: CancellationException) { throw e } catch (_: Throwable) { CoreResult.Err(ErrorCodes.INTERNAL_ERROR) }
        // 같은 연결 기기의 앞선 호출이 표 번호로 아직 기다리는 중이면, busy·approval_pending에 그 번호를 알려 준다(검수 M-2)
        if (r is CoreResult.Err && (r.code == ErrorCodes.BUSY || r.code == ErrorCodes.APPROVAL_PENDING)) {
            val waiting = tickets.waitingFor(p)
            if (waiting.isNotEmpty()) {
                val note = "your earlier call is still waiting: phone_status ticket=${waiting.first()}"
                return CoreResult.Err(r.code, if (r.detail.isNullOrBlank()) note else "$note; ${r.detail}")
            }
        }
        return r
    }

    /** phone_status: 코어 상태 + 이 연결 정보(+ 받지 않은 표 번호). ticket이 있으면 그 결과(대비책). */
    private suspend fun status(p: Principal, ticket: String?): ToolOutput {
        if (ticket != null) {
            val d = tickets.lookup(ticket, p) ?: return packer.error(ErrorCodes.TICKET_NOT_FOUND, null)
            val out = try {
                withTimeoutOrNull(options.ticketPollWaitMs) { d.await() } ?: return packer.pending(ticket)
            } catch (e: CancellationException) {
                if (!d.isCancelled) throw e   // 이 조회 요청이 취소됨 — 맡긴 호출은 그대로 둔다
                tickets.remove(ticket)
                return packer.error(ErrorCodes.TICKET_NOT_FOUND, "that call was cancelled")
            }
            tickets.remove(ticket)
            return out
        }
        val json = try { core.status(p) } catch (_: Throwable) { "{}" }
        val mode = runCatching { core.operatingMode() }.getOrNull()
        val pendingTickets = tickets.uncollected(p)
        return packer.status(json, buildJsonObject {
            put("client", p.displayName)
            put("kind", p.kind.name.lowercase())
            put("scopes", JsonArray(p.scopes.sortedBy { it.ordinal }.map { JsonPrimitive(it.name.lowercase()) }))
            if (mode != null) put("mode", if (mode == OperatingMode.READ_ONLY) "read_only" else "full")
            if (pendingTickets.isNotEmpty()) put("pending_tickets", JsonArray(pendingTickets.map(::JsonPrimitive)))
            put("server", "$SERVER_NAME ${options.serverVersion.ifBlank { "0" }}")
            extra()?.forEach { (k, v) -> if (k !in RESERVED_STATUS_KEYS) put(k, v) }
        })
    }

    private fun extra(): JsonObject? = runCatching { options.statusExtra()?.let { Json.parseToJsonElement(it) as? JsonObject } }.getOrNull()

    fun pending(ticket: String): ToolOutput = packer.pending(ticket)

    private fun log(p: Principal, tool: String, outcome: String) {
        runCatching { options.accessLog(AccessEntry(clock.nowMs(), p.clientId.value, tool, outcome)) }
    }

    /** JSON-RPC 응답 객체. */
    fun response(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("result", result)
    }

    /** id를 모르면(알림·해석 실패) id를 싣지 않는다 — SDK 0.16.0과 같은 꼴. */
    fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0"); if (id != null) put("id", id)
        putJsonObject("error") { put("code", code); put("message", message) }
    }

    companion object {
        const val SERVER_NAME = "errandy"
        const val CANCELLED = "cancelled"
        private val RESERVED_STATUS_KEYS = setOf("client", "kind", "scopes", "mode", "pending_tickets", "server")
    }
}

/**
 * 실행 중인 `tools/call` 표: (연결 기기 ID, 요청 id) → 자리([Slot]). 같은 주체의 `notifications/cancelled`만 그 작업을 취소한다(검수 M-1).
 * 표 번호로 넘어간 호출도 끝날 때까지 여기 남는다(명시적 취소 길).
 *
 * - **자리를 먼저 잡고 작업을 나중에 붙인다**(검수 L-8): 준비·시작 사이에 온 취소도 놓치지 않는다 — 자리에 "취소됨"이 남고, 작업을 붙이는 순간 취소된다.
 * - **요청보다 먼저 온 취소**(두 HTTP 요청의 순서가 바뀐 경우)는 [earlyTtlMs] 동안 기억했다가 그 id의 자리를 잡을 때 바로 취소한다.
 * - **같은 기기가 실행 중인 요청 id를 다시 쓰면 자리를 주지 않는다**(검수 L-9 — JSON-RPC 규약상 id 재사용은 금지, 전송 층이 400으로 거부).
 */
internal class Inflight(private val clock: Clock, private val earlyTtlMs: Long = 30_000, private val maxEarly: Int = 256) {
    inner class Slot internal constructor(private val key: String) {
        @Volatile var job: Deferred<ToolOutput>? = null; private set
        @Volatile var cancelled: Boolean = false; internal set

        /** 작업을 붙인다. 이미 취소됐으면 바로 취소한다. 작업이 끝나면 자리를 비운다. */
        fun attach(d: Deferred<ToolOutput>) {
            job = d
            if (cancelled) d.cancel(CancellationException("cancelled by client"))
            d.invokeOnCompletion { release() }
        }

        /** 작업을 붙이지 못하고 끝날 때(준비 실패 등) 자리를 비운다. */
        fun release() { map.remove(key, this) }
    }

    private val map = java.util.concurrent.ConcurrentHashMap<String, Slot>()
    private val early = LinkedHashMap<String, Long>()   // key → 기억한 시각
    private val revocations = java.util.concurrent.atomic.AtomicLong()
    private val revokedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()   // 연결 기기 ID → 몇 번째 끊기

    private fun key(p: Principal, id: JsonElement) = p.clientId.value + "\u0000" + id.toString()

    companion object {
        /** 요청 id(글자·수)의 길이 상한(검수 M-3). 넘는 `tools/call`은 -32600, 넘는 취소 알림은 무시. */
        const val MAX_ID_CHARS = 128

        fun tooLong(id: JsonElement): Boolean = id is JsonPrimitive && id.content.length > MAX_ID_CHARS
    }

    /** 요청을 인증하기 **전에** 적어 두는 표지. [reserve]에 넘기면 그 뒤에 끊긴 기기의 요청을 알아챈다. */
    fun mark(): Long = revocations.get()

    /** 자리를 잡는다. 같은 주체의 같은 id가 아직 실행 중이면 null(재사용). [since] = 인증 전의 [mark]. */
    fun reserve(p: Principal, id: JsonElement, since: Long = mark()): Slot? {
        val k = key(p, id)
        val s = Slot(k)
        if (map.putIfAbsent(k, s) != null) return null
        // 인증을 통과한 뒤 자리를 잡기 전에 끊긴 경우. 순서: 자리를 먼저 넣고 본다([cancelAll]은 반대 순서)
        if (takeEarly(k) || (revokedAt[p.clientId.value] ?: 0L) > since) s.cancelled = true
        return s
    }

    /** 그 연결 기기의 실행 중 호출(표 번호로 넘어간 것 포함)을 모두 취소한다. 취소한 수. */
    fun cancelAll(clientId: String): Int {
        revokedAt[clientId] = revocations.incrementAndGet()
        val prefix = clientId + "\u0000"
        var n = 0
        for ((k, s) in map) {
            if (!k.startsWith(prefix) || s.cancelled) continue
            s.cancelled = true
            s.job?.cancel(CancellationException("connection revoked"))
            n++
        }
        return n
    }

    /** 취소. 자리가 있으면 true. 없으면(아직 안 왔거나 이미 끝남) 잠시 기억하고 false. 다른 주체의 자리는 건드리지 않는다(키에 주체가 들어 있음). */
    fun cancel(p: Principal, id: JsonElement): Boolean {
        if (tooLong(id)) return false   // 기억하지도 않는다
        val k = key(p, id)
        val s = map[k]
        if (s == null) { rememberEarly(k); return false }
        s.cancelled = true
        s.job?.cancel(CancellationException("cancelled by client"))
        return true
    }

    fun size(): Int = map.size

    private fun rememberEarly(k: String) = synchronized(early) {
        sweepEarly()
        early[k] = clock.nowMs()
        while (early.size > maxEarly) early.remove(early.keys.first())
    }

    private fun takeEarly(k: String): Boolean = synchronized(early) {
        sweepEarly()
        early.remove(k) != null
    }

    private fun sweepEarly() {
        val now = clock.nowMs()
        early.entries.removeAll { now - it.value > earlyTtlMs }
    }
}

/**
 * 표 번호(V-FR-020 대비책): 오래 걸리는 호출의 결과를 [Principal]에 묶어 잠시 맡아 둔다.
 * 다른 연결 기기는 같은 번호로 결과를 받지 못한다(`ticket_not_found`). 결과는 **호출이 끝난 뒤** [ttlMs] 동안 보관(검수 L-4).
 */
internal class TicketStore(private val clock: Clock, private val ttlMs: Long, private val max: Int = 64) {
    private class Entry(val clientId: String, val result: Deferred<ToolOutput>) {
        @Volatile var doneMs: Long? = null
    }
    private val lock = Any()
    private val map = LinkedHashMap<String, Entry>()
    private val rnd = SecureRandom()

    fun put(p: Principal, d: Deferred<ToolOutput>): String = synchronized(lock) {
        sweep()
        val id = "t" + buildString { repeat(8) { append("%02x".format(rnd.nextInt(256))) } }
        val e = Entry(p.clientId.value, d)
        map[id] = e
        d.invokeOnCompletion { e.doneMs = clock.nowMs() }
        while (map.size > max) {
            val oldest = map.entries.firstOrNull { it.value.result.isCompleted } ?: map.entries.first()
            map.remove(oldest.key)
        }
        id
    }

    fun lookup(id: String, p: Principal): Deferred<ToolOutput>? = synchronized(lock) {
        sweep()
        map[id]?.takeIf { it.clientId == p.clientId.value }?.result
    }

    fun remove(id: String) { synchronized(lock) { map.remove(id) } }

    /** 이 주체가 아직 받아 가지 않은 표 번호(끝났든 아니든). */
    fun uncollected(p: Principal): List<String> = synchronized(lock) {
        sweep()
        map.filterValues { it.clientId == p.clientId.value && !it.result.isCancelled }.keys.toList()
    }

    /** 이 주체의 아직 끝나지 않은 표 번호. */
    fun waitingFor(p: Principal): List<String> = synchronized(lock) {
        map.filterValues { it.clientId == p.clientId.value && !it.result.isCompleted }.keys.toList()
    }

    fun size(): Int = synchronized(lock) { map.size }

    private fun sweep() {
        val now = clock.nowMs()
        map.entries.removeAll { e -> e.value.doneMs?.let { now - it > ttlMs } == true }
    }
}

/** 프로토콜 판(C-15). SDK 0.16.0과 같은 목록·같은 거절 꼴 — 그 꼴이 Claude Code를 아는 판으로 내려오게 한 것이 확인됐다(M0). */
internal object Protocol {
    const val LATEST = "2025-11-25"
    val SUPPORTED: List<String> = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
    const val HEADER = "Mcp-Protocol-Version"

    fun negotiate(requested: String?): String = if (requested != null && requested in SUPPORTED) requested else LATEST

    fun unsupportedMessage(): String = "Bad Request: Unsupported protocol version (supported versions: ${SUPPORTED.joinToString(", ")})"
}

/**
 * 규칙 블록(`WORK_RULES`)을 연결 기기마다 한 번씩만 붙이는 장부(alpha.6 A6-FR-017): 첫 `phone_status` 한 번, 첫 `open_app` 한 번,
 * `phone_finish` 뒤 첫 `open_app` 한 번 더. `initialize`가 오면 처음으로 돌아간다. 메모리에만 두고 [MAX] 기기까지만 센다.
 */
internal class WorkRulesGate {
    private class State { var status = false; var open = false }
    private val map = LinkedHashMap<String, State>()
    private fun st(id: String): State = map.getOrPut(id) { State() }.also { if (map.size > MAX) map.remove(map.keys.first()) }

    @Synchronized fun reset(id: String) { map.remove(id) }
    @Synchronized fun takeStatus(id: String): Boolean { val s = st(id); if (s.status) return false; s.status = true; return true }
    @Synchronized fun takeOpen(id: String): Boolean { val s = st(id); if (s.open) return false; s.open = true; return true }
    @Synchronized fun finished(id: String) { st(id).open = false }

    private companion object { const val MAX = 64 }
}
