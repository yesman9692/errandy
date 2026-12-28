package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.content.res.Configuration

/**
 * 돈 승인 창의 모양(치수 dp·글씨 sp) 한곳. 색은 SafetyColors.kt의 [PayColors]. 값의 출처는 디자인 시안 27·27b(docs/design/src/pay-match.css, 1px = 1dp).
 * 모양을 바꿀 때는 이 파일만, 글을 바꿀 때는 safety_pay_strings.xml만 고친다.
 */
internal object PayStyle {
    const val CARD_SIDE = 12f
    const val STRIP_SIDE = 10f
    const val CARD_RADIUS = 26f
    const val STRIP_RADIUS = 22f
    const val EDGE = 2f
    const val ELEVATION = 14f
    /** 화면 가장자리(상태·내비게이션 막대)와의 여백. */
    const val SCREEN_MARGIN = 10f
    /** 가리면 안 되는 글과 창 사이 틈. */
    const val GAP = 8f

    const val TITLE_SP = 20f
    const val LINE_SP = 14.5f
    const val LABEL_SP = 14f
    const val VALUE_SP = 22f
    const val MONEY_SP = 32f
    const val WAS_SP = 14.5f
    const val WHY_SP = 15f
    const val BUTTON_SP = 16f
    const val BUTTON_DP = 52f
    const val STRIP_BUTTON_DP = 48f
    /** 글씨가 이 배율 이상이면 이름표를 값 위로 올린다. */
    const val STACK_FONT_SCALE = 1.15f

    /** 맞은 글자 테두리(PM-FR-10): 두께·모서리·바깥으로 넓히는 폭. */
    const val HIT_STROKE = 2.5f
    const val HIT_RADIUS = 8f
    const val HIT_OUT_X = 5f
    const val HIT_OUT_Y = 1f

    fun night(ctx: Context): Boolean = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}
