package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.Does
import java.text.Normalizer

/**
 * 좌표로 누를 때의 대조(2026-12-23): Claude가 적은 `label`이 그 자리에 실제로 있는 것의 이름과 같은가.
 * 잘못 짚음을 막는 것일 뿐이다 — 맞아도 돈 판정·pay 답·지문은 하나도 풀리지 않는다.
 */
internal object SpotCheck {
    /** 읽을 이름이 없는 자리(지도·게임·그림)라고 Claude가 적는 값. */
    const val NONE = "(none)"

    const val MISSING = "label: required with x,y - nothing was pressed. Write the text of what you are pressing as phone_screen shows it, or \"$NONE\" if nothing readable is there."
    const val NOT_FIELD = "Nothing was pressed: there is no text field at x,y (or the phone cannot tell). phone_type x,y only taps a text field; use phone_tap for anything else."

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().filterNot { it.isWhitespace() || Character.getType(it) == Character.FORMAT.toInt() }

    /** 같은 것: 띄어쓰기·대소문자를 빼고 같거나, 이름의 일부(두 글자 이상이면서 절반 이상이거나 여덟 글자 이상). */
    fun matches(label: String, name: String): Boolean {
        val w = norm(label.trim().removePrefix("(hint)").trimEnd('…', '.'))
        val n = norm(name)
        if (w.isEmpty()) return norm(label) == n
        return w == n || (w.length >= 2 && w in n && (w.length * 2 >= n.length || w.length >= 8))
    }

