package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.BearerIssuer
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.IssuedToken
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.TokenNotConfirmedException
import io.github.yesman9692.errandy.contracts.TokenTicket
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/** 내줄 OAuth 토큰(응답 한 번에만 있고, 저장은 해시). */
internal class OAuthTokens(val device: ClientId, val accessToken: String, val refreshToken: String)

/**
 * 연결 기기 목록 + 토큰 해시 저장([SecretStore] 위). Bearer와 ② OAuth가 같이 쓴다(5개 제한도 합쳐서, V-FR-011).
 *
 * 저장은 처음 쓸 때 읽는다. 읽기가 예외면 그 호출만 실패하고 다음에 다시 읽는다. 내용이 깨졌으면 빈 목록(모두 401).
 * 사건([ClientEvent])은 잠금 밖에서 낸다.
 */
class DeviceRegistry(
    private val secrets: SecretStore,
    private val clock: Clock,
    private val activity: ActivityLog,
    /** 이름이 빈 기기에 붙일 기본 이름(만들 때의 앱 언어로 한 번 정해져 저장된다). */
    private val texts: AuthTexts,
    /** 토큰 만들기 증표를 검사한다(HR-FR-3). 기본값 없음 — 증표 없는 길을 만들지 않는다. */
    private val confirmer: TokenConfirmer,
) : ClientRegistry, BearerIssuer {

    private val lock = Any()
    private var records: LinkedHashMap<String, DeviceRecord>? = null
    /** 마지막으로 저장한 "마지막 사용" 시각 — 요청마다 키스토어에 쓰지 않으려고. */
    private val savedUse = HashMap<String, Long>()
    /** 저장이 실패해 저장소가 메모리와 다름 — 다음 작업 때 다시 저장한다(끊은 토큰이 재시작 뒤 살아나지 않게). */
    private var persistPending = false
    private val listeners = CopyOnWriteArrayList<(ClientEvent) -> Unit>()
    private val json = Json { ignoreUnknownKeys = true }

    override fun list(): List<ConnectedClient> = synchronized(lock) {
        loaded().values.map {
            ConnectedClient(ClientId(it.id), it.kind, it.name, it.redirectHost, it.scopes, it.createdAtMs, it.lastUsedAtMs)
        }
    }

    override fun issue(displayName: String, scopes: Set<Scope>, ticket: TokenTicket): IssuedToken {
        // 확인 증표가 맞을 때만 만든다(HR-FR-3). 맞지 않으면 토큰도 기기 기록도 만들지 않는다
        if (!confirmer.consume(ticket, displayName, scopes)) throw TokenNotConfirmedException()
        val (plaintext, hash) = Tokens.create()
        val id = try {
            add(ClientKind.BEARER, displayName, null, scopes, listOf(Credential(CredentialType.BEARER, hash)))
        } catch (e: Throwable) {
            plaintext.fill('\u0000')
            throw e
        }
        return IssuedToken(id, plaintext)
    }

    /** 새 연결 기기. 5개 제한 검사와 넣기는 한 잠금 안(동시에 불러도 6개가 안 됨). */
    internal fun add(
        kind: ClientKind,
        name: String,
        redirectHost: String?,
        scopes: Set<Scope>,
        credentials: List<Credential>,
        oauthClientId: String? = null,
        id: String = Tokens.newClientId(),
    ): ClientId {
        require(scopes.isNotEmpty()) { "권한 묶음이 하나도 없음" }
        val record = DeviceRecord(
            id, kind, cleanName(name, texts.get(AuthText.DEFAULT_DEVICE_NAME)), redirectHost, scopes.toSet(), clock.nowMs(), null, credentials, oauthClientId,
        )
        revokeDead()
        synchronized(lock) {
            val map = loaded()
            if (map.size >= MAX_CLIENTS) throw TooManyClientsException(MAX_CLIENTS)
            map[record.id] = record
            try {
                save(map)
            } catch (e: Throwable) {
                map.remove(record.id)   // 저장 못 한 토큰은 내주지 않는다
                throw e
            }
        }
        val added = ClientId(record.id)
        log(record.name, AuthEvents.CLIENT_ADDED)
        emit(ClientEvent.Added(added))
        return added
    }

    // ── ② OAuth ──

    /** 새 연결이 들어갈 자리가 있는가(갱신 기한이 지난 OAuth 기기는 세지 않음). */
    override fun hasRoom(): Boolean = synchronized(lock) {
        val now = clock.nowMs()
        loaded().values.count { !dead(it, now) } < MAX_CLIENTS
    }

    /** 인가 코드 교환: 연결 기기 하나 + 접근·갱신 토큰. [add]를 거치므로 5개 제한이 Bearer와 합쳐진다. */
    internal fun addOAuth(name: String, redirectHost: String, scopes: Set<Scope>, oauthClientId: String, signer: Signer): OAuthTokens {
        val id = Tokens.newClientId()
        val (tokens, credentials) = newPair(id, signer)
        val device = add(ClientKind.OAUTH, name, redirectHost, scopes, credentials, oauthClientId, id)
        return OAuthTokens(device, tokens.first, tokens.second)
    }

    /**
     * 갱신 토큰 회전(V-FR-010). 쓴 토큰은 버리고 새 접근·갱신 토큰을 준다. 모르는 토큰·다른 클라이언트·기한 지남은 null.
     * 우리가 만든(서명이 맞는) 토큰인데 지금 것이 아니면 **재사용**: 그 연결 기기를 끊고 null(V-AC-035).
     * 저장에 실패하면 예전 상태를 두고 예외.
     */
    internal fun rotate(refreshToken: String, oauthClientId: String, signer: Signer): OAuthTokens? {
        val deviceId = signedDevice(refreshToken, signer) ?: return null
        val presented = Tokens.sha256(refreshToken.toByteArray(Charsets.UTF_8))
        var reused = false
        val result = synchronized(lock) {
            val map = loaded()
            val old = map[deviceId]?.takeIf { it.kind == ClientKind.OAUTH && it.oauthClientId == oauthClientId }
                ?: return@synchronized null
            val current = old.credentials.firstOrNull { it.type == CredentialType.REFRESH }
            val now = clock.nowMs()
            if (current == null || !MessageDigest.isEqual(Tokens.decodeHash(current.hash), presented)) {
                reused = true
                return@synchronized null
            }
            if (current.expiresAtMs != null && now >= current.expiresAtMs) return@synchronized null
            val (tokens, fresh) = newPair(deviceId, signer)
            // 직전 접근 토큰은 제 기한까지 둔다(갱신 중에 날아가던 요청이 401이 되지 않게) — 하나만
            val previous = old.credentials.lastOrNull { it.type == CredentialType.ACCESS && (it.expiresAtMs ?: 0) > now }
            map[deviceId] = old.copy(credentials = listOfNotNull(previous) + fresh, lastUsedAtMs = now)
            try {
                save(map)
            } catch (e: Throwable) {
                map[deviceId] = old
                throw e
            }
            savedUse[deviceId] = now
            OAuthTokens(ClientId(deviceId), tokens.first, tokens.second)
        }
        if (reused) revoke(ClientId(deviceId))
        if (result != null) emit(ClientEvent.Changed)
        return result
    }

    /** `/oauth/revoke`: 그 토큰(접근·갱신)을 가진 OAuth 기기를 끊는다. [oauthClientId]를 주면 같아야 한다. */
    internal fun revokeByToken(token: String, oauthClientId: String?) {
        val digest = Tokens.sha256(token.toByteArray(Charsets.UTF_8))
        val id = synchronized(lock) {
            loaded().values.firstOrNull { record ->
                record.kind == ClientKind.OAUTH && (oauthClientId == null || record.oauthClientId == oauthClientId) &&
                    record.credentials.any { MessageDigest.isEqual(Tokens.decodeHash(it.hash), digest) }
            }?.id
        } ?: return
        revoke(ClientId(id))
    }

    /** (접근, 갱신) 글자와 저장할 해시. 갱신 토큰은 `r.<기기 ID>.<무작위>.<서명>` — 옛 것이 다시 와도 어느 기기인지 안다. */
    private fun newPair(deviceId: String, signer: Signer): Pair<Pair<String, String>, List<Credential>> {
        val access = randomToken()
        val body = "$REFRESH_PREFIX$deviceId.${randomToken()}"
        val refresh = "$body.${signer.sign(body)}"
        val now = clock.nowMs()
        return (access to refresh) to listOf(
            Credential(CredentialType.ACCESS, Tokens.hashOf(access), now + ACCESS_TTL_MS),
            Credential(CredentialType.REFRESH, Tokens.hashOf(refresh), now + REFRESH_TTL_MS),
        )
    }

    private fun randomToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(Tokens.randomBytes(32))

    private fun signedDevice(token: String, signer: Signer): String? {
        if (token.length > 512 || !token.startsWith(REFRESH_PREFIX)) return null
        val dot = token.lastIndexOf('.')
        if (dot <= REFRESH_PREFIX.length || !signer.verify(token.substring(0, dot), token.substring(dot + 1))) return null
        return token.substring(REFRESH_PREFIX.length, dot).substringBefore('.')
    }

    private fun dead(record: DeviceRecord, now: Long): Boolean =
        record.kind == ClientKind.OAUTH && record.credentials.isNotEmpty() &&
            record.credentials.all { it.expiresAtMs != null && now >= it.expiresAtMs }

    /** 갱신 기한까지 지난 OAuth 기기는 다시 살 수 없다 — 새 기기를 넣기 전에 치운다. */
    private fun revokeDead() = remove { map -> val now = clock.nowMs(); map.values.filter { dead(it, now) }.map { it.id } }

    override fun revoke(id: ClientId) = remove { map -> listOfNotNull(map[id.value]?.id) }

    override fun revokeAll() = remove { map -> map.keys.toList() }

    /** 모든 끊기 길(사람·전부·② 갱신 토큰 재사용)은 여기 하나로 — ID마다 [ClientEvent.Revoked] 하나(V-AC-065). */
    private fun remove(select: (Map<String, DeviceRecord>) -> List<String>) {
        var failure: Throwable? = null
        val removed = synchronized(lock) {
            val map = loaded()
            val gone = select(map).mapNotNull { map.remove(it) }   // 메모리에서 먼저 — 저장이 실패해도 토큰은 즉시 무효
            gone.forEach { savedUse.remove(it.id) }
            // 지난 저장이 실패했으면 지울 것이 없어도(같은 ID를 다시 끊음) 다시 쓴다
            if (gone.isNotEmpty() || persistPending) failure = saveOrWipe(map)
            gone
        }
        removed.forEach {
            emit(ClientEvent.Revoked(ClientId(it.id)))   // 작업 승인 소멸이 기록보다 먼저
            log(it.name, AuthEvents.CLIENT_REVOKED)
        }
        failure?.let { throw it }
    }

    /** 끊은 뒤 저장이 실패하면 통째로 지운다(다시 켰을 때 끊은 토큰이 살아나지 않게). 지우기도 안 되면 그 예외. */
    private fun saveOrWipe(map: Map<String, DeviceRecord>): Throwable? {
        val failed = runCatching { save(map) }.exceptionOrNull() ?: return null
        persistPending = true
        return if (runCatching { secrets.delete(STORE_NAME) }.isSuccess) null else failed
    }

    /**
     * `/mcp`용 토큰 확인. 저장된 **모든** 해시와 상수 시간으로 비교한다(맞아도 중간에 멈추지 않음, V-FR-005).
     */
    internal fun authenticate(token: String): Principal? {
        val digest = Tokens.sha256(token.toByteArray(Charsets.UTF_8))
        var touched = false
        val principal = synchronized(lock) {
            val map = loaded()
            val now = clock.nowMs()
            var found: DeviceRecord? = null
            for (record in map.values) {
                for (c in record.credentials) {
                    val same = MessageDigest.isEqual(Tokens.decodeHash(c.hash), digest)
                    val usable = c.type != CredentialType.REFRESH && (c.expiresAtMs == null || now < c.expiresAtMs)
                    if (same && usable) found = record
                }
            }
            val record = found ?: return@synchronized null
            val used = record.copy(lastUsedAtMs = now)
            map[record.id] = used
            val saved = savedUse[record.id] ?: record.lastUsedAtMs
            if (saved == null || abs(now - saved) >= TOUCH_INTERVAL_MS) {
                savedUse[record.id] = now
                runCatching { save(map) }   // 마지막 사용 시각을 못 적어도 인증은 통과
                touched = true
            } else {
                savedUse[record.id] = saved
            }
            Principal(ClientId(used.id), used.name, used.kind, used.scopes)
        }
        if (touched) emit(ClientEvent.Changed)
        return principal
    }

    override fun addListener(l: (ClientEvent) -> Unit) { listeners += l }

    override fun removeListener(l: (ClientEvent) -> Unit) { listeners -= l }

    /** 리스너 하나가 던져도 나머지(안전 코어의 승인 소멸)는 불린다. */
    private fun emit(e: ClientEvent) = listeners.forEach { runCatching { it(e) } }

    private fun log(name: String, action: String) {
        runCatching { activity.append(ActivityEntry(clock.nowMs(), name, action, "ok", null, null)) }
    }

    private fun loaded(): LinkedHashMap<String, DeviceRecord> {
        records?.let {
            if (persistPending) runCatching { save(it) }
            return it
        }
        val bytes = secrets.get(STORE_NAME)
        val map = LinkedHashMap<String, DeviceRecord>()
        if (bytes != null) {
            runCatching {
                json.decodeFromString<StoreFile>(bytes.toString(Charsets.UTF_8)).devices.onEach { record ->
                    ClientId(record.id)
                    record.credentials.forEach { Tokens.decodeHash(it.hash) }
                }
            }.onSuccess { devices -> devices.forEach { map[it.id] = it } }
        }
        records = map
        return map
    }

    private fun save(map: Map<String, DeviceRecord>) {
        secrets.put(STORE_NAME, json.encodeToString(StoreFile(devices = map.values.toList())).toByteArray(Charsets.UTF_8))
        persistPending = false
    }

    companion object {
        const val MAX_CLIENTS = 5
        /** [SecretStore] 이름. */
        const val STORE_NAME = "auth.devices"
        /** "마지막 사용" 저장·[ClientEvent.Changed]의 최소 간격. */
        const val TOUCH_INTERVAL_MS = 60_000L
        /** 접근 토큰 1시간, 갱신 토큰 30일(V-FR-010). */
        const val ACCESS_TTL_MS = 60 * 60_000L
        const val REFRESH_TTL_MS = 30 * 24 * 60 * 60_000L
        private const val REFRESH_PREFIX = "r."
        const val MAX_NAME_LENGTH = 40

        /** 화면에 그대로 뜨는 이름: 제어·방향 바꿈 글자를 빼고 40자까지. */
        internal fun cleanName(raw: String, fallback: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < raw.length) {
                val cp = raw.codePointAt(i)
                i += Character.charCount(cp)
                when {
                    Character.isWhitespace(cp) -> if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                    Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                    else -> {
                        if (out.length + Character.charCount(cp) > MAX_NAME_LENGTH) break
                        out.appendCodePoint(cp)
                    }
                }
            }
            return out.toString().trim().ifEmpty { fallback }
        }
    }
}
