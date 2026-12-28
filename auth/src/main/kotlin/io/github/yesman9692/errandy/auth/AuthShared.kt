package io.github.yesman9692.errandy.auth

import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal fun storeOf(deps: OAuthDeps): DeviceRegistry = requireNotNull(deps.registry as? DeviceRegistry) {
    "OAuthDeps.registry에는 :auth의 DeviceRegistry를 넣어야 합니다(토큰 해시가 거기 있음)"   // i18n:log
}

/**
 * [OAuthDeps] 하나에 하나: `AuthService`와 `oauthRoutes`(서버를 다시 켤 때마다 새로 달림)가 같이 쓴다.
 * 인가 대기·인가 코드는 메모리뿐이라 앱을 다시 켜면 사라진다(토큰·연결 기기는 [DeviceRegistry]에 저장).
 */
internal class AuthShared(private val deps: OAuthDeps) {
    val store: DeviceRegistry = storeOf(deps)
    /** `/mcp`와 OAuth 경로의 실패를 한곳에 모은다(작업 기록 요약이 두 줄이 되지 않게). */
    val failures = FailureRecorder(deps.clock, deps.failureLog, deps.activity)
    val consentGate = ConsentGate(deps.clock)
    val signer = Signer(deps)
    val clients = OAuthClients(deps.clock, signer) { deps.texts.get(AuthText.DEFAULT_DEVICE_NAME) }
    val flow = AuthorizationFlow(deps.clock)
    /** `client_id`별 토큰 요청 실패 1분 10회(V-FR-022 ③). 맞는 요청은 세지 않고 막지도 않는다. */
    val tokenFailures = KeyedRate(deps.clock, limit = 10, windowMs = 60_000L)
    /** 동적 등록은 전체 1시간 30회. */
    val registrations = KeyedRate(deps.clock, limit = 30, windowMs = 60 * 60_000L)

    /** https 공개 주소(끝 `/` 없음). 없거나 머리말·메타데이터에 그대로 못 넣을 꼴이면 null → OAuth 끔. */
    fun publicBase(): String? {
        val url = runCatching { deps.publicUrl.publicBaseUrl() }.getOrNull()?.trimEnd('/') ?: return null
        if (url.any { it <= ' ' || it == '"' || it == '\\' || it == '<' || it == '>' || it.code >= 127 }) return null
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        return url.takeIf {
            u.scheme.equals("https", ignoreCase = true) && u.host != null && u.userInfo == null && u.query == null && u.fragment == null
        }
    }
}

/** 우리가 만든 값인지 확인하는 HMAC(갱신 토큰·동적 등록 `client_id`). 열쇠는 [io.github.yesman9692.errandy.contracts.SecretStore]. */
internal class Signer(private val deps: OAuthDeps) {
    private var key: ByteArray? = null

    fun sign(text: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key(), "HmacSHA256")) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    fun verify(text: String, signature: String): Boolean =
        MessageDigest.isEqual(sign(text).toByteArray(Charsets.UTF_8), signature.toByteArray(Charsets.UTF_8))

    @Synchronized
    private fun key(): ByteArray {
        key?.let { return it }
        val saved = deps.secrets.get(KEY_NAME)
        val k = if (saved != null && saved.size >= 32) saved else Tokens.randomBytes(32).also { deps.secrets.put(KEY_NAME, it) }
        key = k
        return k
    }

    companion object {
        const val KEY_NAME = "auth.oauth.key"
    }
}
