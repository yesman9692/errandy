package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.tools.screen.Box
import io.github.yesman9692.errandy.safety.R

/**
 * 안전 화면 부품(시안 README 4절의 값). `:ui`의 Kit과 같은 언어(카드 22dp·완전 둥근 단추·가는 제목)를 기본 뷰만으로 만든다 — 머티리얼·컴포즈 의존성 없음.
 * 모듈이 달라 `:ui`의 Kit을 가져다 쓰지 않고 같은 값으로 따로 둔다. 색은 만들 때 [SafetyColors]에서 읽는다(화면은 밤낮이 바뀌면 다시 만들어진다).
 * 이 부품들로 만든 화면에는 [SafetyStyle.paint]를 부르지 않는다(그건 옛 화면용 — 단추를 덮어쓴다).
 */
internal class Kit(val ctx: Context) {
    val p: SafetyPalette = SafetyColors.of(ctx)
    private val d = ctx.resources.displayMetrics.density

    fun dp(v: Float): Int = (v * d + 0.5f).toInt()
    fun dp(v: Int): Int = dp(v.toFloat())

    enum class Chip { ACC, VIO, WARN, WSOFT, LINE }

    private fun font(weight: Int): Typeface = Typeface.create(Typeface.DEFAULT, weight, false)

    // ---------- 글 ----------
    fun tv(text: CharSequence, sp: Float = 15.5f, weight: Int = 400, color: Int = p.ink): TextView = KeepWordsTextView(ctx).apply {
        this.text = text; textSize = sp; typeface = font(weight); setTextColor(color)
        includeFontPadding = false; setLineSpacing(0f, 1.25f)
    }
    fun mono(text: CharSequence, sp: Float = 12f, color: Int = p.sub): TextView = tv(text, sp, 400, color).apply { typeface = Typeface.MONOSPACE }

