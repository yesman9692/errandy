package io.github.yesman9692.errandy.app.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportTest {
    @Test fun redactsHeadersTokensAndLongKeys() {
        val s = CrashReport.redact(
            "bad Authorization: Bearer abcDEF123_-xyz end tok=abc123 key ABCDEFGHIJKLMNOPQRSTUVWXYZabcdef0123456789 " +
                "{\"refresh_token\":\"r.short.value\"} header Bearer zzz.yyy.xxx ok",
        )
        assertFalse(s.contains("abcDEF123")); assertFalse(s.contains("abc123")); assertFalse(s.contains("ABCDEFGHIJKLMNOP"))
        assertFalse(s.contains("r.short.value")); assertFalse(s.contains("zzz.yyy"))
        assertTrue(s.contains("bad")); assertTrue(s.contains("ok"))
    }

    @Test fun formatKeepsClassAndFrameButHidesSecretInMessage() {
        val e = IllegalStateException("token=SECRETVALUE boom")
        val s = CrashReport.format("main", e, 0L, "1.0.0-alpha.0")
        assertTrue(s.contains("IllegalStateException")); assertTrue(s.contains("CrashReportTest")); assertTrue(s.contains("v1.0.0-alpha.0"))
        assertFalse(s.contains("SECRETVALUE"))
    }

    @Test fun entriesAreCapped() {
        val big = CrashReport.format("t", RuntimeException("x ".repeat(20000)), 0L, "v")
        assertTrue(big.length <= CrashReport.MAX_ENTRY_CHARS)
    }

    @Test fun appendKeepsNewestWhenOverLimit() {
        var all = ""
        repeat(10) { i -> all = CrashReport.append(all, "entry$i " + "y ".repeat(2500)) }
        assertTrue(all.length <= CrashReport.MAX_TOTAL_CHARS)
        assertTrue(all.contains("entry9")); assertFalse(all.contains("entry0"))
        assertEquals("a\n\nb", CrashReport.append("a", "b"))
    }
}
