package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.SafetyTexts

/**
 * 승인 창 글 꾸리기(실기 보완 4·M-2): [PolicyEngine]이 구조([ApprovalPrompt])를 만들고 승인 창 화면([io.github.yesman9692.errandy.safety.ui.policy.ApprovalActivity])이 칸마다 라벨을 붙여 그린다.
 * 화면·Claude가 쓴 글은 [clean]을 거쳐 **한 줄**이 되므로 값 안에서 새 줄·다른 줄 모양을 만들 수 없다.
 */
object PromptLines {
    /** 라벨 + `: ` 꼴 접두어(평문 변환·시험용). 화면은 구조([ApprovalPrompt])를 그대로 그리므로 이 글로 줄을 나누지 않는다. */
    fun recipientPrefix(t: SafetyTexts): String = t.get(R.string.safety_prompt_recipient_label) + ": "
    fun contentPrefix(t: SafetyTexts): String = t.get(R.string.safety_prompt_content_label) + ": "
    fun packagePrefix(t: SafetyTexts): String = t.get(R.string.safety_prompt_package_label) + ": "
    fun recipientUnreadText(t: SafetyTexts): String = t.get(R.string.safety_prompt_recipient_unread)

    /** 제어·서식 문자, 모든 공백류, 그리고 눈에 안 보이는 채움 문자(한글 채움 U+3164·U+FFA0·U+115F·U+1160, 점자 빈칸 U+2800)를 한 칸 공백으로. */
    private val SEPARATORS = Regex("[\\p{Cc}\\p{Cf}\\p{Z}\\p{Zl}\\p{Zp}\\u3164\\uFFA0\\u115F\\u1160\\u2800]+")

    /**
     * 승인 창에 넣을 글 한 조각: 제어문자·서식 문자·모든 공백류(\p{Z}: 줄 구분 U+2028·문단 구분 U+2029·특수 공백 포함)를 한 칸 공백으로 바꾸고 앞뒤를 자른 뒤 [max]자로 줄인다. 비면 null.
     */
    fun clean(s: String?, max: Int): String? =
        s?.replace(SEPARATORS, " ")?.replace('「', '\'')?.replace('」', '\'')?.trim()?.take(max)?.takeIf { it.isNotEmpty() } // 「」는 화면이 값을 감싸는 표시라 값 안에서는 '로(값이 스스로 닫는 표시를 만들지 못하게, L-2)

    /**
     * 평문 변환의 요약 줄: [clean]한 글이 패키지·받는 사람·내용 줄 모양(`패키지: `…)으로 시작하면 앞에 `· `를 붙인다.
     * (구조로 넘기는 승인 창에서는 칸이 섞이지 않으므로 필요 없지만, 평문으로 읽는 시험·로그가 줄 모양을 흉내 낸 요약에 속지 않게 남겨 둔다 — 검수 L-1)
     */
    fun summaryLine(t: SafetyTexts, clean: String): String =
        if (clean.startsWith(packagePrefix(t)) || clean.startsWith(recipientPrefix(t)) || clean.startsWith(contentPrefix(t))) "· $clean" else clean
}
