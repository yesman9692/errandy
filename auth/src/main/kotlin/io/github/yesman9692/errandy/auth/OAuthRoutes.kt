package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ConsentRequest
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parseQueryString
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.application
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private const val MAX_BODY = 8 * 1024
private const val AUTHORIZE = "/oauth/authorize"
private const val TOKEN = "/oauth/token"
private const val REGISTER = "/oauth/register"
/** 메타데이터·토큰 응답의 `scope`. 실제 권한 묶음은 폰의 승인 창에서 사람이 고른다. */
private const val SCOPE_NAME = "phone"

/**
 * `/.well-known/oauth-*`, `/oauth` 아래 경로를 단다. Ktor 플러그인은 설치하지 않는다(:mcp만 설치).
 *
 * https 공개 주소가 없으면 모두 404다(와이파이 http에서는 Bearer만, V-AC-031). `Host` 검사는 :mcp가 한다.
 */
fun Route.oauthRoutes(deps: OAuthDeps) {
    val shared = deps.shared
    val server = OAuthServer(deps, shared)

    get("/.well-known/oauth-protected-resource") { server.withBase(call) { server.resourceMetadata(call, it) } }
    get("/.well-known/oauth-protected-resource/mcp") { server.withBase(call) { server.resourceMetadata(call, it) } }
    get("/.well-known/oauth-authorization-server") { server.withBase(call) { server.serverMetadata(call, it) } }

    get(AUTHORIZE) { server.withBase(call) { server.authorize(call, it) } }
    post("$AUTHORIZE/start") { server.withBase(call) { server.start(call, application) } }
    post("$AUTHORIZE/show") { server.withBase(call) { server.show(call) } }
    get("$AUTHORIZE/wait") { server.withBase(call) { server.wait(call) } }

    post(TOKEN) { server.withBase(call) { server.token(call, it) } }
    post(REGISTER) { server.withBase(call) { server.register(call) } }
    post("/oauth/revoke") { server.withBase(call) { server.revoke(call) } }
}

private class OAuthServer(private val deps: OAuthDeps, private val shared: AuthShared) {
    private val store = shared.store
    private val flow = shared.flow
    /** 지금 앱 언어의 페이지 글(부를 때마다 지금 언어로 찾는다). */
    private val x get() = deps.texts

    suspend fun withBase(call: ApplicationCall, block: suspend (base: String) -> Unit) {
        shared.failures.flushDue()
        val base = shared.publicBase()
        if (base == null) call.respond(HttpStatusCode.NotFound) else block(base)
    }

    // ── 메타데이터(V-FR-006, RFC 9728·8414) ──

    suspend fun resourceMetadata(call: ApplicationCall, base: String) = json(
        call, HttpStatusCode.OK,
        buildJsonObject {
            put("resource", "$base/mcp")   // 사용자가 넣는 주소와 같아야 한다
            putJsonArray("authorization_servers") { add(base) }
            putJsonArray("bearer_methods_supported") { add("header") }
            putJsonArray("scopes_supported") { add(SCOPE_NAME) }
            put("resource_name", "Errandy")
        },
    )

    suspend fun serverMetadata(call: ApplicationCall, base: String) = json(
        call, HttpStatusCode.OK,
        buildJsonObject {
            put("issuer", base)
            put("authorization_endpoint", "$base$AUTHORIZE")
            put("token_endpoint", "$base$TOKEN")
            put("registration_endpoint", "$base$REGISTER")
            put("revocation_endpoint", "$base/oauth/revoke")
            putJsonArray("response_types_supported") { add("code") }
            putJsonArray("response_modes_supported") { add("query") }
            putJsonArray("grant_types_supported") { add("authorization_code"); add("refresh_token") }
            putJsonArray("code_challenge_methods_supported") { add("S256") }
            putJsonArray("token_endpoint_auth_methods_supported") { add("none") }
            putJsonArray("revocation_endpoint_auth_methods_supported") { add("none") }
            put("client_id_metadata_document_supported", true)
            put("authorization_response_iss_parameter_supported", true)
            putJsonArray("scopes_supported") { add(SCOPE_NAME); add("offline_access") }
        },
    )

    // ── 인가(V-FR-007·008·024) ──

