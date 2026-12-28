package io.github.yesman9692.errandy.contracts

// ── 3. 인증 — 구현 :auth, 호출 :mcp(검사)·:ui(목록·발급)·:app(조립) ──

sealed interface AuthResult {
    data class Ok(val principal: Principal) : AuthResult
    /** 401·403·429. [wwwAuthenticate]는 :auth가 만든 값(보호 자원 메타데이터 주소 포함) — :mcp는 그대로 싣기만 한다. */
    data class Denied(val httpStatus: Int, val wwwAuthenticate: String?) : AuthResult
}

interface Authenticator {
    fun authenticate(authorizationHeader: String?, remoteAddr: String?): AuthResult
}

data class ConnectedClient(
    val id: ClientId,
    val kind: ClientKind,
    val displayName: String,
    val redirectHost: String?,
    val scopes: Set<Scope>,
    val createdAtMs: Long,
    val lastUsedAtMs: Long?,
)

sealed interface ClientEvent {
    data class Added(val id: ClientId) : ClientEvent
    /** 사람이 끊기, 전부 끊기, 갱신 토큰 재사용 감지 — 끊기는 길이 무엇이든 ID마다 하나씩(V-AC-065). */
    data class Revoked(val id: ClientId) : ClientEvent
    /** 마지막 사용 시각 등. */
    object Changed : ClientEvent
}

interface ClientRegistry {
    fun list(): List<ConnectedClient>
    /** 토큰 즉시 무효 + [ClientEvent.Revoked]. */
    fun revoke(id: ClientId)
    fun revokeAll()
    fun addListener(l: (ClientEvent) -> Unit)
    fun removeListener(l: (ClientEvent) -> Unit)
    // :app은 시작 때 리스너를 달아 Revoked(id) → SafetyCore.onClientRevoked(id)를 부른다(V-FR-012). :ui·:auth 어디서 끊어도 이 한 길로 간다.
}

/** "새 연결 받기" 창(V-FR-024). 구현 :auth, 호출 :ui(사람이 누름 — 보호 화면). */
interface ConnectWindow {
    fun open(durationMs: Long = 5 * 60_000L)
    fun close()
    /** 0이면 닫힘 → /oauth/authorize는 폰에 창을 띄우지 않는다. */
    fun remainingMs(): Long
}

/** 발급된 토큰. 화면에 한 번 보여 주고 [plaintext]를 지운다(`fill('\u0000')`). */
class IssuedToken(val clientId: ClientId, val plaintext: CharArray) {
    override fun toString(): String = "IssuedToken($clientId, ***)"
}

/** 연결 기기가 이미 최대(5개)라 새로 만들 수 없음(V-FR-011, V-AC-037). */
class TooManyClientsException(val max: Int) : RuntimeException("연결 기기는 최대 ${max}개")

interface BearerIssuer {
    /** 연결 기기가 들어갈 자리가 있는가. 지문 창을 띄우기 전에 본다(HR-FR-4: 자리가 없으면 지문을 묻지 않는다). */
    fun hasRoom(): Boolean

    /**
     * 토큰을 만든다. [ticket]은 [TokenConfirmer.consume]이 참이어야 하며(HR-FR-3) 아니면 **만들지 않고** [TokenNotConfirmedException]을 낸다.
     * 증표 없이 부르는 길·기본값은 없다.
     * @throws TooManyClientsException 연결 기기가 이미 최대일 때
     * @throws TokenNotConfirmedException 증표가 없거나 이미 썼거나 만료됐거나 이름·권한이 다를 때
     */
    fun issue(displayName: String, scopes: Set<Scope>, ticket: TokenTicket): IssuedToken
}

/**
 * 사람이 폰에서 지문(또는 화면 잠금)으로 확인했다는 증표(HR-FR-2). 만드는 곳은 `:safety`의 확인 창 하나뿐이다.
 * 한 번만 쓰이고 60초 뒤 못 쓰며, 물어본 기기 이름과 권한에 묶인다. 값은 외우기 어려운 무작위 글이다.
 */
