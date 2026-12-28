package io.github.yesman9692.errandy.safety.notify

/**
 * 인증번호 가리기 (K7). 인증·OTP·verification 같은 낱말 근처(앞뒤 30자 이내)의 4~8자리 숫자를 ●●●● 로 바꾼다.
 * 가린 자리는 길이를 숨기려고 항상 같은 4칸이다. 놓치는 것보다 지나치게 가리는 쪽을 택한다.
 * strictSixDigit(K7 더 안전한 쪽): 낱말이 없어도 모든 6자리 숫자를 가린다.
 */
object NotificationRedactor {
    const val MASK = "●●●●"
    private const val WINDOW = 30

    private val KEYWORD = Regex(
        "(?i)(인증|코드|비밀번호|보안카드|otp|verification|verify|authenticat\\w*|passcode|security code|\\bcode\\b|\\bpin\\b|\\bcvc\\b)",
    )
    private val NUMBER = Regex("(?<!\\d)(?:\\d{3}[ -]\\d{3}|\\d{4,8})(?!\\d)")
    private val SIX = Regex("(?<!\\d)\\d{6}(?!\\d)")

    fun redact(text: String?, strictSixDigit: Boolean = false): String? {
        if (text.isNullOrEmpty()) return text
        val keys = KEYWORD.findAll(text).map { it.range }.toList()
        val spans = mutableListOf<IntRange>()
        if (keys.isNotEmpty()) {
            for (m in NUMBER.findAll(text)) {
                val r = m.range
                if (keys.any { k -> distance(k, r) <= WINDOW }) spans += r
            }
        }
        if (strictSixDigit) {
            for (m in SIX.findAll(text)) if (spans.none { it.first <= m.range.last && m.range.first <= it.last }) spans += m.range
        }
        if (spans.isEmpty()) return text
        val sb = StringBuilder(text)
        for (r in spans.sortedByDescending { it.first }) sb.replace(r.first, r.last + 1, MASK)
        return sb.toString()
    }

    private fun distance(a: IntRange, b: IntRange): Int = when {
        b.first > a.last -> b.first - a.last - 1
        a.first > b.last -> a.first - b.last - 1
        else -> 0
    }
}
