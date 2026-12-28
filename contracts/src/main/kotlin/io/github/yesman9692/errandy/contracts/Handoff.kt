package io.github.yesman9692.errandy.contracts

/**
 * 넘겨주기(핑퐁) 공용 값(docs/spec-handoff.md 5.3). :mcp(스키마 검사)와 :safety(폰의 최종 판정)가 같은 규칙을 쓰도록 계약에 둔다.
 */
object HandoffReasons {
    const val BLOCKED_APP = "blocked_app"
    const val PROTECTED_SCREEN = "protected_screen"
    const val AUTH = "auth"
    const val LOGIN = "login"
    const val LOCKED = "locked"
    const val OTHER = "other"
    /** 금융·결제 앱 안에서 돈이 나가는 마지막 단추는 사람이 직접 누른다(alpha.5 12번). */
    const val FINAL_STEP = "final_step"
    /** 폰에서 묻기(alpha.6 17번): Claude가 질문(`ask`)과 고를 답(`choices`)을 주고 사람이 폰 카드에서 고른다. 답은 번호뿐이다. */
    const val CONFIRM = "confirm"

    /** 폰이 가진 고정 문구를 고르는 닫힌 값. */
    val ALL: List<String> = listOf(BLOCKED_APP, PROTECTED_SCREEN, AUTH, LOGIN, LOCKED, OTHER, FINAL_STEP, CONFIRM)
}

/** `phone_handoff`의 동작과 대기 시간 값. */
object HandoffActions {
    const val START = "start"
    const val WAIT = "wait"
    val ALL: List<String> = listOf(START, WAIT)

    const val WAIT_S_DEFAULT = 25
    const val WAIT_S_MIN = 1
    const val WAIT_S_MAX = 30
}

/**
 * Claude가 남기는 말(`ask`) 정리·검사. 카드에 Claude 글이 실리는 유일한 칸이라 가장 좁게 연다(S1, 개정 1 M-1: 허용 목록 방식).
 * 줄바꿈·제어문자·공백류는 공백 하나로 바꾼 뒤 60자를 넘으면 거부한다. 남은 글자는 아래만 허용하고 하나라도 벗어나면 거부한다:
 * 한글 음절·자모, 라틴 문자(기본·확장), 공백, 문장부호 `. , ? ! ( ) ' - ·`, ASCII 숫자.
 * 숫자는 "사이에 글자(한글·라틴)가 1자 이하인 숫자 덩어리(공백·부호는 간격으로 세지 않음)"를 한 덩어리로 보아 합계가 4개 이상이면 거부한다(전화·계좌 쪼개기 막기).
 * 점 앞뒤가 모두 라틴 문자이면(도메인 모양) 거부하고 `www.`도 거부한다. 결합 문자·이모지·FORMAT·방향 제어·「」·따옴표류·`:`·`/`는 허용 목록 밖이라 거부된다.
 * 표준 라이브러리만 쓰는 순수 함수.
 */
object HandoffAsk {
    const val MAX_CHARS = 60
    /** 숫자 덩어리 합계가 이 값을 넘으면 거부(3자리까지 허용). */
    const val MAX_DIGITS = 3

    sealed interface Result {
        /** [text]는 정리된 글(한 줄). */
        data class Ok(val text: String) : Result
        /** [why]는 짧은 영어 이유(bad_args의 detail). */
        data class Rejected(val why: String) : Result
    }

    private const val PUNCT = ".,?!()'-·"

    private fun isSpaceLike(cp: Int): Boolean {
        val type = Character.getType(cp)
        return Character.isISOControl(cp) || type == Character.LINE_SEPARATOR.toInt() ||
            type == Character.PARAGRAPH_SEPARATOR.toInt() || type == Character.SPACE_SEPARATOR.toInt()
    }

