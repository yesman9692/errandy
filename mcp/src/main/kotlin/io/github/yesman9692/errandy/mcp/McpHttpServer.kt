package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.Authenticator
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.SafetyCore
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerControl
import io.github.yesman9692.errandy.contracts.ServerState
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.HttpRequestLifecycle
import io.ktor.server.plugins.origin
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.BindException
import kotlin.coroutines.cancellation.CancellationException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 폰 안 HTTP 서버(설계서 3.1·3.2·7.4.1): `/mcp`(MCP Streamable HTTP, 상태 없음) + `extraRoutes`(:auth의 OAuth 경로).
 *
 * 요청 하나의 순서: `Host` 검사(모든 경로) → `/mcp`만 `Origin` 검사 → 인증([Authenticator]) → JSON-RPC.
 * 긴 `tools/call`은 [McpOptions.progressIntervalMs] 안에 끝나면 JSON 한 번, 넘기면 SSE + 진행 알림(V-FR-020 기본),
 * 진행 알림을 못 쓰는 클라이언트에게는 [McpOptions.ticketAfterMs]에 표 번호(대비책). 취소 규칙은 [toolsCall].
 * SSE 이벤트에는 `id`·`retry`를 붙이지 않는다 — 상태 없는 서버라 끊긴 흐름을 이어 줄 수 없고, 끊기면 실행이 취소된다(검수 L-3).
 *
 * Ktor 플러그인은 설치하지 않는다(:auth의 경로가 같은 플러그인을 다시 설치해 서버가 못 뜨는 일이 없게 — 7.4.1).
 * MCP 코틀린 SDK의 서버 DSL은 쓰지 않는다: 그 DSL은 JSON 응답 고정이고 DNS 재바인딩 기본값이 localhost만이라(M0),
 * SSE·Host 검사·주체별 도구 목록·판 내려오기를 여기서 직접 한다. 판 목록과 거절 꼴은 SDK 0.16.0과 같게 맞췄다(시험이 SDK와 비교).
 */
