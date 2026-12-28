package io.github.yesman9692.errandy.safety.tools.screen

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream

/**
 * 갤러리 저장소(alpha.6 A6-FR-027): MediaStore `Pictures/Errandy`에 PNG를 쓴다. 새 권한이 필요 없다(자기 앱이 만든 항목).
 * 추상화는 이 파일 하나뿐이다(시험이 가짜로 쓰기 실패·크기 불일치를 만든다). 세 단계: `IS_PENDING=1`로 만들기 -> 쓰기 -> `IS_PENDING=0` 뒤 다시 열어 크기 확인.
 */
interface GalleryStore {
    /** 대기 항목을 만든다. 못 만들면 null. */
    fun create(displayName: String, relativePath: String): Entry?

    interface Entry {
        /** 쓰기 통로. 못 열면 null. */
        fun openForWrite(): OutputStream?
        /** `IS_PENDING=0`으로 바꿔 갤러리에 보이게 한다. 실패하면 false. */
        fun publish(): Boolean
        /** 저장된 파일 크기(바이트). 모르면 -1. */
        fun size(): Long
        /** 항목을 지운다. */
        fun delete()
    }
}

object GallerySaver {
    const val ALBUM = "Pictures/Errandy"

    sealed interface Result {
        data class Saved(val fileName: String, val bytes: Int) : Result
        object Failed : Result
    }

    /** 실패하면 항목을 남기지 않는다(`Failed`일 때 항목은 이미 지워졌다). */
    fun save(store: GalleryStore, png: ByteArray, fileName: String): Result {
        val e = try { store.create(fileName, ALBUM) } catch (_: Exception) { null } ?: return Result.Failed
        try {
            val out = e.openForWrite() ?: run { e.delete(); return Result.Failed }
            out.use { it.write(png); it.flush() }
            if (!e.publish()) { e.delete(); return Result.Failed }
            if (e.size() != png.size.toLong()) { e.delete(); return Result.Failed } // 다시 열어 크기 확인(A6-FR-027)
            return Result.Saved(fileName, png.size)
        } catch (_: Exception) {
            try { e.delete() } catch (_: Exception) {}
            return Result.Failed
        }
    }

    fun fileName(nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val f = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).apply { timeZone = zone }
        return "Errandy_" + f.format(java.util.Date(nowMs)) + ".png"
    }
}

/** 안드로이드 구현: `ContentResolver` + MediaStore(API 30+). */
class MediaStoreGallery(private val resolver: ContentResolver) : GalleryStore {
    override fun create(displayName: String, relativePath: String): GalleryStore.Entry? {
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath.ifEmpty { Environment.DIRECTORY_PICTURES })
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
        return object : GalleryStore.Entry {
            override fun openForWrite(): OutputStream? = resolver.openOutputStream(uri)
            override fun publish(): Boolean = try {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0
            } catch (_: Exception) { false }
            override fun size(): Long = try { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L } catch (_: Exception) { -1L }
            override fun delete() { try { resolver.delete(uri, null, null) } catch (_: Exception) {} }
        }
    }
}
