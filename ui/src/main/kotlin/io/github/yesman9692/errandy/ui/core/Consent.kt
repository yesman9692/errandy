package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.ui.R

/** 접근성을 켜기 전에 보여 주는 동의 글(M-5, 설계서 1.1 6단계). */
object Consent {
    fun title(t: UiTexts): String = t.get(R.string.ui_consent_title)
    fun button(t: UiTexts): String = t.get(R.string.ui_consent_button)

    /** (머리말, 내용). */
    fun accessibility(t: UiTexts): List<Pair<String, String>> = listOf(
        t.get(R.string.ui_consent_reads_head) to t.get(R.string.ui_consent_reads_body),
        t.get(R.string.ui_consent_does_head) to t.get(R.string.ui_consent_does_body),
        t.get(R.string.ui_consent_goes_head) to t.get(R.string.ui_consent_goes_body),
        t.get(R.string.ui_consent_not_head) to t.get(R.string.ui_consent_not_body),
        t.get(R.string.ui_consent_store_head) to t.get(R.string.ui_consent_store_body),
    )

    fun plainText(t: UiTexts): String = accessibility(t).joinToString("\n\n") { "${it.first}: ${it.second}" }
}
