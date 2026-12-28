package io.github.yesman9692.errandy.safety.ui.policy

import android.widget.Button

/**
 * 승인 창 안의 단추 모양(시안 28 "가"). 승인 창에서만 덧입힌다 - 여러 화면이 함께 쓰는 [ButtonRow]·`Kit.outline`은 그대로다.
 */
internal fun Kit.approveLook(b: Button) {
    b.background = shape(ApproveColors.fill(PayStyle.night(ctx)), 999f, p.vio, 2f)
    b.setTextColor(p.vio); b.textSize = 16f; b.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
}

/** 흰 거절 단추([취소]·[거절]·[멈추기]): 테두리만 진하게(`sub` 1.5dp). */
internal fun Kit.denyEdge(b: Button) { b.background = shape(p.card, 999f, p.sub, 1.5f) }