    /** 화면 제목(27sp·가늘게). */
    fun screenTitle(text: CharSequence): TextView = tv(text, 27f, 300)
    /** 시트 제목(22sp·600). */
    fun sheetTitle(text: CharSequence): TextView = tv(text, 22f, 600)
    /** 라벨(12.5sp·600·sub) + 흐린 덧말(보통 굵기). */
    fun label(text: String, aside: String? = null): TextView = tv(text, 12.5f, 600, p.sub).apply {
        if (aside != null) {
            val sb = android.text.SpannableStringBuilder(text)
            val from = sb.length
            sb.append(" · ").append(aside)
            sb.setSpan(android.text.style.StyleSpan(Typeface.NORMAL), from, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            this.text = sb
        }
    }

    // ---------- 모양 ----------
    fun shape(fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f, dashed: Boolean = false): GradientDrawable = GradientDrawable().apply {
        setColor(fill); cornerRadius = radiusDp * d
        if (stroke != 0) { if (dashed) setStroke(dp(strokeDp), stroke, dp(5f).toFloat(), dp(4f).toFloat()) else setStroke(dp(strokeDp).coerceAtLeast(1), stroke) }
    }
    fun topRounded(fill: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(fill); val r = radiusDp * d; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    fun pill(fill: Int, stroke: Int = 0): GradientDrawable = shape(fill, 999f, stroke)

    fun icon(res: Int, sizeDp: Int, tint: Int): ImageView = ImageView(ctx).apply {
        setImageResource(res); setColorFilter(tint); scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun drawable(res: Int, sizeDp: Int, tint: Int): Drawable = ctx.getDrawable(res)!!.mutate().apply { setTint(tint); setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }

    // ---------- 칩 ----------
    fun chip(text: String, kind: Chip, iconRes: Int? = null, heightDp: Int = 28, sp: Float = 13f): TextView = TextView(ctx).apply {
        this.text = text; textSize = sp; typeface = font(600); includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL
        val (bgc, fg, line) = when (kind) {
            Chip.ACC -> Triple(p.accSoft, p.acc, 0); Chip.VIO -> Triple(p.vioSoft, p.vio, 0)
            Chip.WARN -> Triple(p.warn, p.onWarn, 0); Chip.WSOFT -> Triple(p.warnSoft, p.warn, 0); Chip.LINE -> Triple(0, p.sub, p.line)
        }
        setTextColor(fg); background = pill(bgc, line)
        // 높이는 최소값만(고정 높이면 글씨를 키울 때 위아래가 잘린다), 줄 수 제한 없음(이름·값이 정보라 말줄임 없이 줄바꿈 — 검수 M-5)
        setPadding(dp(11f), dp(3f), dp(11f), dp(3f)); minHeight = dp(heightDp); minimumHeight = dp(heightDp)
        if (iconRes != null) { setCompoundDrawablesRelative(drawable(iconRes, 15, fg), null, null, null); compoundDrawablePadding = dp(6f) }
    }

    /** 고를 수 있는 칩(거절 이유·거르기). [on]이면 고른 모양(`ink` 바탕). 모양 바꾸기는 [setPick]. */
    fun pickChip(text: String, on: Boolean, heightDp: Int = 32, onClick: () -> Unit): TextView = chip(text, Chip.LINE, null, heightDp).apply {
        setPick(this, on)
        isClickable = true; filterTouchesWhenObscured = true; setOnClickListener { onClick() }
    }
    fun setPick(v: TextView, on: Boolean) {
        if (on) { v.background = pill(p.ink, p.ink); v.setTextColor(p.bg) } else { v.background = pill(0, p.line); v.setTextColor(p.sub) }
        v.isSelected = on
    }

    /**
     * 고르기 줄·카드를 TalkBack이 "라디오 · 선택됨/선택 안 됨"으로 읽게 한다(검수 M-5·L-6). 모양(라디오 그림·테두리)은 그리는 쪽이 따로 바꾸고,
     * 이것은 접근성 정보만 — [on]이 바뀔 때마다 다시 부른다.
     */
    fun asRadio(v: View, on: Boolean) {
        v.isSelected = on
        v.stateDescription = ctx.getString(if (on) R.string.safety_common_selected else R.string.safety_common_not_selected)
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.RadioButton::class.java.name; info.isCheckable = true; info.isChecked = host.isSelected
            }
        }
    }

    // ---------- 상자 ----------
    fun valueBox(text: String, big: Boolean = false, maxLines: Int = 0): TextView = tv(text, if (big) 19f else 16f, if (big) 600 else 400).apply {
        background = shape(p.card, 14f, p.line); setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
        if (maxLines > 0) { this.maxLines = maxLines; ellipsize = TextUtils.TruncateAt.END }
    }
    private fun boxRow(fill: Int, stroke: Int, radius: Float, vararg views: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; background = shape(fill, radius, stroke); setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        views.forEach { addView(it) }
    }
    /** 장밋빛 경고 상자. [bold]는 굵은 경고색 앞머리, [body]는 그 아래 본문. */
    fun alertBox(bold: String?, body: String?): LinearLayout {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (bold != null) col.addView(tv(bold, 15f, 700, p.warn))
        if (body != null) col.addView(tv(body, 14f, 400, p.ink), LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (bold != null) dp(2f) else 0 })
        val ic = icon(R.drawable.safety_i_alert, 20, p.warn)
        return boxRow(p.warnSoft, p.warnLine, 16f, ic.also { it.layoutParams = LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(10f); topMargin = dp(1f) } }, col.also { col.layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
    }
    /** 보랏빛 안내 상자. */
    fun infoBox(text: String): TextView = tv(text, 13.5f).apply { background = shape(p.vioSoft, 16f); setPadding(dp(14f), dp(12f), dp(14f), dp(12f)) }
    /** 점선 "참고용" 상자 — 바깥(Claude·클라이언트)이 쓴 글. [title] 아래 [body]. */
    fun refBox(title: String, body: CharSequence): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; background = shape(0, 16f, android.graphics.Color.argb(115, android.graphics.Color.red(p.sub), android.graphics.Color.green(p.sub), android.graphics.Color.blue(p.sub)), 1.5f, dashed = true)
        setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(R.drawable.safety_i_info, 14, p.sub).also { it.layoutParams = LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) } })
            addView(tv(title, 11.5f, 600, p.sub))
        })
        addView(tv(body, 13f, 400, p.sub), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
    }
    /** 한 줄 안내(작은 info 아이콘 + 12.5sp 글). */
    fun rule(text: String): LinearLayout = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(icon(R.drawable.safety_i_info, 15, p.sub).also { it.layoutParams = LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) } })
        addView(tv(text, 12.5f, 400, p.sub), LinearLayout.LayoutParams(0, -2, 1f))
    }
    fun card(radius: Float = 22f): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = shape(p.card, radius, p.line) }

    // ---------- 단추 ----------
    private fun baseButton(text: String): Button = Button(ctx).apply {
        this.text = text; isAllCaps = false; stateListAnimator = null; textSize = 16f; typeface = font(600); minHeight = dp(54f); minimumHeight = dp(54f)
        includeFontPadding = false; setPadding(dp(18f), dp(6f), dp(18f), dp(6f)); maxLines = 3; filterTouchesWhenObscured = true // 말줄임 없이 줄바꿈(M-5)
    }
    fun primary(text: String, iconRes: Int? = null): Button = baseButton(text).apply {
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(p.vio, p.acc)).apply { cornerRadius = 999f * d }
        setTextColor(p.accInk)
        if (iconRes != null) { setCompoundDrawablesRelative(drawable(iconRes, 20, p.accInk), null, null, null); compoundDrawablePadding = dp(8f); setPadding(dp(24f), 0, dp(24f), 0) }
    }
    fun outline(text: String): Button = baseButton(text).apply { background = pill(p.card, p.line).also { it.setStroke(dp(1f).coerceAtLeast(1), p.line) }; setTextColor(p.ink) }
    /** 작은 글 단추(장밋빛 "열기" 등). */
    fun textButton(text: String, color: Int): TextView = tv(text, 14f, 600, color).apply {
        setPadding(dp(12f), dp(8f), dp(12f), dp(8f)); isClickable = true; filterTouchesWhenObscured = true; minHeight = dp(44f); gravity = Gravity.CENTER
    }
    /** 꺼진 단추: 알파 0.42, 눌러도 아무 일 없음. 켜지는 조건은 부르는 쪽이 [setEnabledLook]으로. */
    fun setEnabledLook(b: View, enabled: Boolean) { b.isEnabled = enabled; b.alpha = if (enabled) 1f else 0.42f }

    // ---------- 줄 모양 ----------
    fun lp(w: Int = -1, h: Int = -2, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); bottomMargin = dp(bottom); marginStart = dp(start); marginEnd = dp(end) }
    fun spacer(hDp: Int): View = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, dp(hDp)) }
    fun hline(): View = View(ctx).apply { setBackgroundColor(p.line); layoutParams = LinearLayout.LayoutParams(-1, dp(1f).coerceAtLeast(1)) }

    /** 앱 아이콘 칸: 실제 앱 아이콘(없으면 이름 첫 글자 칸). [pkg]는 폰이 만든 패키지 글. */
    fun appTile(pkg: String?, label: String, sizeDp: Int, radiusDp: Float): View {
        // 처음엔 이름 첫 글자 칸을 바로 그리고, 실제 아이콘은 배경 스레드에서 읽어 올린다(앱이 수백 개여도 화면이 멈추지 않게 — 검수 M-4). 캐시에 있으면 바로.
        val v = FrameLayout(ctx)
        v.addView(TextView(ctx).apply {
            text = label.trim().take(1).uppercase(); gravity = Gravity.CENTER; textSize = sizeDp * 0.4f; typeface = font(700); setTextColor(SafetyColors.LIGHT.card) // 앱 글자 칸 위 글자는 늘 밝게
            val hue = ((label.hashCode() and 0x7fffffff) % 360).toFloat()
            setBackgroundColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.62f)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(-1, -1))
        if (pkg != null) {
            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            v.addView(img, FrameLayout.LayoutParams(-1, -1))
            AppIcons.load(ctx.applicationContext, pkg) { icon -> if (icon != null) { img.setImageDrawable(icon); img.visibility = View.VISIBLE } }
        }
        v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // 앱 이름은 옆 글이 읽는다(그림만 따로 읽히지 않게 — L-6)
        v.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, radiusDp * d) } }
        v.clipToOutline = true
        return v
    }

    /** 아이콘 상자(34dp·11dp 모서리, 옅은 바탕). */
    fun iconBox(res: Int, tint: Int, soft: Int, sizeDp: Int = 34): FrameLayout = FrameLayout(ctx).apply {
        background = shape(soft, 11f); layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        addView(icon(res, 20, tint).apply { layoutParams = FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER) })
    }

    /** 맨 위 "‹ 뒤" + 제목(+설명) 머리. */
    fun header(title: String, lead: String?, onBack: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(textButton(ctx.getString(R.string.safety_common_back), p.vio).apply { setOnClickListener { onBack() }; gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, dp(8f), dp(12f), dp(8f)) })
        addView(screenTitle(title), lp(top = 2))
        if (lead != null) addView(tv(lead, 15.5f, 400, p.sub), lp(top = 8))
    }

    /** 위 모서리 28dp 시트 모양 바탕(높은 위험이면 위에 4dp 장밋빛 띠). */
    fun sheetBackground(high: Boolean): Drawable {
        val base = topRounded(p.bg, 28f)
        if (!high) return base
        return LayerDrawable(arrayOf(topRounded(p.warn, 28f), base)).apply { setLayerInset(1, 0, dp(4f), 0, 0) }
    }
}

