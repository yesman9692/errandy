package io.github.yesman9692.errandy.safety.ui

import android.view.View
import android.view.WindowInsets

/**
 * 화면 가장자리까지 그리는(edge-to-edge) 앱에서 상태줄·내비게이션 막대·카메라 구멍에 내용이 가리지 않게 하는 공용 도우미 (0.2.3, 버그 1).
 * Android 15+에서 targetSdk 35 앱은 시스템 막대 아래까지 그려지므로, 화면(Activity)마다 이 여백을 줘야 아래 고정 단추가 막대에 안 가린다.
 *
 * 화면의 맨 바깥 뷰(고정 단추가 있으면 단추까지 포함하는 뷰)에 한 번만 건다. 원래 padding은 유지하고 시스템 여백을 더한다.
 * @param withIme true면 키보드 높이도 아래 여백에 더한다(입력칸이 단추 위에 있는 화면).
 */
object SystemInsets {
    fun apply(root: View, withIme: Boolean = false) {
        val l = root.paddingLeft
        val t = root.paddingTop
        val r = root.paddingRight
        val b = root.paddingBottom
        root.setOnApplyWindowInsetsListener { v, insets ->
            var types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            if (withIme) types = types or WindowInsets.Type.ime()
            val i = insets.getInsets(types)
            v.setPadding(l + i.left, t + i.top, r + i.right, b + i.bottom)
            WindowInsets.CONSUMED
        }
        root.requestApplyInsets()
    }
}
