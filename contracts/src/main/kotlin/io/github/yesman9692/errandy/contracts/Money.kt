package io.github.yesman9692.errandy.contracts

import java.math.BigDecimal
import java.util.Currency
import java.util.Locale

/**
 * 돈 금액 하나: 숫자와 통화 코드(spec-claude-judge 20.1). 폰은 통화를 추측하거나 채우지 않고, 화면 글에서 숫자를 뽑지 않는다.
 * 견줄 때는 [currency]가 같은지 먼저 보고 [amount]는 `compareTo`로 견준다(`12.5`와 `12.50`은 같다).
 */
data class MoneyValue(val amount: BigDecimal, val currency: String) {
    /**
     * 모든 창·알림·기록의 금액 표시는 이 한 곳에서 만든다(20.1 표시). [region](폰의 시스템 지역)의 자기 통화면 평소 모양(`$50`), 아니면
     * 통화 코드(`JPY 5,000`). [won]은 앱 언어의 원화 글([number]를 채운 것)이고, 숫자 그대로면 그 언어에는 따로 정한 모양이 없다.
     * 자릿수는 받은 그대로다(반올림·잘림 없음). 코드·기호와 숫자 사이의 빈칸은 줄이 갈라지지 않는다.
     * [usual]은 내장 통화 표시다. 폰에서는 좁은 기호 꼴(android.icu)을 넘기고, 여기 기본값은 JVM의 것이다.
     */
    fun shown(region: Locale?, won: String = number(amount), usual: (Locale) -> String? = ::jdkUsual): String {
        if (region == null || currencyOfRegion(region) != currency) return code
        if (currency == "KRW" && won != number(amount)) return won
        return usual(region)?.replace(' ', NBSP) ?: code
    }

    /** 통화 코드 꼴 `AUD 50`. 통화가 계획과 다르다는 까닭에는 자기 통화도 이 꼴이다. */
    val code: String get() = "$currency$NBSP${number(amount)}"

    /** 내장 통화 표시. 숫자 모양이 바뀌는 지역도 0~9와 `.`·`,`로 쓴다. */
    fun jdkUsual(region: Locale): String? = try {
        (java.text.NumberFormat.getCurrencyInstance(region) as? java.text.DecimalFormat)?.let { f ->
            f.currency = Currency.getInstance(currency)
            val digits = maxOf(amount.scale(), 0)
            f.maximumFractionDigits = digits; f.minimumFractionDigits = digits
            val s = f.decimalFormatSymbols
            if (s.zeroDigit != '0') {
                s.zeroDigit = '0'; s.decimalSeparator = '.'; s.monetaryDecimalSeparator = '.'; s.groupingSeparator = ','
                f.decimalFormatSymbols = s
            }
            f.format(amount)
        }
    } catch (_: IllegalArgumentException) { null }
    override fun toString(): String = "$currency ${amount.toPlainString()}"

    companion object {
        private val NUMBER = Regex("[0-9]{1,15}(\\.[0-9]{1,4})?")
        /** 표준에서 "통화 없음"과 시험용. */
        private val NOT_MONEY = setOf("XXX", "XTS")

        /** 숫자 1~15자리와 소수 1~4자리만. 쉼표·기호·부호·지수는 잘못된 값이다. */
        fun amountOf(value: String?): BigDecimal? = value?.takeIf { NUMBER.matches(it) }?.let(::BigDecimal)

        /** 표준 통화 코드(대문자로 바꿔 내장 목록에서 찾는다). */
        fun currencyOf(code: String?): String? {
            val c = code?.uppercase(Locale.ROOT) ?: return null
            return c.takeIf { it !in NOT_MONEY && Currency.getAvailableCurrencies().any { known -> known.currencyCode == it } }
        }

        private const val NBSP = '\u00A0'

        private fun currencyOfRegion(region: Locale): String? =
            try { Currency.getInstance(region)?.currencyCode } catch (_: IllegalArgumentException) { null }

        /** [shown]에서 첫 숫자부터 마지막 숫자까지(크게 그릴 자리). 숫자가 없으면 빈 글. */
        fun digitsIn(shown: String): String {
            val from = shown.indexOfFirst { it in '0'..'9' }
            return if (from < 0) "" else shown.substring(from, shown.indexOfLast { it in '0'..'9' } + 1)
        }

        /**
         * 적힌 소수 자릿수(끝의 0도 센다)가 그 통화의 내장 자릿수를 넘지 않나. 점으로 천 단위를 끊은 `75.000`을 75로 읽지 않기 위한 것이다
         * (검수 M-9). 자릿수를 모르는 통화(-1)는 맞지 않는 쪽이다.
         */
        fun fits(amount: BigDecimal, currency: String): Boolean = amount.scale() <= Currency.getInstance(currency).defaultFractionDigits

        fun parse(value: String?, currency: String?): MoneyValue? {
            val a = amountOf(value) ?: return null
            val c = currencyOf(currency) ?: return null
            return if (fits(a, c)) MoneyValue(a, c) else null
        }

        /** 세 자리마다 쉼표, 소수 자릿수는 받은 그대로. */
        fun number(a: BigDecimal): String {
            val plain = a.toPlainString()
            val whole = java.text.NumberFormat.getIntegerInstance(Locale.US).format(a.toBigInteger())
            val dot = plain.indexOf('.')
            return if (dot < 0) whole else whole + plain.substring(dot)
        }
    }
}
