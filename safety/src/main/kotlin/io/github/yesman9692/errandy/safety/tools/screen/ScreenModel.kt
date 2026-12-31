package io.github.yesman9692.errandy.safety.tools.screen

/** 화면 조작 도구가 PC로 돌려주는 정해진 오류 코드 (설계서 5.4, 5.13). */
object ErrorCode {
    const val DENIED = "denied_by_policy"
    const val LOCKED = "locked"
    const val STOPPED = "stopped_by_user"
    const val APPROVAL_DENIED = "approval_denied"
    const val APPROVAL_TIMEOUT = "approval_timeout"

    const val ACCESSIBILITY_OFF = "accessibility_off"
    const val NO_TARGET = "no_target_window"
    const val STALE = "stale_screen"
    const val BAD_ARGS = "bad_args"
    const val NOT_EDITABLE = "not_editable"
    const val ACTION_FAILED = "action_failed"
    const val UNKNOWN_COMMAND = "unknown_command"
    const val APP_NOT_FOUND = "app_not_found"
    const val APP_BLOCKED = "app_blocked"
    /** 승인을 기다리는 사이 좌표 아래 요소가 바뀜(M-10) */
    const val TARGET_CHANGED = "target_changed"
    const val PRESS_BY_XY = "press_by_xy"
    const val LOOK_FIRST = "look_first"
    const val SCREENSHOT_FAILED = "screenshot_failed"
    /** 0.2.21 일시정지(5.18.6): 진행 중 명령이 다음 확인 지점에서 멈춘다 */
    const val PAUSED = "paused_by_user"
    /** 0.2.21 초점 칸 입력(5.18.2): 초점이 입력 칸에 없음 / 기기가 입력기 연결을 주지 않음 */
    const val NO_INPUT_FOCUS = "no_input_focus"
    const val IME_UNAVAILABLE = "ime_unavailable"
    const val SELECTOR_NOT_FOUND = "selector_not_found"

    /** 오류가 아니라 기록·보고용 표시 (옆 칸이 안 돼 전면으로 넘어간 경우) */
    const val SIDE_UNAVAILABLE = "side_unavailable"
}

/** 도구 실행 중 정해진 오류로 끝낼 때 던진다. 메시지는 사람이 읽는 짧은 설명(비밀·화면 내용 금지). */
class ToolException(
    val code: String, message: String? = null,
    /** 이 거부를 정하게 한 막힌 앱의 패키지들. 이름은 외부 글이라 [message]에 섞지 않고 응답의 `blocked_apps`에만 싣는다. */
    val blocked: List<String> = emptyList(),
) : RuntimeException(message, null, false, false)

/** 화면 읽기 결과의 요소 한 줄(5.5). 안드로이드 클래스 없이 시험할 수 있게 순수 값으로 둔다. */
data class ScreenNode(
    val index: Int,
    val kind: String,
    val text: String,
    val clickable: Boolean,
    val longClickable: Boolean,
    val scrollable: Boolean,
    val editable: Boolean,
    val password: Boolean,
    val checked: Boolean?,
    val enabled: Boolean,
    /** 0.2.21 B4: 이름 없는 누를 수 있는 요소의 위치·크기·id 힌트(예: "(980,120) 96x96 id=send"). 이름이 있으면 빈 값. */
    val hint: String = "",
)

object ScreenTextFormatter {
    const val MAX_TEXT = 120
    const val LEGEND = "Format: [index] kind \"text\" · attributes (click = tappable, long, scroll, edit, checked/unchecked, disabled)"

    fun kindOf(className: String?, editable: Boolean, clickable: Boolean, checkable: Boolean, scrollable: Boolean): String {
        val c = className.orEmpty().substringAfterLast('.')
        return when {
            editable || c.contains("EditText") -> "input"
            c.contains("ImageButton") -> "imagebutton"
            c.contains("Switch") || c.contains("Toggle") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            c.contains("Button") -> "button"
            c.contains("ImageView") -> if (clickable) "imagebutton" else "image"
            c.contains("Spinner") -> "dropdown"
            c.contains("TabWidget") || c.endsWith("Tab") -> "tab"
            c.contains("RecyclerView") || c.contains("ListView") || c.contains("ScrollView") || c.contains("Pager") -> "list"
            c.contains("TextView") -> "text"
            checkable -> "checkable"
            scrollable -> "list"
            clickable -> "item"
            else -> "area"
        }
    }

    /** 줄을 가르거나 틀 줄을 흉내 낼 수 있는 문자: 제어(줄바꿈 포함)·U+0085·줄/문단 구분. */
    private val LINE_BREAKERS = Regex("[\\p{Cc}\\p{Zl}\\p{Zp}]")

    fun clip(s: String, max: Int = MAX_TEXT): String {
        val oneLine = s.replace(LINE_BREAKERS, " ").replace('"', '\'').trim()
        return if (oneLine.length > max) oneLine.substring(0, max) + "…" else oneLine
    }

    fun line(n: ScreenNode): String {
        val t = if (n.password) "(password field - content hidden)" else clip(n.text)
        val flags = ArrayList<String>(4)
        if (n.clickable) flags += "click"
        if (n.longClickable) flags += "long"
        if (n.scrollable) flags += "scroll"
        if (n.editable) flags += "edit"
        n.checked?.let { flags += if (it) "checked" else "unchecked" }
        if (!n.enabled) flags += "disabled"
        val sb = StringBuilder().append('[').append(n.index).append("] ").append(n.kind)
        if (t.isNotEmpty()) sb.append(" \"").append(t).append('"')
        if (flags.isNotEmpty()) sb.append(" · ").append(flags.joinToString(","))
        if (n.hint.isNotEmpty()) sb.append(" · ").append(n.hint)
        return sb.toString()
    }

