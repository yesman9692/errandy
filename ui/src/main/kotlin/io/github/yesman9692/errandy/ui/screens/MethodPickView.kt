package io.github.yesman9692.errandy.ui.screens

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.MethodPick
import io.github.yesman9692.errandy.ui.core.UiTexts
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 연결 방식 카드 셋(시안 42). [연결 방식] 화면과 처음 안내가 같이 쓴다. 카드는 라디오 단추 하나로 읽히고
 * [자세히]는 따로 초점을 받는다(13.6). 고르기·펼치기는 [onSelect]·[onToggle]로 알릴 뿐 아무것도 켜지 않는다.
 */
internal class MethodPickView(
    private val kit: Kit,
    private val texts: UiTexts,
    private val onSelect: (MethodPick.Card) -> Unit,
    private val onToggle: (MethodPick.Card) -> Unit,
) {
    private val c get() = kit.c
    /** 글씨가 크면 이름표를 글 위로 올린다. */
    private val stacked get() = c.resources.configuration.fontScale >= 1.25f

    private data class Words(val name: String, val small: String?, val forWhom: String, val usable: String, val more: List<String>)

    private fun words(card: MethodPick.Card): Words = when (card) {
        MethodPick.Card.NGROK -> Words("ngrok", null, texts.get(R.string.ui_mp_ngrok_for), texts.get(R.string.ui_cn_usable_both),
            listOf(texts.get(R.string.ui_mp_ngrok_more), texts.get(R.string.ui_fs_pass_ngrok)))
        MethodPick.Card.QUICK -> Words("Cloudflare", texts.get(R.string.ui_cn_quick_title), texts.get(R.string.ui_mp_quick_for), texts.get(R.string.ui_cn_usable_both),
            listOf(texts.get(R.string.ui_mp_quick_more), texts.get(R.string.ui_fs_pass_cf)))
        MethodPick.Card.PC -> Words(texts.get(R.string.ui_mp_pc_title), null, texts.get(R.string.ui_mp_pc_for), texts.get(R.string.ui_cn_usable_pc),
            listOf(texts.get(R.string.ui_mp_pc_more)))
    }

    fun card(card: MethodPick.Card, selected: Boolean, inUse: Boolean, open: Boolean): View {
        val w = words(card)
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = kit.shape(kit.card, 22, if (selected) kit.vio else kit.line, if (selected) 2 else 1)
            setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(6))
        }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(kit.card)
                setStroke(kit.dp(if (selected) 6 else 2), if (selected) kit.vio else kit.sub)
            }
        }, LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { marginEnd = kit.dp(10) })
        head.addView(kit.text(w.name, 17f, kit.ink, 700), LinearLayout.LayoutParams(-2, -2))
        w.small?.let { head.addView(kit.small(it), LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(8) }) }
        if (card == MethodPick.Card.NGROK) head.addView(chip(texts.get(R.string.ui_mp_pick)), LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(8) })
        if (inUse) head.addView(chip(texts.get(R.string.ui_cn_in_use)), LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(8) })
        box.addView(head)
        val forWhom = pair(texts.get(R.string.ui_mp_for), w.forWhom)
        box.addView(forWhom, top(10))

        val usable = pair(texts.get(R.string.ui_cn_row_usable), w.usable)
        val more = kit.text(texts.get(if (open) R.string.ui_mp_less else R.string.ui_mp_more), 13.5f, kit.vio, 700).apply {
            gravity = Gravity.CENTER
            minHeight = kit.dp(48)
            minWidth = kit.dp(56)
            isClickable = true
            isFocusable = true
            stateDescription = texts.get(if (open) R.string.ui_mp_opened else R.string.ui_mp_closed)
            setOnClickListener { onToggle(card) }
        }
        box.addView(LinearLayout(c).apply {
            gravity = Gravity.BOTTOM
            addView(usable, LinearLayout.LayoutParams(0, -2, 1f).apply { bottomMargin = kit.dp(12) })
            addView(more, LinearLayout.LayoutParams(-2, -2))
        }, top(2))

        if (open) {
            box.addView(View(c).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(-1, 1))
            w.more.forEachIndexed { i, s ->
                box.addView(kit.text(s, 14f), top(10).apply { if (i == w.more.lastIndex) bottomMargin = kit.dp(10) })
            }
        }

        // 카드 = 라디오 단추 하나(이름·이런 분께·쓸 수 있는 곳을 한 번에 읽는다). [자세히]와 펼친 글은 따로 읽힌다
        box.apply {
            isClickable = true
            isFocusable = true
            isScreenReaderFocusable = true
            isSelected = selected
            contentDescription = listOfNotNull(
                w.name, w.small, texts.get(R.string.ui_mp_pick).takeIf { card == MethodPick.Card.NGROK },
                texts.get(R.string.ui_cn_in_use).takeIf { inUse }, texts.get(R.string.ui_mp_for) + " " + w.forWhom,
                texts.get(R.string.ui_cn_row_usable) + " " + w.usable,
            ).joinToString(", ")
            stateDescription = texts.get(if (selected) R.string.ui_onb_level_selected else R.string.ui_onb_level_not_selected)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = host.isSelected
                }
            }
            setOnClickListener { onSelect(card) }
        }
        for (v in listOf(head, forWhom, usable)) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        return box
    }

    private fun top(dp: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(dp) }

    private fun chip(s: String): TextView = kit.text(s, 11.5f, kit.accInk, 700).apply {
        background = kit.shape(kit.vio, 40)
        setPadding(kit.dp(8), kit.dp(2), kit.dp(8), kit.dp(2))
    }

    /** 이름표 + 값. 큰 글씨에서는 위아래. */
    private fun pair(label: String, value: String): LinearLayout = LinearLayout(c).apply {
        orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        addView(kit.small(label), if (stacked) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(kit.dp(84), -2))
        addView(kit.text(value, 13.5f, kit.ink, 500), if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
    }
}