    /** 27절 A: 누를 수 있는 칸 [root]의 안쪽에서 그 점을 스스로 품고 보이는 요소([atPoint]) 가운데 글·설명이 있는 것([named]). 바깥 칸이 점을 품지 않아도 끝까지 내려간다. */
    fun <N> innerAt(root: N, children: (N) -> List<N>, atPoint: (N) -> Boolean, named: (N) -> Boolean, skip: (N) -> Boolean, maxNodes: Int = MAX_INNER): List<N> {
        val out = ArrayList<N>()
        var seen = 0
        fun walk(n: N, depth: Int) {
            if (depth > WebReach.MAX_DEPTH) return
            for (c in children(n)) {
                if (seen++ >= maxNodes) return
                if (skip(c)) continue
                if (atPoint(c) && named(c)) out += c
                walk(c, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    private const val MAX_INNER = 1000

    /** 27절 B의 대상: 웹 x,y 누름 가운데 Claude가 "나가는 것 없음"이라 답했고 승인 창이 뜰 일이 없는 것만. 그 밖은 지금의 판정 그대로다(C). */
    fun loosens(field: Boolean, swipe: Boolean, does: Does?, asksNothing: Boolean, own: Boolean): Boolean =
        !field && !swipe && does == Does.NONE && asksNothing && !own

    /**
     * L-54: 폰이 지금 판정으로 고른 요소([picked])가 WebView 아래의 것일 때만 B의 웹 요소를 모은다([collect]).
     * 웹 위에 앱이 따로 그린 단추·막대가 골라졌으면 null = 지금의 엄격한 판정.
     */
    fun <N, W> webIfPicked(loose: Boolean, picked: N?, parent: (N) -> N?, className: (N) -> String?, collect: () -> W?): W? =
        if (loose && picked != null && WebTap.webViewOf(picked, parent, className) != null) collect() else null

    /** 27.3: 승인 전 확인을 건너뛰고 한 번 읽는 것은 승인 창이 뜰 일이 없는 웹의 짧은 누름뿐이다. */
    fun oneRead(long: Boolean, does: Does?, asksNothing: Boolean, inWeb: Boolean): Boolean = !long && does == Does.NONE && asksNothing && inWeb

    sealed class Web {
        /** 눌러도 된다. [matched]: 맨 위로 고른 것이 아니라 그 점의 다른 웹 요소 이름이 맞았을 때 그 이름. */
        data class Pass(val matched: String?) : Web()
        /** 지금의 겹침·한도 거절을 그대로 낸다. */
        object Blocked : Web()
        data class Refused(val message: String) : Web()
    }

    /**
     * 27절 B: [names]·[exact]는 지금 판정의 이름, [webNames]는 그 점을 스스로 품고 보이는 웹 요소 전부의 이름.
     * 어느 것이 위인지([unsure]) 보지 않는다. 다만 `(none)`은 지금 규칙 그대로다.
     */
    fun web(label: String?, names: List<String>, exact: List<String>, webNames: List<String>, unsure: Boolean, cut: Boolean): Web {
        val bare = label?.let { unquote(it) }
        if (bare.equals(NONE, ignoreCase = true) && unsure) return Web.Blocked
        val now = refusal(label, names, exact) ?: return Web.Pass(null)
        if (label == null || bare.isNullOrEmpty() || bare.equals(NONE, ignoreCase = true)) return Web.Refused(now)
        webNames.firstOrNull { it.isNotBlank() && (matches(label, it) || matches(bare, it)) }?.let { return Web.Pass(it.trim()) }
        return if (cut) Web.Blocked else Web.Refused(now)
    }

    /** 27절 B 덕분에만 통과하는 누름인가(27의 판정이면 겹침·한도 거절이거나 이름 거절). 그때만 방금 본 사진을 요구한다. */
    fun onlyByB(label: String?, names: List<String>, exact: List<String>, unsure: Boolean): Boolean = unsure || refusal(label, names, exact) != null

    /** 27절 B: 사진 없이 겹친 자리를 누르려 할 때(300자 이하). */
    const val LOOK_FIRST = "Not pressed: something overlaps that spot. First take phone_screen mode=image and look. If your element is what shows there, tap the same x,y with the same label and does. " +
        "If a popup covers it, close it instead. If no picture is possible, scroll it clear or press by index."

    /** 27절 D: 겹쳐서 번호로 갈 웹 누름인데 그 점의 x,y 누름은 받는다 - 누르지 않고 이 글을 낸다(300자 이하). */
    fun pressByXy(x: Int, y: Int) = "Not pressed: something else is listed at that spot and the phone cannot tell which is on top. Take a screenshot. " +
        "If your element shows at x=$x, y=$y, call phone_tap with that x,y, label = its name as phone_screen showed it, same does. If not there, scroll or close what covers it and read again."

    private fun whole(s: String): String = norm(s.trim().removePrefix("(hint)").trimEnd('…', '.'))

    /** 화면 읽기는 글을 따옴표로 보여 준다: label을 감싼 바깥 따옴표 한 겹. */
    private fun unquote(s: String): String {
        val t = s.trim()
        val quoted = t.length >= 2 && listOf("\"\"", "''", "“”", "‘’").any { t.first() == it[0] && t.last() == it[1] }
        return if (quoted) t.substring(1, t.length - 1).trim() else t
    }

    /**
     * [names]: phone_screen에서 보이는 꼴(가린 것은 빠지거나 가린 채)의 그 자리 이름. 눌러도 되면 null, 아니면 거부 글.
     * [exact]: 칸 전체의 목록 이름(27절 A) - 전부 적었을 때만 받는다.
     * 거부 글에는 그 자리의 글을 싣지 않는다(인증번호·차단 앱 이름이 조각으로 샐 수 있다).
     */
    fun refusal(label: String?, names: List<String>, exact: List<String> = emptyList()): String? {
        if (label == null || unquote(label).isEmpty()) return MISSING
        val bare = unquote(label)
        val seen = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (bare.equals(NONE, ignoreCase = true)) { if (seen.isEmpty() && exact.all { it.isBlank() }) return null }
        else if (seen.any { matches(label, it) || matches(bare, it) } || exact.any { it.isNotBlank() && whole(bare) == whole(it) }) return null
        val there = if (seen.isEmpty()) "the phone reads no name at that spot. If that is expected (map, game, picture), use label=\"$NONE\"; otherwise read the screen again."
        else "it differs from what is at that spot. Read the screen again and write the text at that spot, or the whole name phone_screen showed."
        return "label does not match - nothing was pressed; $there"
    }
}