    /**
     * 한글: 블록이 아니라 실제 글자 범위로 연다(리뷰 M-8). 음절 U+AC00-D7A3 + 현대 호환 자모 U+3131-3163(ㄱ~ㅣ).
     * 빈칸으로 그려지는 채움 문자(U+3164 호환 채움)·가운뎃점을 닮은 옛 자모(U+3165-318E, 예 아래아 U+318D)와 조합형 자모 블록(U+1100-11FF, U+115F·U+1160 채움 포함)은 한국어 부탁 문장에 필요 없어 제외한다.
     */
    private fun isHangul(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || (cp in 0x3131..0x3163)

    /** 라틴 문자: 기본·라틴-1·확장 A/B 블록의 글자(전각 라틴은 블록이 달라 제외). */
    private fun isLatin(cp: Int): Boolean {
        if (!Character.isLetter(cp)) return false
        val b = Character.UnicodeBlock.of(cp)
        return b == Character.UnicodeBlock.BASIC_LATIN || b == Character.UnicodeBlock.LATIN_1_SUPPLEMENT ||
            b == Character.UnicodeBlock.LATIN_EXTENDED_A || b == Character.UnicodeBlock.LATIN_EXTENDED_B
    }

    private fun isAsciiDigit(cp: Int) = cp in '0'.code..'9'.code

    fun check(raw: String): Result = check(raw, MAX_CHARS)

    /** [maxChars]는 이 글의 길이 한도다(질문 60자, 선택지 20자 - alpha.6 A6-FR-003). 나머지 규칙은 같다. */
    fun check(raw: String, maxChars: Int): Result {
        // 1) 정리: 제어문자·줄 구분자·공백류는 공백 하나로 합치고 앞뒤를 자른다
        val sb = StringBuilder()
        var i = 0
        var lastSpace = true
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (isSpaceLike(cp)) {
                if (!lastSpace) sb.append(' ')
                lastSpace = true
            } else {
                sb.appendCodePoint(cp)
                lastSpace = false
            }
        }
        val t = sb.toString().trimEnd(' ')
        if (t.isEmpty()) return Result.Rejected("empty")
        val cps = t.codePoints().toArray()
        if (cps.size > maxChars) return Result.Rejected("longer than $maxChars")
        // 2) 허용 목록: 벗어나는 글자가 하나라도 있으면 거부(보이는 글과 검사하는 글이 같다)
        for (cp in cps) {
            val ok = cp == ' '.code || isHangul(cp) || isLatin(cp) || isAsciiDigit(cp) || (cp <= 0xFFFF && PUNCT.indexOf(cp.toChar()) >= 0)
            if (!ok) return Result.Rejected("characters outside the allowed set")
        }
        // 3) 링크·도메인 모양: `www.`, 점 앞이 라틴 또는 숫자이고 점 뒤가 라틴 문자(개정 1: `kb24.com`·`24kb.net` 포함, `v1.2`·`1.5배`는 점 뒤가 숫자·한글이라 통과)
        // 점을 괄호로 감싼 흉내(`kb(.)com`·`kb (.) com`)는 점 하나로 보고 검사한다
        val tl = t.replace(" (.) ", ".").replace("(.)", ".")
        if ("www." in tl.lowercase()) return Result.Rejected("links are not allowed")
        val lcps = tl.codePoints().toArray()
        for (k in 1 until lcps.size - 1) {
            if (lcps[k] != '.'.code) continue
            val b = lcps[k - 1]; val a = lcps[k + 1]
            // 점 앞이 라틴·숫자·한글이고 뒤가 라틴·한글이며 양쪽이 한글만은 아니다(`국민.com`·`kb.한국`·`kb24.com`). 한글 문장 `네.다음`은 도메인이 아니다. `v1.2`·`1.5배`는 통과.
            val before = isLatin(b) || isAsciiDigit(b) || isHangul(b); val after = isLatin(a) || isHangul(a)
            if (before && after && !(isHangul(b) && isHangul(a))) return Result.Rejected("links are not allowed")
        }
        // 4) 숫자 덩어리: 숫자 사이 숫자가 아닌 글자 1자 이하로 이어진 숫자의 합계가 4개 이상이면 거부
        var total = 0
        var gap = 2 // 덩어리가 아직 없다
        for (cp in cps) {
            if (isAsciiDigit(cp)) {
                total = if (gap <= 1) total + 1 else 1
                gap = 0
                if (total > MAX_DIGITS) return Result.Rejected("long numbers are not allowed")
            } else if (isHangul(cp) || isLatin(cp)) {
                gap++ // 공백·문장부호는 구분자라 간격으로 세지 않는다("1 - 2 - 3 - 4"도 한 덩어리)
            }
        }
        return Result.Ok(t)
    }
}

