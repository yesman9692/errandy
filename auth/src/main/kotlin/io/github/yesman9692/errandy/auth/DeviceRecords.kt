package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.Scope
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

// SecretStore에 넣는 꼴. 연결 기기 하나에 자격(토큰 해시) 여러 개 — ② OAuth는 여기에 ACCESS·REFRESH를 더한다
// (저장소를 새로 만들지 않는다). 평문 토큰은 어디에도 없다.

@Serializable
internal data class StoreFile(val version: Int = 1, val devices: List<DeviceRecord> = emptyList())

@Serializable
internal data class DeviceRecord(
    val id: String,
    val kind: ClientKind,
    val name: String,
    val redirectHost: String? = null,
    val scopes: Set<Scope>,
    val createdAtMs: Long,
    val lastUsedAtMs: Long? = null,
    val credentials: List<Credential>,
    /** OAuth 기기의 `client_id`. 갱신·폐기 때 같은 클라이언트인지 본다. */
    val oauthClientId: String? = null,
)

/** BEARER·ACCESS만 `/mcp`에 쓸 수 있다. REFRESH는 ②의 토큰 엔드포인트에서만. */
internal enum class CredentialType { BEARER, ACCESS, REFRESH }

@Serializable
internal data class Credential(
    val type: CredentialType,
    /** SHA-256(토큰 글자) — Base64. */
    val hash: String,
    val expiresAtMs: Long? = null,
)

internal object Tokens {
    private val random = SecureRandom()

    /** 256비트 무작위 토큰: (화면에 한 번 보여 줄 글자, 저장할 해시). 중간 바이트는 지운다. */
    fun create(): Pair<CharArray, String> {
        val raw = ByteArray(32).also(random::nextBytes)
        val text = Base64.getUrlEncoder().withoutPadding().encode(raw)
        val chars = CharArray(text.size) { text[it].toInt().toChar() }
        val hash = encodeHash(sha256(text))
        raw.fill(0)
        text.fill(0)
        return chars to hash
    }

    /** 연결 기기 ID(128비트 무작위, `[A-Za-z0-9_-]`). 다시 쓰지 않는다 — 옛 작업 승인이 새 기기에 붙지 않게. */
    fun newClientId(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also(random::nextBytes))

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun hashOf(text: String): String = encodeHash(sha256(text.toByteArray(Charsets.UTF_8)))

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun encodeHash(digest: ByteArray): String = Base64.getEncoder().encodeToString(digest)

    fun decodeHash(hash: String): ByteArray = Base64.getDecoder().decode(hash)
}
