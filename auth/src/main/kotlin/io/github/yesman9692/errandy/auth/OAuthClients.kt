package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64
import java.util.concurrent.Semaphore

// OAuth 클라이언트 확인: ① CIMD(`client_id`가 메타데이터 문서 주소 — Claude가 우선 쓰는 방식) ② 동적 등록(DCR).

internal class OAuthClient(val name: String, val redirectUris: List<String>)

/** 리다이렉트 주소 허용 목록(V-FR-007): claude.ai 콜백과 루프백(`localhost`·`127.0.0.1`, 임의 포트)뿐. */
internal object Redirects {
    const val CLAUDE_CALLBACK = "https://claude.ai/api/mcp/auth_callback"
    private const val MAX_LENGTH = 500
    private val loopbackAuthority = Regex("^(localhost|127\\.0\\.0\\.1)(?::([0-9]{1,5}))?$")

    private class Loopback(val host: String, val path: String, val query: String?)

    private fun loopback(uri: String): Loopback? {
        if (uri.length > MAX_LENGTH || uri.any { it <= ' ' || it == '\\' || it.code >= 127 }) return null
        val u = runCatching { URI(uri) }.getOrNull() ?: return null
        if (u.scheme != "http" || u.rawFragment != null) return null
        val m = loopbackAuthority.matchEntire(u.rawAuthority ?: return null) ?: return null
        val port = m.groupValues[2]
        if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
        return Loopback(m.groupValues[1], u.rawPath.orEmpty(), u.rawQuery)
    }

    fun allowed(uri: String): Boolean = uri == CLAUDE_CALLBACK || loopback(uri) != null

    /** 등록된 주소와 글자 그대로 같거나, 루프백이면 포트만 다른 것(RFC 8252 7.3). */
    fun matches(requested: String, registered: String): Boolean {
        if (requested == registered) return true
        val a = loopback(requested) ?: return false
        val b = loopback(registered) ?: return false
        return a.host == b.host && a.path == b.path && a.query == b.query
    }

    /** 승인 창에 크게 보여 줄 호스트. 허용 목록을 통과한 주소에만 부른다. */
    fun host(uri: String): String = URI(uri).host
}

/** 메타데이터 문서 가져오기(막는 호출). 200이 아니거나 크거나 실패하면 null. */
internal fun interface MetadataFetcher {
    fun fetch(url: String): ByteArray?
}

internal class HttpsMetadataFetcher : MetadataFetcher {
    override fun fetch(url: String): ByteArray? = runCatching {
        // 부르는 쪽([OAuthClients])이 전체 마감을 지킨다. 여기서는 버려진 가져오기가 오래 남지 않게만 한다
        val deadline = System.nanoTime() + OAuthClients.FETCH_DEADLINE_MS * 1_000_000L
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "Errandy")
            if (c.responseCode != 200) return@runCatching null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            c.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES || System.nanoTime() > deadline) return@runCatching null
                }
            }
            out.toByteArray()
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    companion object {
        const val TIMEOUT_MS = 4_000
        const val MAX_BYTES = 5 * 1024
    }
}

/** 지금은 문서를 가지러 갈 자리가 없다 — "모르는 앱"이 아니라 "잠시 뒤에". */
internal class ClientLookupBusy : RuntimeException()

internal class OAuthClients(private val clock: Clock, private val signer: Signer, private val unnamed: () -> String) {
    /** 시험이 바꿔 끼운다. */
    var fetcher: MetadataFetcher = HttpsMetadataFetcher()
    var fetchDeadlineMs = FETCH_DEADLINE_MS

    private class Cached(val client: OAuthClient?, val atMs: Long)

