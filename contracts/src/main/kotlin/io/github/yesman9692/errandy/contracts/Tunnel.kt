package io.github.yesman9692.errandy.contracts

// ── 4. 통로 — 구현 :tunnel, 호출 :app·:ui ──

enum class ChannelKind { NGROK, CLOUDFLARE_QUICK, WIFI, VPN, USER_TUNNEL, CLOUDFLARE_NAMED }

data class BindCandidate(val kind: ChannelKind, val address: String, val interfaceName: String)

data class ChannelConfig(
    val kind: ChannelKind,
    val port: Int,
    /** WIFI·VPN: 후보 중 하나. */
    val bindAddress: String? = null,
    /** USER_TUNNEL: https 주소. */
    val userPublicUrl: String? = null,
    /** NGROK: 인증 토큰, CLOUDFLARE_NAMED: 터널 토큰 — [SecretStore]의 이름(값이 아니라 이름만). */
    val secretRef: String? = null,
)

sealed interface ChannelState {
    object Off : ChannelState
    data class Starting(val kind: ChannelKind) : ChannelState
    data class Up(val kind: ChannelKind, val bindAddress: String, val port: Int, val publicBaseUrl: String?) : ChannelState
    /** [reason]은 [TunnelErrors]의 값. [detail]은 업체 오류 번호(숫자만, 있을 때만) — 화면 글 끝에 붙는다. */
    data class Failed(val kind: ChannelKind, val reason: String, val detail: String? = null) : ChannelState
}

/** [ChannelState.Failed.reason] 값(닫힌 목록). 화면 안내 문구는 :ui가 이 코드별로 만든다. */
object TunnelErrors {
    const val PORT_IN_USE = "port_in_use"                 // 포트를 이미 다른 프로그램이 씀
    const val NO_INTERFACE = "no_interface"               // 고른 와이파이·VPN 인터페이스 주소가 없음(꺼짐·바뀜)
    const val BAD_PUBLIC_URL = "bad_public_url"           // 직접 띄운 통로 주소가 https가 아니거나 형식이 틀림
    const val SECRET_MISSING = "secret_missing"           // ngrok·고정 터널 토큰이 저장돼 있지 않음
    const val AUTH_REJECTED = "auth_rejected"             // 업체가 토큰을 거절(틀림·폐기됨)
    const val QUOTA_EXCEEDED = "quota_exceeded"           // 업체 무료 한도 초과
    const val ADDRESS_IN_USE = "address_in_use"           // 같은 고정 주소를 다른 곳에서 쓰는 중(ngrok 334) — 그쪽을 끄면 저절로 다시 이어진다
    const val AGENT_LIMIT = "agent_limit"                 // 계정 하나에서 켤 수 있는 ngrok 수를 넘음(ngrok 108) — 하나를 끄면 저절로 다시 이어진다
    const val RATE_LIMITED = "rate_limited"               // 빠른 터널 발급이 잠시 막힘(요청이 너무 잦음) - 몇 분 뒤 다시 하면 풀림
    const val BINARY_MISSING = "binary_missing"           // 내장 터널 프로그램·라이브러리가 APK에 없음
    const val START_FAILED = "start_failed"               // 터널 프로그램이 뜨지 못함
    const val PROCESS_DIED = "process_died"               // 떠 있던 터널 프로그램이 죽음(재시작 규칙 대상)
    const val NETWORK = "network"                         // 인터넷 연결 없음·업체에 닿지 않음
    const val TIMEOUT = "timeout"                         // 정해진 시간 안에 공개 주소를 못 받음
    const val UNSUPPORTED = "unsupported"                 // 이 기기·이 빌드에서 지원하지 않는 통로
    const val INTERNAL = "internal"

    val ALL: Set<String> = setOf(
        PORT_IN_USE, NO_INTERFACE, BAD_PUBLIC_URL, SECRET_MISSING, AUTH_REJECTED, QUOTA_EXCEEDED, ADDRESS_IN_USE, AGENT_LIMIT, RATE_LIMITED,
        BINARY_MISSING, START_FAILED, PROCESS_DIED, NETWORK, TIMEOUT, UNSUPPORTED, INTERNAL,
    )
}

interface TunnelController {
    fun supported(): Set<ChannelKind>
    fun bindCandidates(): List<BindCandidate>
    /** 서버가 묶을 주소를 정하고(127.0.0.1 또는 후보), 필요하면 터널 프로그램을 띄운다. */
    suspend fun start(cfg: ChannelConfig): ChannelState
    suspend fun stop()
    fun state(): ChannelState
    fun addListener(l: (ChannelState) -> Unit)
    fun removeListener(l: (ChannelState) -> Unit)
    /** 앱이 직접 센 이번 달 사용량(V-FR-049). ngrok일 때만 값이 있고 그 밖에는 null. (M0 추가) */
    fun usage(): TunnelUsage? = null
    /** 마지막으로 공개 주소가 바뀐 일(V-AC-072 홈 안내). 바뀐 적이 없으면 null. (M6 추가) */
    fun lastUrlChange(): UrlChange? = null
}

/** 공개 주소가 [previousUrl]에서 [currentUrl]로 바뀌었다 — claude.ai 커넥터·Claude Code를 새 주소로 다시 등록해야 한다(V-FR-050). (M6 추가)
 *
 * ⚠️[currentUrl]은 통로가 알려 준 순간의 값이라 **서버가 그 주소로 다시 뜨기 전**일 수 있다. 접속 주소로 화면에 내거나
 * 복사시키는 데 쓰지 말고 [TunnelController.state]의 `Up`을 쓴다(그 값은 서버가 뜬 뒤에만 나온다).
 */
data class UrlChange(val kind: ChannelKind, val previousUrl: String, val currentUrl: String, val atMs: Long)

/** 내장 터널의 이번 달 사용량과 무료 한도(V-FR-049). [warn]은 어느 쪽이든 80% 이상(V-AC-075). (M0 추가) */
data class TunnelUsage(
    val periodStartMs: Long,
    val requests: Long,
    val bytesOut: Long,
    val requestLimit: Long?,
    val bytesOutLimit: Long?,
) {
    val warn: Boolean
        get() = (requestLimit != null && requests * 5 >= requestLimit * 4) || (bytesOutLimit != null && bytesOut * 5 >= bytesOutLimit * 4)
}

// ── 5. HTTP 서버 — 구현 :mcp, 호출 :app ──
// (Ktor 타입이 들어가는 P2↔P3 이음매는 설계서 7.4.1에 고정 — :contracts에는 Ktor를 넣지 않는다)

data class ServerConfig(val bindAddress: String, val port: Int, val publicBaseUrl: String?, val allowedOrigins: Set<String>)

sealed interface ServerState {
    object Stopped : ServerState
    data class Running(val bindAddress: String, val port: Int) : ServerState
    data class Failed(val reason: String) : ServerState
}

interface ServerControl {
    suspend fun start(cfg: ServerConfig)
    suspend fun stop()
    fun state(): ServerState
    fun addListener(l: (ServerState) -> Unit)
    fun removeListener(l: (ServerState) -> Unit)
}
