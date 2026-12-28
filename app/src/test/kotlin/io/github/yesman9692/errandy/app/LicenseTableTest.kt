package io.github.yesman9692.errandy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 사람이 확인한 라이선스 표(app/licenses/jvm.tsv)의 꼴과 글 파일. 실제 의존 목록과의 대조는 verifyLicensesRelease가 한다. */
class LicenseTableTest {
    private val rows = File("licenses/jvm.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }

    @Test
    fun everyRowIsCompleteAndPointsToANonEmptyText() {
        assertTrue(rows.isNotEmpty())
        for (r in rows) {
            assertEquals(r.firstOrNull(), 7, r.size)
            assertTrue(r[0], r[1].isNotBlank() && r[2].isNotBlank())
            assertTrue("${r[0]}: 저작권 줄·만든 곳·주소 중 하나는 있어야 한다", listOf(r[3], r[4], r[5]).any { it.isNotBlank() })
            assertTrue(r[0], File("licenses/text/${r[6]}").readText().isNotBlank())
        }
        assertEquals("같은 이름이 두 줄", rows.size, rows.map { it[0] }.toSet().size)
    }
}
