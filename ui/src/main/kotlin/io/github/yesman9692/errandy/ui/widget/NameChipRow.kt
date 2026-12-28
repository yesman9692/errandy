package io.github.yesman9692.errandy.ui.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * 이름 바로 옆에 알약을 붙이는 한 줄(시안 25 ④의 "내 PC [방금 연결]").
 * 알약을 먼저 재고 이름은 남는 폭 안에서만 잰다 — 이름이 길면 이름이 줄어들고(말줄임) **알약은 잘리지 않는다**. 이름이 짧으면 알약이 이름 바로 옆에 붙는다.
 * 첫째 자식이 이름, 둘째가 알약이어야 한다.
 */
class NameChipRow(context: Context, private val gapPx: Int) : ViewGroup(context) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val title = getChildAt(0); val chip = getChildAt(1)
        val width = MeasureSpec.getSize(widthSpec)
        chip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val room = (width - chip.measuredWidth - gapPx).coerceAtLeast(0)
        title.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = maxOf(title.measuredHeight, chip.measuredHeight)
        setMeasuredDimension(width, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val title = getChildAt(0); val chip = getChildAt(1)
        val h = b - t
        title.layout(0, (h - title.measuredHeight) / 2, title.measuredWidth, (h - title.measuredHeight) / 2 + title.measuredHeight)
        val x = title.measuredWidth + gapPx
        chip.layout(x, (h - chip.measuredHeight) / 2, x + chip.measuredWidth, (h - chip.measuredHeight) / 2 + chip.measuredHeight)
    }

    /** 자식 둘을 한 번에 넣는다. */
    fun set(title: View, chip: View): NameChipRow { removeAllViews(); addView(title); addView(chip); return this }
}
