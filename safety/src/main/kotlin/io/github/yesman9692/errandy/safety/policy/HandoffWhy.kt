package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.HandoffReasons

/**
 * 폰이 아는 넘겨주기 까닭(SA-FR-123). 카드·알림의 첫 줄은 `h_why_<key>`(무엇 때문에), 둘째 줄은 `h_do_<key>`(무엇을 해 달라)다.
 * 폰 안에서만 쓰는 값이고 Claude에게 가는 응답에는 넣지 않는다(가려 둔 금융 앱인지가 새지 않게).
 */
enum class HandoffWhy(val key: String) {
    /** 결제·송금은 직접 누르기로 설정(K36=user). */
    MONEY_BY_USER("money_by_user"),
    PROTECTED("protected"),
    /** 허용하지 않은 앱. */
    BLOCKED("blocked"),
    /** 가려 둔 금융 앱(K8). */
    FINANCIAL_HIDDEN("financial_hidden"),
    OTHER("other");

    companion object {
        /** 폰의 거절을 넘겨주기 까닭으로 삼는 시간. */
        const val REFUSAL_MS = 120_000L

        private val REFUSABLE = setOf(HandoffReasons.FINAL_STEP, HandoffReasons.OTHER, HandoffReasons.BLOCKED_APP, HandoffReasons.PROTECTED_SCREEN)

        /**
         * 카드에 쓸 까닭. [refused](폰이 직전에 거절한 까닭)가 있으면 Claude가 보낸 [reason]보다 앞선다.
         * null이면 지금 있는 `h_reason_<reason>`·`h_todo_<reason>` 글을 쓴다(인증·로그인·잠금·묻기).
         */
        fun of(reason: String, refused: HandoffWhy?): HandoffWhy? = if (reason !in REFUSABLE) null else refused ?: when (reason) {
            HandoffReasons.FINAL_STEP -> MONEY_BY_USER
            HandoffReasons.PROTECTED_SCREEN -> PROTECTED
            HandoffReasons.BLOCKED_APP -> BLOCKED
            else -> OTHER
        }
    }
}