    /** 창 하나의 요소 목록을 글로. header는 폰이 직접 읽은 앱 이름으로 만든 값만 넣는다. */
    fun window(header: String, nodes: List<ScreenNode>): String {
        val sb = StringBuilder().append("# ").append(header).append('\n')
        for (n in nodes) sb.append(line(n)).append('\n')
        return sb.toString()
    }
}

/** 스크롤·제스처 방향·거리 계산 (순수 함수). */
enum class Direction(val word: String) {
    UP("up"), DOWN("down"), LEFT("left"), RIGHT("right");

    companion object {
        fun parse(s: String?): Direction? = values().firstOrNull { it.word == s?.lowercase() }
    }
}

/** 영역 안에서 방향대로 밀 때의 시작·끝 좌표. "down" = 아래 내용을 보려고 손가락을 위로 민다. */
fun swipeFor(dir: Direction, left: Int, top: Int, right: Int, bottom: Int): IntArray {
    val cx = (left + right) / 2
    val cy = (top + bottom) / 2
    val dx = ((right - left) * 0.3).toInt()
    val dy = ((bottom - top) * 0.3).toInt()
    return when (dir) {
        Direction.DOWN -> intArrayOf(cx, cy + dy, cx, cy - dy)
        Direction.UP -> intArrayOf(cx, cy - dy, cx, cy + dy)
        Direction.RIGHT -> intArrayOf(cx + dx, cy, cx - dx, cy)
        Direction.LEFT -> intArrayOf(cx - dx, cy, cx + dx, cy)
    }
}

/** 선분(밀기 경로)이 사각형과 겹치나(Liang-Barsky). 사각형은 경계 포함. */
object SegmentRect {
    fun intersects(x1: Int, y1: Int, x2: Int, y2: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        var t0 = 0.0; var t1 = 1.0
        val dx = (x2 - x1).toDouble(); val dy = (y2 - y1).toDouble()
        fun clip(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= 0.0
            val r = q / p
            if (p < 0.0) { if (r > t1) return false; if (r > t0) t0 = r } else { if (r < t0) return false; if (r < t1) t1 = r }
            return true
        }
        return clip(-dx, (x1 - left).toDouble()) && clip(dx, (right - x1).toDouble()) && clip(-dy, (y1 - top).toDouble()) && clip(dy, (bottom - y1).toDouble())
    }
}

/** 스크롤 요소의 자식 배치로 가로 스크롤인지 가린다(0.2.12). */
object ScrollLayout {
    /** 자식이 2개 이상이고 왼쪽 위치의 퍼짐이 위쪽 위치의 퍼짐보다 크면 가로로 늘어선 것. 모르면 false(세로로 본다 - 가로 요청을 거부하는 쪽). */
    fun horizontal(children: List<Box>): Boolean {
        if (children.size < 2) return false
        val xs = children.map { it.left }; val ys = children.map { it.top }
        return (xs.max() - xs.min()) > (ys.max() - ys.min())
    }
}

/** 창 안 보이는 글자 노드 하나의 (글자, 위치). 스크롤 전후 화면이 바뀌었는지 비교하는 지문의 재료(0.2.7). */
data class NodeSig(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

object ScrollMotion {
    /** 모으는 중인 [after]의 마지막 글이 이미 [before]와 다른가. 참이면 끝까지 모아도 [moved]는 참이다. */
    fun differsAt(before: List<NodeSig>?, after: List<NodeSig>): Boolean =
        before != null && after.isNotEmpty() && (after.size > before.size || after.last() != before[after.size - 1])

    /** 전후 지문이 다르면 true, 같으면 false, 한쪽이라도 못 읽었으면 null(모름). */
    fun moved(before: List<NodeSig>?, after: List<NodeSig>?): Boolean? = if (before == null || after == null) null else before != after
}

/**
 * 0.2.21 B4: 글자로 요소 고르기(순수 함수). 마지막 읽기의 요소 글자에서 찾는다(같은 번호 체계).
 * 기본은 대소문자 무시 부분 일치, exact면 완전 일치. 여럿이면 완전 일치가 하나일 때 그것, 아니면 모호(후보 목록).
 */
sealed class SelectorResult {
    data class One(val index: Int) : SelectorResult()
    data class Ambiguous(val candidates: List<ScreenNode>) : SelectorResult()
    object NotFound : SelectorResult()
}

object Selector {
    const val MAX_CANDIDATES = 8

    fun pick(nodes: List<ScreenNode>, text: String, exact: Boolean): SelectorResult {
        val q = text.trim()
        if (q.isEmpty()) return SelectorResult.NotFound
        val usable = nodes.filter { !it.password && it.text.isNotEmpty() && (it.clickable || it.longClickable || it.editable || it.checked != null) }
        val hits = usable.filter { if (exact) it.text.trim() == q else it.text.contains(q, ignoreCase = true) }
        if (hits.isEmpty()) return SelectorResult.NotFound
        if (hits.size == 1) return SelectorResult.One(hits[0].index)
        val eq = hits.filter { it.text.trim().equals(q, ignoreCase = true) }
        if (eq.size == 1) return SelectorResult.One(eq[0].index)
        return SelectorResult.Ambiguous(hits.take(MAX_CANDIDATES))
    }
}
