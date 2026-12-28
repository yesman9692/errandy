package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.mcp.AccessEntry
import java.io.File
import java.time.Instant
import java.util.concurrent.Executor

/**
 * 서버 접근 기록 `access.log`(V-FR-023, 문제 추적용, 30일). 본문·토큰·화면 글은 들어오지 않는다:
 * ① `tools/call` 한 줄 ② 인증 실패·`Host`/`Origin` 거절의 1분 묶음 한 줄.
 * 줄 = `시각\t종류\t…`. [io]는 한 줄씩 차례로 도는 실행기(서버 처리를 막지 않는다).
 */
class AccessLog(
    private val file: File,
    private val clock: Clock,
    private val io: Executor,
    private val keepMs: Long = 30L * 24 * 3600 * 1000,
    private val maxBytes: Long = 2_000_000,
) {
    private var prunedAtMs = 0L    // io 위에서만 쓴다

    fun call(e: AccessEntry) = write(e.atMs, "call", clean(e.clientId), clean(e.tool), clean(e.outcome))
    fun rejected(minuteStartMs: Long, status: Int, path: String, count: Int) = write(minuteStartMs, "reject", "$status", clean(path), "$count")
    fun authFailed(minuteStartMs: Long, status: Int, path: String, count: Int) = write(minuteStartMs, "auth_fail", "$status", clean(path), "$count")

    private fun write(atMs: Long, vararg fields: String) {
        val line = Instant.ofEpochMilli(atMs).toString() + "\t" + fields.joinToString("\t") + "\n"
        io.execute {
            runCatching {
                pruneIfDue()
                file.parentFile?.mkdirs()
                file.appendText(line)
            }
        }
    }

    /** 하루에 한 번, 또는 크기가 넘으면: 30일 지난 줄을 버리고, 그래도 크면 오래된 절반을 버린다. */
    private fun pruneIfDue() {
        val now = clock.nowMs()
        if (!file.isFile) { prunedAtMs = now; return }
        if (now - prunedAtMs < DAY_MS && file.length() <= maxBytes) return
        prunedAtMs = now
        var keep = file.readLines().filter { line ->
            val at = runCatching { Instant.parse(line.substringBefore('\t')).toEpochMilli() }.getOrNull()
            at != null && now - at < keepMs
        }
        while (keep.isNotEmpty() && keep.sumOf { it.length + 1L } > maxBytes) keep = keep.drop((keep.size + 1) / 2)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(keep.joinToString("") { it + "\n" })
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun clean(s: String): String = s.take(80).map { if (it < ' ' || it == '\u007f') ' ' else it }.joinToString("")

    private companion object { const val DAY_MS = 24L * 3600 * 1000 }
}
