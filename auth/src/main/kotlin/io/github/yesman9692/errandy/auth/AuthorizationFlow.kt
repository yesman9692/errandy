package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.Scope
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

// 인가 요청 하나의 진행과 인가 코드(메모리). HTTP는 OAuthRoutes.

/** 검사를 통과한 인가 요청. */
internal class AuthorizationRequest(
    val clientId: String,
    val clientName: String,
    val redirectUri: String,
    val state: String?,
    val codeChallenge: String,
    val issuer: String,
)

/**
 * 브라우저 한 곳의 인가 진행. [id]는 그 브라우저만 안다(128비트).
 * 상태: 시작 전(4자리만 보여 줌) → [asking](폰에 승인 창) → [approved] 또는 [failed].
 */
internal class Transaction(val id: String, val request: AuthorizationRequest, val code: String, val createdAtMs: Long) {
    /** 폰의 승인 창에 넘기는 요청 ID. [id]는 브라우저만 아는 값이라 밖에 내지 않는다. */
    val consentId = Tokens.newClientId()
    // 승인 창 코루틴이 쓰고 HTTP 요청이 잠금 없이 읽는다
    @Volatile var asking = false
    /** 폰에 창을 띄운 때([asking]을 올리기 전에 적는다). */
    @Volatile var askedAtMs = 0L
    @Volatile var approved: Set<Scope>? = null
    @Volatile var approvedAtMs = 0L
    @Volatile var failed = false
    /** 브라우저에 넘긴 리다이렉트(인가 코드 포함) — 새로 고침해도 같은 곳. */
    var redirect: String? = null
    private var wrong = 0
    var codeVerified = false
        private set

    /** 승인 창이 부른다. 세 번 틀리면 뒤에 맞게 넣어도 거부한다(V-FR-008). */
    @Synchronized
    fun verify(entered: String): Boolean {
        if (wrong >= MAX_WRONG_CODES) return false
        val ok = MessageDigest.isEqual(entered.toByteArray(Charsets.UTF_8), code.toByteArray(Charsets.UTF_8))
        if (ok) codeVerified = true else wrong++
        return ok
    }

    private var reshows = 0
    private var reshownAtMs: Long? = null

    /** 다시 띄우기가 남았나(단추를 보일지). */
    @Synchronized
    fun canReshow(): Boolean = reshows < MAX_RESHOWS

    /** 다시 띄우기 한 번을 쓴다: 한 요청에 3번, 3초에 한 번(10.6의 2). 막히면 false. */
    @Synchronized
    fun takeReshow(now: Long): Boolean {
        if (reshows >= MAX_RESHOWS) return false
        reshownAtMs?.let {
            val at = minOf(it, now)   // 시계가 뒤로 가면 그때부터 다시 3초
            reshownAtMs = at
            if (now - at < RESHOW_GAP_MS) return false
        }
        reshows++
        reshownAtMs = now
        return true
    }

    /** 창을 이미 보고 있어 띄우지 않았다: 횟수는 돌려주고 간격은 그대로 둔다. */
    @Synchronized
    fun giveBackReshow() {
        if (reshows > 0) reshows--
    }

    companion object {
        const val MAX_WRONG_CODES = 3
        const val MAX_RESHOWS = 3
        const val RESHOW_GAP_MS = 3_000L
    }
}

/** 인가 코드 하나의 내용. */
internal class CodeGrant(
    val request: AuthorizationRequest,
    val scopes: Set<Scope>,
    val expiresAtMs: Long,
)

/** 이미 쓴 코드 — 다시 오면 그 코드로 만든 연결 기기를 끊는다. */
internal class UsedCode(val atMs: Long) {
    var device: ClientId? = null
    var reused = false
}

internal class AuthorizationFlow(private val clock: Clock) {
    private val random = SecureRandom()
    private val transactions = LinkedHashMap<String, Transaction>()
    private val codes = HashMap<String, CodeGrant>()
    private val used = LinkedHashMap<String, UsedCode>()
    /** 시험이 바꿔 끼운다. */
    var codeDigits: () -> String = { random.nextInt(10_000).toString().padStart(4, '0') }   // 로케일 숫자 글꼴을 타지 않게
    var consentTimeoutMs = 120_000L

    /**
     * 새 인가 요청. 꽉 찼으면 null("잠시 뒤에") — 먼저 온 요청을 밀어내지 않는다(주소만 아는 사람이 퍼부어
     * 정상 연결을 지우지 못하게). 실패로 끝난 것만 자리를 내준다.
     */
    @Synchronized
    fun begin(request: AuthorizationRequest): Transaction? {
        val now = clock.nowMs()
        transactions.values.removeAll { !it.alive(now) }
        if (transactions.size >= MAX_PENDING) {
            val done = transactions.values.firstOrNull { it.failed } ?: return null
            transactions.remove(done.id)
        }
        val t = Transaction(Tokens.newClientId(), request, codeDigits(), now)
        transactions[t.id] = t
        return t
    }

    @Synchronized
    fun find(id: String?): Transaction? = transactions[id ?: return null]?.takeIf { it.alive(clock.nowMs()) }

