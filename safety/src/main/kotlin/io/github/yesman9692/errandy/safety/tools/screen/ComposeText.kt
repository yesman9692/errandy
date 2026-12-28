package io.github.yesman9692.errandy.safety.tools.screen

import android.view.accessibility.AccessibilityNodeInfo
import io.github.yesman9692.errandy.safety.access.Win
import io.github.yesman9692.errandy.safety.tools.SendText

/** 입력 칸 하나의 사실(SA-FR-16). [showingHint]이면 [text]는 힌트이므로 글로 치지 않는다. */
class ComposeField(val visible: Boolean, val password: Boolean, val text: String, val showingHint: Boolean) {
    override fun toString() = "ComposeField(visible=$visible, password=$password)" // 글이 로그로 새지 않게(SA-FR-21)
}

/**
 * 보낼 글 읽기와 직전 대조(SA-FR-14~17). [decide]·[stable]은 안드로이드 클래스 없이 시험이 된다.
 * 읽은 글은 칸 **원문 전체**다(가림·자르기를 하지 않는다 - 승인 창 미리보기와 다른 값, SA-AC-11·14).
 */
object ComposeText {
    /**
     * 읽을 칸은 보이고, 비밀번호가 아니고, 글이 있는 입력 칸이며 **딱 하나일 때만** [SendText.Read]다(SA-FR-16).
     * 비밀번호 칸이 보이면 칸 전체를 못 읽은 것으로 본다(그 칸이 보낼 칸일 수 있다). 글 있는 칸이 없고 보이는 입력 칸이 정확히 하나면 [SendText.Empty],
     * 그 밖(칸 없음·둘 이상·둘 다 빔)은 [SendText.Unreadable]이다.
     */
    fun decide(fields: List<ComposeField>): SendText {
        val seen = fields.filter { it.visible }
        if (seen.any { it.password }) return SendText.Unreadable
        val withText = seen.filter { !it.showingHint && it.text.isNotEmpty() }
        return when {
            withText.size == 1 -> SendText.Read(withText[0].text)
            withText.size > 1 -> SendText.Unreadable
            seen.size == 1 -> SendText.Empty
            else -> SendText.Unreadable
        }
    }

    /**
     * 입력 칸에 글이 그대로 남아 있나(SA-FR-22 횟수 돌려주기). 칸을 못 읽었으면(false) 돌려주지 않는다.
     * [before]가 읽힌 글이고 지금도 같은 글이면 보내지 않은 것이다.
     */
    fun stillThere(before: SendText, now: SendText): Boolean = before is SendText.Read && now is SendText.Read && SendText.same(before.text, now.text)

    private const val MAX_NODES = 600
    private const val MAX_DEPTH = 40

    /** 대상 창의 보이는 입력 칸들을 읽는다. 창이 없거나 나무를 끝까지 못 봤으면 [SendText.Unreadable]. 비밀번호 칸은 글을 읽지 않는다. */
    fun read(win: Win?): SendText {
        val root = win?.root ?: return SendText.Unreadable
        val out = ArrayList<ComposeField>()
        var count = 0
        var cut = false
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (cut) return
            if (depth > MAX_DEPTH || ++count > MAX_NODES) { cut = true; return }
            if (!n.isVisibleToUser) return
            if (n.isEditable) {
                val pw = n.isPassword
                val hint = !pw && n.isShowingHintText
                out += ComposeField(true, pw, if (pw || hint) "" else n.text?.toString().orEmpty(), hint)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        try { walk(root, 0) } catch (e: Exception) { return SendText.Unreadable }
        return if (cut) SendText.Unreadable else decide(out)
    }
}
