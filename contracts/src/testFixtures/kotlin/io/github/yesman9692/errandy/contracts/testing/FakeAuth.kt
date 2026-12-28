package io.github.yesman9692.errandy.contracts.testing

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.Authenticator
import io.github.yesman9692.errandy.contracts.BearerIssuer
import io.github.yesman9692.errandy.contracts.TokenConfirmMethod
import io.github.yesman9692.errandy.contracts.TokenConfirmResult
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.TokenNotConfirmedException
import io.github.yesman9692.errandy.contracts.TokenTicket
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectWindow
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.ConsentPresenter
import io.github.yesman9692.errandy.contracts.ConsentRequest
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.IssuedToken
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import java.util.concurrent.CopyOnWriteArrayList

/** 시험에서 자주 쓰는 주체. */
object TestPrincipals {
    val FULL = Principal(ClientId("client-full"), "시험 PC", ClientKind.BEARER, Scope.entries.toSet())
    val READ_ONLY = Principal(ClientId("client-read"), "보기만 기기", ClientKind.BEARER, setOf(Scope.READ))
    val OAUTH = Principal(ClientId("client-oauth"), "claude.ai · 시험 클라이언트(참고용)", ClientKind.OAUTH, Scope.entries.toSet())
}

/** 가짜 인증: `Authorization: Bearer <토큰>`의 토큰을 표에서 찾는다. 없으면 401 + 가짜 WWW-Authenticate. */
class FakeAuthenticator(
    tokens: Map<String, Principal> = mapOf("test-token" to TestPrincipals.FULL),
    var wwwAuthenticate: String = "Bearer resource_metadata=\"https://example.test/.well-known/oauth-protected-resource\"",
) : Authenticator {
    val tokens: MutableMap<String, Principal> = LinkedHashMap(tokens)
    /** (헤더, 원격 주소) 기록. 헤더 값은 시험용 가짜 토큰뿐이라 그대로 남긴다. */
    val seen = CopyOnWriteArrayList<Pair<String?, String?>>()
    /** 설정하면 모든 요청을 이 결과로(예: 429 흉내). */
    @Volatile var forced: AuthResult? = null

    override fun authenticate(authorizationHeader: String?, remoteAddr: String?): AuthResult {
        seen += authorizationHeader to remoteAddr
        forced?.let { return it }
        val token = authorizationHeader?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
        val p = token?.let { tokens[it] } ?: return AuthResult.Denied(401, wwwAuthenticate)
        return AuthResult.Ok(p)
    }
}

/** 가짜 연결 기기 목록. 끊기는 길마다 Revoked 사건을 ID마다 하나씩 낸다. */
class FakeClientRegistry(private val clock: Clock = FixedClock()) : ClientRegistry {
    private val lock = Any()
    private val clients = LinkedHashMap<ClientId, ConnectedClient>()
    private val listeners = CopyOnWriteArrayList<(ClientEvent) -> Unit>()
    /** 낸 사건 기록. */
    val events = CopyOnWriteArrayList<ClientEvent>()

    fun add(c: ConnectedClient) {
        synchronized(lock) { clients[c.id] = c }
        emit(ClientEvent.Added(c.id))
    }

    fun add(p: Principal, redirectHost: String? = null) = add(
        ConnectedClient(p.clientId, p.kind, p.displayName, redirectHost, p.scopes, clock.nowMs(), null),
    )

    fun touch(id: ClientId) {
        val changed = synchronized(lock) { clients[id]?.let { clients[id] = it.copy(lastUsedAtMs = clock.nowMs()); true } ?: false }
        if (changed) emit(ClientEvent.Changed)
    }

    fun size(): Int = synchronized(lock) { clients.size }

    override fun list(): List<ConnectedClient> = synchronized(lock) { clients.values.toList() }

    override fun revoke(id: ClientId) {
        val removed = synchronized(lock) { clients.remove(id) != null }
        if (removed) emit(ClientEvent.Revoked(id))
    }

    override fun revokeAll() {
        val ids = synchronized(lock) { clients.keys.toList().also { clients.clear() } }
        ids.forEach { emit(ClientEvent.Revoked(it)) }
    }

    override fun addListener(l: (ClientEvent) -> Unit) { listeners += l }
    override fun removeListener(l: (ClientEvent) -> Unit) { listeners -= l }

    private fun emit(e: ClientEvent) {
        events += e
        listeners.forEach { it(e) }
    }
}

/**
 * 가짜 토큰 확인 창(시험용). [next]로 결과를 고른다. 증표는 진짜처럼 한 번만·60초·이름과 권한에 묶인다(시험이 여섯 경우를 낼 수 있게).
 * 진짜 구현과 규칙은 `:safety`의 TokenTicketBook 시험이 따로 본다.
 */
