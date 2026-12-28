package io.github.yesman9692.errandy.safety.text

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.R

/**
 * 화면 글 제공자(docs/spec-i18n.md 5.3). 안드로이드 `Context` 없이 도는 순수 로직이 "지금 앱 언어의 글"을 얻는 통로.
 * 구현은 부를 때마다 지금 앱 언어로 찾는다(결과를 담아 두지 않는다). 순수 로직은 `R.string.*`·`R.plurals.*` 번호만 알고,
 * 판정 함수는 제공자를 받지 않고 글 참조값([TextRef])만 돌려준다 — 판정이 언어와 무관하다는 것을 시그니처로 보장한다(AC-008).
 */
interface SafetyTexts {
    /** 문자열 리소스 [id]. [args]가 있으면 `%1$s` 꼴 자리표시를 채운다. */
    fun get(id: Int, vararg args: Any): String

    /** 복수형 리소스 [id]. [args]가 없으면 [count]가 첫 자리표시를 채운다. */
    fun plural(id: Int, count: Int, vararg args: Any): String

    /** 폰의 시스템 지역(앱 언어가 아니다). 모르면 null - 금액은 통화 코드로 보인다. */
    val region: java.util.Locale? get() = null

    /** 내장 통화 표시. */
    fun usualMoney(v: MoneyValue, region: java.util.Locale): String? = v.jdkUsual(region)

    /** 화면에 보일 금액 글(20.1 표시). */
    fun money(v: MoneyValue): String = v.shown(region, get(R.string.safety_money_won, MoneyValue.number(v.amount))) { usualMoney(v, it) }
}

/** 화면에 보일 글 한 조각. 만드는 순간이 아니라 그리는 순간의 언어로 풀린다. */
sealed interface Text {
    fun resolve(t: SafetyTexts): String
}

/** 이미 글인 값(화면에서 읽은 앱 이름·받는 사람처럼 번역 대상이 아닌 글, 또는 만들 때 이미 푼 글). */
data class Raw(val value: String) : Text {
    override fun resolve(t: SafetyTexts): String = value
}

/**
 * 리소스 번호 + 인자들. 인자가 [Text]이면 풀 때 함께 풀린다(예: "나가는 동작(%1$s)"의 종류 이름).
 * [count]가 있으면 복수형 리소스([SafetyTexts.plural])로 푼다.
 */
data class TextRef(val id: Int, val args: List<Any> = emptyList(), val count: Int? = null) : Text {
    constructor(id: Int, vararg a: Any) : this(id, a.toList(), null)

    override fun resolve(t: SafetyTexts): String {
        val resolved = args.map { if (it is Text) it.resolve(t) else it }.toTypedArray()
        return if (count != null) t.plural(id, count, *resolved) else t.get(id, *resolved)
    }

    companion object {
        fun plural(id: Int, count: Int, vararg a: Any) = TextRef(id = id, args = a.toList(), count = count)
    }
}

/** 금액. 그리는 순간의 언어·지역 모양으로 풀린다. */
data class MoneyText(val value: MoneyValue) : Text {
    override fun resolve(t: SafetyTexts): String = t.money(value)
}

/** 여러 글을 [sep]로 이어 붙인 글(각 조각은 그리는 순간의 언어로 풀린다). */
data class Joined(val parts: List<Text>, val sep: String = ", ") : Text {
    override fun resolve(t: SafetyTexts): String = parts.joinToString(sep) { it.resolve(t) }
}

/**
 * 굵은 머리 + 나머지로 나뉘어 그려지는 경고(검수 M-1). 화면은 글을 다시 잘라 읽지 않고 이 두 칸을 그대로 그린다 —
 * 번역이 구두점을 어떻게 쓰든 머리·나머지 구분이 흔들리지 않는다. 평문 변환([resolve])은 옛 한 덩어리 글과 같다:
 * [restInPlain]이 참이면 `머리 — 나머지`, 거짓이면(화면에만 붙는 보충 설명) 머리만.
 */
data class Headed(val head: Text, val rest: Text?, val restInPlain: Boolean = true) : Text {
    override fun resolve(t: SafetyTexts): String =
        if (rest != null && restInPlain) head.resolve(t) + SEP + rest.resolve(t) else head.resolve(t)

    companion object { const val SEP = " — " }
}

/** [prefix] + [inner] — 들여쓰기처럼 번역하지 않는 앞 글자가 붙는 글. */
data class Marked(val inner: Text) : Text {
    override fun resolve(t: SafetyTexts): String = raw(t).replace("**", "")
    /** 굵게 표시(`**`)가 남은 글 — 화면이 굵은 글자로 그릴 때. */
    fun raw(t: SafetyTexts): String = inner.resolve(t)
}

/** 앞에 글자를 붙인 값. */
data class Prefixed(val prefix: String, val inner: Text) : Text {
    override fun resolve(t: SafetyTexts): String = prefix + inner.resolve(t)
}
