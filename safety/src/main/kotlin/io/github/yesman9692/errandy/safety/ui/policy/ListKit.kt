package io.github.yesman9692.errandy.safety.ui.policy

import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.safety.R

/** 설정 앱식 묶음 카드·목록 줄(시안 05·07 — 소통 앱·허용 인텐트·오류 기록도 같은 부품). */

/** 둥근 모서리로 자르는 묶음 카드(줄을 눌렀을 때 물결이 모서리 밖으로 안 나가게). [soft]이면 보랏빛 바탕(늘 켜 두는 보호 묶음). */
internal fun Kit.listCard(soft: Boolean = false): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.VERTICAL
    background = if (soft) shape(p.vioSoft, 22f) else shape(p.card, 22f, p.line)
    val r = dp(22f).toFloat()
    outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, r) } }
    clipToOutline = true
}

/** 묶음 머리 글자(13sp·600·sub). */
internal fun Kit.groupHeader(text: String): TextView = tv(text, 13f, 600, p.sub).apply { setPadding(dp(4f), 0, dp(4f), 0) }

/** 줄 사이 가는 선을 넣어 [rows]를 [card]에 담는다. */
internal fun Kit.fill(card: LinearLayout, rows: List<View>, soft: Boolean = false) {
    rows.forEachIndexed { i, r ->
        if (i > 0) card.addView(View(ctx).apply { setBackgroundColor(if (soft) p.vioSoft else p.line); layoutParams = LinearLayout.LayoutParams(-1, dp(1f).coerceAtLeast(1)) })
        card.addView(r)
    }
}

/**
 * 목록 줄. [lead]는 왼쪽(아이콘 상자·앱 아이콘·체크 동그라미), [trailing]은 오른쪽(없으면 ›, [chevron]=false면 아무것도 안 둠).
 * [t2Color]는 둘째 줄 색(기본 sub), [tag]는 첫 줄 뒤 작은 알약("직접" 등).
 */
internal fun Kit.listRow(
    t1: CharSequence, t2: CharSequence? = null, lead: View? = null, trailing: View? = null, chevron: Boolean = true,
    t2Color: Int = p.sub, t2Bold: Boolean = false, tag: String? = null, t2Masked: Boolean = false, t2Out: ((TextView) -> Unit)? = null, onClick: (() -> Unit)? = null,
): LinearLayout = LinearLayout(ctx).apply {
    gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60f); setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
    if (lead != null) addView(lead, LinearLayout.LayoutParams(lead.layoutParams?.width ?: -2, lead.layoutParams?.height ?: -2).apply { marginEnd = dp(12f) })
    val tx = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    // 첫 줄: 이름 + 작은 알약. 가로 줄이면 긴 이름이 폭을 다 먹어 알약이 폭 0으로 사라지므로(검수 H-1 훑기) 모자라면 알약이 다음 줄로 내려가게 FlowLayout
    if (tag == null) tx.addView(tv(t1, 15.5f, 500), LinearLayout.LayoutParams(-2, -2))
    else tx.addView(FlowLayout(ctx, dp(6f)).apply {
        addView(tv(t1, 15.5f, 500))
        addView(tv(tag, 11f, 700, p.acc).apply { background = pill(p.accSoft); setPadding(dp(7f), dp(1f), dp(7f), dp(1f)) })
    })
    if (t2 != null) tx.addView(tv(t2, 13f, if (t2Bold) 600 else 400, t2Color).also { v -> if (t2Masked) v.id = R.id.own_masked; t2Out?.invoke(v) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2f) })
    addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
    if (trailing != null) addView(trailing, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10f) })
    else if (chevron) addView(tv("›", 20f, 400, p.sub), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10f) })
    if (onClick != null) {
        isClickable = true; filterTouchesWhenObscured = true; setOnClickListener { onClick() }
        val a = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); foreground = a.getDrawable(0); a.recycle()
    }
}

/**
 * 줄이 수백 개여도 메인 스레드를 한 번에 오래 막지 않게 [chunk]개씩 나눠 만든다(검수 M-4). 한 묶음을 만들 때마다 [afterChunk],
 * 다 만들면(빈 목록이면 바로) [onDone]. 묶음 사이에 화면이 그려질 틈이 생긴다. [alive]가 false가 되면(화면이 닫힘) 그만둔다.
 */
internal fun <T> inChunks(items: List<T>, alive: () -> Boolean, chunk: Int = 24, step: (T) -> Unit, afterChunk: () -> Unit = {}, onDone: () -> Unit = {}) {
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    fun run(from: Int) {
        if (!alive()) return
        val to = minOf(items.size, from + chunk)
        for (i in from until to) step(items[i])
        afterChunk()
        if (to >= items.size) onDone() else main.post { run(to) }
    }
    run(0)
}

/** 줄 왼쪽의 보랏빛 아이콘 상자(34dp). */
internal fun Kit.rowIcon(res: Int): View = iconBox(res, p.vio, p.vioSoft)

/** 경고 빈 동그라미(24dp) — 늘 켜 두는 보호를 **껐을 때** 체크 동그라미 자리(검수 M-7: 꺼진 보호에 켜짐 표시를 달지 않는다). */
internal fun Kit.warnCircle(): View = android.widget.FrameLayout(ctx).apply {
    background = GradientShape.ring(p.warn, dp(2f)); layoutParams = LinearLayout.LayoutParams(dp(24f), dp(24f))
}

/** 체크 동그라미(24dp, 호박빛 — 늘 켜 두는 보호 묶음의 "켬" 표시). */
internal fun Kit.okCircle(): View = android.widget.FrameLayout(ctx).apply {
    background = GradientShape.oval(p.acc); layoutParams = LinearLayout.LayoutParams(dp(24f), dp(24f))
    addView(icon(R.drawable.safety_i_check, 15, p.accInk).apply { layoutParams = android.widget.FrameLayout.LayoutParams(dp(15f), dp(15f), Gravity.CENTER) })
}

internal object GradientShape {
    fun oval(color: Int) = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color) }
    fun ring(color: Int, strokePx: Int) = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0); setStroke(strokePx.coerceAtLeast(1), color) }
}

/** 화면 바깥 틀: [content]를 스크롤하고 [footer](있으면)는 아래 고정. 상태줄·내비게이션 막대 여백을 준다. */
internal fun Kit.screen(content: View, footer: View? = null, withIme: Boolean = false): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.VERTICAL; setBackgroundColor(p.bg)
    addView(android.widget.ScrollView(ctx).apply { addView(content); isVerticalScrollBarEnabled = false; isFillViewport = false }, LinearLayout.LayoutParams(-1, 0, 1f))
    if (footer != null) { addView(View(ctx).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, dp(1f).coerceAtLeast(1))); addView(footer, LinearLayout.LayoutParams(-1, -2)) }
    io.github.yesman9692.errandy.safety.ui.SystemInsets.apply(this, withIme)
}

/** 화면 본문 세로 열(좌우 22dp). */
internal fun Kit.page(): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22f), 0, dp(22f), dp(16f)) }

/** 아래 고정 단추 줄 틀(위 12dp·아래 10dp). */
internal fun Kit.footerBox(): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22f), dp(12f), dp(22f), dp(10f)); setBackgroundColor(p.bg) }

