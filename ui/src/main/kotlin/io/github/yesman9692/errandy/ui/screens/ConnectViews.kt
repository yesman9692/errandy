package io.github.yesman9692.errandy.ui.screens

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.widget.Kit

/** 연결 화면들이 함께 쓰는 줄·묶음·알약(시안 14·17·18·19). 안드로이드 기본 뷰만. */
internal class ConnectViews(private val kit: Kit) {
    /** 줄의 왼쪽 글 두 개를 나중에 바꿀 수 있게 돌려주는 값. */
    class Row(val view: LinearLayout, val title: TextView, val sub: TextView?)

    fun label(s: CharSequence): TextView = kit.text(s, 13f, kit.sub, 600)

    /** `**` 사이의 글을 굵게. */
    fun bold(marked: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        marked.split("**").forEachIndexed { i, part ->
            val at = out.length
            out.append(part)
            if (i % 2 == 1) out.setSpan(StyleSpan(Typeface.BOLD), at, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    /** 흰 카드 하나에 줄 여러 개를 가는 선으로 나눠 담는다. */
    fun group(vararg rows: View): LinearLayout = LinearLayout(kit.c).apply {
        orientation = LinearLayout.VERTICAL
        background = kit.shape(kit.card, 22, kit.line)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        rows.forEachIndexed { i, r ->
            if (i > 0) addView(View(kit.c).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /**
     * 줄 하나: 왼쪽에 제목(+설명), 오른쪽에 [value] 글·[chevron] 화살표·[trailing] 뷰.
     * [onClick]이 있으면 눌림 물결이 생긴다. [dim]이면 흐리게(눌러도 아무 일 없음).
     */
    fun row(
        title: CharSequence,
        sub: CharSequence? = null,
        value: CharSequence? = null,
        chevron: Boolean = false,
        trailing: View? = null,
        leading: View? = null,
        highlight: Boolean = false,
        dim: Boolean = false,
        mono: Boolean = false,
        onClick: (() -> Unit)? = null,
    ): Row {
        val left = LinearLayout(kit.c).apply { orientation = LinearLayout.VERTICAL }
        val t = kit.text(title, 15.5f, kit.ink, 500).apply { if (mono) typeface = Typeface.MONOSPACE }
        left.addView(t)
        val s = sub?.let { kit.small(it) }
        if (s != null) left.addView(s)
        val box = LinearLayout(kit.c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = kit.dp(56)
            setPadding(kit.dp(18), kit.dp(12), kit.dp(14), kit.dp(12))
            if (highlight) setBackgroundColor(kit.color(R.color.ui_vglow))
            if (dim) alpha = 0.5f
            if (leading != null) addView(leading, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(12) })
            addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (value != null) addView(kit.text(value, 14.5f, kit.sub).apply { maxLines = 2 }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(10) })
            if (trailing != null) addView(trailing, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(10) })
            if (chevron) addView(kit.text("›", 20f, kit.sub), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(8) })
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                foreground = RippleDrawable(ColorStateList.valueOf(kit.color(R.color.ui_vglow)), null, ColorDrawable(Color.BLACK))
                setOnClickListener { onClick() }
            }
        }
        return Row(box, t, s)
    }

    /** 줄 오른쪽의 작은 알약 단추([복사]·[열기]·[닫기]·[새로 넣기]). 누르는 자리는 44dp 이상. */
    fun chip(label: CharSequence, onClick: (() -> Unit)? = null): TextView = kit.text(label, 13.5f, kit.vio, 600).apply {
        gravity = Gravity.CENTER
        minHeight = kit.dp(44)
        minWidth = kit.dp(48)
        setPadding(kit.dp(14), kit.dp(6), kit.dp(14), kit.dp(6))
        background = kit.shape(kit.color(R.color.ui_vglow), 40)
        if (onClick != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    /** 서버 스위치. 켜진 칸은 보라, 꺼진 칸은 옅은 선 색. */
    fun toggle(on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(kit.c).apply {
        isChecked = on
        isEnabled = enabled
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
        // 기본 트랙은 반투명이라 켜진 색이 옅게 보인다 — 켜짐은 꽉 찬 보라, 꺼짐은 연한 보라 알약으로 직접 그린다
        fun pill(color: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = kit.dp(20).toFloat(); setSize(kit.dp(46), kit.dp(26)) }
        trackDrawable = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), pill(kit.vio))
            addState(intArrayOf(), pill((kit.vio and 0x00FFFFFF) or (0x4D shl 24)))
        }
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    /** 연한 보라 안내 글(시안의 "방법을 바꾸면 주소도 …" 같은 안내). 테두리 없이 옅은 바탕. */
    fun note(s: CharSequence): TextView = kit.text(s, 13.5f, kit.ink).apply {
        background = kit.shape((kit.vio and 0x00FFFFFF) or (0x1C shl 24), 16)
        setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
    }

    /** 노란 주의 카드: 앞 문장만 굵게(시안 17·18의 "암호화되지 않아요."). */
    fun warn(lead: CharSequence, rest: CharSequence): LinearLayout {
        val ink = kit.color(R.color.ui_tile_warm_ink)
        val body = kit.text("", 13.5f, ink).apply {
            val s = SpannableString("$lead $rest")
            s.setSpan(StyleSpan(Typeface.BOLD), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = s
        }
        return LinearLayout(kit.c).apply {
            orientation = LinearLayout.HORIZONTAL
            // 기준선 맞춤을 켜 두면 큰 ⓘ에 맞춰 글이 아래로 밀려 마지막 줄이 잘린다
            isBaselineAligned = false
            background = kit.shape(kit.color(R.color.ui_tile_warm), 16, (kit.acc and 0x00FFFFFF) or (0x80 shl 24))
            setPadding(kit.dp(14), kit.dp(12), kit.dp(16), kit.dp(12))
            addView(kit.text("ⓘ", 18f, ink, 600), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(10) })
            addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** "주소가 바뀌었어요" 같은 큰 노란 카드. */
    fun warnCard(title: CharSequence, body: CharSequence, button: View): LinearLayout = LinearLayout(kit.c).apply {
        orientation = LinearLayout.VERTICAL
        background = kit.shape(kit.color(R.color.ui_tile_warm), 22, (kit.acc and 0x00FFFFFF) or (0x99 shl 24), 1)
        setPadding(kit.dp(18), kit.dp(16), kit.dp(18), kit.dp(16))
        addView(kit.text(title, 18f, kit.ink, 600))
        addView(kit.text(body, 14f, kit.color(R.color.ui_tile_warm_ink)).apply { }, kit.match(this, 6))
        addView(button, kit.match(button, 14))
    }
}