    private fun lru(max: Int) = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?) = size > max
    }

    // 성공과 실패를 따로 둔다: 아무 주소나 들이부어도 성공한 사본이 밀려나지 않게. 세 표 모두 [inFlight] 잠금
    private val found = lru(8)
    private val missed = lru(64)
    private val inFlight = HashMap<String, Deferred<OAuthClient?>>()
    /** 내장 사본이 없는 주소를 동시에 가지러 가는 자리. Anthropic 두 문서는 주소마다 1개라 따로 센다. */
    private val otherSlots = Semaphore(MAX_OTHER_FETCHES)
    /** 그 밖 주소는 분당 횟수도 묶는다: 없는 경로를 바꿔 가며 보내 폰이 claude.ai를 계속 부르게 하지 못하게. */
    private val otherRate = KeyedRate(clock, limit = OTHER_PER_MINUTE, windowMs = 60_000L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * `client_id` → 클라이언트. 모르면 null. **주소형이면 밖으로 요청이 나가므로** "새 연결 받기" 창이 열려 있을 때만 부른다.
     *
     * 주소형은 `https://claude.ai/...`만 받는다: 돌아갈 수 있는 곳이 claude.ai와 루프백뿐이라(V-FR-007) 다른 곳의
     * 문서를 읽을 까닭이 없고, 남이 폰에게 아무 주소나 부르게 하는 길(SSRF)이 없어진다. 다른 클라이언트는 동적 등록.
     *
     * 그 밖 주소를 가지러 갈 동시·분당 한도가 차면 [ClientLookupBusy].
     */
    suspend fun resolve(clientId: String): OAuthClient? =
        if (clientId.startsWith(DCR_PREFIX)) registered(clientId) else document(clientId)

    private suspend fun document(url: String): OAuthClient? {
        if (!isClaudeDocumentUrl(url)) return null
        val pending = synchronized(inFlight) {
            val now = clock.nowMs()
            found[url]?.takeIf { now - it.atMs in 0 until CACHE_MS }?.let { return it.client }
            missed[url]?.takeIf { now - it.atMs in 0 until MISS_MS }?.let { return it.client }
            inFlight.getOrPut(url) { load(url) }   // 같은 주소는 한 번에 하나만
        }
        return pending.await()
    }

    /** 가져오기 하나. 부른 쪽이 떠나도 끝까지 가서 결과를 적는다. [inFlight] 잠금 안에서만 부른다. */
    private fun load(url: String): Deferred<OAuthClient?> {
        val known = url in BUILT_IN
        if (!known) {
            if (!otherSlots.tryAcquire()) throw ClientLookupBusy()
            if (otherRate.record("other") > 0) {
                otherSlots.release()
                throw ClientLookupBusy()
            }
        }
        // 마감이 지나도 이 호출은 혼자 끝나며, 끝날 때까지 자리를 쥔다(버려진 호출이 쌓이지 않게)
        val bytes = scope.async {
            try {
                runCatching { fetcher.fetch(url) }.getOrNull()
            } finally {
                if (!known) otherSlots.release()
            }
        }
        return scope.async {
            val body = withTimeoutOrNull(fetchDeadlineMs) { bytes.await() }   // 연결부터 끝까지 마감 하나
            // 못 가져오면 내장 사본(Anthropic 두 문서뿐), 가져왔는데 틀린 문서면 거부
            val client = if (body == null) BUILT_IN[url] else runCatching { parseDocument(url, body) }.getOrNull()
            synchronized(inFlight) {
                val cache = if (body != null && client != null) found else missed
                cache[url] = Cached(client, clock.nowMs())
                inFlight.remove(url)
            }
            client
        }
    }

    private fun parseDocument(url: String, bytes: ByteArray): OAuthClient? {
        val o = runCatching { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) }.getOrNull() as? JsonObject ?: return null
        if (o["client_id"].text() != url) return null
        if ("client_secret" in o || "client_secret_expires_at" in o) return null
        val auth = o["token_endpoint_auth_method"]
        if (auth != null && auth.text() != "none") return null
        val grants = o["grant_types"]
        if (grants != null && (grants as? JsonArray)?.none { it.text() == "authorization_code" } != false) return null
        val uris = (o["redirect_uris"] as? JsonArray)?.mapNotNull { it.text() } ?: return null
        if (uris.isEmpty() || uris.size > 20) return null
        return OAuthClient(DeviceRegistry.cleanName(o["client_name"].text() ?: "claude.ai", unnamed()), uris)
    }

    /**
     * 동적 등록: 서버에 표를 두지 않고 내용과 서명을 `client_id`에 담는다(재시작해도 살아 있고 넘치지 않는다).
     * [redirectUris]는 부르는 쪽이 허용 목록으로 걸러서 준다.
     */
    fun register(name: String, redirectUris: List<String>): String {
        val body = buildJsonObject {
            put("n", DeviceRegistry.cleanName(name, unnamed()))
            putJsonArray("r") { redirectUris.forEach { add(it) } }
        }.toString()
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
        return "$DCR_PREFIX$payload.${signer.sign(DCR_PREFIX + payload)}"
    }

    private fun registered(clientId: String): OAuthClient? {
        if (clientId.length > MAX_CLIENT_ID) return null
        val dot = clientId.lastIndexOf('.')
        if (dot <= DCR_PREFIX.length) return null
        if (!signer.verify(clientId.substring(0, dot), clientId.substring(dot + 1))) return null
        return runCatching {
            val json = String(Base64.getUrlDecoder().decode(clientId.substring(DCR_PREFIX.length, dot)), Charsets.UTF_8)
            val o = Json.parseToJsonElement(json) as JsonObject
            OAuthClient(o.getValue("n").text()!!, (o.getValue("r") as JsonArray).map { it.text()!! })
        }.getOrNull()
    }

    companion object {
        const val DCR_PREFIX = "d."
        const val MAX_CLIENT_ID = 4_000
        private const val CACHE_MS = 10 * 60_000L
        /** 실패(못 가져옴·틀린 문서)를 기억하는 시간. */
        private const val MISS_MS = 60_000L
        const val MAX_OTHER_FETCHES = 2
        const val OTHER_PER_MINUTE = 5
        /** 문서 하나를 기다리는 전체 시간(이름 찾기·연결·읽기 포함). */
        const val FETCH_DEADLINE_MS = 5_000L

        const val CLAUDE_CODE_ID = "https://claude.ai/oauth/claude-code-client-metadata"
        const val CLAUDE_AI_ID = "https://claude.ai/oauth/mcp-oauth-client-metadata"

        /** 2026-12-18에 가져와 확인한 두 문서의 사본. */
        private val BUILT_IN = mapOf(
            CLAUDE_CODE_ID to OAuthClient("Claude Code", listOf("http://localhost/callback", "http://127.0.0.1/callback")),
            CLAUDE_AI_ID to OAuthClient("Claude", listOf(Redirects.CLAUDE_CALLBACK)),
        )

        fun isClaudeDocumentUrl(url: String): Boolean {
            if (url.length > 200 || url.any { it <= ' ' || it.code >= 127 || it == '\\' || it == '%' }) return false
            val u = runCatching { URI(url) }.getOrNull() ?: return false
            val path = u.rawPath ?: return false
            return u.scheme == "https" && u.rawAuthority == "claude.ai" && u.rawQuery == null && u.rawFragment == null &&
                path.length > 1 && path.split('/').none { it == "." || it == ".." }
        }
    }
}

/** 글자 값만(수·불·null·객체는 null). */
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
