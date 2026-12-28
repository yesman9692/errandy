package io.github.yesman9692.errandy.safety.tools.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.github.yesman9692.errandy.safety.access.Win

/**
 * 누르는 창의 요소 나무를 [TextScene]으로 읽는다(돈 창의 글자 대조용): 화면 밖으로 스크롤된 요소까지 전체. 비밀번호 칸은 글자를 읽지 않는다.
 * 판정에만 쓰고 어디에도 저장하지 않는다. 돈이라고 답한 누름에서만 부른다(누르기 한 번에 한 번).
 */
object WindowText {
    const val MAX_NODES = 1500
    private const val MAX_DEPTH = 60

    /** [pkg] 앱의 창들(대상 창 목록 [wins] 가운데)의 요소를 읽는다. 창이 없거나 요소를 못 가져오면 `noNodes`(못 읽음, 닫힌 쪽). */
    fun read(wins: List<Win>, pkg: String?, winId: Int?): TextScene {
        val mine = wins.filter { it.pkg == pkg && it.root != null }
        if (pkg == null || mine.isEmpty()) return TextScene(emptyList(), noNodes = true, windowId = winId)
        val out = ArrayList<TextNode>()
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int, win: Int, inClickable: Boolean = false) {
            if (depth > MAX_DEPTH || out.size >= MAX_NODES) return
            n.getBoundsInScreen(r)
            val pw = n.isPassword
            val t = if (pw) "" else n.text?.toString().orEmpty()
            val d = if (pw) "" else n.contentDescription?.toString().orEmpty()
            if (t.isNotBlank() || d.isNotBlank() || n.isEditable)
                out += TextNode(t, d, n.className?.toString().orEmpty(), n.isEditable, r.left, r.top, r.right, r.bottom, n.isVisibleToUser, clickable = inClickable || n.isClickable, windowId = win, hint = n.isShowingHintText)
            for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; walk(c, depth + 1, win, inClickable || n.isClickable) }
        }
        for (w in mine) { try { walk(w.root!!, 0, w.id) } catch (_: Exception) { /* 못 읽은 창은 건너뜀 - 요소가 모자라면 못 읽음으로 판정된다 */ } }
        return TextScene(out, noNodes = out.isEmpty(), windowId = winId ?: mine.first().id)
    }
}