class McpHttpServer(
    private val core: SafetyCore,
    private val authenticator: Authenticator,
    private val clock: Clock,
    private val extraRoutes: List<Route.() -> Unit>,
    private val options: McpOptions = McpOptions(),   // 설계서 7.4.1(2026-12-17 확정)
) : ServerControl {

    private val listeners = CopyOnWriteArrayList<(ServerState) -> Unit>()
    @Volatile private var state: ServerState = ServerState.Stopped
    @Volatile private var server: EmbeddedServer<*, *>? = null
    @Volatile private var scope: CoroutineScope = newScope()
    @Volatile private var rejects: RejectCounter? = null

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 실행 중인 `tools/call` 표. 서버를 다시 띄워도 그대로다. */
    private val inflight = Inflight(clock)

    /**
     * 연결 기기를 끊었을 때(`ClientEvent.Revoked`) 부른다. 그 기기의 실행 중 호출을 모두 취소해 `SafetyCore.call`이
     * 취소되고 떠 있던 승인·계획서 창이 닫힌다(M6 통합 검수 M-1). 접근 기록은 `cancelled`. 아무 스레드에서나 불러도 된다.
     * @return 취소한 호출 수
     */
    fun cancelClient(clientId: ClientId): Int = inflight.cancelAll(clientId.value)

    override fun state(): ServerState = state
    override fun addListener(l: (ServerState) -> Unit) { listeners += l }
    override fun removeListener(l: (ServerState) -> Unit) { listeners -= l }

    private fun setState(s: ServerState) {
        state = s
        listeners.forEach { runCatching { it(s) } }
    }

    override suspend fun start(cfg: ServerConfig) {
        if (server != null) stop()
        scope = newScope()
        try {
            val s = embeddedServer(CIO, port = cfg.port, host = cfg.bindAddress) { install(this, cfg) }
            s.startSuspend(wait = false)
            server = s
            val port = s.engine.resolvedConnectors().firstOrNull()?.port ?: cfg.port
            setState(ServerState.Running(cfg.bindAddress, port))
        } catch (e: Throwable) {
            server = null
            scope.cancel()
            val bind = generateSequence(e) { it.cause }.any { it is BindException }
            setState(ServerState.Failed(if (bind) "port_in_use" else "start_failed:${e::class.simpleName}"))
        }
    }

    /** 서버를 끈다. 살아 있는 작업 승인도 모두 끝낸다(V-FR-034 — 닫힌 쪽 기본값으로 여기서 부른다). */
    override suspend fun stop() {
        val s = server
        server = null
        runCatching { s?.stopSuspend(500, 2000) }
        rejects?.flushAll()   // 끝나지 않은 분의 거절 묶음도 넘긴다
        scope.cancel()
        runCatching { core.onServerStopped() }
        if (s != null || state !is ServerState.Stopped) setState(ServerState.Stopped)
    }

    /**
     * 이 서버의 경로·검사를 [app]에 단다. [start]가 쓰고, 시험(Ktor testApplication)과 M6 종단 시험도 직접 부를 수 있다.
     */
    fun install(app: Application, cfg: ServerConfig) {
        val engine = McpEngine(core, clock, options, scope, inflight)
        val hosts = HostGuard(cfg)
        val origins = cfg.allowedOrigins.mapNotNull(::normalizeOrigin).toSet()
        val counter = RejectCounter(clock, options.rejectLog).also { rejects = it }
        scope.launch {   // 거절이 더 들어오지 않아도 분이 바뀌면 지난 분을 넘긴다
            while (isActive) {
                delay(counter.msToNextMinute() + 100)
                counter.tick()
            }
        }

        // Host 검사 — 모든 경로(V-FR-004, DNS 재바인딩 방지).
        app.intercept(ApplicationCallPipeline.Plugins) {
            val host = call.request.header(HttpHeaders.Host)
            if (!hosts.allowed(host)) {
                counter.record(if (host == null) 400 else 403, call.request.path())
                call.respondText(errJson(if (host == null) "missing_host" else "forbidden_host"), ContentType.Application.Json,
                    if (host == null) HttpStatusCode.BadRequest else HttpStatusCode.Forbidden)
                finish()
            }
        }

        app.routing {
            extraRoutes.forEach { it(this) }
            route("/mcp") {
                // 클라이언트 접속이 끊기면 그 자리에서 처리 코루틴을 취소한다 → 코어 호출 취소(승인·계획서 창이 닫힘).
                // 없으면 진행 알림 쓰기가 4~5번 실패해야 알고(10초 간격이면 40초 남짓), JSON 길은 끝까지 모른다(실측, P2.md).
                // /mcp에만 건다 — 다른 모듈이 더한 길(extraRoutes)의 동작은 바꾸지 않는다.
                install(HttpRequestLifecycle) { cancelCallOnClose = true }
                post { handlePost(call, engine, origins) }
                // GET·DELETE(서버 쪽 흐름·세션 끝내기)는 상태 없는 서버라 없다 — 그래도 Origin·인증을 먼저 본다(V-FR-003)
                get { if (gate(call, origins) != null) methodNotAllowed(call) }
                delete { if (gate(call, origins) != null) methodNotAllowed(call) }
            }
        }
    }

    private suspend fun methodNotAllowed(call: ApplicationCall) {
        call.response.header(HttpHeaders.Allow, "POST")
        call.respondText(errJson("method_not_allowed"), ContentType.Application.Json, HttpStatusCode.MethodNotAllowed)
    }

    /** `/mcp`의 Origin·인증 관문. 통과하면 주체, 아니면 응답을 보내고 null. */
    private suspend fun gate(call: ApplicationCall, origins: Set<String>): Principal? {
        // ① Origin — 있으면 허용 목록과 대조(V-FR-004). 브라우저가 아닌 클라이언트는 보통 보내지 않는다.
        call.request.header(HttpHeaders.Origin)?.let { o ->
            if (normalizeOrigin(o) !in origins) {
                rejects?.record(403, call.request.path())
                call.respondText(errJson("forbidden_origin"), ContentType.Application.Json, HttpStatusCode.Forbidden)
                return null
            }
        }
        // ② 인증 — 127.0.0.1에서 온 요청도(V-FR-003). 주체는 인증 층만 만든다(V-FR-014).
        return when (val a = authenticator.authenticate(call.request.header(HttpHeaders.Authorization), call.request.origin.remoteAddress)) {
            is AuthResult.Ok -> a.principal
            is AuthResult.Denied -> {
                a.wwwAuthenticate?.let { call.response.header(HttpHeaders.WWWAuthenticate, it) }
                call.respondText(errJson(if (a.httpStatus == 429) "too_many_requests" else if (a.httpStatus == 403) "forbidden" else "unauthorized"),
                    ContentType.Application.Json, HttpStatusCode.fromValue(a.httpStatus))
                null
            }
        }
    }

    private suspend fun handlePost(call: ApplicationCall, engine: McpEngine, origins: Set<String>) {
        val since = inflight.mark()   // 인증 전에 적어 둔다 — 인증 뒤 끊긴 기기의 호출을 알아채게
        val principal: Principal = gate(call, origins) ?: return
        // ③ 본문
        if (call.request.contentType().withoutParameters() != ContentType.Application.Json) {
            call.respondText(errJson("unsupported_media_type"), ContentType.Application.Json, HttpStatusCode.UnsupportedMediaType)
            return
        }
        val declared = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull()
        if (declared != null && declared > options.maxBodyBytes) {
            call.respondText(errJson("payload_too_large"), ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
            return
        }
        val bytes = call.receiveChannel().readRemaining(options.maxBodyBytes.toLong() + 1).readByteArray()
        if (bytes.size > options.maxBodyBytes) {
            call.respondText(errJson("payload_too_large"), ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
            return
        }
        val msg = runCatching { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) }.getOrNull()
        if (msg == null) return rpcError(call, engine, null, -32700, "Parse error", HttpStatusCode.BadRequest)
        if (msg is JsonArray) return rpcError(call, engine, null, -32600, "Batch requests are not supported", HttpStatusCode.BadRequest)
        if (msg !is JsonObject) return rpcError(call, engine, null, -32600, "Invalid Request", HttpStatusCode.BadRequest)

        // JSON-RPC 꼴 검사(검수 L-2): jsonrpc "2.0", id는 글자·수(명시적 null 안 됨), method는 글자
        val idRaw = msg["id"]
        val id = (idRaw as? JsonPrimitive)?.takeIf { it !is JsonNull && (it.isString || it.longOrNull != null || it.doubleOrNull != null) }
        if ((msg["jsonrpc"] as? JsonPrimitive)?.contentOrNull != "2.0" || (idRaw != null && id == null) ||
            (msg["method"] != null && (msg["method"] as? JsonPrimitive)?.isString != true)
        ) {
            return rpcError(call, engine, id, -32600, "Invalid Request", HttpStatusCode.BadRequest)
        }
        val method = (msg["method"] as? JsonPrimitive)?.content
        // ④ 프로토콜 판(C-15): 모르는 판 머리말이면 SDK 0.16.0과 같은 400 — 클라이언트가 아는 판으로 내려온다.
        val ver = call.request.header(Protocol.HEADER)
        if (ver != null && ver !in Protocol.SUPPORTED) {   // initialize·알림도(SDK와 같음)
            return rpcError(call, engine, id, -32000, Protocol.unsupportedMessage(), HttpStatusCode.BadRequest)
        }
        if (method == null) {
            // 클라이언트의 응답(result·error)만 202. 빈 객체 같은 것은 400
            if (id != null && ("result" in msg || "error" in msg)) return call.respond(HttpStatusCode.Accepted)
            return rpcError(call, engine, id, -32600, "Invalid Request", HttpStatusCode.BadRequest)
        }
        val params = msg["params"] as? JsonObject
        if (id == null) {   // 알림 → 202
            if (method == "notifications/cancelled") {
                // 같은 주체의 같은 요청 id만 취소(검수 M-1, 취소 규칙)
                // 128자를 넘는 requestId는 무시한다([Inflight.cancel], 검수 M-3)
                (params?.get("requestId") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { engine.inflight.cancel(principal, it) }
            }
            call.respond(HttpStatusCode.Accepted)
            return
        }
        when (method) {
            "initialize" -> { engine.noteInitialize(principal); respondJson(call, engine.response(id, engine.initializeResult(params))) }
            "ping" -> respondJson(call, engine.response(id, JsonObject(emptyMap())))
            "tools/list" -> respondJson(call, engine.response(id, engine.toolsList(principal)))
            "tools/call" ->
                if (Inflight.tooLong(id)) rpcError(call, engine, id, -32600, "Request id is longer than ${Inflight.MAX_ID_CHARS} characters", HttpStatusCode.BadRequest)
                else toolsCall(call, engine, principal, id, params, since)
            else -> rpcError(call, engine, id, -32601, "Server does not support ${method.take(80)}", HttpStatusCode.OK)
        }
    }

    /**
     * 긴 호출(V-FR-020)과 취소 규칙(설계서 7.4):
     * - progressToken(글자·수)이 있고 SSE를 받으면: 간격 안에 끝나면 JSON, 아니면 SSE + 진행 알림. **흐름이 끊기면 실행을 취소**한다.
     * - 그 밖: [McpOptions.ticketAfterMs] 안에 끝나면 JSON, 아니면 표 번호. 표 번호로 넘긴 뒤에는 끊김으로 취소하지 않는다(명시적 취소만).
     * - 같은 주체의 `notifications/cancelled`는 어느 쪽이든 취소한다([Inflight]).
     */
    private suspend fun toolsCall(call: ApplicationCall, engine: McpEngine, p: Principal, id: JsonPrimitive, params: JsonObject?, since: Long) {
        // 자리를 먼저 잡는다(검수 L-8·L-9): 준비 중·시작 직전에 온 취소도 놓치지 않고, 실행 중인 id의 재사용은 거부한다
        val slot = engine.inflight.reserve(p, id, since)
            ?: return rpcError(call, engine, id, -32600, "Request id is already in use by a running call", HttpStatusCode.BadRequest)
        var prepared: McpEngine.Prepared? = null
        try {
            prepared = try { engine.prepare(p, params) } catch (e: RpcError) {
                return rpcError(call, engine, id, e.code, e.message, HttpStatusCode.OK)
            }
            if (slot.cancelled) return cancelled(call, engine, id)   // 시작 전에 취소됨 — 코어에 닿지 않는다
            slot.attach(engine.start(p, prepared))
        } finally {
            if (slot.job == null) slot.release()
        }
        val job = slot.job!!
        if (prepared is McpEngine.Prepared.Immediate) return respondJson(call, engine.response(id, job.await().toJson()))
        // 표 번호로 결과 받기는 그 자체가 기다림의 상한(ticketPollWaitMs)을 가진다 — 또 표 번호를 주지 않는다
        if ((prepared as McpEngine.Prepared.Run).route is ToolRoute.Status) {
            // 끊기면 기다리던 조회만 취소한다 — 안 그러면 조회가 뒤늦게 결과를 받아 표 번호를 써 버린다(받는 사람 없음)
            val out = try { awaitOrCancelled(job, null) } catch (e: CancellationException) { job.cancel(); throw e }
                ?: return cancelled(call, engine, id)
            return respondJson(call, engine.response(id, out.toJson()))
        }

        val token = ((params?.get("_meta") as? JsonObject)?.get("progressToken") as? JsonPrimitive)
            ?.takeIf { it !is JsonNull && (it.isString || it.longOrNull != null || it.doubleOrNull != null) }
        val acceptsSse = call.request.header(HttpHeaders.Accept)?.contains("text/event-stream", ignoreCase = true) == true
        val interval = options.progressIntervalMs

        if (token == null || !acceptsSse) {
            // 대비책: 표 번호(V-FR-020 2안)
            val out = try { awaitOrCancelled(job, options.ticketAfterMs) } catch (e: CancellationException) { job.cancel(); throw e }
            when {
                out != null -> return respondJson(call, engine.response(id, out.toJson()))
                job.isCancelled -> return cancelled(call, engine, id)
            }
            val ticket = engine.tickets.put(p, job)
            return respondJson(call, engine.response(id, engine.pending(ticket).toJson()))
        }

        // 기본: 짧으면 JSON 한 번, 길면 SSE + 진행 알림(V-FR-020).
        val quick = try { awaitOrCancelled(job, interval) } catch (e: CancellationException) { job.cancel(); throw e }
        if (quick != null) return respondJson(call, engine.response(id, quick.toJson()))
        if (job.isCancelled) return cancelled(call, engine, id)
        // SSE 본문은 엔진이 따로 쓴다(respondTextWriter는 바로 돌아올 수 있다) — 끊김 정리는 쓰는 코드 안의 finally에서
        call.response.header(HttpHeaders.CacheControl, "no-cache")
        try {
            call.respondTextWriter(ContentType.Text.EventStream) {
                var ended = false
                try {
                var n = 0
                while (true) {
                    n++
                    val note = buildJsonObject {
                        put("jsonrpc", "2.0"); put("method", "notifications/progress")
                        putJsonObject("params") {
                            put("progressToken", token); put("progress", n)
                            put("message", "Waiting for the user on the phone")
                        }
                    }
                    write("event: message\ndata: $note\n\n"); flush()
                    val out = awaitOrCancelled(job, interval)
                    if (out == null) {
                        if (job.isCancelled) { ended = true; break }   // 클라이언트가 취소함 — 응답 없이 흐름을 닫는다
                        continue
                    }
                    write("event: message\ndata: ${engine.response(id, out.toJson())}\n\n"); flush()
                    ended = true
                    break
                }
                } finally {
                    if (!ended) job.cancel()   // SSE 흐름이 끊김 → 실행 취소(승인·계획서 창이 닫힘)
                }
            }
        } catch (e: Throwable) {
            job.cancel()   // 응답을 시작조차 못 함
            throw e
        }
    }

    /**
     * [job]을 [timeoutMs](null = 끝까지) 기다린다. 시간이 다 되거나 [job]이 취소됐으면 null(구분은 `job.isCancelled`).
     * 이 요청 자체가 취소되면 CancellationException을 그대로 던진다.
     */
    private suspend fun awaitOrCancelled(job: Deferred<ToolOutput>, timeoutMs: Long?): ToolOutput? = try {
        if (timeoutMs == null) job.await() else withTimeoutOrNull(timeoutMs) { job.await() }
    } catch (e: CancellationException) {
        if (job.isCancelled && currentCoroutineContext().isActive) null else throw e
    }

    /** 클라이언트가 취소한 요청에 남은 응답(받는 쪽은 무시한다). LSP 관례의 -32800. */
    private suspend fun cancelled(call: ApplicationCall, engine: McpEngine, id: JsonPrimitive) =
        rpcError(call, engine, id, -32800, "Request cancelled", HttpStatusCode.OK)

    private suspend fun respondJson(call: ApplicationCall, body: JsonObject) =
        call.respondText(body.toString(), ContentType.Application.Json, HttpStatusCode.OK)

    private suspend fun rpcError(call: ApplicationCall, engine: McpEngine, id: JsonElement?, code: Int, message: String, status: HttpStatusCode) =
        call.respondText(engine.errorResponse(id, code, message).toString(), ContentType.Application.Json, status)

    private fun errJson(code: String) = buildJsonObject { put("error", code) }.toString()

    companion object {
        /** "scheme://host[:port]"로 정규화(소문자, 기본 포트 생략). 모양이 틀리면 null. */
        internal fun normalizeOrigin(o: String): String? {
            val u = runCatching { java.net.URI(o.trim()) }.getOrNull() ?: return null
            val scheme = u.scheme?.lowercase() ?: return null
            val host = u.host?.lowercase()?.trimEnd('.') ?: return null
            if (scheme != "http" && scheme != "https") return null
            val port = u.port.takeIf { it != -1 && !(scheme == "https" && it == 443) && !(scheme == "http" && it == 80) }
            return "$scheme://$host" + (port?.let { ":$it" } ?: "")
        }
    }
}

/**
 * `Host` 머리말 검사(V-FR-004): 지금 묶은 주소·공개 주소의 **호스트 이름**만 비교한다(포트는 보지 않는다 — 포트 잇기·터널 뒤에서 달라진다).
 * 묶은 주소가 루프백이면 `localhost`도, `0.0.0.0`(사람이 고른 경우)이면 IP 글자 주소는 모두 받는다(DNS 재바인딩은 이름으로만 일어난다).
 */
internal class HostGuard(cfg: ServerConfig) {
    private val names: Set<String>
    private val anyIp: Boolean

    init {
        val bind = stripBrackets(cfg.bindAddress.lowercase())
        anyIp = bind == "0.0.0.0" || bind == "::"
        val s = mutableSetOf<String>()
        if (!anyIp) s += bind
        if (anyIp || bind == "::1" || bind.startsWith("127.")) s += "localhost"
        cfg.publicBaseUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }?.let { s += stripBrackets(it.lowercase()).trimEnd('.') }
        names = s
    }

    fun allowed(hostHeader: String?): Boolean {
        val h = hostName(hostHeader ?: return false) ?: return false
        if (h in names) return true
        return anyIp && isIpLiteral(h)
    }

    companion object {
        fun hostName(header: String): String? {
            val v = header.trim().lowercase()
            if (v.isEmpty()) return null
            val name = if (v.startsWith("[")) v.substringAfter('[').substringBefore(']') else v.substringBefore(':')
            return name.trimEnd('.').ifEmpty { null }
        }

        private fun stripBrackets(s: String) = s.removePrefix("[").removeSuffix("]")

        private fun isIpLiteral(h: String): Boolean =
            Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h) || (h.contains(':') && h.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' })
    }
}
