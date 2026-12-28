package io.github.yesman9692.errandy.safety.ui.policy

import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ScreenBox
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts

/** 카드 또는 띠 하나의 손잡이. */
internal class PayParts(
    val view: View,
    val stop: Button,
    val confirm: Button,
    /** 안내 글 — 지문 확인이 안 되면 여기에 바꿔 적는다(창 높이가 늘지 않게). */
    val line: TextView,
    /** 남은 시간 갱신(초, 남은 비율). */
    val tick: (Long, Float) -> Unit,
)

internal object PayViews {
    private fun bold(v: TextView, weight: Int) { v.typeface = Typeface.create(Typeface.DEFAULT, weight, false) }

    /** 값 글: 자르지 않고 줄을 바꾼다. */
    private fun value(kit: Kit, text: String, sp: Float, weight: Int, color: Int): TextView =
        kit.tv(text, sp, weight, color).apply { isSingleLine = false; ellipsize = null }

    /** 금액 줄: 끝의 견준 값은 시안 37의 작은 글씨. */
    private fun amount(row: PayCard.Row, sp: Float, color: Int): CharSequence {
        val small = row.compare ?: return row.value
        val from = row.value.length - small.length
        return SpannableString(row.value).apply {
            setSpan(AbsoluteSizeSpan(sp.toInt(), true), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(color), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun button(kit: Kit, text: String, minDp: Float, sp: Float, fill: Int, fg: Int, stroke: Int, icon: Boolean): Button = kit.outline(text).apply {
        textSize = sp; minHeight = kit.dp(minDp); minimumHeight = kit.dp(minDp); minWidth = 0; minimumWidth = 0
        setPadding(kit.dp(10f), kit.dp(6f), kit.dp(10f), kit.dp(6f))
        background = kit.pill(fill, stroke); setTextColor(fg); gravity = Gravity.CENTER
        if (icon) {
            // 글과 아이콘을 함께 가운데에: 아이콘은 글 앞의 그림 글자로 넣는다
            val d = kit.drawable(R.drawable.safety_i_finger, 19, fg)
            val s = android.text.SpannableString("  $text")
            s.setSpan(android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_CENTER), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            this.text = s; contentDescription = text
        }
    }

    private fun box(kit: Kit, fill: Int, radius: Float, edge: Int) = LinearLayout(kit.ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = kit.shape(fill, radius, edge, PayStyle.EDGE)
        clipToOutline = true
        elevation = kit.dp(PayStyle.ELEVATION).toFloat()
        isClickable = true
    }

    private fun whyRow(kit: Kit, text: String, c: PayPalette): LinearLayout = LinearLayout(kit.ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = kit.shape(c.whyBg, 13f)
        setPadding(kit.dp(12f), kit.dp(8f), kit.dp(12f), kit.dp(8f))
        addView(kit.icon(R.drawable.safety_i_info, 18, c.whyText).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(18f), kit.dp(18f)).apply { marginEnd = kit.dp(7f) } })
        addView(value(kit, text, PayStyle.WHY_SP, 600, c.whyText), LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** "화면에서 못 찾았어요" 작은 호박색 알약(시안 29). */
    private fun notFoundPill(kit: Kit, text: String, night: Boolean, align: Int): TextView {
        val pc = PayColors.of(night, true)
        return value(kit, text, PayStyle.WAS_SP, 600, pc.whyText).apply {
            background = kit.shape(pc.whyBg, 13f)
            setPadding(kit.dp(10f), kit.dp(3f), kit.dp(10f), kit.dp(3f))
            gravity = align
        }
    }

    /** 시안 27 안 A: 머리(아이콘·제목·안내) / 값 / 까닭 / 남은 시간 / [멈추기][지문으로 …]. */
    fun card(ctx: Context, m: PayCard): PayParts {
        val kit = Kit(ctx)
        val night = PayStyle.night(ctx)
        val c = PayColors.of(night, m.amber)
        val stacked = ctx.resources.configuration.fontScale >= PayStyle.STACK_FONT_SCALE
        val root = box(kit, kit.p.bg, PayStyle.CARD_RADIUS, c.edge)

        val head = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c.headBg); setPadding(kit.dp(18f), kit.dp(12f), kit.dp(18f), kit.dp(13f)) }
        val icon = when (m.icon) { PayCard.Icon.COIN -> R.drawable.safety_i_coin; PayCard.Icon.CARD -> R.drawable.safety_i_card; PayCard.Icon.INFO -> R.drawable.safety_i_info }
        head.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(kit.icon(icon, 21, c.headText).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(21f), kit.dp(21f)).apply { marginEnd = kit.dp(8f) } })
            addView(value(kit, m.title, PayStyle.TITLE_SP, 600, c.headText).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        val line = value(kit, m.line, PayStyle.LINE_SP, 400, c.headSub)
        head.addView(line, kit.lp(top = 3))
        root.addView(head, LinearLayout.LayoutParams(-1, -2))

        val values = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(18f), kit.dp(10f), kit.dp(18f), kit.dp(8f)) }
        for (row in m.rows) {
            val label = value(kit, row.label, PayStyle.LABEL_SP, 600, kit.p.sub)
            val v = value(kit, row.value, if (row.money) PayStyle.MONEY_SP else PayStyle.VALUE_SP, if (row.money) 700 else 600,
                if (row.missing) c.missing else if (row.money) c.money else kit.p.ink)
            v.text = amount(row, 14.5f, kit.p.sub)
            if (row.money) v.fontFeatureSettings = "tnum"
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val align = if (stacked) Gravity.START else Gravity.END
            v.gravity = align
            col.addView(v, LinearLayout.LayoutParams(-1, -2))
            col.baselineAlignedChildIndex = 0
            if (row.notFound) col.addView(notFoundPill(kit, m.notFoundText, night, align), LinearLayout.LayoutParams(-2, -2).apply { gravity = if (stacked) Gravity.START else Gravity.END; topMargin = kit.dp(3f) })
            val r = LinearLayout(ctx).apply { orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; isBaselineAligned = !stacked }
            if (stacked) { r.addView(label); r.addView(col, LinearLayout.LayoutParams(-1, -2)) }
            else { r.addView(label, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(16f) }); r.addView(col, LinearLayout.LayoutParams(0, -2, 1f)) }
            values.addView(r, kit.lp(top = 3, bottom = 3))
        }
        m.whys.forEach { values.addView(whyRow(kit, it, c), kit.lp(top = 7, bottom = 1)) }
        root.addView(values, LinearLayout.LayoutParams(-1, -2))

        val foot = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14f), 0, kit.dp(14f), kit.dp(14f)) }
        val timer = TimerRow(kit, stopWording = true, barColor = c.bar)
        foot.addView(timer.view, kit.lp(top = 2, bottom = 10, start = 4, end = 4))
        val stop = if (m.amber) button(kit, m.stop, PayStyle.BUTTON_DP, PayStyle.BUTTON_SP, kit.p.ink, kit.p.bg, 0, false)
            else button(kit, m.stop, PayStyle.BUTTON_DP, PayStyle.BUTTON_SP, kit.p.card, kit.p.ink, kit.p.line, false).also { kit.denyEdge(it) }
        val ok = if (m.amber) button(kit, m.confirm, PayStyle.BUTTON_DP, PayStyle.BUTTON_SP, kit.p.card, kit.p.vio, 0, true).also { b -> val sp = b.textSize; kit.approveLook(b); b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sp) }
            else button(kit, m.confirm, PayStyle.BUTTON_DP, PayStyle.BUTTON_SP, c.fill, c.fillText, 0, true)
        foot.addView(LinearLayout(ctx).apply {
            isBaselineAligned = false
            addView(stop, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = kit.dp(8f) })
            addView(ok, LinearLayout.LayoutParams(0, -1, if (m.amber) 1f else 2f))
        })
        root.addView(foot, LinearLayout.LayoutParams(-1, -2))
        return PayParts(root, stop, ok, line) { sec, f -> timer.update(sec, f) }
    }

    /** 카드가 들어갈 자리가 없을 때의 얇은 띠(시안 27 ④). 값·안내·두 단추는 그대로 있다. */
    fun strip(ctx: Context, m: PayCard): PayParts {
        val kit = Kit(ctx)
        val night = PayStyle.night(ctx)
        val c = PayColors.of(night, false)
        val bg = c.headBg
        val root = box(kit, bg, PayStyle.STRIP_RADIUS, PayColors.of(night, m.amber).edge).apply { setPadding(kit.dp(16f), kit.dp(11f), kit.dp(12f), kit.dp(12f)) }
        val line = value(kit, if (m.amber) "${m.title} ${m.line}" else m.line, 13.5f, 400, c.headSub)
        val secs = kit.tv("", 13.5f, 600, c.headSub)
        root.addView(LinearLayout(ctx).apply {
            addView(line, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = kit.dp(8f) })
            addView(secs)
        })
        m.whys.forEach { root.addView(whyRow(kit, it, PayColors.of(night, true)), kit.lp(top = 6)) }
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        for (row in m.rows) {
            words.addView(value(kit, row.value, if (row.money) 21f else 15f, if (row.money) 700 else 600, c.headText).also { it.text = amount(row, 12.5f, c.headSub) })
            if (row.notFound) words.addView(notFoundPill(kit, m.notFoundText, night, Gravity.START), LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(2f); bottomMargin = kit.dp(2f) })
        }
        val stop = button(kit, m.stop, PayStyle.STRIP_BUTTON_DP, 15f, 0, c.headText, c.stripLine, false)
        val ok = button(kit, m.stripConfirm, PayStyle.STRIP_BUTTON_DP, 15f, c.stripFill, c.stripFillText, 0, true)
        if (ctx.resources.configuration.fontScale >= PayStyle.STACK_FONT_SCALE) {
            // 시안 39: 큰 글씨면 값이 전체 폭을 쓰고 두 단추는 아랫줄(폭 비율은 카드와 같다)
            root.addView(words, kit.lp(top = 5))
            root.addView(LinearLayout(ctx).apply {
                isBaselineAligned = false
                addView(stop, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = kit.dp(8f) })
                addView(ok, LinearLayout.LayoutParams(0, -1, if (m.amber) 1f else 2f))
            }, kit.lp(top = 10))
        } else {
            root.addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = kit.dp(8f) })
                addView(stop, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(8f) })
                addView(ok, LinearLayout.LayoutParams(-2, -2))
            }, kit.lp(top = 5))
        }
        val t = ResSafetyTexts(ctx)
        return PayParts(root, stop, ok, line) { sec, _ -> secs.text = t.get(R.string.safety_pay_secs, sec.toInt()) }
    }
}

/** 맞은 글자 테두리(PM-FR-10). 창 전체를 덮는 투명한 그림 — 창이 닫히면 함께 사라진다. 좌표는 화면 좌표. */
internal class HitBorders(ctx: Context, boxes: List<ScreenBox>, private val button: ScreenBox?, private val night: Boolean) : View(ctx) {
    private val boxes = boxes.distinct()
    private val d = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = PayStyle.HIT_STROKE * d }
    private val at = IntArray(2)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(at)
        val half = paint.strokeWidth / 2f
        val r = PayStyle.HIT_RADIUS * d
        for (b in boxes) {
            val onButton = button != null && b.left >= button.left && b.right <= button.right && b.top >= button.top && b.bottom <= button.bottom
            paint.color = PayColors.hit(night, onButton)
            val rect = RectF(b.left - at[0] - PayStyle.HIT_OUT_X * d, b.top - at[1] - PayStyle.HIT_OUT_Y * d,
                b.right - at[0] + PayStyle.HIT_OUT_X * d, b.bottom - at[1] + PayStyle.HIT_OUT_Y * d)
            rect.inset(half, half)
            c.drawRoundRect(rect, r, r, paint)
        }
    }
}
