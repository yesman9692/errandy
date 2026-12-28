package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.MoneyAsk
import io.github.yesman9692.errandy.safety.policy.MoneyAskKind
import io.github.yesman9692.errandy.safety.policy.PlanMismatch
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import java.util.Locale

/** 돈 승인 창(시안 27 안 A·27b)에 그릴 내용. 순수 모델 — 값은 [MoneyAsk]의 글 그대로이고 여기서 바꾸지 않는다. */
internal class PayCard(
    val title: String,
    val line: String,
    /** 위에서부터의 값 줄. */
    val rows: List<Row>,
    /** 까닭 줄(호박색 띠). 비었으면 없다. */
    val whys: List<String>,
    /** 카드를 호박색으로. */
    val amber: Boolean,
    val stop: String,
    val confirm: String,
    val stripConfirm: String,
    /** 안드로이드 지문 창에 적을 글(PM-FR-8: 창과 같은 두 값). */
    val bioTitle: String,
    val bioSubtitle: String?,
    val bioDescription: String,
    val icon: Icon,
    /** "화면에서 못 찾았어요" 글(행의 [Row.notFound]이 켜진 곳에 붙는다). */
    val notFoundText: String,
) {
    enum class Icon { COIN, CARD, INFO }

    class Row(
        val label: String,
        val value: String,
        /** 가장 큰 글씨(금액). */
        val money: Boolean = false,
        /** 값이 화면에 없다는 안내 글("화면에 없어요") — 값 색이 호박색. */
        val missing: Boolean = false,
        /** 창을 띄우기 전에 화면에서 이 값을 못 찾았다 — 값 밑에 "화면에서 못 찾았어요"(시안 29). 막는 데 쓰지 않는다. */
        val notFound: Boolean = false,
        /** [value] 끝의 견준 값 `(…)` - 작은 글씨로 그린다. */
        val compare: String? = null,
    )

    /** 창에 보이는 모든 글(시험용). */
    fun allText(): List<String> = listOfNotNull(title, line, stop, confirm) + whys + rows.flatMap { listOfNotNull(it.label, it.value) } + (if (rows.any { it.notFound }) listOf(notFoundText) else emptyList())

    companion object {
        /** 금액 글 뒤에 붙일 견준 값 `(JPY 5,000)`. 값이 없거나, 보일 글자가 Claude가 적은 글과 완전히 같으면 null. */
        private fun compared(amount: String, a: MoneyAsk, t: SafetyTexts): String? = a.value?.let { v ->
            // 통화가 계획과 다르면 자기 통화도 코드로, 화면 글과 같아도 보인다(기호만으로는 두 통화가 같아 보인다)
            if (a.mismatch == PlanMismatch.OTHER_CURRENCY) "(${v.code})" else t.money(v).takeIf { it != amount }?.let { "($it)" }
        }
        private fun withValue(amount: String, a: MoneyAsk, t: SafetyTexts): String = compared(amount, a, t)?.let { "$amount $it" } ?: amount

        fun from(a: MoneyAsk, t: SafetyTexts): PayCard {
            val transfer = a.kind == MoneyAskKind.TRANSFER
            val noValue = a.amount == null
            val rows = ArrayList<Row>()
            if (noValue) {
                a.buttonLabel?.let { rows += Row(t.get(R.string.safety_pay_button_label), it) }
                rows += Row(t.get(R.string.safety_pay_amount), t.get(R.string.safety_pay_no_store), missing = true)
            } else {
                val label = t.get(if (transfer) R.string.safety_pay_payee else R.string.safety_pay_store)
                // Claude가 적은 값은 그대로 보이고, 화면에서 못 찾았으면 그 값 밑에 알려 준다(5.3 2)
                a.to?.let { rows += Row(label, it, notFound = !a.toFound) }
                rows += Row(t.get(R.string.safety_pay_amount), withValue(a.amount!!, a, t), money = true, notFound = !a.amountFound, compare = compared(a.amount!!, a, t))
            }
            val whys = listOfNotNull(
                when (a.mismatch) {
                    PlanMismatch.OVER_LIMIT -> a.limit?.let { t.get(R.string.safety_pay_why_over, t.money(it)) }
                        ?: t.get(R.string.safety_pay_why_uncountable)
                    PlanMismatch.OTHER_CURRENCY -> a.limit?.let { t.get(R.string.safety_pay_why_currency, it.code) }
                        ?: t.get(R.string.safety_pay_why_uncountable)
                    PlanMismatch.UNCOUNTABLE -> t.get(R.string.safety_pay_why_uncountable)
                    PlanMismatch.OTHER_PAYEE -> a.plannedTo?.let { t.get(if (endsWithFinalConsonant(it)) R.string.safety_pay_why_payee else R.string.safety_pay_why_payee_vowel, it) }
                    PlanMismatch.OTHER -> a.planNote?.resolve(t)
                    null -> null
                },
            )
            val bioSubtitle = if (noValue) a.buttonLabel
                else listOfNotNull(a.to, a.amount?.let { withValue(it, a, t) }).joinToString(" · ")
            return PayCard(
                title = t.get(when {
                    noValue -> R.string.safety_pay_title_novalue
                    else -> if (transfer) R.string.safety_pay_title_transfer else R.string.safety_pay_title_pay
                }),
                line = t.get(when {
                    noValue -> R.string.safety_pay_line_novalue
                    rows.any { it.notFound } -> R.string.safety_pay_line_compare
                    else -> R.string.safety_pay_line
                }),
                rows = rows,
                whys = whys,
                amber = noValue || a.mismatch != null,
                stop = t.get(R.string.safety_pay_stop),
                confirm = t.get(when {
                    noValue -> R.string.safety_pay_fp_once
                    else -> if (transfer) R.string.safety_pay_fp_transfer else R.string.safety_pay_fp_pay
                }),
                stripConfirm = t.get(when {
                    noValue -> R.string.safety_pay_strip_once
                    else -> if (transfer) R.string.safety_pay_strip_transfer else R.string.safety_pay_strip_pay
                }),
                bioTitle = t.get(when {
                    noValue -> R.string.safety_pay_bio_once
                    else -> if (transfer) R.string.safety_pay_bio_transfer else R.string.safety_pay_bio_pay
                }),
                bioSubtitle = bioSubtitle,
                bioDescription = t.get(R.string.safety_pay_bio_desc),
                icon = if (noValue) Icon.INFO else if (transfer) Icon.COIN else Icon.CARD,
                notFoundText = t.get(R.string.safety_pay_not_found),
            )
        }

        /** "예요/이에요" 고르기: 마지막 글자가 받침 있는 한글인가. */
        private fun endsWithFinalConsonant(s: String): Boolean {
            val c = s.trim().lastOrNull() ?: return false
            return c in '\uAC00'..'\uD7A3' && (c - '\uAC00') % 28 != 0
        }
    }
}