/** 시간 막대(4dp): `line` 위에 `acc`. [fraction] 0..1. */
internal class BarView(ctx: Context, private val kit: Kit) : View(ctx) {
    var fraction: Float = 1f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2f
        paint.color = kit.p.line; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        paint.color = kit.p.acc; c.drawRoundRect(0f, 0f, width * fraction, h, r, r, paint)
    }
}

/**
 * 줄 나누기 규칙(순수 함수 — JVM 시험 대상). 가로 `LinearLayout`은 앞 글이 폭을 다 먹으면 뒤 칩·값의 폭이 0이 되지만(검수 H-1),
 * 여기서는 칸마다 자기 폭을 그대로 갖고 모자라면 **다음 줄**로 내려간다. 폭 [widths]가 -1이면 안 보이는 칸(건너뜀). 칸이 한 줄보다 넓으면 혼자 한 줄을 차지한다
 * (뷰는 [maxW]까지만 재므로 실제로는 그 안에서 글이 줄바꿈된다).
 */
internal object FlowRows {
    class Placement(val index: Int, val x: Int, val y: Int, val rowHeight: Int)
    class Result(val placements: List<Placement>, val totalHeight: Int)

    fun pack(widths: IntArray, heights: IntArray, maxW: Int, gap: Int): Result {
        class Row(val items: ArrayList<Int> = ArrayList(), var h: Int = 0)
        val rows = ArrayList<Row>(); var cur = Row(); var x = 0
        for (i in widths.indices) {
            val w = widths[i]; if (w < 0) continue
            if (x > 0 && x + w > maxW) { rows += cur; cur = Row(); x = 0 }
            cur.items += i; cur.h = maxOf(cur.h, heights[i]); x += w + gap
        }
        if (cur.items.isNotEmpty()) rows += cur
        val out = ArrayList<Placement>(); var y = 0
        for ((r, row) in rows.withIndex()) {
            var px = 0
            for (i in row.items) { out += Placement(i, px, y, row.h); px += widths[i] + gap }
            y += row.h + if (r < rows.size - 1) gap else 0
        }
        return Result(out, y)
    }
}

