package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.BlockReasons
import org.json.JSONObject

/**
 * phone_status 값 사이의 일관성 규칙 (0.2.12). 정책 쪽 판정과 화면 장면 판정이 시간차로 서로 다른 장면을 읽으면
 * (예: HOME 직후 hidden_screen=false, foreground=launcher, block_reason=blocked_app이 함께 나옴) 값이 어긋난다.
 * 최종 block_reason을 기준으로 맞춘다: 화면이 가려진 이유(차단 앱·알림창)이면 hidden_screen=true이고 foreground·claude_app_foreground는 없다.
 */
object StatusRules {
    private val HIDING_REASONS = setOf(BlockReasons.BLOCKED_APP, BlockReasons.NOTICE_PANEL)

    fun enforceConsistency(s: JSONObject) {
        if (s.optString("block_reason") in HIDING_REASONS) {
            s.put("hidden_screen", true)
            s.put("foreground", JSONObject.NULL)
            s.remove("claude_app_foreground")
        }
    }
}
