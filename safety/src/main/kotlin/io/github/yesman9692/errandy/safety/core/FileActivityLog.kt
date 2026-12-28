package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ActivityLog
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 작업 기록(V-FR-040·V-FR-044): 파일 한 줄에 한 건, 30일·2,000줄까지. 줄마다 앞 줄 해시를 담는 사슬이라 파일이 나중에 고쳐졌는지 [verifyChain]으로 검사한다.
 * 담는 것: 시각·연결 기기 이름·한 일(공개 도구 또는 사건)·결과·나가는 동작 종류·금액. 보낸 글·받는 사람·화면 글은 받지도 않는다(계약 [ActivityEntry]에 칸이 없다).
 * :auth도 연결 사건("연결 승인"·"연결 끊김")을 같은 곳에 쓴다.
 */
class FileActivityLog(
    private val file: File,
    private val keep: Int = 2000,
    private val maxAgeMs: Long = 30L * 24 * 3600 * 1000,
    private val clock: () -> Long = System::currentTimeMillis,
) : ActivityLog {
    private val lock = Any()
    /** 마지막 줄 해시와 줄 수(처음 쓸 때 파일에서 한 번 읽는다). 평소에는 한 줄 덧붙이기만 한다(검수 M-2). */
    private var lastHash: String? = null
    private var lines = -1
    private var oldestAt = Long.MAX_VALUE

    private fun loadState() {
        if (lines >= 0) return
        val all = readLines()
        lines = all.size
        lastHash = all.lastOrNull()?.let { try { JSONObject(it).optString("h") } catch (_: Exception) { "" } } ?: ""
        oldestAt = all.firstOrNull()?.let { try { JSONObject(it).optLong("t") } catch (_: Exception) { 0L } } ?: Long.MAX_VALUE
    }

    override fun append(e: ActivityEntry) = synchronized(lock) {
        loadState()
        val prev = lastHash ?: ""
        val o = JSONObject().put("t", e.atMs)
        e.clientName?.let { o.put("c", clip(it, 80)) }
        o.put("a", clip(e.action, 60)).put("o", clip(e.outcome, 40))
        e.outKind?.let { o.put("k", clip(it, 20)) }
        e.money?.let { o.put("v", it.amount.toPlainString()).put("u", it.currency) }
        o.put("p", prev).put("h", hash(prev, o))
        try {
            file.parentFile?.mkdirs()
            java.io.FileOutputStream(file, true).use { it.write((o.toString() + "\n").toByteArray(Charsets.UTF_8)) }
            lastHash = o.optString("h"); lines++
            if (lines == 1) oldestAt = e.atMs
        } catch (_: Exception) { return@synchronized }
        // 정리는 가끔만: 줄 수가 한도의 1.25배를 넘거나 가장 오래된 줄이 보관 기간을 넘었을 때. 임시 파일에 쓴 뒤 이름 바꾸기(중간에 죽어도 기록·사슬 유지)
        if (lines > keep + keep / 4 || oldestAt < clock() - maxAgeMs) compact()
    }

    private fun compact() {
        val cut = clock() - maxAgeMs
        val kept = readLines().filter { l -> (try { JSONObject(l).optLong("t") } catch (_: Exception) { 0L }) >= cut }.takeLast(keep)
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            lines = kept.size
            oldestAt = kept.firstOrNull()?.let { try { JSONObject(it).optLong("t") } catch (_: Exception) { 0L } } ?: Long.MAX_VALUE
        } catch (_: Exception) {}
    }

    override fun recent(limit: Int): List<ActivityEntry> = synchronized(lock) {
        readLines().asReversed().take(limit.coerceAtLeast(0)).mapNotNull { l ->
            try {
                val o = JSONObject(l)
                ActivityEntry(o.optLong("t"), o.optString("c").ifEmpty { null }, o.optString("a"), o.optString("o"),
                    o.optString("k").ifEmpty { null }, moneyOf(o))
            } catch (_: Exception) { null }
        }
    }

    /** 옛 줄의 `m`은 늘 원이었으므로 KRW로 읽는다(옛 줄은 고쳐 쓰지 않는다 - 해시 사슬). */
    private fun moneyOf(o: JSONObject): MoneyValue? = when {
        o.has("v") || o.has("u") -> MoneyValue.parse(o.optString("v"), o.optString("u"))
        o.has("m") -> MoneyValue(java.math.BigDecimal.valueOf(o.optLong("m")), "KRW")
        else -> null
    }

    /** 사슬 검사: 남아 있는 줄들이 서로 이어지고 각 줄의 해시가 내용과 맞나(앞쪽이 잘려 나간 것은 정상). */
    fun verifyChain(): Boolean = synchronized(lock) {
        var prev: String? = null
        for (l in readLines()) {
            val o = try { JSONObject(l) } catch (_: Exception) { return false }
            val h = o.optString("h"); val p = o.optString("p")
            if (prev != null && p != prev) return false
            val body = JSONObject(l).apply { remove("h") }
            if (hash(p, body.apply { remove("p") }) != h) return false
            prev = h
        }
        true
    }

    private fun readLines(): List<String> = try { if (file.exists()) file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList() } catch (_: Exception) { emptyList() }

    private fun clip(s: String, max: Int): String = s.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(max)

    private fun hash(prev: String, o: JSONObject): String {
        val body = JSONObject(o.toString()).apply { remove("h"); remove("p") }.toString()
        val d = MessageDigest.getInstance("SHA-256").digest((prev + "|" + body).toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }
}