/**
 * `reason=confirm`의 질문·선택지 검사(alpha.6 A6-FR-001~004). :mcp(스키마 검사)와 :safety(폰의 최종 판정)가 같은 규칙을 쓴다.
 * 질문은 [HandoffAsk]와 같은 정리·허용 목록·링크 검사(60자), 선택지는 같은 검사에 20자 한도다. 선택지는 2~4개, 정리한 뒤 같은 글(대소문자 무시)이 둘이면 거부,
 * 질문 + 선택지 전체의 ASCII 숫자는 합쳐서 [MAX_TOTAL_DIGITS]개 이하(단추로 번호를 쪼개 싣지 못하게 `[가정]`). 표준 라이브러리만 쓰는 순수 함수.
 */
object HandoffChoices {
    const val MIN = 2
    const val MAX = 4
    const val MAX_CHARS = 20
    const val MAX_TOTAL_DIGITS = 4

    sealed interface Result {
        /** [ask]는 정리된 질문, [choices]는 정리된 선택지(없으면 빈 목록 = 폰 고정 단추 [맞아요]/[아니에요]). */
        data class Ok(val ask: String, val choices: List<String>) : Result
        data class Rejected(val why: String) : Result
    }

    private fun digits(s: String): Int = s.count { it in '0'..'9' }

    /** @param ask `reason=confirm`의 질문(필수). @param choices 없으면(null) 고정 단추. 주면 2~4개. */
    fun check(ask: String?, choices: List<String>?): Result {
        if (ask == null) return Result.Rejected("ask: required for confirm")
        val a = when (val c = HandoffAsk.check(ask)) {
            is HandoffAsk.Result.Ok -> c.text
            is HandoffAsk.Result.Rejected -> return Result.Rejected("ask: ${c.why}")
        }
        if (choices == null) return Result.Ok(a, emptyList())
        if (choices.size < MIN || choices.size > MAX) return Result.Rejected("choices: need $MIN-$MAX items")
        val out = ArrayList<String>(choices.size)
        for ((i, raw) in choices.withIndex()) {
            when (val c = HandoffAsk.check(raw, MAX_CHARS)) {
                is HandoffAsk.Result.Ok -> out += c.text
                is HandoffAsk.Result.Rejected -> return Result.Rejected("choices[$i]: ${c.why}")
            }
        }
        if (out.map { it.lowercase() }.toSet().size != out.size) return Result.Rejected("choices: duplicate")
        if (digits(a) + out.sumOf { digits(it) } > MAX_TOTAL_DIGITS) return Result.Rejected("choices: long numbers are not allowed")
        return Result.Ok(a, out)
    }
}

/** 묻기 카드의 답(alpha.6 A6-FR-007·008). 글은 돌려보내지 않고 닫힌 값과 번호뿐이다. */
object HandoffAnswers {
    const val YES = "yes"
    const val NO = "no"
    const val CHOICE = "choice"
    /** [직접 할게요]를 누른 뒤 [다 했어요]. */
    const val SELF = "self"
    val ALL: Set<String> = setOf(YES, NO, CHOICE, SELF)
}
