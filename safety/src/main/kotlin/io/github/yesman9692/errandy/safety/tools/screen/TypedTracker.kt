package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.PromptLines
import io.github.yesman9692.errandy.safety.tools.OutKind

/**
 * 승인 창 "내용:" 줄에 보일 글(마지막에 넣은 칸의 앞부분)을 기억한다. 뜻을 정하는 규칙이 아니다 - 폰은 칸이 어떤 칸인지 짐작하지 않고,
 * 보내기·게시라고 Claude가 답한 누름의 창에 마지막으로 넣은 글을 보여 줄 뿐이다. 글은 응답·작업 기록에 싣지 않는다(V-FR-040).
 * 내보낸 뒤에는 그 칸이 비었음을 확인한 칸만 잊는다.
 */
class TypedTracker {
    private companion object { const val PREVIEW_SHOWN = 100 }

    /** [snapshot]은 넣을 때의 글, [readText]는 칸의 지금 글을 다시 읽는 방법, [partial]은 snapshot이 덧붙인 조각이라는 뜻, [sent]는 이 칸의 글이 이미 나갔다는 뜻. */
    private class Field(
        val pkg: String, val isEmpty: (() -> Boolean?)?,
        val snapshot: String? = null, val readText: (() -> String?)? = null, val partial: Boolean = false, var sent: Boolean = false,
    )
    private val writing = LinkedHashMap<String, Field>() // 칸 열쇠 -> 칸 (마지막에 입력한 칸이 맨 뒤)
    /** 앱마다 마지막으로 글을 넣은 칸의 열쇠. */
    private val lastTypedKey = HashMap<String, String>()
    private var releasePending = false

    /**
     * @param isEmpty 그 칸이 지금 비었는지 다시 읽는 방법(true 비었음·false 글 있음·null 모름)
     * @param preview 넣을 때의 글. 비밀번호 칸은 null로 준다.
     * @param readText 그 칸의 지금 글을 다시 읽는 방법. 읽을 수 없으면 null.
     * @param partial [preview]가 칸 전체가 아니라 덧붙인 조각일 때 true
     */
    fun onTyped(
        pkg: String?, textEmpty: Boolean, fieldKey: String = "", isEmpty: (() -> Boolean?)? = null,
        preview: String? = null, readText: (() -> String?)? = null, partial: Boolean = false,
    ) {
        synchronized(writing) {
            if (pkg != null) lastTypedKey[pkg] = fieldKey
            if (textEmpty) writing.remove(fieldKey)
            else if (pkg != null) { writing.remove(fieldKey); writing[fieldKey] = Field(pkg, isEmpty, preview, readText, partial) }
        }
    }

    /** 인증번호 가림(K7)을 거치는 함수와, 조각이면 표시를 붙이는 함수. 둘 다 이름 있는 필수 묶음이다. */
    class PreviewStyle(val redact: (String) -> String, val markPartial: (String) -> String)

    /**
     * [pkg] 앱의 가장 최근에 글을 넣은 칸의 앞 100자. 칸을 지금 다시 읽은 값을 쓰고, 못 읽으면 넣을 때의 글. 가린 뒤에 자른다.
     * 이미 내보낸 칸·비밀번호 칸·비어 있는 칸이면 null.
     */
    fun previewFor(pkg: String?, style: PreviewStyle): String? {
        val f = synchronized(writing) { pkg?.let { p -> lastTypedKey[p]?.let { k -> writing[k]?.takeIf { it.pkg == p } } } } ?: return null
        if (f.sent) return null
        val live = try { f.readText?.invoke() } catch (e: Exception) { null }
        val (raw, partial) = when {
            live != null -> live to false
            f.snapshot != null -> f.snapshot to f.partial
            else -> return null
        }
        val shown = try { style.redact(raw) } catch (e: Exception) { return null }
        val clean = PromptLines.clean(shown, PREVIEW_SHOWN) ?: return null
        return if (partial) style.markPartial(clean) else clean
    }

    /** 지금 화면에 보이는 앱들. 이 집합에 없는 앱의 기억만 지운다. */
    fun onVisible(pkgs: Set<String>) {
        synchronized(writing) { writing.entries.removeAll { it.value.pkg !in pkgs }; lastTypedKey.keys.retainAll(pkgs) }
    }

    /** 나가는 동작(보내기·게시)이 실행됐다. 실제로 잊는 것은 실행이 끝난 뒤 [releaseEmptiedFields]가 비었음을 확인한 칸뿐이다. */
    fun onOutboundExecuted(kind: OutKind? = OutKind.SEND) {
        if (kind == OutKind.SEND || kind == OutKind.POST) synchronized(writing) {
            releasePending = true
            writing.values.forEach { it.sent = true }
        }
    }

    /** 실행이 자리 잡은 뒤 부른다: 비었음이 확인된 칸만 지운다. */
    fun releaseEmptiedFields() {
        synchronized(writing) {
            if (!releasePending) return
            releasePending = false
            writing.entries.removeAll { e -> try { e.value.isEmpty?.invoke() == true } catch (_: Exception) { false } }
        }
    }
}