    private fun Transaction.alive(now: Long): Boolean = when {
        asking -> true   // 폰에 창이 떠 있는 동안은 지우지 않는다
        approved != null -> within(approvedAtMs, now, PICKUP_MS)
        failed -> within(createdAtMs, now, PENDING_MS)
        else -> within(createdAtMs, now, UNSTARTED_MS)
    }

    /** 시계가 크게 뒤로 가도 자리가 묶이지 않게 양쪽을 본다. */
    private fun within(since: Long, now: Long, ttl: Long) = now - since in -ttl until ttl

    /** 승인 창을 띄울 차례를 잡는다. 이미 띄웠거나 끝났으면 false. */
    @Synchronized
    fun startAsking(t: Transaction): Boolean {
        if (transactions[t.id] !== t || t.asking || t.approved != null || t.failed) return false
        t.askedAtMs = clock.nowMs()
        t.asking = true
        return true
    }

    /** 묻고 있는 요청의 남은 시간(창의 120초와 같은 때부터 센다). */
    fun leftMs(t: Transaction): Long = (consentTimeoutMs - (clock.nowMs() - t.askedAtMs)).coerceIn(0L, consentTimeoutMs)

    /** 승인 창의 결과. 승인이라도 4자리가 실제로 맞았어야 한다. */
    @Synchronized
    fun settle(t: Transaction, result: ConsentResult?) {
        val scopes = (result as? ConsentResult.Approved)?.scopes
        if (scopes != null && scopes.isNotEmpty() && t.codeVerified) {
            t.approvedAtMs = clock.nowMs()
            t.approved = scopes
        } else {
            t.failed = true
        }
        // 마지막에 내린다: 읽는 쪽이 "시작 전"으로 잘못 보지 않게
        t.asking = false
    }

    /** 브라우저가 승인을 가져간다: 이때 인가 코드를 만들고 60초를 센다(폰에서 승인하고 돌아오는 시간은 빼고). */
    @Synchronized
    fun redirectFor(t: Transaction): String {
        t.redirect?.let { return it }
        val (plain, hash) = Tokens.create()
        val now = clock.nowMs()
        codes.values.removeAll { now >= it.expiresAtMs }
        codes[hash] = CodeGrant(t.request, t.approved!!, now + CODE_TTL_MS)
        val url = redirectUrl(t.request, "code" to String(plain))
        plain.fill('\u0000')
        t.redirect = url
        return url
    }

    /**
     * 코드를 꺼낸다(한 번뿐 — 뒤의 검사에 떨어져도 다시 못 쓴다). 처음이면 (내용, 기록), 다시 온 코드면 (null, 기록),
     * 모르는 코드면 null.
     */
    @Synchronized
    fun take(code: String): Pair<CodeGrant?, UsedCode>? {
        val hash = Tokens.hashOf(code)
        val now = clock.nowMs()
        used.values.removeAll { now - it.atMs >= USED_MS }
        used[hash]?.let {
            it.reused = true
            return null to it
        }
        val grant = codes.remove(hash) ?: return null
        val record = UsedCode(now)
        used[hash] = record
        return grant.takeIf { now < it.expiresAtMs } to record
    }

    /** 코드로 만든 기기를 적는다. 그 사이에 같은 코드가 또 왔으면 false(부르는 쪽이 끊는다). */
    @Synchronized
    fun bind(record: UsedCode, device: ClientId): Boolean {
        record.device = device
        return !record.reused
    }

    companion object {
        const val PENDING_MS = 10 * 60_000L
        /** 단추를 안 누른 요청의 수명. 창(5분)보다 짧게: 한꺼번에 쌓인 것이 창이 열린 동안 빠지게. */
        const val UNSTARTED_MS = 2 * 60_000L
        const val PICKUP_MS = 5 * 60_000L
        const val CODE_TTL_MS = 60_000L
        const val USED_MS = 10 * 60_000L
        const val MAX_PENDING = 20

        /** PKCE S256: base64url(SHA-256(verifier)) == challenge. */
        fun pkceMatches(verifier: String, challenge: String): Boolean {
            if (verifier.length !in 43..128 || !verifier.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "-._~" }) return false
            val digest = Tokens.sha256(verifier.toByteArray(Charsets.US_ASCII))
            val encoded = Base64.getUrlEncoder().withoutPadding().encode(digest)
            return MessageDigest.isEqual(encoded, challenge.toByteArray(Charsets.UTF_8))
        }

        /** 리다이렉트 주소에 결과를 붙인다. `state`는 받은 그대로, `iss`는 우리 주소(RFC 9207). */
        fun redirectUrl(request: AuthorizationRequest, vararg params: Pair<String, String>): String =
            redirectUrl(request.redirectUri, request.state, request.issuer, *params)

        fun redirectUrl(redirectUri: String, state: String?, issuer: String, vararg params: Pair<String, String>): String {
            val all = params.toList() + listOfNotNull(state?.let { "state" to it }) + ("iss" to issuer)
            val query = all.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            return redirectUri + (if ('?' in redirectUri) "&" else "?") + query
        }
    }
}
