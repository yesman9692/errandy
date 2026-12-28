package io.github.yesman9692.errandy.ui.screens

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 안내의 "예시 그림": 점선 테두리에 "예시" 표. 그림 속 단추는 색을 채우지 않고 눌리지 않는다.
 * 토크백에는 초점 하나로 읽힌다.
 */
internal class Pictures(private val kit: Kit) {
    private val c get() = kit.c

    /** [tag]가 있으면 왼쪽 위 작은 표(예: "예시") 옆에 [caption]. */
    fun picture(tag: String?, caption: String, build: LinearLayout.() -> Unit): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        if (tag != null) head.addView(kit.text(tag, 11.5f, kit.ink, 700).apply {
            background = dashed()
            setPadding(kit.dp(8), kit.dp(2), kit.dp(8), kit.dp(2))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(8) })
        head.addView(kit.small(caption), LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(head)
        val inside = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = dashed()
            setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12))
            build()
        }
        box.addView(inside, kit.match(inside, 6))
        val spoken = StringBuilder()
        collect(box, spoken)
        for (i in 0 until box.childCount) box.getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        box.isFocusable = true
        box.isScreenReaderFocusable = true
        box.contentDescription = spoken.toString()
        return box
    }

    private fun collect(v: View, out: StringBuilder) {
        if (v is TextView && v.text.isNotBlank()) out.append(v.text).append(". ")
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
    }

    fun dashed(): GradientDrawable = GradientDrawable().apply {
        setColor(kit.bg)
        cornerRadius = kit.dp(14).toFloat()
        setStroke(kit.dp(1), kit.line, kit.dp(5).toFloat(), kit.dp(4).toFloat())
    }

    /** 그림 속 단추: 테두리만. */
    fun fake(label: String): TextView = kit.text("▸ $label", 13.5f, kit.ink, 700, center = true).apply {
        background = kit.shape(kit.card, 12, kit.line, 2)
        setPadding(kit.dp(14), kit.dp(7), kit.dp(14), kit.dp(7))
    }

    /** 차례 번호 동그라미. */
    fun number(n: Int): TextView = kit.text("$n", 12.5f, kit.accInk, 700).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.vio) }
    }

    /** 번호 + 글 한 줄. */
    fun numberedRow(n: Int, s: CharSequence): View {
        // 기준선 맞춤을 끈다: 켜 두면 여러 줄 글이 아래로 밀려 마지막 줄 아래가 잘릴 수 있다(10.4 0-3)
        val row = LinearLayout(c).apply { isBaselineAligned = false }
        row.addView(number(n), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(10) })
        val label = kit.text(s, 15f)
        label.setPadding(0, ((kit.dp(24) - label.lineHeight) / 2).coerceAtLeast(0), 0, 0) // 첫 줄을 동그라미 가운데에
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }
}