class TokenTicket(val id: String) {
    override fun toString(): String = "TokenTicket(***)"
}

/** 증표가 맞지 않아 토큰을 만들지 않았다(HR-FR-3). */
class TokenNotConfirmedException : RuntimeException("토큰 만들기 확인 증표가 맞지 않음")

/** 토큰 만들기를 확인하는 방법(단추 글이 달라진다, 2.3). */
enum class TokenConfirmMethod { FINGERPRINT, SCREEN_LOCK, NONE }

sealed interface TokenConfirmResult {
    data class Approved(val ticket: TokenTicket) : TokenConfirmResult
    object Denied : TokenConfirmResult
    /** 화면 잠금(지문·PIN·패턴)이 하나도 없다. 토큰을 만들지 않는다. */
    object NoScreenLock : TokenConfirmResult
    /** 이미 다른 토큰 확인 창이 떠 있음. */
    object Busy : TokenConfirmResult
    object Timeout : TokenConfirmResult
}

/** PC 토큰을 만들기 전 폰에서 사람이 직접 확인하는 창(HR-FR-1). 구현 `:safety`(투명 화면 + 생체인증), 호출 `:ui`, 검사 `:auth`. */
interface TokenConfirmer {
    fun method(): TokenConfirmMethod

    /** 지문 창을 띄워 사람의 확인을 받는다. 최대 90초. 화면 잠금이 없으면 창 없이 [TokenConfirmResult.NoScreenLock]. */
    suspend fun ask(displayName: String, scopes: Set<Scope>): TokenConfirmResult

    /** 증표가 맞을 때만 참이고, **참이면 그 증표는 다시 못 쓴다**. */
    fun consume(ticket: TokenTicket, displayName: String, scopes: Set<Scope>): Boolean
}

// 연결 승인 창 — 구현 :safety(보호 화면 + 4자리 입력 + 생체인증), 호출 :auth

data class ConsentRequest(
    val requestId: String,
    /** 크게 보여 줄 것. */
    val redirectHost: String,
    /** 클라이언트가 스스로 붙인 이름 = 외부 글. "참고용" 칸에만. */
    val clientName: String,
    val requestedScopes: Set<Scope>,
    /** 사람이 입력한 4자리를 :auth가 판정. 3회 틀리면 [ConsentResult.CodeFailed]. */
    val verifyCode: (String) -> Boolean,
)

sealed interface ConsentResult {
    /** 사람이 "보기만"을 고르면 [scopes]가 좁아진다. */
    data class Approved(val scopes: Set<Scope>) : ConsentResult
    object Denied : ConsentResult
    object Timeout : ConsentResult
    object CodeFailed : ConsentResult
    /** 이미 다른 연결 승인 창이 떠 있음. */
    object Busy : ConsentResult
}

interface ConsentPresenter {
    /** 최대 120초. */
    suspend fun ask(req: ConsentRequest): ConsentResult

    /**
     * 지금 묻고 있는 **같은 요청**의 창을 다시 앞으로 가져온다(10.6의 2). 새 요청·새 숫자·새 시간을 만들지 않고 틀린 횟수도 이어진다.
     * [requestId]가 지금 요청과 다르거나, 끝났거나, 창이 이미 화면에 있으면 아무 일도 하지 않고 false.
     * 횟수와 간격은 부르는 쪽(:auth)이 센다.
     */
    fun reshow(requestId: String): Boolean
}

/** 비밀 저장소. 구현 :app(키스토어 AES-GCM). 값은 바이트 — 호출한 쪽이 다 쓰면 지운다. */
interface SecretStore {
    fun put(name: String, value: ByteArray)
    fun get(name: String): ByteArray?
    fun delete(name: String)
}

fun interface Clock {
    fun nowMs(): Long
}

/** https 공개 주소(없으면 null → OAuth 끔). 구현 :app(통로 상태에서). */
fun interface PublicUrlProvider {
    fun publicBaseUrl(): String?
}