    suspend fun authorize(call: ApplicationCall, base: String) {
        // 창이 닫혀 있으면 폰에 아무것도 띄우지 않고, 밖으로 문서를 가지러 가지도 않는다
        if (deps.window.remainingMs() <= 0L) return closed(call)
        val q = call.request.queryParameters
        if (q.names().any { (q.getAll(it)?.size ?: 0) > 1 }) return refuse(call, x.get(AuthText.REFUSE_BAD_REQUEST))
        val clientId = q["client_id"].orEmpty()
        val client = try {
            withContext(Dispatchers.IO) { shared.clients.resolve(clientId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: ClientLookupBusy) {
            return busy(call)
        } catch (_: Exception) {
            null
        } ?: return refuse(call, x.get(AuthText.REFUSE_UNKNOWN_CLIENT))
        val redirect = q["redirect_uri"].orEmpty()
        // 여기까지 틀리면 어디로도 돌려보내지 않는다(V-AC-033)
        if (!Redirects.allowed(redirect) || client.redirectUris.none { Redirects.matches(redirect, it) }) {
            return refuse(call, x.get(AuthText.REFUSE_REDIRECT))
        }
        val state = q["state"]
        if (state != null && state.length > 2048) return refuse(call, x.get(AuthText.REFUSE_BAD_REQUEST))

        suspend fun back(error: String) = redirectTo(call, AuthorizationFlow.redirectUrl(redirect, state, base, "error" to error))
        if (q["response_type"] != "code") return back("unsupported_response_type")
        val challenge = q["code_challenge"].orEmpty()
        if (q["code_challenge_method"] != "S256" || challenge.length != 43) return back("invalid_request")
        if (!resourceOk(q["resource"], base)) return back("invalid_target")
        if (!store.hasRoom()) return full(call)

        val t = flow.begin(AuthorizationRequest(clientId, client.name, redirect, state, challenge, base)) ?: return busy(call)
        html(call, HttpStatusCode.OK, OAuthPages.start(x, t))
    }

    /** 사람이 4자리를 본 뒤 누른 단추. 여기서 폰에 승인 창을 띄우고 바로 돌아온다(10초 제한). */
    suspend fun start(call: ApplicationCall, application: io.ktor.server.application.Application) {
        val t = flow.find(form(call)?.get("tx")) ?: return expired(call)
        if (t.asking || t.approved != null || t.failed) return waitAt(call, t)
        if (deps.window.remainingMs() <= 0L) return closed(call)
        if (!store.hasRoom()) return full(call)
        when (shared.consentGate.tryAcquire()) {
            ConsentGate.Entry.BUSY -> return earlier(call)
            ConsentGate.Entry.COOLDOWN ->
                return later(call, x.get(AuthText.LATER_COOLDOWN, OAuthPages.tens(shared.consentGate.cooldownLeftMs())))
            ConsentGate.Entry.LIMITED -> return later(call, x.get(AuthText.LATER_LIMITED))
            ConsentGate.Entry.OK -> Unit
        }
        if (!flow.startAsking(t)) {
            shared.consentGate.release(ConsentResult.Busy)
            return waitAt(call, t)
        }
        // 서버를 끄면(application 취소) 폰의 창도 닫힌다. ATOMIC: 시작 전에 취소돼도 finally가 돌아 창 자리를 비운다
        application.launch(start = CoroutineStart.ATOMIC) {
            var result: ConsentResult? = null
            try {
                result = withTimeoutOrNull(flow.consentTimeoutMs) {
                    deps.consent.ask(
                        ConsentRequest(t.consentId, Redirects.host(t.request.redirectUri), t.request.clientName, Scope.entries.toSet(), t::verify),
                    )
                } ?: ConsentResult.Timeout
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                result = null   // 창을 띄우지 못함 → 실패
            } finally {
                shared.consentGate.release(result)
                flow.settle(t, result)
            }
        }
        waitAt(call, t)
    }

    /**
     * [승인 창 다시 띄우기]: 이 브라우저가 시작한 요청을 지금 묻는 중일 때만 **같은 창**을 앞으로 가져온다(10.6의 2).
     * 새 요청·새 숫자·새 120초를 만들지 않으므로 [ConsentGate]와 [AuthorizationFlow.startAsking]을 부르지 않는다.
     */
    suspend fun show(call: ApplicationCall) {
        val t = flow.find(form(call)?.get("tx")) ?: return expired(call)
        if (t.asking && acceptingNow() && t.takeReshow(deps.clock.nowMs())) {
            val shown = runCatching { deps.consent.reshow(t.consentId) }.getOrDefault(false)
            if (!shown) t.giveBackReshow()
        }
        waitAt(call, t)
    }

    /** 폰의 "새 기기 연결 받기" 5분 안에서만 창을 띄운다(다시 띄우기도 같음). */
    private fun acceptingNow() = deps.window.remainingMs() > 0L

    suspend fun wait(call: ApplicationCall) {
        val t = flow.find(call.request.queryParameters["tx"]) ?: return expired(call)
        val asking = t.asking   // 먼저 읽는다: settle은 결과를 적은 다음 asking을 내린다
        when {
            t.approved != null -> redirectTo(call, flow.redirectFor(t))
            t.failed -> html(call, HttpStatusCode.OK, OAuthPages.failed(x, AuthorizationFlow.redirectUrl(t.request, "error" to "access_denied")))
            asking -> html(call, HttpStatusCode.OK, OAuthPages.waiting(x, t, flow.leftMs(t), t.canReshow() && acceptingNow()))
            else -> html(call, HttpStatusCode.OK, OAuthPages.start(x, t))
        }
    }

    // ── 토큰(V-FR-010, V-AC-032·035) ──

    suspend fun token(call: ApplicationCall, base: String) {
        val p = form(call) ?: return tokenError(call, "", "invalid_request")
        val clientId = p["client_id"].orEmpty().take(OAuthClients.MAX_CLIENT_ID)
        if (clientId.isEmpty()) return tokenError(call, clientId, "invalid_request")
        if (!resourceOk(p["resource"], base)) return tokenError(call, clientId, "invalid_target")
        try {
            when (p["grant_type"]) {
                "authorization_code" -> exchangeCode(call, clientId, p)
                "refresh_token" -> refresh(call, clientId, p)
                else -> tokenError(call, clientId, "unsupported_grant_type")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 저장소 고장 등 — 토큰을 내주지 않는다
            json(call, HttpStatusCode.ServiceUnavailable, buildJsonObject { put("error", "temporarily_unavailable") })
        }
    }

    private suspend fun exchangeCode(call: ApplicationCall, clientId: String, p: Parameters) {
        val taken = flow.take(p["code"].orEmpty()) ?: return tokenError(call, clientId, "invalid_grant")
        val (grant, record) = taken
        if (grant == null) {
            if (record.reused) record.device?.let { store.revoke(it) }   // 같은 코드가 두 번 — 유출로 본다
            return tokenError(call, clientId, "invalid_grant")
        }
        val r = grant.request
        // redirect_uri는 OAuth 2.1에서는 생략할 수 있다(PKCE가 코드를 지킨다). 보냈으면 인가 때와 같아야 한다
        if (r.clientId != clientId || (p["redirect_uri"] ?: r.redirectUri) != r.redirectUri ||
            !AuthorizationFlow.pkceMatches(p["code_verifier"].orEmpty(), r.codeChallenge)
        ) {
            return tokenError(call, clientId, "invalid_grant")
        }
        val host = Redirects.host(r.redirectUri)
        val issued = try {
            store.addOAuth("$host · ${r.clientName}", host, grant.scopes, clientId, shared.signer)
        } catch (_: TooManyClientsException) {
            return tokenError(call, clientId, "invalid_grant", "too many connected devices")
        }
        if (!flow.bind(record, issued.device)) {
            store.revoke(issued.device)
            return tokenError(call, clientId, "invalid_grant")
        }
        tokens(call, issued)
    }

    private suspend fun refresh(call: ApplicationCall, clientId: String, p: Parameters) {
        val issued = store.rotate(p["refresh_token"].orEmpty(), clientId, shared.signer)
            ?: return tokenError(call, clientId, "invalid_grant")
        tokens(call, issued)
    }

    private suspend fun tokens(call: ApplicationCall, issued: OAuthTokens) = json(
        call, HttpStatusCode.OK,
        buildJsonObject {
            put("access_token", issued.accessToken)
            put("token_type", "Bearer")
            put("expires_in", DeviceRegistry.ACCESS_TTL_MS / 1000)
            put("refresh_token", issued.refreshToken)
            put("scope", SCOPE_NAME)
        },
    )

    /**
     * 실패는 `client_id`별 1분 10회(넘으면 429). 맞는 요청은 이 한도를 보지 않는다. 처리 **전에** 막지 않는 까닭:
     * Claude의 `client_id`는 누구나 아는 값이라, 미리 막으면 남이 틀린 요청 10번으로 정상 교환·갱신을 막는다.
     * 코드·갱신 토큰은 256비트라 횟수 제한으로 추측을 막을 필요가 없다.
     */
    private suspend fun tokenError(call: ApplicationCall, clientId: String, error: String, description: String? = null) {
        val wait = shared.tokenFailures.record(Tokens.hashOf(clientId))
        if (wait > 0) return tooMany(call, TOKEN, wait)
        shared.failures.record(400, TOKEN, authFailure = true)
        json(
            call, HttpStatusCode.BadRequest,
            buildJsonObject {
                put("error", error)
                if (description != null) put("error_description", description)
            },
        )
    }

    // ── 동적 등록(RFC 7591)·폐기(RFC 7009) ──

    suspend fun register(call: ApplicationCall) {
        val wait = shared.registrations.record("all")
        if (wait > 0) return tooMany(call, REGISTER, wait)
        val o = body(call)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
            ?: return registerError(call, "invalid_client_metadata")
        val uris = (o["redirect_uris"] as? JsonArray)?.map { it.text().orEmpty() }.orEmpty()
        if (uris.isEmpty() || uris.size > 5 || !uris.all(Redirects::allowed)) return registerError(call, "invalid_redirect_uri")
        val grants = o["grant_types"]
        if (grants != null && (grants as? JsonArray)?.none { it.text() == "authorization_code" } != false) {
            return registerError(call, "invalid_client_metadata")
        }
        val name = DeviceRegistry.cleanName(o["client_name"].text().orEmpty(), x.get(AuthText.DEFAULT_DEVICE_NAME))
        val clientId = withContext(Dispatchers.IO) { runCatching { shared.clients.register(name, uris) }.getOrNull() }
            ?: return call.respond(HttpStatusCode.ServiceUnavailable)
        json(
            call, HttpStatusCode.Created,
            buildJsonObject {
                put("client_id", clientId)
                put("client_id_issued_at", deps.clock.nowMs() / 1000)
                put("client_name", name)
                putJsonArray("redirect_uris") { uris.forEach { add(it) } }
                putJsonArray("grant_types") { add("authorization_code"); add("refresh_token") }
                putJsonArray("response_types") { add("code") }
                put("token_endpoint_auth_method", "none")   // 공개 클라이언트만 — 비밀값을 주지 않는다
            },
        )
    }

    private suspend fun registerError(call: ApplicationCall, error: String) {
        shared.failures.record(400, REGISTER, authFailure = false)
        json(call, HttpStatusCode.BadRequest, buildJsonObject { put("error", error) })
    }

    /** 토큰을 가진 쪽이 스스로 끊는다(조이는 동작). 모르는 토큰도 200. */
    suspend fun revoke(call: ApplicationCall) {
        val p = form(call) ?: run {
            shared.failures.record(400, "/oauth/revoke", authFailure = false)
            return json(call, HttpStatusCode.BadRequest, buildJsonObject { put("error", "invalid_request") })
        }
        val token = p["token"].orEmpty()
        if (token.isNotEmpty()) runCatching { store.revokeByToken(token, p["client_id"]) }
        call.respond(HttpStatusCode.OK)
    }

    // ── 공통 ──

    private fun resourceOk(resource: String?, base: String): Boolean =
        resource == null || resource.trimEnd('/').equals("$base/mcp", ignoreCase = true)

    private suspend fun body(call: ApplicationCall): String? {
        val bytes = call.receiveChannel().readRemaining(MAX_BODY + 1L).readByteArray()
        return if (bytes.size > MAX_BODY) null else bytes.toString(Charsets.UTF_8)
    }

    /** null = 폼이 아니거나, 너무 크거나, 같은 매개변수가 두 번(RFC 6749 3.2) — 부르는 쪽이 `invalid_request`. */
    private suspend fun form(call: ApplicationCall): Parameters? {
        if (call.request.contentType().withoutParameters() != ContentType.Application.FormUrlEncoded) return null
        val text = body(call) ?: return null
        val p = runCatching { parseQueryString(text) }.getOrNull() ?: return null
        return p.takeIf { _ -> p.names().all { (p.getAll(it)?.size ?: 0) <= 1 } }
    }

    private suspend fun json(call: ApplicationCall, status: HttpStatusCode, body: JsonObject) {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondText(body.toString(), ContentType.Application.Json, status)
    }

    private suspend fun tooMany(call: ApplicationCall, path: String, wait: Int) {
        shared.failures.record(429, path, authFailure = false)
        call.response.header(HttpHeaders.RetryAfter, wait.toString())
        json(call, HttpStatusCode.TooManyRequests, buildJsonObject { put("error", "too_many_requests") })
    }

    private fun secureHeaders(call: ApplicationCall) {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
        call.response.header("X-Frame-Options", "DENY")
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header("X-Content-Type-Options", "nosniff")
    }

    private suspend fun html(call: ApplicationCall, status: HttpStatusCode, page: String) {
        secureHeaders(call)
        call.respondText(page, ContentType.Text.Html.withParameter("charset", "utf-8"), status)
    }

    private suspend fun redirectTo(call: ApplicationCall, url: String) {
        secureHeaders(call)
        call.response.header(HttpHeaders.Location, url)
        call.respond(HttpStatusCode.Found)
    }

    private suspend fun waitAt(call: ApplicationCall, t: Transaction) {
        secureHeaders(call)
        call.response.header(HttpHeaders.Location, "$AUTHORIZE/wait?tx=${t.id}")
        call.respond(HttpStatusCode.SeeOther)
    }

    private suspend fun refuse(call: ApplicationCall, text: String) {
        shared.failures.record(400, AUTHORIZE, authFailure = false)
        html(call, HttpStatusCode.BadRequest, OAuthPages.message(x, x.get(AuthText.CANNOT_CONNECT_TITLE), text))
    }

    private suspend fun closed(call: ApplicationCall) {
        shared.failures.record(403, AUTHORIZE, authFailure = false)
        html(
            call, HttpStatusCode.Forbidden,
            OAuthPages.message(
                x, x.get(AuthText.CLOSED_TITLE, x.get(AuthText.PHONE_ACCEPT)),
                x.get(AuthText.CLOSED_BODY, x.get(AuthText.PHONE_ACCEPT)),
            ),
        )
    }

    private suspend fun full(call: ApplicationCall) = html(
        call, HttpStatusCode.OK,
        OAuthPages.message(
            x, x.get(AuthText.FULL_TITLE),
            x.get(AuthText.FULL_BODY, x.get(AuthText.PHONE_DEVICES), DeviceRegistry.MAX_CLIENTS),
        ),
    )

    private suspend fun later(call: ApplicationCall, text: String) =
        html(call, HttpStatusCode.TooManyRequests, OAuthPages.message(x, x.get(AuthText.LATER_TITLE), text))

    /** 앞선 요청이 폰에 남아 있음. */
    private suspend fun earlier(call: ApplicationCall) = html(
        call, HttpStatusCode.TooManyRequests,
        OAuthPages.earlier(x, shared.consentGate.busyForMs()?.let { (flow.consentTimeoutMs - it).coerceAtLeast(0L) } ?: 0L),
    )

    /** 자리가 꽉 참: 먼저 온 요청을 두고 새 요청을 돌려보낸다. */
    private suspend fun busy(call: ApplicationCall) {
        shared.failures.record(429, AUTHORIZE, authFailure = false)
        later(call, x.get(AuthText.LATER_CROWDED))
    }

    private suspend fun expired(call: ApplicationCall) = html(
        call, HttpStatusCode.BadRequest,
        OAuthPages.message(x, x.get(AuthText.EXPIRED_TITLE), x.get(AuthText.EXPIRED_BODY)),
    )
}
