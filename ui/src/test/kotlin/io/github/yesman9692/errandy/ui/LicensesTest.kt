package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.Licenses
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LicensesTest {
    @Test fun everyListedEntryIsShownWithItsTexts() {
        val files = mapOf(
            "licenses/app/index.tsv" to "a:b\t1.0\tx.txt,y.txt\nc:d\t2.0\ty.txt\n",
            "licenses/app/x.txt" to "Copyright\n\nline",
            "licenses/app/y.txt" to "Apache",
        )
        val app = Licenses.list(files::get).first { it.group == Licenses.Group.APP }
        assertEquals(2, app.entries!!.size)
        assertEquals(listOf("Copyright", "line", "Apache"), Licenses.text(app.group, app.entries!![0], files::get))
    }

    @Test fun missingOrBrokenListIsReportedNotThrown() {
        assertTrue(Licenses.list { null }.all { it.entries == null })
        assertNull(Licenses.parse(""))
        assertNull(Licenses.parse("name only"))
        assertNull(Licenses.parse("a\t1\t"))
        assertNull(Licenses.parse("a\t1\t../x.txt"))
        assertNull(Licenses.text(Licenses.Group.APP, Licenses.Entry("a", "1", listOf("gone.txt"))) { null })
    }

    /** 통로 묶음은 빌드해 둔 것이 있을 때 실제 파일로 본다(없으면 건너뜀). */
    @Test fun builtTunnelListsHaveNonEmptyTexts() {
        val dirs = listOf("../tunnel/jni-built/assets", "../tunnel/jni-built-ngrok/assets").map(::File).filter { it.isDirectory }
        assumeTrue(dirs.isNotEmpty())
        val read = { path: String -> dirs.map { File(it, path) }.firstOrNull { it.isFile }?.readText() }
        val listed = Licenses.list(read).filter { it.group != Licenses.Group.APP && it.entries != null }
        assertTrue(listed.isNotEmpty())
        for (l in listed) for (e in l.entries!!) assertTrue(e.name, Licenses.text(l.group, e, read)!!.isNotEmpty())
    }
}