class FakeTokenConfirmer(
    private val clock: Clock = FixedClock(),
    @Volatile var next: TokenConfirmResult? = null,
    @Volatile var method: TokenConfirmMethod = TokenConfirmMethod.FINGERPRINT,
) : TokenConfirmer {
    private class Rec(val name: String, val scopes: Set<Scope>, val expiresAtMs: Long, var used: Boolean = false)
    private val book = HashMap<String, Rec>()
    private var n = 0
    /** [ask]가 불린 횟수(지문 창이 몇 번 떴는가). */
    val asks = java.util.concurrent.atomic.AtomicInteger()

    override fun method(): TokenConfirmMethod = method

    @Synchronized fun mint(name: String, scopes: Set<Scope>, ttlMs: Long = 60_000L): TokenTicket {
        n++
        val id = "fake-ticket-$n"
        book[id] = Rec(name, scopes, clock.nowMs() + ttlMs)
        return TokenTicket(id)
    }

    override suspend fun ask(displayName: String, scopes: Set<Scope>): TokenConfirmResult {
        asks.incrementAndGet()
        return next ?: TokenConfirmResult.Approved(mint(displayName, scopes))
    }

    @Synchronized override fun consume(ticket: TokenTicket, displayName: String, scopes: Set<Scope>): Boolean {
        val r = book[ticket.id] ?: return false
        if (r.used || clock.nowMs() >= r.expiresAtMs || r.name != displayName || r.scopes != scopes) return false
        r.used = true
        return true
    }
}

/** 가짜 토큰 발급: 평문은 "fake-token-N"(시험용). [registry]가 있으면 거기 연결 기기로 넣는다. 최대 [max]개. 증표는 [confirmer]가 검사한다. */
class FakeBearerIssuer(
    private val registry: FakeClientRegistry? = null,
    private val max: Int = 5,
    private val clock: Clock = FixedClock(),
    val confirmer: FakeTokenConfirmer = FakeTokenConfirmer(clock),
) : BearerIssuer {
    private var n = 0
    val issued = CopyOnWriteArrayList<Pair<String, Set<Scope>>>()

    override fun hasRoom(): Boolean = (registry?.size() ?: issued.size) < max

    /** 시험 도우미: 확인을 거친 것으로 치고 발급한다(증표를 만들어 바로 쓴다). */
    fun issueConfirmed(displayName: String, scopes: Set<Scope>): IssuedToken = issue(displayName, scopes, confirmer.mint(displayName, scopes))

    @Synchronized
    override fun issue(displayName: String, scopes: Set<Scope>, ticket: TokenTicket): IssuedToken {
        if (!confirmer.consume(ticket, displayName, scopes)) throw TokenNotConfirmedException()
        val count = registry?.size() ?: issued.size
        if (count >= max) throw TooManyClientsException(max)
        n++
        val id = ClientId("bearer-$n")
        registry?.add(ConnectedClient(id, ClientKind.BEARER, displayName, null, scopes, clock.nowMs(), null))
        issued += displayName to scopes
        return IssuedToken(id, "fake-token-$n".toCharArray())
    }
}

/** 가짜 연결 승인 창. [next]로 결과를 고르거나, [typedCode]를 주면 verifyCode로 판정해 승인/코드 실패를 낸다. */
class FakeConsentPresenter(@Volatile var next: ConsentResult = ConsentResult.Approved(Scope.entries.toSet())) : ConsentPresenter {
    /** null이 아니면 이 4자리를 사람이 입력한 것으로 보고 verifyCode를 3번까지 부른다(틀리면 CodeFailed). */
    @Volatile var typedCode: String? = null
    val requests = CopyOnWriteArrayList<ConsentRequest>()
    @Volatile var beforeReply: suspend (ConsentRequest) -> Unit = {}

    /** [reshow]로 온 요청 ID. */
    val reshown = CopyOnWriteArrayList<String>()
    /** [reshow]의 답(false = 창이 이미 화면에 있음 등). */
    @Volatile var reshowReply: Boolean = true

    override fun reshow(requestId: String): Boolean {
        reshown += requestId
        return reshowReply
    }

    override suspend fun ask(req: ConsentRequest): ConsentResult {
        requests += req
        beforeReply(req)
        typedCode?.let { code ->
            repeat(3) { if (req.verifyCode(code)) return next }
            return ConsentResult.CodeFailed
        }
        return next
    }

    companion object {
        fun approveAll() = FakeConsentPresenter(ConsentResult.Approved(Scope.entries.toSet()))
        fun approveReadOnly() = FakeConsentPresenter(ConsentResult.Approved(setOf(Scope.READ)))
        fun deny() = FakeConsentPresenter(ConsentResult.Denied)
        fun timeout() = FakeConsentPresenter(ConsentResult.Timeout)
        fun codeFailed() = FakeConsentPresenter(ConsentResult.CodeFailed)
        fun busy() = FakeConsentPresenter(ConsentResult.Busy)
    }
}

/** 가짜 "새 연결 받기" 창 — [clock] 기준으로 남은 시간을 센다. */
class FakeConnectWindow(private val clock: Clock = FixedClock()) : ConnectWindow {
    @Volatile private var until = 0L
    @Volatile var openCount = 0; private set
    override fun open(durationMs: Long) { until = clock.nowMs() + durationMs; openCount++ }
    override fun close() { until = 0L }
    override fun remainingMs(): Long = (until - clock.nowMs()).coerceAtLeast(0L)
}
