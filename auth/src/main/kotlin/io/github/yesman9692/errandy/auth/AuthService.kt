package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.Authenticator
import io.github.yesman9692.errandy.contracts.BearerIssuer
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.ConnectWindow

/**
 * 인증 층 입구(설계서 7.4.1). 연결 기기·토큰은 [OAuthDeps.registry]([DeviceRegistry]), "새 연결 받기" 창은
 * [OAuthDeps.window]에 맡긴다.
 *
 * [authenticate]는 `/mcp` 전용이다. 순서: 토큰 확인이 **먼저**(맞으면 실패 제한을 보지 않음) → 틀렸을 때만 실패를 센다.
 * 전달 머리말(`X-Forwarded-For` 등)은 받지 않으므로 판단에 들어올 수 없다(V-FR-022 ⑤).
 */
class AuthService(private val deps: OAuthDeps) :
    Authenticator,
    ClientRegistry by deps.registry,
    BearerIssuer by storeOf(deps),
    ConnectWindow by deps.window {

    private val store = storeOf(deps)
    private val globalLimit = GlobalFailureLimit(deps.clock)
    private val addressLimit = AddressFailureLimit(deps.clock)
    private val deviceLimit = DeviceRequestLimit(deps.clock)
    private val failures = deps.shared.failures

    override fun authenticate(authorizationHeader: String?, remoteAddr: String?): AuthResult =
        decide(authorizationHeader, remoteAddr).result

    /** [retryAfterSec]는 429일 때의 대기 초 — 지금 [AuthResult.Denied]에는 실을 칸이 없다(P3.md 계약 변경 요청). */
    internal class Decision(val result: AuthResult, val retryAfterSec: Int = 0)

    internal fun decide(authorizationHeader: String?, remoteAddr: String?): Decision {
        failures.flushDue()
        val token = bearerToken(authorizationHeader)
        val lookup = token?.let { runCatching { store.authenticate(it) } }
        if (lookup != null && lookup.isFailure) {
            // 저장소를 못 읽으면 닫힌 쪽(401). 맞는 토큰일 수 있으므로 실패 제한·"인증 실패" 요약에는 넣지 않는다
            failures.record(401, MCP_PATH, authFailure = false)
            return Decision(AuthResult.Denied(401, challenge()))
        }
        val principal = lookup?.getOrNull()
        if (principal != null) {
            val wait = deviceLimit.tryAcquire(principal.clientId)
            if (wait == 0) return Decision(AuthResult.Ok(principal))
            failures.record(429, MCP_PATH, authFailure = false)
            return Decision(AuthResult.Denied(429, null), wait)
        }
        var wait = globalLimit.recordFailure()
        if (remoteAddr != null && !isLoopback(remoteAddr)) wait = maxOf(wait, addressLimit.recordFailure(remoteAddr))
        val status = if (wait > 0) 429 else 401
        failures.record(status, MCP_PATH, authFailure = true)
        return Decision(AuthResult.Denied(status, if (status == 401) challenge() else null), wait)
    }

    /** 아직 1분이 안 지난 실패 묶음까지 내보낸다 — 서버를 끌 때 :app이 부른다. */
    fun flushFailureLog() = failures.flushAll()

    /**
     * 401의 `WWW-Authenticate`. https 공개 주소가 있으면 보호 자원 메타데이터 주소를 붙인다(V-FR-003 — M0 스파이크에서
     * 확인한 꼴). 없으면(와이파이 http) OAuth를 알리지 않는다.
     */
    private fun challenge(): String {
        val base = deps.shared.publicBase() ?: return "Bearer"
        return "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource\""
    }

    private companion object {
        const val MCP_PATH = "/mcp"
        const val MAX_TOKEN_LENGTH = 512

        fun bearerToken(header: String?): String? {
            val h = header?.trim() ?: return null
            if (!h.startsWith("Bearer ", ignoreCase = true)) return null
            val t = h.substring(7).trim()
            return t.takeIf { it.isNotEmpty() && it.length <= MAX_TOKEN_LENGTH && it.none(Char::isWhitespace) }
        }

        fun isLoopback(address: String): Boolean {
            val a = address.trim().lowercase().removePrefix("[").substringBefore(']').substringBefore('%')
            return a == "localhost" || a == "::1" || a == "0:0:0:0:0:0:0:1" || a.startsWith("127.") || a.startsWith("::ffff:127.")
        }
    }
}
