package io.github.yesman9692.errandy.safety.notify

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 폰 메모리 알림 보관함(V-FR-019, 옛 PC bridge의 K10 보관 규칙을 폰으로 옮김): 최근 500건·24시간, 디스크에 쓰지 않는다(앱을 다시 켜면 비워진다).
 * 들어오는 알림은 이미 정책을 지났다 — 허용 안 된 앱·자기 앱 알림은 [NotificationPipeline]이 버리고, 인증번호는 가린 뒤에 온다.
 */
class NotificationStore(private val clock: () -> Long = System::currentTimeMillis) : NotificationSink {
    private class Item(val receivedAt: Long, val ev: JSONObject)
    private val items = ArrayDeque<Item>()
    private val lock = Any()
    /** 받은 건수(내용 아님 — 시험·상태용). */
    @Volatile var receivedTotal = 0L; private set

    override fun deliver(event: JSONObject) { add(event) }

    fun add(event: JSONObject): Boolean {
        val ev = clean(event) ?: return false
        synchronized(lock) {
            expire()
            items.addLast(Item(clock(), ev))
            while (items.size > MAX_ITEMS) items.removeFirst()
            receivedTotal++
        }
        return true
    }

    /**
     * 최신순. [sinceMs] = 그 이후에 받은 것, [app] = 앱 이름·패키지 이름 일부(대소문자 무시), [limit] 기본 50·최대 200.
     * [reveal]은 꺼낼 때 한 번 더 거르는 문(검수 M-1): 넣은 뒤 허용 목록에서 빠진 앱의 알림은 null로 버리고, 가림(K7)이 다시 켜졌으면 그때 가린다.
     */
    fun query(sinceMs: Long? = null, app: String? = null, limit: Int? = null, reveal: (JSONObject) -> JSONObject? = { it }): JSONArray {
        val n = (limit ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
        val needle = app?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val out = JSONArray()
        synchronized(lock) {
            expire()
            for (it in items.reversed()) {
                if (sinceMs != null && it.receivedAt < sinceMs) continue
                if (needle != null && !((it.ev.optString("app") + " " + it.ev.optString("package")).lowercase().contains(needle))) continue
                val o = reveal(JSONObject(it.ev.toString()))?.put("received_at", iso(it.receivedAt)) ?: continue
                out.put(o)
                if (out.length() >= n) break
            }
        }
        return out
    }

    fun size(): Int = synchronized(lock) { expire(); items.size }

    /** 사람이 지울 때·서버를 끌 때(내용을 남기지 않는다). */
    fun clear() = synchronized(lock) { items.clear() }

    private fun expire() { val cut = clock() - MAX_AGE_MS; while (items.isNotEmpty() && items.first().receivedAt < cut) items.removeFirst() }

    private fun clean(e: JSONObject): JSONObject? {
        val id = e.opt("id") as? String ?: return null
        val pkg = e.opt("package") as? String ?: return null
        val o = JSONObject()
        for ((k, lim) in STR_LIMITS) (e.opt(k) as? String)?.let { o.put(k, it.take(lim)) }
        o.put("id", id.take(40)); o.put("package", pkg.take(200))
        when (val t = e.opt("time")) { is Number -> o.put("time", t.toLong()); else -> o.put("time", JSONObject.NULL) }
        o.put("can_reply", e.opt("can_reply") == true)
        return o
    }

    companion object {
        const val MAX_ITEMS = 500
        const val MAX_AGE_MS = 24 * 3600 * 1000L
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 200
        private val STR_LIMITS = linkedMapOf("app" to 60, "title" to 200, "text" to 1000, "sub_text" to 200, "conversation" to 200, "category" to 40)
        private val ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        fun iso(ms: Long): String = ISO.format(Instant.ofEpochMilli(ms).truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC)).replace("Z", "+00:00")
    }
}
