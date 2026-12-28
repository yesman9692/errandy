package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.TimeZone

/** alpha.6 M6: 갤러리 저장(A6-FR-027, A6-AC-025·026) - 쓰기 실패·공개 실패·크기 불일치면 항목이 남지 않는다. */
class GallerySaverTest {
    private class FakeStore(
        var failCreate: Boolean = false, var failWrite: Boolean = false, var failPublish: Boolean = false, var sizeOffset: Long = 0,
    ) : GalleryStore {
        val created = ArrayList<FakeEntry>()
        override fun create(displayName: String, relativePath: String): GalleryStore.Entry? {
            if (failCreate) return null
            return FakeEntry(displayName, relativePath).also { created += it }
        }
        inner class FakeEntry(val name: String, val path: String) : GalleryStore.Entry {
            val data = ByteArrayOutputStream(); var published = false; var deleted = false
            override fun openForWrite(): OutputStream? = object : OutputStream() {
                override fun write(b: Int) { if (failWrite) throw IOException("disk full"); data.write(b) }
                override fun write(b: ByteArray, off: Int, len: Int) { if (failWrite) throw IOException("disk full"); data.write(b, off, len) }
            }
            override fun publish(): Boolean { if (failPublish) return false; published = true; return true }
            override fun size(): Long = data.size().toLong() + sizeOffset
            override fun delete() { deleted = true }
        }
    }
    private val png = ByteArray(1234) { it.toByte() }

    @Test fun savesToTheErrandyAlbumAndVerifiesSize() {
        val s = FakeStore()
        val r = GallerySaver.save(s, png, "Errandy_20261220_153012.png")
        assertTrue(r is GallerySaver.Result.Saved)
        val e = s.created.single()
        assertEquals("Pictures/Errandy", e.path); assertTrue(e.published); assertTrue(!e.deleted); assertEquals(1234, e.data.size())
    }

    @Test fun everyFailureLeavesNoItem() {
        for (s in listOf(FakeStore(failWrite = true), FakeStore(failPublish = true), FakeStore(sizeOffset = -1))) {
            assertEquals(GallerySaver.Result.Failed, GallerySaver.save(s, png, "x.png"))
            assertTrue("항목을 지웠다", s.created.single().deleted)
        }
        assertEquals(GallerySaver.Result.Failed, GallerySaver.save(FakeStore(failCreate = true), png, "x.png"))
    }

    @Test fun fileNameIsErrandyTimestampPng() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals("Errandy_20261220_153012.png", GallerySaver.fileName(1_797_780_612_000L, utc))
    }
}