/** 줄이 모자라면 아래로 넘어가는 칩 줄(칩 사이 6dp). 줄 안에서는 세로 가운데 맞춤. */
internal class FlowLayout(ctx: Context, private val gapPx: Int) : ViewGroup(ctx) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec) - paddingLeft - paddingRight
        for (i in 0 until childCount) {
            val c = getChildAt(i); if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
        }
        val rows = FlowRows.pack(IntArray(childCount) { i -> getChildAt(i).let { if (it.visibility == GONE) -1 else it.measuredWidth } }, IntArray(childCount) { i -> getChildAt(i).measuredHeight }, maxW, gapPx)
        setMeasuredDimension(MeasureSpec.getSize(wSpec), rows.totalHeight + paddingTop + paddingBottom)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        val rows = FlowRows.pack(IntArray(childCount) { i -> getChildAt(i).let { if (it.visibility == GONE) -1 else it.measuredWidth } }, IntArray(childCount) { i -> getChildAt(i).measuredHeight }, maxW, gapPx)
        for (p in rows.placements) {
            val c = getChildAt(p.index)
            val top = paddingTop + p.y + (p.rowHeight - c.measuredHeight) / 2 // 한 줄 안에서는 가운데 맞춤
            c.layout(paddingLeft + p.x, top, paddingLeft + p.x + c.measuredWidth, top + c.measuredHeight)
        }
    }
}

