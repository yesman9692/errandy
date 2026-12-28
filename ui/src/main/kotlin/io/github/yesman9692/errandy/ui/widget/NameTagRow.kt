package io.github.yesman9692.errandy.ui.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * 이름 옆의 작은 표시("필수"·"선택", 시안 55). 한 줄에 안 들어가면 표시를 이름 아래 줄로 내린다 — 이름도 표시도 자르지 않는다.
 * 첫째 자식이 이름, 둘째가 표시여야 한다.
 */
class NameTagRow(context: Context, private val gapPx: Int) : ViewGroup(context) {
    private var below = false

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val name = getChildAt(0); val tag = getChildAt(1)
        val width = MeasureSpec.getSize(widthSpec)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val most = MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
        tag.measure(most, free)
        name.measure(free, free)
        below = name.measuredWidth + gapPx + tag.measuredWidth > width
        name.measure(most, free)
        val h = if (below) name.measuredHeight + gapPx / 2 + tag.measuredHeight else maxOf(name.measuredHeight, tag.measuredHeight)
        setMeasuredDimension(width, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val name = getChildAt(0); val tag = getChildAt(1)
        val h = b - t
        val top = if (below) 0 else (h - name.measuredHeight) / 2
        name.layout(0, top, name.measuredWidth, top + name.measuredHeight)
        val x = if (below) 0 else name.measuredWidth + gapPx
        val y = if (below) h - tag.measuredHeight else (h - tag.measuredHeight) / 2
        tag.layout(x, y, x + tag.measuredWidth, y + tag.measuredHeight)
    }

    fun set(name: View, tag: View): NameTagRow { removeAllViews(); addView(name); addView(tag); return this }
}
