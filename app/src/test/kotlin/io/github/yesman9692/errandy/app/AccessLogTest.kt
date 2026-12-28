package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.mcp.AccessEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.util.concurrent.Executor

class AccessLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val direct = Executor { it.run() }
    private val now = Instant.parse("2026-12-18T00:00:00Z").toEpochMilli()
    private val day = 24L * 3600 * 1000

    private fun log(file: File, maxBytes: Long = 2_000_000) = AccessLog(file, FixedClock(now), direct, maxBytes = maxBytes)

    @Test fun writesOneLinePerEventWithoutControlCharacters() {
        val f = File(tmp.root, "access.log")
        val l = log(f)
        l.call(AccessEntry(now, "client-1", "phone_tap\nforged", "ok"))
        l.rejected(now, 403, "/mcp", 3)
        l.authFailed(now, 401, "/mcp", 7)
        val lines = f.readLines()
        assertEquals("2026-12-18T00:00:00Z\tcall\tclient-1\tphone_tap forged\tok", lines[0])
        assertEquals("2026-12-18T00:00:00Z\treject\t403\t/mcp\t3", lines[1])
        assertEquals("2026-12-18T00:00:00Z\tauth_fail\t401\t/mcp\t7", lines[2])
    }

    @Test fun dropsLinesOlderThanThirtyDays() {
        val f = File(tmp.root, "access.log")
        f.writeText("${Instant.ofEpochMilli(now - 31 * day)}\tcall\told\n${Instant.ofEpochMilli(now - 29 * day)}\tcall\tkept\n")
        log(f).rejected(now, 403, "/mcp", 1)
        val lines = f.readLines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].endsWith("kept"))
    }

    @Test fun staysUnderTheSizeLimit() {
        val f = File(tmp.root, "access.log")
        val l = log(f, maxBytes = 2_000)
        repeat(500) { l.rejected(now, 403, "/mcp", it) }
        assertTrue(f.length() < 2_200)
        assertTrue(f.readLines().last().endsWith("\t499"))
    }
}
