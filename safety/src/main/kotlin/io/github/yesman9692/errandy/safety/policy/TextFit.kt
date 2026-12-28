package io.github.yesman9692.errandy.safety.policy

import kotlin.math.ceil
import kotlin.math.max

/**
 * 작은 창 말풍선 글이 넘치는지 가늠하는 순수 어림(JVM 시험용). 말풍선은 글 12sp·글 칸 폭 200dp − 안쪽 여백(약 20dp) ≈ 180dp·최대 2줄이라 **한글 한 줄 약 15자**다.
 * 글자 폭은 한글·한자·전각 1.0, 영문·숫자 0.6, 공백 0.3, 그 밖의 기호 0.4로 넉넉히(넘치는 쪽으로 어림) 센다.
 */
object TextFit {
    const val LINE_UNITS = 15.0
    const val MAX_LINES = 2

    /** 글자(코드포인트) 하나의 폭. 영문 대문자는 소문자보다 넓어 0.75로 넉넉히 센다(L-7). */
    private fun unit(cp: Int): Double = when {
        Character.isWhitespace(cp) -> 0.3
        cp in '0'.code..'9'.code || cp in 'a'.code..'z'.code -> 0.6
        cp in 'A'.code..'Z'.code -> 0.75
        cp < 0x80 -> 0.4
        cp == '·'.code || cp == '…'.code -> 0.4
        else -> 1.0
    }

    fun units(s: String): Double { var u = 0.0; var i = 0; while (i < s.length) { val cp = s.codePointAt(i); u += unit(cp); i += Character.charCount(cp) }; return u }

    /** 줄바꿈으로 나눈 논리 줄마다 [lineUnits]를 넘으면 접히는 줄 수를 더한 값(빈 줄도 한 줄). */
    fun visualLines(text: String, lineUnits: Double = LINE_UNITS): Int = text.split('\n').sumOf { max(1, ceil(units(it) / lineUnits).toInt()) }

    /** [maxUnits]를 넘으면 뒤를 "…"로 줄인다. */
    fun clip(s: String, maxUnits: Double = LINE_UNITS): String {
        if (units(s) <= maxUnits) return s
        val sb = StringBuilder(); var u = 0.0; var i = 0
        while (i < s.length) { // 코드포인트 단위로 자른다 - 서로게이트 쌍(이모지 등)을 반으로 가르지 않는다(L-7)
            val cp = s.codePointAt(i); val w = unit(cp)
            if (u + w + 0.4 > maxUnits) break
            sb.appendCodePoint(cp); u += w; i += Character.charCount(cp)
        }
        return sb.toString().trimEnd() + "…"
    }

    fun fits(text: String): Boolean = visualLines(text) <= MAX_LINES
}