/**
 * 아래에서 올라오는 시트 창틀. [root]는 투명 창 전체(바깥 touch는 아무 일 없음 — 뒤로 가기와 거절 단추만 닫는다),
 * [body]는 스크롤되는 글 영역, [footer]는 아래 고정 줄(시간 막대·단추). 시트 높이는 화면의 [maxFraction]까지.
 */
/** 17.1: 작은 창이 떠 있으면 카드 높이를 "상태 막대 아래 − 작은 창 높이 − 틈"까지로 줄인다(글 영역은 스크롤, 단추 줄은 그대로). */
internal fun belowSmallWindow(card: View, offered: Int, maxPx: Int): Int {
    val top = (card.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0
    return minOf(offered, maxPx, (offered + top - WorkSession.overlayReserve()).coerceAtLeast(offered / 2))
}

/** 17.1: 카드가 붙고, 크기가 바뀌고, 사라질 때 작은 창에게 그 네모를 알린다. */
internal fun keepSmallWindowOff(card: View) {
    fun report() {
        if (!card.isAttachedToWindow || card.visibility != View.VISIBLE || card.width == 0) { WorkSession.avoid(card, null); return }
        val at = IntArray(2); card.getLocationOnScreen(at)
        WorkSession.avoid(card, Box(at[0], at[1], at[0] + card.width, at[1] + card.height))
    }
    card.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { report() } }
    card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { v.post { report() } }
        override fun onViewDetachedFromWindow(v: View) { WorkSession.avoid(v, null) }
    })
}

internal class SheetFrame(private val kit: Kit, high: Boolean, maxFraction: Float = 0.92f) {
    val root = FrameLayout(kit.ctx)
    val body = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(22f), kit.dp(6f), kit.dp(22f), kit.dp(8f)) }
    val footer = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(22f), kit.dp(12f), kit.dp(22f), kit.dp(10f)) }
    val sheet: LinearLayout

    private class Capped(ctx: Context, val maxPx: () -> Int) : LinearLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(belowSmallWindow(this, MeasureSpec.getSize(h), maxPx()), MeasureSpec.AT_MOST)) }
    }

    init {
        val dm = kit.ctx.resources.displayMetrics
        sheet = Capped(kit.ctx) { (dm.heightPixels * maxFraction).toInt() }.apply {
            orientation = LinearLayout.VERTICAL; background = kit.sheetBackground(high)
            // 위 띠(4dp)가 있으면 손잡이는 그 아래
            addView(View(kit.ctx).apply { background = kit.shape(kit.p.line, 9f) }, LinearLayout.LayoutParams(kit.dp(36f), kit.dp(4f)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = kit.dp(if (high) 14f else 10f); bottomMargin = kit.dp(2f) })
            addView(ScrollView(kit.ctx).apply { isVerticalScrollBarEnabled = false; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f)) // 글 영역: 남는 높이만큼, 넘치면 스크롤
            addView(View(kit.ctx).apply { setBackgroundColor(kit.p.line) }, LinearLayout.LayoutParams(-1, kit.dp(1f).coerceAtLeast(1)))
            addView(footer, LinearLayout.LayoutParams(-1, -2)) // 단추 줄: 아래 고정(L-8)
        }
        root.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        keepSmallWindowOff(sheet)
    }

    /** 시트를 상태줄 아래·내비게이션 막대 위로(단추가 막대에 가리지 않게, 0.2.3). 창에 붙인 뒤 한 번 부른다. */
    fun applyInsets() {
        val base = intArrayOf(footer.paddingLeft, footer.paddingTop, footer.paddingRight, footer.paddingBottom)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val i = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, 0)
            footer.setPadding(base[0], base[1], base[2], base[3] + i.bottom)
            android.view.WindowInsets.CONSUMED
        }
        root.requestApplyInsets()
    }
}
