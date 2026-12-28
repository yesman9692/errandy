package io.github.yesman9692.errandy.ui.platform

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * 앱 프로세스가 뜰 때 한 번 도는 자리(내놓는 자료 없음, exported=false). :ui는 `Application`을 갖지 않으므로
 * 여기서 [SecretClipboard.clearIfDue]를 부른다 — 화면 없이 되살아난 프로세스(접근성·서버)에서도 이어서 지운다(M-1).
 */
class UiStartup : ContentProvider() {
    override fun onCreate(): Boolean {
        context?.let { SecretClipboard.clearIfDue(it, focused = false) }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
