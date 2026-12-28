package io.github.yesman9692.errandy.safety

import org.json.JSONObject

/** debug 빌드만: phone_tap이 어떻게 눌렀는지 폰에서 가려내는 진단 값. 화면 글·받는 분·금액은 받지 않는다. 누르는 방식에는 쓰지 않는다. */
object TapDiag {
    fun of(className: String?, inWebView: Boolean, long: Boolean, action: Boolean?, gesture: Boolean?): JSONObject? {
        val o = JSONObject().put("class", className ?: "").put("webview", inWebView)
        action?.let { o.put(if (long) "action_long_click" else "action_click", it) }
        gesture?.let { o.put("gesture", it) }
        return o
    }
}
