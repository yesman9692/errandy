package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.MoneyTap
import io.github.yesman9692.errandy.safety.policy.PlanItem
import io.github.yesman9692.errandy.safety.policy.PlanItemKind
import io.github.yesman9692.errandy.safety.policy.PlanSheet
import io.github.yesman9692.errandy.safety.policy.SettingsRow
import io.github.yesman9692.errandy.safety.policy.AllowScope
import io.github.yesman9692.errandy.safety.policy.AppRef
import io.github.yesman9692.errandy.safety.policy.AskApps
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.policy.SettingsSheet
import io.github.yesman9692.errandy.safety.text.Headed
import io.github.yesman9692.errandy.safety.text.Marked
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.tools.OutKind

/** 시트 안의 남은 시간 줄(막대 + "52초 뒤 자동 거절"). [update]를 1초마다 부른다. */
internal class TimerRow(private val kit: Kit, private val stopWording: Boolean = false, barColor: Int? = null) {
    val view = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val bar = if (barColor != null) MidBar(kit.ctx, kit, barColor) else BarView(kit.ctx, kit)
    private val text = kit.tv("", 13f, 400, kit.p.sub)
    init {
        view.addView(bar, LinearLayout.LayoutParams(0, kit.dp(4f), 1f).apply { marginEnd = kit.dp(10f) })
        view.addView(text)
    }
    fun update(leftSec: Long, fraction: Float) {
        when (bar) { is MidBar -> bar.fraction = fraction; is BarView -> bar.fraction = fraction }
        val t = ResSafetyTexts(kit.ctx)
        // 중간 창은 "N초 뒤 자동으로 멈춤"(SA-FR-36), 나머지는 "N초 뒤 자동 거절"
        val s = if (stopWording) leftSec.toString() else t.get(R.string.safety_ui_timer_secs, leftSec)
        val full = if (stopWording) t.plural(R.plurals.safety_sa_auto_stop, leftSec.toInt(), leftSec.toInt()) else t.get(R.string.safety_ui_timer_auto_deny, s)
        val from = full.indexOf(s).coerceAtLeast(0)
        val sp = SpannableString(full)
        sp.setSpan(StyleSpan(Typeface.BOLD), from, from + s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(android.text.style.ForegroundColorSpan(kit.p.ink), from, from + s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.text = sp
    }
}

/** 중간 창의 남은 시간 막대(4dp): `line` 위에 호박 막대([MidPalette.bar]). */
internal class MidBar(ctx: android.content.Context, private val kit: Kit, private val fill: Int) : View(ctx) {
    var fraction: Float = 1f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: android.graphics.Canvas) {
        val h = height.toFloat(); val r = h / 2f
        paint.color = kit.p.line; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        paint.color = fill; c.drawRoundRect(0f, 0f, width * fraction, h, r, r, paint)
    }
}

/** 거절 [왼쪽 1칸] · 승인 [오른쪽 2칸] 단추 줄(자리·색은 어느 위험 등급에서도 같다). */
internal class ButtonRow(kit: Kit, denyText: String, okText: String, okIcon: Int?, flatVio: Boolean = false, ask: Boolean = false) {
    val view = LinearLayout(kit.ctx)
    val deny: Button = kit.outline(denyText)
    // 시작 창·결제·송금 창(시안 09·21·22)의 주 단추는 보랏빛 한 색이다. 그 밖의 승인 창은 지금처럼 보라→호박 그라데이션
    val ok: Button = kit.primary(okText, okIcon).also { if (flatVio) it.background = kit.pill(kit.p.vio) }
    init {
        // 높이는 최소 54dp에 글씨 크기만큼 늘어나고(고정이면 큰 글씨에서 단추 글이 잘린다), 두 단추는 같은 높이로 맞춘다
        val no = LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = kit.dp(10f) }
        val yes = LinearLayout.LayoutParams(0, -1, 2f)
        if (ask) { // 앱을 허용할지 여쭤보는 창만 비율이 말마다 다르고 거절 단추의 여백이 좁다("허용 안 함"·"Don't allow"가 폭 360dp에서 한 줄에 들어가게)
            no.weight = kit.ctx.resources.getInteger(R.integer.safety_ask_app_no_weight).toFloat()
            yes.weight = kit.ctx.resources.getInteger(R.integer.safety_ask_app_yes_weight).toFloat()
            deny.setPadding(kit.dp(10f), deny.paddingTop, kit.dp(10f), deny.paddingBottom)
        }
        view.addView(deny, no)
        view.addView(ok, yes)
    }
}

/** 칸을 체크해야 하는 확인(시안 04 "따로 한 번 더 확인", 07 금융 앱 열기). 체크 모양은 시안의 둥근 네모. */
internal fun Kit.checkBox(text: CharSequence?, warn: Boolean = false, sizeDp: Int = 24): CheckBox = KeepWordsCheckBox(ctx).apply {
    val edge = if (warn) p.warn else p.line
    fun box(fill: Int, stroke: Int) = shape(fill, 7f, stroke, 2f).also { it.setSize(dp(sizeDp), dp(sizeDp)) }
    val fill = if (warn) p.warn else p.acc
    val on = android.graphics.drawable.LayerDrawable(arrayOf(box(fill, fill), drawable(R.drawable.safety_i_check, sizeDp - 6, if (warn) p.onWarn else p.accInk))).apply {
        setLayerInset(1, dp(3f), dp(3f), dp(3f), dp(3f)); setLayerSize(1, dp(sizeDp - 6), dp(sizeDp - 6))
    }
    val sl = android.graphics.drawable.StateListDrawable()
    sl.addState(intArrayOf(android.R.attr.state_checked), on)
    sl.addState(intArrayOf(), box(0, edge))
    buttonDrawable = sl
    if (text != null) { this.text = text; textSize = 15f; typeface = Typeface.create(Typeface.DEFAULT, 400, false); setTextColor(p.ink); setPadding(dp(12f), 0, 0, 0); setLineSpacing(0f, 1.2f) }
    includeFontPadding = false; filterTouchesWhenObscured = true
}

/**
 * 상자 안의 확인 칸(시안 36): 칸을 상자 안쪽 14dp에 들이고 글 **첫 줄의 가운데**에 맞춘다. 단추 그림은 안쪽 여백을 따르지 않아 [InsetDrawable]로 들인다.
 * 앱 저장 창·설정 변경 창·지문을 끄는 창이 같이 쓴다.
 */
internal fun Kit.confirmBox(text: CharSequence): CheckBox = checkBox(text, warn = true).apply {
    val pad = dp(14f)
    setPadding(dp(12f), pad, pad, pad)
    background = shape(p.card, 16f, p.warnLine, 1.5f); gravity = Gravity.TOP
    val fm = paint.fontMetrics
    val top = (pad + (fm.descent - fm.ascent - dp(24f)) / 2f).toInt().coerceAtLeast(0)
    buttonDrawable = android.graphics.drawable.InsetDrawable(buttonDrawable!!, pad, top, 0, 0)
}

internal object ApprovalViews {
    /** 칩 줄: 글씨를 키워 한 줄에 다 안 들어가면 다음 줄로 내려간다(옆 칩이 폭 0으로 눌리지 않게 — 검수 H-1 훑기). */
    private fun chipsRow(kit: Kit, vararg chips: View): FlowLayout = FlowLayout(kit.ctx, kit.dp(6f)).apply { chips.forEach { addView(it) } }

    private fun kindChip(kit: Kit, card: PromptCard): TextView {
        val k = card.kind
        val icon = when (k) { OutKind.PAY -> R.drawable.safety_i_card; OutKind.MONEY -> R.drawable.safety_i_coin; OutKind.INSTALL -> R.drawable.safety_i_install
            OutKind.CALL -> R.drawable.safety_i_call; OutKind.ACCOUNT -> R.drawable.safety_i_alert; OutKind.SEND, OutKind.POST -> R.drawable.safety_i_send
            OutKind.DELETE -> R.drawable.safety_i_stop; else -> R.drawable.safety_i_info }
        val style = when (card.tier) { RiskTier.HIGH -> Kit.Chip.WARN; RiskTier.MID -> Kit.Chip.ACC; RiskTier.LOW -> Kit.Chip.VIO }
        val t = ResSafetyTexts(kit.ctx)
        return kit.chip(k?.label(t) ?: t.get(R.string.safety_ui_chip_needs_check), style, icon)
    }

    /** 승인 방식 칩은 [biometric](폰이 정한 값 — 글에서 읽지 않는다)으로만 정한다. */
    private fun methodChip(kit: Kit, biometric: Boolean, high: Boolean): TextView =
        if (biometric) kit.chip(kit.ctx.getString(R.string.safety_ui_chip_fingerprint), if (high) Kit.Chip.WSOFT else Kit.Chip.VIO, R.drawable.safety_i_finger)
        else kit.chip(kit.ctx.getString(R.string.safety_ui_chip_tap_approve), Kit.Chip.LINE, R.drawable.safety_i_tap)

    /** 개별 승인 창(시안 01·02). [picked]는 고른 거절 이유 코드를 받는 곳. */
    fun individual(kit: Kit, frame: SheetFrame, card: PromptCard, biometric: Boolean, picked: (String?) -> Unit) {
        val b = frame.body; val high = card.tier == RiskTier.HIGH
        val t = ResSafetyTexts(kit.ctx)
        b.addView(chipsRow(kit, kindChip(kit, card), methodChip(kit, biometric, high)), kit.lp(top = 6))
        // alpha.6 돈 단추 지킴: 제목 줄 + 폰이 확인 화면에서 찾은 금액·받는 분 줄 + (그림을 못 얻으면) 안내
        card.guardTitle?.let { title ->
            b.addView(kit.alertBox(title, if (card.guardNoPicture) t.get(R.string.safety_prompt_no_picture) else null), kit.lp(top = 12))
            if (card.guardAmount != null || card.guardRecipient != null) {
                b.addView(kit.label(t.get(R.string.safety_ui_guard_read)), kit.lp(top = 12, bottom = 6, start = 2))
                card.guardAmount?.let { b.addView(kit.valueBox("「$it」"), kit.lp(bottom = 6)) }
                card.guardRecipient?.let { b.addView(kit.valueBox("「$it」")) }
            }
        }
        // 앱 아이콘·이름·패키지(라벨 사칭 대비 — 아이콘은 패키지 글로 찾은 실제 앱의 것)
        val who = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        who.addView(kit.appTile(card.packageName, card.appName, 44, 13f), kit.lp(w = kit.dp(44f), h = kit.dp(44f), end = 12))
        val names = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL }
        names.addView(kit.tv(card.appName, 20f, 600)) // 줄 수 제한 없음 — 40자 이름이 잘려 보이면 안 된다(검수 M-5, 옛 화면과 같음)
        card.packageName?.let { names.addView(kit.mono(it), kit.lp(top = 1)) }
        who.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        b.addView(who, kit.lp(top = 16))
        // 금액: 높은 위험 중 돈이 나가는 것만 큰 상자. 못 읽었으면 그 자리에 경고
        if (card.kind == OutKind.PAY || card.kind == OutKind.MONEY) {
            if (card.amountText != null) {
                val box = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.p.warnSoft, 18f, kit.p.warnLine); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(14f)) }
                box.addView(kit.label(t.get(if (card.kind == OutKind.PAY) R.string.safety_ui_amount_pay else R.string.safety_ui_amount_money), t.get(R.string.safety_ui_amount_aside)).apply { setTextColor(kit.p.warn) })
                // 숫자는 크게, 통화 코드·기호·"원"은 작게
                val amt = SpannableString(card.amountText)
                val number = MoneyValue.digitsIn(card.amountText)
                val numAt = amt.indexOf(number)
                val unitSize = AbsoluteSizeSpan(22, true)
                if (numAt >= 0 && number.isNotEmpty()) {
                    if (numAt > 0) amt.setSpan(unitSize, 0, numAt, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (numAt + number.length < amt.length) amt.setSpan(AbsoluteSizeSpan(22, true), numAt + number.length, amt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                box.addView(kit.tv(amt, 38f, 700).apply { setLineSpacing(0f, 1.1f) }, kit.lp(top = 2))
                b.addView(box, kit.lp(top = 14))
            } else {
                b.addView(kit.alertBox(t.get(R.string.safety_ui_amount_unread_title), t.get(R.string.safety_ui_amount_unread_body)), kit.lp(top = 14))
            }
        }
        b.addView(kit.tv(card.summary, 15.5f), kit.lp(top = 12))
        // 받는 사람·내용(V-FR-055): 라벨과 값을 따로, 값은 상자 안에서 「」로 — 값은 폰이 읽은 한 줄 글(화면이 다른 줄 모양을 흉내 낼 수 없다)
        if (card.recipient != null) {
            b.addView(kit.label(t.get(R.string.safety_ui_recipient), t.get(R.string.safety_ui_recipient_aside)), kit.lp(top = 14, bottom = 6, start = 2))
            b.addView(kit.valueBox("「${card.recipient}」", big = true, maxLines = 2))
        } else if (card.recipientUnread) {
            b.addView(kit.label(t.get(R.string.safety_ui_recipient)), kit.lp(top = 14, bottom = 6, start = 2))
            b.addView(kit.alertBox(t.get(R.string.safety_ui_recipient_unread_title), t.get(R.string.safety_ui_recipient_unread_body)))
        }
        if (card.outOfPlan != null) {
            b.addView(kit.label(t.get(R.string.safety_ui_out_of_plan_label)), kit.lp(top = 14, bottom = 6, start = 2))
            b.addView(kit.infoBox(t.get(R.string.safety_ui_out_of_plan_body, card.outOfPlan)))
        }
        if (card.content != null) {
            b.addView(kit.label(t.get(R.string.safety_ui_content)), kit.lp(top = 14, bottom = 6, start = 2))
            b.addView(kit.valueBox("「${card.content}」")) // 줄 수 제한 없음 — 사람이 승인하는 글이 잘려 보이면 안 된다(100자 상한은 폰이 이미 적용)
        }
        card.rule?.let { b.addView(kit.rule(it), kit.lp(top = 12)) }
        card.extras.forEach { b.addView(kit.tv(it, 15.5f), kit.lp(top = 8)) }
        // 거절 이유 칩(V-FR-043): 고르기만 한다 — 거절은 [거절] 단추가 한다. 다시 누르면 고른 것을 푼다
        val choices = ApprovalReasons.choices(t, card)
        b.addView(kit.label(t.get(R.string.safety_ui_deny_why), t.get(R.string.safety_ui_deny_why_aside)), kit.lp(top = 14, bottom = 6, start = 2))
        val flow = FlowLayout(kit.ctx, kit.dp(6f))
        var current: String? = null
        val chips = ArrayList<Pair<String, TextView>>()
        fun refresh() { chips.forEach { (code, v) -> kit.setPick(v, code == current) } }
        for (c in choices) {
            val v = kit.pickChip(c.label, false, 32) { current = if (current == c.code) null else c.code; picked(current); refresh() }
            chips += c.code to v; flow.addView(v)
        }
        b.addView(flow)
    }

    private fun softHeadline(kit: Kit, text: String): TextView = kit.tv(text, 22f, 600).apply { setLineSpacing(0f, 1.15f) }

    /** 계획서의 경고 상자: 머리는 굵게. 머리·나머지는 글 구조([Headed])로 받는다 — 풀린 글을 자르지 않는다(검수 M-1). */
    private fun planWarning(kit: Kit, w: Text, t: SafetyTexts): View =
        if (w is Headed) kit.alertBox(w.head.resolve(t), w.rest?.resolve(t)) else kit.alertBox(w.resolve(t), null)

    private fun scopeCard(kit: Kit, item: PlanItem): View {
        val t = ResSafetyTexts(kit.ctx)
        val high = item.kind.high
        val tint = if (high) kit.p.onWarn else kit.p.acc
        val icon = when (item.kind) { PlanItemKind.PAY -> R.drawable.safety_i_card; PlanItemKind.MONEY -> R.drawable.safety_i_coin; PlanItemKind.INSTALL -> R.drawable.safety_i_install
            PlanItemKind.CALL -> R.drawable.safety_i_call; PlanItemKind.SEND -> R.drawable.safety_i_chat; PlanItemKind.POST -> R.drawable.safety_i_send; PlanItemKind.DELETE -> R.drawable.safety_i_stop }
        val row = LinearLayout(kit.ctx).apply {
            gravity = Gravity.TOP
            background = if (high) kit.shape(kit.p.warnSoft, 18f, kit.p.warnLine) else kit.shape(kit.p.card, 18f, kit.p.line)
            setPadding(kit.dp(14f), kit.dp(12f), kit.dp(14f), kit.dp(12f))
        }
        row.addView(kit.iconBox(icon, tint, if (high) kit.p.warn else kit.p.accSoft), kit.lp(w = kit.dp(34f), h = kit.dp(34f), end = 12))
        val col = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL }
        val headColor = if (high) kit.p.warn else kit.p.acc
        val count = t.plural(R.plurals.safety_ui_count_times, item.count)
        val app = item.app
        val head = when (item.kind) {
            PlanItemKind.PAY -> t.get(R.string.safety_ui_scope_head_pay, app); PlanItemKind.MONEY -> t.get(R.string.safety_ui_scope_head_money, app); PlanItemKind.INSTALL -> t.get(R.string.safety_ui_scope_head_install, app)
            PlanItemKind.CALL -> t.get(R.string.safety_ui_scope_head_call, count); PlanItemKind.SEND -> t.get(R.string.safety_ui_scope_head_send, app, count); PlanItemKind.POST -> t.get(R.string.safety_ui_scope_head_post, app); PlanItemKind.DELETE -> t.get(R.string.safety_ui_scope_head_delete, app)
        }
        col.addView(kit.tv(head, 12.5f, 600, headColor))
        val amtText = item.max?.let(t::money).orEmpty()
        val main = SpannableString(when (item.kind) {
            PlanItemKind.PAY -> t.get(R.string.safety_ui_scope_main_pay, amtText, count)
            PlanItemKind.MONEY -> t.get(R.string.safety_ui_scope_main_money, amtText, count)
            PlanItemKind.INSTALL -> t.plural(R.plurals.safety_ui_scope_main_install, item.count)
            PlanItemKind.POST, PlanItemKind.DELETE -> count
            PlanItemKind.CALL -> t.get(R.string.safety_ui_scope_main_call, item.to.orEmpty())
            PlanItemKind.SEND -> if (item.anyRecipient) t.get(R.string.safety_ui_scope_main_send_any) else t.get(R.string.safety_ui_scope_main_send_to, item.to.orEmpty())
        })
        if (item.kind == PlanItemKind.PAY || item.kind == PlanItemKind.MONEY) {
            // 숫자는 크게(통화 표시는 본문 크기), 금액 전체는 굵게
            val s = main.toString(); val num = MoneyValue.digitsIn(amtText); val i = s.indexOf(amtText)
            if (i >= 0 && num.isNotEmpty()) {
                val numAt = i + amtText.indexOf(num)
                main.setSpan(AbsoluteSizeSpan(22, true), numAt, numAt + num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                main.setSpan(StyleSpan(Typeface.BOLD), i, i + amtText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        col.addView(kit.tv(main, 16f, 600), kit.lp(top = 1))
        // 계획서의 받는 사람은 Claude가 적은 이름 — 「」(화면에서 읽은 값 전용) 대신 ''와 칩. 칩은 이름 **아래 줄**에 둔다:
        // 이름(Claude가 정한 길이, 최대 40자)이 한 줄을 채워도 출처 칩이 폭 0으로 사라지지 않는다(검수 H-1)
        if ((item.kind == PlanItemKind.SEND && !item.anyRecipient) || item.kind == PlanItemKind.CALL) col.addView(kit.chip(t.get(R.string.safety_ui_name_chip), Kit.Chip.LINE, null, 22, 11.5f), kit.lp(w = -2, top = 5))
        // 보낼 글(SA-FR-12): 정해졌으면 전문을 말풍선으로 — 줄이거나 접지 않고, 인터넷 주소도 그대로 두며 누를 수 없다. 정해지지 않았으면 그렇다고 적는다(SA-FR-13)
        if (item.kind == PlanItemKind.SEND) {
            item.text?.let { txt -> col.addView(kit.tv(txt, 15.5f).apply { background = kit.shape(kit.p.vioSoft, 14f); setPadding(kit.dp(14f), kit.dp(11f), kit.dp(14f), kit.dp(11f)); autoLinkMask = 0; linksClickable = false }, kit.lp(top = 8)) }
        }
        val d = when (item.kind) {
            PlanItemKind.INSTALL -> t.get(R.string.safety_ui_scope_note_install)
            PlanItemKind.CALL -> t.get(R.string.safety_ui_scope_note_call)
            PlanItemKind.SEND -> t.get(if (item.text != null) R.string.safety_sa_text_checked else R.string.safety_sa_text_later)
            else -> null
        }
        d?.let { col.addView(kit.tv(it, 12.5f, 400, kit.p.sub), kit.lp(top = 3)) }
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    /**
     * 돈이 나가는 줄의 카드(시안 21 ①②, SA-FR-9). 돈이 있어도 보랏빛 그대로다 — 장밋빛·호박빛은 어긋난 일의 색이다.
     * [MoneyTap.RANDY]: 한도 + "돈이 나갈 때 지문을 한 번 더 받아요". [MoneyTap.USER]: 점선 카드 + 손 그림 "마지막 단추는 직접 눌러 주세요"(Errandy가 누르는 실선 카드와 구분).
     */
    private fun moneyCard(kit: Kit, item: PlanItem, tap: MoneyTap): View {
        val t = ResSafetyTexts(kit.ctx)
        val self = tap == MoneyTap.USER
        val icon = if (self) R.drawable.safety_i_hand else when (item.kind) { PlanItemKind.MONEY -> R.drawable.safety_i_coin; PlanItemKind.SEND -> R.drawable.safety_i_chat; else -> R.drawable.safety_i_card }
        val row = LinearLayout(kit.ctx).apply {
            gravity = Gravity.TOP
            background = if (self) kit.shape(0, 18f, kit.p.sub, 1.5f, dashed = true) else kit.shape(kit.p.card, 18f, kit.p.line)
            setPadding(kit.dp(14f), kit.dp(12f), kit.dp(14f), kit.dp(12f))
        }
        row.addView(kit.iconBox(icon, kit.p.vio, kit.p.vioSoft), kit.lp(w = kit.dp(34f), h = kit.dp(34f), end = 12))
        val col = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL }
        val count = t.plural(R.plurals.safety_ui_count_times, item.count)
        col.addView(kit.tv(t.get(R.string.safety_sa_item_head, item.app, "$count ${item.kind.label(t)}"), 12.5f, 600, kit.p.vio))
        if (self) {
            col.addView(kit.tv(t.get(R.string.safety_sa_start_money_self), 17f, 700), kit.lp(top = 2))
        } else {
            item.max?.let { k ->
                val upTo = t.get(R.string.safety_sa_item_up_to, t.money(k))
                val num = MoneyValue.digitsIn(t.money(k))
                val sp = SpannableString(upTo); val at = upTo.indexOf(num)
                if (at >= 0) { sp.setSpan(AbsoluteSizeSpan(24, true), at, at + num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sp.setSpan(StyleSpan(Typeface.BOLD), at, at + num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                col.addView(kit.tv(sp, 16f, 600), kit.lp(top = 2))
            }
            // PM-FR-13: 송금 줄은 받는 분도 보인다(Claude가 적은 이름 - 정하지 않았으면 그렇다고 적는다)
            if (item.kind == PlanItemKind.MONEY || item.to != null) {
                col.addView(kit.tv(item.to?.let { t.get(R.string.safety_ui_scope_payee, it) } ?: t.get(R.string.safety_ui_scope_payee_unset), 14f, 600), kit.lp(top = 3))
                if (item.to != null) col.addView(kit.chip(t.get(R.string.safety_ui_name_chip), Kit.Chip.LINE, null, 22, 11.5f), kit.lp(w = -2, top = 4))
            }
            val fp = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            fp.addView(kit.icon(R.drawable.safety_i_finger, 15, kit.p.vio).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(15f), kit.dp(15f)).apply { marginEnd = kit.dp(6f) } })
            fp.addView(kit.tv(t.get(if (tap == MoneyTap.IN_PLAN) R.string.safety_sa_start_money_in_plan else R.string.safety_sa_start_money_again), 13.5f, 600, kit.p.vio), LinearLayout.LayoutParams(0, -2, 1f))
            col.addView(fp, kit.lp(top = 6))
        }
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    /**
     * 시작 창(시안 09 ①②, SA-FR-2~4·6·12·13·96). 한 건과 여러 건이 같은 창이고 줄만 늘어난다. 구조([PlanSheet.view])가 없으면 글 줄로 그린다(같은 정보).
     * 사실 칸에는 폰이 해석한 값만 넣고, Claude가 쓴 제목·단계는 맨 아래 점선 "참고용" 칸에만 넣는다.
     */
    fun plan(kit: Kit, frame: SheetFrame, sheet: PlanSheet) {
        val b = frame.body
        val t = ResSafetyTexts(kit.ctx)
        val v = sheet.view
        // 이미 승인된 심부름이 있으면 창 맨 위에 알린다(SA-FR-6) — 거절하면 옛 승인도 끝난다
        if (v?.replacing == true) b.addView(kit.alertBox(t.get(R.string.safety_sa_start_replacing), null), kit.lp(top = 6))
        if (sheet.askingAgain) b.addView(kit.infoBox(t.get(R.string.safety_sa_start_again)), kit.lp(top = 6))
        b.addView(chipsRow(kit, kit.chip(t.get(R.string.safety_sa_start_chip), Kit.Chip.VIO, R.drawable.safety_i_plan)), kit.lp(top = if (v?.replacing == true) 12 else 6))
        b.addView(softHeadline(kit, t.get(R.string.safety_sa_start_title)), kit.lp(top = 12))
        if (v != null) {
            val ps = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            ps.addView(kit.icon(R.drawable.safety_i_clock, 16, kit.p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(16f), kit.dp(16f)).apply { marginEnd = kit.dp(6f) } })
            // 돈이 나가는 줄이 있으면 "한 번만 승인하면 끝까지"라고 하지 않는다(SA-FR-9)
            val subRes = if (v.moneyTap != MoneyTap.NONE) R.string.safety_sa_start_sub_money else R.string.safety_sa_start_sub
            ps.addView(kit.tv(t.get(subRes), 13.5f, 400, kit.p.sub), LinearLayout.LayoutParams(0, -2, 1f))
            b.addView(ps, kit.lp(top = 4))
        } else b.addView(kit.tv(t.get(R.string.safety_sa_start_sub), 13.5f, 400, kit.p.sub), kit.lp(top = 4))
        sheet.warnings.forEach { b.addView(planWarning(kit, it, t), kit.lp(top = 14)) }
        if (v != null) {
            // 돈·설치·통화(경고 색 카드)가 먼저, 그다음 보내기·게시·삭제. 한 줄이든 여러 줄이든 같은 카드다
            (v.items.filter { it.kind.high } + v.items.filter { !it.kind.high }).forEach { b.addView(if (it.moneyOut && v.moneyTap != MoneyTap.NONE) moneyCard(kit, it, v.moneyTap) else scopeCard(kit, it), kit.lp(top = 12)) }
        } else {
            sheet.redLines.forEach { b.addView(kit.tv(it.resolve(t), 16f, 600, kit.p.warn), kit.lp(top = 8)) }
            sheet.scopeLines.forEach { b.addView(kit.tv(it.resolve(t), 15.5f), kit.lp(top = 6)) }
        }
        // "여기 없는 일은 하지 않아요. 필요해지면 잠깐 멈추고 여쭤요."
        b.addView(kit.infoBox(t.get(R.string.safety_sa_start_footer)), kit.lp(top = 12))
        // Claude가 쓴 글은 맨 아래 점선 "참고용" 상자에만 — 범위를 바꾸지 못한다
        val steps = sheet.claudeSteps.withIndex().joinToString("") { "\n${it.index + 1}. ${it.value}" }
        b.addView(kit.refBox(t.get(R.string.safety_sa_start_claude_note), sheet.claudeTitle + steps), kit.lp(top = 12))
    }

    /** 설정 변경 창 내용(시안 04). 반환: 따로 확인 칸들. [source]는 "비서의 요청 · 연결 기기 ○○" 줄(사람이 바꿀 땐 "직접 바꿈"). */
    fun settings(kit: Kit, frame: SheetFrame, sheet: SettingsSheet, onScope: (AllowScope) -> Unit = {}): List<CheckBox> {
        val b = frame.body
        val t = ResSafetyTexts(kit.ctx)
        val chips = listOfNotNull(
            if (sheet.requester != null) kit.chip(t.get(R.string.safety_ui_settings_chip), Kit.Chip.VIO, R.drawable.safety_i_slider) else null,
            if (sheet.footer != null) kit.chip(t.get(R.string.safety_ui_chip_risk), Kit.Chip.WARN, R.drawable.safety_i_alert) else null,
            kit.chip(t.get(R.string.safety_ui_chip_fingerprint), Kit.Chip.WSOFT, R.drawable.safety_i_finger),
        )
        b.addView(chipsRow(kit, *chips.toTypedArray()), kit.lp(top = 6))
        if (sheet.bigWarnings.isEmpty()) b.addView(softHeadline(kit, t.get(R.string.safety_ui_settings_headline)), kit.lp(top = 12))
        // 가장 큰 경고: 장밋빛 테두리 상자(1.5dp)
        sheet.bigWarnings.forEach { warning ->
            // 머리·나머지는 글 구조로 받는다(검수 M-1) — 번역 안의 구두점에 기대지 않는다
            val head = if (warning is Headed) warning.head.resolve(t) else warning.resolve(t)
            val rest: CharSequence? = (warning as? Headed)?.rest?.let { r -> if (r is Marked) bold(r.raw(t)) else r.resolve(t) }
            val box = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.p.warnSoft, 20f, kit.p.warn, 1.5f); setPadding(kit.dp(16f), kit.dp(16f), kit.dp(16f), kit.dp(16f)) }
            val h1 = LinearLayout(kit.ctx)
            h1.addView(kit.icon(R.drawable.safety_i_alert, 24, kit.p.warn).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(24f), kit.dp(24f)).apply { marginEnd = kit.dp(10f); topMargin = kit.dp(2f) } })
            h1.addView(kit.tv(head, 18f, 700, kit.p.warn).apply { setLineSpacing(0f, 1.2f) }, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(h1); rest?.let { box.addView(kit.tv(it, 14f), kit.lp(top = 8)) }
            b.addView(box, kit.lp(top = 14))
        }
        val src = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        src.addView(kit.icon(R.drawable.safety_i_link, 16, kit.p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(16f), kit.dp(16f)).apply { marginEnd = kit.dp(6f) } })
        val requesterText = sheet.requester?.resolve(t)
        val who = requesterText?.let { t.get(R.string.safety_ui_settings_source_assistant, it) } ?: t.get(R.string.safety_ui_settings_source_self)
        src.addView(kit.tv(SpannableString(who).also { s -> requesterText?.let { r -> val at = who.indexOf(r); if (at >= 0) s.setSpan(StyleSpan(Typeface.BOLD), at, at + r.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }, 13.5f, 400, kit.p.sub), LinearLayout.LayoutParams(0, -2, 1f))
        b.addView(src, kit.lp(top = if (sheet.bigWarnings.isEmpty()) 4 else 14))
        sheet.askedHint?.let { b.addView(kit.tv(it.resolve(t), 13.5f, 700), kit.lp(top = 2, start = 22)) }
        // 줄: 이름 · 지금(흐리게) → 바뀜(호박빛 굵게, 좁아짐은 보랏빛) + 넓어짐/좁아짐 칩
        val list = kit.card()
        val rows: List<SettingsRow> = sheet.rows
        if (rows.isNotEmpty()) rows.forEachIndexed { i, r ->
            if (i > 0) list.addView(kit.hline())
            list.addView(settingsRow(kit, r))
        } else sheet.lines.forEachIndexed { i, l -> if (i > 0) list.addView(kit.hline()); list.addView(kit.tv(l.resolve(t), 15.5f).apply { setPadding(kit.dp(16f), kit.dp(13f), kit.dp(16f), kit.dp(13f)) }) }
        b.addView(list, kit.lp(top = if (sheet.bigWarnings.isEmpty()) 14 else 10))
        // 16번: 앱 허용이 든 창이면 허용 기간을 사람이 고른다("이번 작업만 / 오늘만 / 계속"). 처음 선택은 Q-1(금융·의심 앱이 있으면 이번 작업만). 생체 인증을 지나야 어떤 기간이든 적용된다
        sheet.allowDefault?.let { def ->
            b.addView(kit.label(t.get(R.string.safety_settings_allow_for_title)), kit.lp(top = 14, bottom = 6, start = 2))
            var cur = def
            val flow = FlowLayout(kit.ctx, kit.dp(6f))
            val chips = ArrayList<Pair<AllowScope, TextView>>()
            val note = kit.tv("", 12.5f, 400, kit.p.sub)
            fun refresh() {
                chips.forEach { (s, v) -> kit.setPick(v, s == cur) }
                note.text = if (cur == AllowScope.ALWAYS) bold(t.get(R.string.safety_ask_app_until_always)) else t.get(R.string.safety_settings_allow_for_note)
            }
            for ((s, res) in listOf(AllowScope.TASK to R.string.safety_settings_allow_for_task, AllowScope.TODAY to R.string.safety_settings_allow_for_today, AllowScope.ALWAYS to R.string.safety_settings_allow_for_always)) {
                val v = kit.pickChip(t.get(res), s == cur, 32) { cur = s; onScope(s); refresh() }
                chips += s to v; flow.addView(v)
            }
            b.addView(flow)
            refresh()
            b.addView(note, kit.lp(top = 6))
        }
        val confirms = ArrayList<CheckBox>()
        if (sheet.secondConfirms.isNotEmpty()) {
            b.addView(kit.label(t.get(R.string.safety_ui_settings_confirm_label)), kit.lp(top = 14, bottom = 6, start = 2))
            sheet.secondConfirms.forEach { c ->
                val cb = kit.confirmBox(c.resolve(t))
                confirms += cb; b.addView(cb, kit.lp(top = 8))
            }
        }
        // 손잡이든 허용 앱 추가·빼기든 바뀌는 줄이 있으면 살아 있는 작업 승인이 끝난다(허용 목록 변경도 끝냄 — SafetyWiring) — 검수 L-4
        val endsPlan = rows.isNotEmpty()
        if (sheet.footer != null) b.addView(kit.infoBox(sheet.footer.resolve(t)), kit.lp(top = 12))
        else if (rows.size > 1) b.addView(kit.infoBox(t.plural(R.plurals.safety_ui_settings_apply_many, rows.size) + if (endsPlan) " " + t.get(R.string.safety_ui_settings_ends_plan) else ""), kit.lp(top = 12))
        else if (endsPlan) b.addView(kit.infoBox(t.get(R.string.safety_ui_settings_apply_ends_plan)), kit.lp(top = 12))
        sheet.reasonNote?.let { b.addView(kit.refBox(t.get(R.string.safety_ui_settings_reason_ref), it), kit.lp(top = 12)) }
        return confirms
    }

    /**
     * 안 고른 앱을 열지 여쭤보는 창(기획서 6.3, 시안 51). 아래 고정 칸에 고른 기간의 뜻 한 줄을 먼저 넣는다(부르는 쪽이 그 아래에 남은 시간·단추를 붙인다).
     * 앱 이름은 폰이 찾은 것, [SettingsSheet.reasonNote]만 Claude가 쓴 글(참고용).
     */
    fun askApps(kit: Kit, frame: SheetFrame, sheet: SettingsSheet, ask: AskApps, onScope: (AllowScope) -> Unit) {
        val b = frame.body
        val t = ResSafetyTexts(kit.ctx)
        val names = ask.apps.map { PlanTool.sanitize(it.label, 40) }
        val single = ask.apps.size == 1
        val title = if (!single) t.get(ask.title(), ask.apps.size) else if (AskApps.unnamed(ask.apps[0])) t.get(ask.title()) else t.get(ask.title(), names[0])
        // 이름을 읽지 못한 시스템 항목은 꾸러미 이름을 작게 보인다
        fun words(head: TextView, app: AppRef): View = if (!AskApps.unnamed(app)) head else LinearLayout(kit.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(head); addView(kit.tv(PlanTool.sanitize(app.pkg, 80), 13f, 400, kit.p.sub), kit.lp(top = 2))
        }
        if (single) {
            val row = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(kit.appTile(ask.apps[0].pkg, names[0], 46, 13f).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(46f), kit.dp(46f)).apply { marginEnd = kit.dp(14f) } })
            row.addView(words(kit.tv(title, 21f, 700).apply { isAccessibilityHeading = true }, ask.apps[0]), LinearLayout.LayoutParams(0, -2, 1f))
            b.addView(row, kit.lp(top = 14))
        } else {
            b.addView(kit.tv(title, 21f, 700).apply { isAccessibilityHeading = true }, kit.lp(top = 14))
            ask.apps.forEachIndexed { i, app ->
                val row = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(kit.appTile(app.pkg, names[i], 32, 9f).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(32f), kit.dp(32f)).apply { marginEnd = kit.dp(12f) } })
                row.addView(words(kit.tv(if (AskApps.unnamed(app)) t.get(R.string.safety_bl_sys_item) else names[i], 16f, 600), app), LinearLayout.LayoutParams(0, -2, 1f))
                b.addView(row, kit.lp(top = if (i == 0) 12 else 8))
            }
        }
        ask.sub()?.let { b.addView(kit.tv(t.get(it), 15f), kit.lp(top = 12)) }
        val card = kit.card()
        fun section(label: Int): LinearLayout = LinearLayout(kit.ctx).apply {
            orientation = LinearLayout.VERTICAL; setPadding(kit.dp(16f), kit.dp(13f), kit.dp(16f), kit.dp(14f))
            addView(kit.tv(t.get(label), 12.5f, 700, kit.p.sub))
            if (card.childCount > 0) card.addView(kit.hline())
            card.addView(this)
        }
        val asker = sheet.requester?.resolve(t).orEmpty()
        val who = t.get(R.string.safety_ask_app_who_v, asker)
        section(R.string.safety_ask_app_who).addView(kit.tv(SpannableString(who).also { s ->
            // 뒤 괄호(여쭤본 기기)는 흐리게
            val at = who.indexOf('(')
            if (at > 0) s.setSpan(android.text.style.ForegroundColorSpan(kit.p.sub), at, who.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }, 15f), kit.lp(top = 4))
        section(R.string.safety_ask_app_what).addView(kit.tv(bold(t.get(ask.what())), 15f), kit.lp(top = 4))

        // 아래 고정: 고른 기간의 뜻(스크롤해도 늘 보인다)
        val until = kit.tv("", 14f)
        fun showUntil(s: AllowScope) {
            until.text = bold(t.get(when (s) { AllowScope.TASK -> R.string.safety_ask_app_until_task; AllowScope.TODAY -> R.string.safety_ask_app_until_today; AllowScope.ALWAYS -> R.string.safety_ask_app_until_always }))
        }
        var cur = sheet.allowDefault ?: AllowScope.TASK
        val flow = FlowLayout(kit.ctx, kit.dp(6f))
        val chips = ArrayList<Pair<AllowScope, TextView>>()
        fun refresh() {
            chips.forEach { (s, v) ->
                val on = s == cur
                v.background = if (on) kit.pill(kit.p.accSoft, kit.p.acc) else kit.pill(0, kit.p.line)
                v.setTextColor(if (on) kit.p.acc else kit.p.ink)
                kit.asRadio(v, on)
            }
            showUntil(cur)
        }
        for ((s, res) in listOf(AllowScope.TASK to R.string.safety_settings_allow_for_task, AllowScope.TODAY to R.string.safety_settings_allow_for_today, AllowScope.ALWAYS to R.string.safety_settings_allow_for_always)) {
            val v = kit.pickChip(t.get(res), s == cur, 40) { cur = s; onScope(s); refresh() }
            chips += s to v; flow.addView(v)
        }
        refresh()
        section(R.string.safety_ask_app_when).addView(flow, kit.lp(top = 8))
        b.addView(card, kit.lp(top = 16))

        sheet.reasonNote?.let { b.addView(kit.refBox(t.get(R.string.safety_ui_settings_reason_ref), it), kit.lp(top = 12)) }

        // [자세히]: 덜 급한 것만 접는다
        val detail = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        detail.addView(kit.tv(t.get(ask.morePlan()), 13f), kit.lp(start = 2, end = 2))
        detail.addView(kit.tv(t.get(ask.moreNo()), 13f), kit.lp(top = 6, start = 2, end = 2))
        val head = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(kit.tv(t.get(R.string.safety_ask_app_more), 13.5f, 700, kit.p.sub), LinearLayout.LayoutParams(0, -2, 1f))
        lateinit var toggle: TextView
        toggle = kit.textButton(t.get(R.string.safety_ask_app_open), kit.p.vio).apply {
            setOnClickListener {
                val show = detail.visibility != View.VISIBLE
                detail.visibility = if (show) View.VISIBLE else View.GONE
                toggle.text = t.get(if (show) R.string.safety_ask_app_close else R.string.safety_ask_app_open)
            }
        }
        head.addView(toggle)
        b.addView(head, kit.lp(top = 8, start = 2))
        b.addView(detail)
        frame.footer.addView(until, kit.lp(bottom = 10))
    }

    /** `**` 사이의 글을 굵게. */
    private fun bold(marked: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        marked.split("**").forEachIndexed { i, part ->
            val at = out.length
            out.append(part)
            if (i % 2 == 1) out.setSpan(StyleSpan(Typeface.BOLD), at, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private fun settingsRow(kit: Kit, r: SettingsRow): View {
        val t = ResSafetyTexts(kit.ctx)
        val row = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(60f); setPadding(kit.dp(if (r.indent) 28f else 16f), kit.dp(13f), kit.dp(16f), kit.dp(13f)) }
        val tx = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL }
        tx.addView(kit.tv(r.name.resolve(t), if (r.indent) 14f else 15.5f, 500))
        if (r.from != null && r.to != null) {
            // 지금(흐리게) 한 줄, 그 아래 → 바뀜(굵게) 한 줄. 세로로 쌓아 둘 다 자기 폭을 온전히 갖는다 — 긴 값도 줄바꿈될 뿐 사라지지도 잘리지도 않는다(검수 H-1)
            tx.addView(kit.tv(r.from.resolve(t), 15f, 400, kit.p.sub), kit.lp(top = 3))
            val to = LinearLayout(kit.ctx).apply { gravity = Gravity.TOP }
            to.addView(kit.icon(R.drawable.safety_i_arrow, 16, kit.p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(16f), kit.dp(16f)).apply { marginEnd = kit.dp(8f); topMargin = kit.dp(2f) } })
            to.addView(kit.tv(r.to.resolve(t), 15f, 700, if (r.loosen) kit.p.acc else kit.p.vio), LinearLayout.LayoutParams(0, -2, 1f)) // 폭 0 + 가중치 1 = 남은 폭 전부
            tx.addView(to, kit.lp(top = 2))
        }
        r.note?.let { tx.addView(kit.tv(it.resolve(t), 12.5f, 600, if (r.alert) kit.p.warn else kit.p.sub), kit.lp(top = 2)) }
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(kit.chip(t.get(if (r.loosen) R.string.safety_ui_chip_looser else R.string.safety_ui_chip_tighter), if (r.loosen) Kit.Chip.ACC else Kit.Chip.VIO), kit.lp(w = -2, start = 10))
        return row
    }

}

/**
 * 중간 창 창틀(시안 09 ③·12): **화면 가운데** 창. 머리(연한 호박빛)·글 영역(스크롤)·아래 고정 줄([멈추기]·작은 허용·남은 시간).
 * 글이 길어도 글 영역만 스크롤하고 [멈추기]는 늘 보인다(SA-FR-30, SA-AC-27). 바깥을 눌러도 닫히지 않는다(SA-FR-33).
 */
internal class MidFrame(private val kit: Kit, maxFraction: Float = 0.9f, private val sheet: Boolean = false) {
    val mid: MidPalette = MidColors.of(kit.ctx)
    val money: MoneyPalette = MoneyColors.of(kit.ctx)
    val root = FrameLayout(kit.ctx)
    // [sheet]이면 결제·송금 창: 아래에서 올라오는 시트에 머리 전체가 진한 보라(시안 21 ③). 아니면 가운데 호박색 중간 창
    val head = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; background = kit.topRounded(if (sheet) money.headBg else mid.headBg, 28f); setPadding(kit.dp(22f), kit.dp(20f), kit.dp(22f), kit.dp(18f)) }
    val body = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(18f), kit.dp(16f), kit.dp(18f), kit.dp(6f)) }
    val footer = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(18f), kit.dp(6f), kit.dp(18f), kit.dp(16f)) }
    val card: LinearLayout

    private class Capped(ctx: android.content.Context, val maxPx: () -> Int) : LinearLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(belowSmallWindow(this, MeasureSpec.getSize(h), maxPx()), MeasureSpec.AT_MOST)) }
    }

    init {
        val dm = kit.ctx.resources.displayMetrics
        card = Capped(kit.ctx) { (dm.heightPixels * maxFraction).toInt() }.apply {
            orientation = LinearLayout.VERTICAL; background = if (sheet) kit.topRounded(kit.p.bg, 28f) else kit.shape(kit.p.bg, 28f)
            clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(view: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, view.width, view.height + (if (sheet) kit.dp(28f) else 0), kit.dp(28f).toFloat()) } }
            addView(head, LinearLayout.LayoutParams(-1, -2))
            addView(android.widget.ScrollView(kit.ctx).apply { isVerticalScrollBarEnabled = false; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        if (sheet) root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        else root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { marginStart = kit.dp(16f); marginEnd = kit.dp(16f); topMargin = WorkSession.overlayReserve() / 2 }) // 가운데 창은 작은 창 자리만큼 내린다
        keepSmallWindowOff(card)
    }

    /** 상태줄·내비게이션 막대를 피해 가운데에 둔다. 창에 붙인 뒤 한 번 부른다. */
    fun applyInsets() {
        root.setOnApplyWindowInsetsListener { v, ins ->
            val i = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            if (sheet) { v.setPadding(i.left, i.top, i.right, 0); footer.setPadding(footerBase[0], footerBase[1], footerBase[2], footerBase[3] + i.bottom) }
            else v.setPadding(i.left, i.top, i.right, i.bottom)
            android.view.WindowInsets.CONSUMED
        }
        root.requestApplyInsets()
    }
    private val footerBase = intArrayOf(footer.paddingLeft, footer.paddingTop, footer.paddingRight, footer.paddingBottom)
}

/** [ApprovalViews.mid]가 만든, 활동이 이어 붙일 자리들. */
internal class MidParts(val stop: android.widget.Button, val allow: View, val status: TextView, val timer: TimerRow,
    /** [화면 보기] 단추(없으면 null)와, 누르는 동안 뜨는 시간 띠. */
    val see: View? = null, val strip: SeeStrip? = null)

/**
 * [화면 보기]를 누르는 동안 창이 비켜난 자리에 남는 시간 띠(시안 22 ③, SA-FR-29): "손을 떼면 돌아가요" + 남은 시간 + 막대.
 * 승인 단추는 없다. 띠는 확인할 값을 가리지 않게 위나 아래에 둔다(호출하는 쪽이 [SeeScreen]으로 정한다).
 */
internal class SeeStrip(private val kit: Kit, private val frame: MidFrame, top: Boolean) {
    private val m = frame.money
    val view = LinearLayout(kit.ctx).apply {
        orientation = LinearLayout.VERTICAL; background = kit.shape(m.stripBg, 22f); setPadding(kit.dp(18f), kit.dp(14f), kit.dp(18f), kit.dp(14f)); visibility = View.GONE
        elevation = kit.dp(8f).toFloat()
    }
    private val left = kit.tv("", 16f, 600, m.stripText)
    private val timeText = kit.tv("", 13.5f, 400, m.stripText)
    private val bar = MidBar(kit.ctx, kit, m.stripText)
    init {
        val row = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(timeText)
        view.addView(row); view.addView(bar, kit.lp(h = kit.dp(4f), top = 10))
        keepSmallWindowOff(view)
        frame.root.addView(view, FrameLayout.LayoutParams(-1, -2, if (top) Gravity.TOP else Gravity.BOTTOM).apply { marginStart = kit.dp(16f); marginEnd = kit.dp(16f); topMargin = kit.dp(8f); bottomMargin = kit.dp(8f) })
    }
    private var talkBackSec: Int? = null
    /** 누르는 동안 [on]. TalkBack이면 5초 동안(남은 [sec]) "N초 뒤 돌아가요". */
    fun show(on: Boolean, releaseText: String) { view.visibility = if (on) View.VISIBLE else View.GONE; left.text = releaseText }
    fun update(leftSec: Long, fraction: Float, autoStopText: CharSequence) { timeText.text = autoStopText; bar.fraction = fraction }
    fun setReleaseText(s: String) { left.text = s }
    val isShowing: Boolean get() = view.visibility == View.VISIBLE
}

internal fun ApprovalViews.mid(kit: Kit, frame: MidFrame, card: MidCard): MidParts {
    val m = frame.mid; val p = kit.p
    // 머리: 칩 · 제목 · 안내 글(폰이 계산한 값만)
    val chip = kit.chip(card.chip, Kit.Chip.LINE, R.drawable.safety_i_info).apply {
        background = kit.pill(m.chipBg); setTextColor(m.chipText); setCompoundDrawablesRelative(kit.drawable(R.drawable.safety_i_info, 15, m.chipText), null, null, null)
    }
    frame.head.addView(LinearLayout(kit.ctx).apply { addView(chip, LinearLayout.LayoutParams(-2, -2)) })
    frame.head.addView(kit.tv(card.title, 26f, 600, m.title).apply { setLineSpacing(0f, 1.15f) }, kit.lp(top = 14))
    frame.head.addView(kit.tv(card.body, 16f, 400, m.guide).phraseBreak(), kit.lp(top = 6))
    // 승인하신 것(사용자가 시작 창에서 승인한 값)
    val approved = kit.card(18f).apply { setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(14f)) }
    approved.addView(kit.tv(card.approvedLabel, 13f, 600, p.sub))
    card.approvedLines.forEachIndexed { i, line -> approved.addView(kit.tv(line, 17f, 600), kit.lp(top = if (i == 0) 4 else 6)) }
    frame.body.addView(approved)
    // 지금 하려는 것(폰이 계산하거나 화면에서 읽은 값). 글은 자르지 않는다 — 창 안에서 스크롤한다
    val now = LinearLayout(kit.ctx).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(m.nowBg, 18f, m.nowLine, 1.5f); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(14f)) }
    now.addView(kit.tv(card.nowLabel, 13f, 600, m.nowAccent))
    card.nowLines.forEachIndexed { i, line ->
        val strong = card.emphasizeLine == i // 금액을 못 읽었어요 — 호박빛으로 크게(시안 22 ②)
        val tv = kit.tv(line, if (strong) 22f else if (i == 0) 17f else 15f, if (strong || i == 0) 600 else 400, if (strong) m.nowAccent else p.ink)
        if (i == 0 && card.nowAmount != null) {
            val sp = SpannableString(line); val at = line.indexOf(card.nowAmount)
            if (at >= 0) { sp.setSpan(AbsoluteSizeSpan(28, true), at, at + card.nowAmount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sp.setSpan(StyleSpan(Typeface.BOLD), at, at + card.nowAmount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sp.setSpan(android.text.style.ForegroundColorSpan(m.nowAccent), at, at + card.nowAmount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            tv.text = sp
        }
        now.addView(tv, kit.lp(top = if (i == 0) 4 else 6))
    }
    // [화면 보기](SA-FR-29): 금액이나 대화방 이름을 못 읽었을 때만. 누르고 있는 동안만 창이 비켜난다(동작은 활동이 붙인다)
    var see: View? = null
    if (card.seeScreen != null) {
        val b = LinearLayout(kit.ctx).apply {
            gravity = Gravity.CENTER; isClickable = true; filterTouchesWhenObscured = true; minimumHeight = kit.dp(48f); setPadding(kit.dp(16f), kit.dp(10f), kit.dp(16f), kit.dp(10f))
            background = kit.shape(p.card, 999f, m.nowAccent, 1.5f)
            contentDescription = kit.ctx.getString(R.string.safety_sa_c_see_desc)
            addView(kit.tv(kit.ctx.getString(R.string.safety_sa_see_screen), 15f, 700, m.nowAccent))
            addView(kit.tv(" " + kit.ctx.getString(R.string.safety_sa_c_see_hold), 13f, 400, p.sub))
        }
        now.addView(b, kit.lp(top = 12)); see = b
    }
    frame.body.addView(now, kit.lp(top = 12))
    // 아래 고정: 큰 [멈추기] · 작은 허용 · 남은 시간
    val stop = android.widget.Button(kit.ctx).apply {
        text = card.stop; isAllCaps = false; stateListAnimator = null; textSize = 17f; typeface = Typeface.create(Typeface.DEFAULT, 700, false)
        minHeight = kit.dp(58f); minimumHeight = kit.dp(58f); includeFontPadding = false; setPadding(kit.dp(18f), kit.dp(6f), kit.dp(18f), kit.dp(6f)); filterTouchesWhenObscured = true
        background = kit.pill(m.stopBg); setTextColor(m.stopText)
    }
    // 허용 단추(시안 28 "가"): 누가 봐도 단추. 지문 그림은 글 앞의 그림 글자라 글과 함께 가운데에 놓인다
    val allow = android.widget.Button(kit.ctx).apply {
        isAllCaps = false; stateListAnimator = null; minHeight = kit.dp(56f); minimumHeight = kit.dp(56f); includeFontPadding = false
        setPadding(kit.dp(18f), kit.dp(8f), kit.dp(18f), kit.dp(8f)); filterTouchesWhenObscured = true
        kit.approveLook(this)
        text = if (!card.biometric) card.allow else android.text.SpannableString("  ${card.allow}").also {
            it.setSpan(android.text.style.ImageSpan(kit.drawable(R.drawable.safety_i_finger, 18, kit.p.vio), android.text.style.ImageSpan.ALIGN_CENTER), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        contentDescription = card.allow
    }.phraseBreak()
    val status = kit.tv("", 13.5f, 600, p.warn).apply { gravity = Gravity.CENTER; visibility = View.GONE } // 실패 글이 있을 때만 자리를 차지한다(시안 09·12의 여백)
    val timer = TimerRow(kit, stopWording = true, barColor = m.bar)
    frame.footer.addView(stop, kit.lp(h = -2, top = 8))
    frame.footer.addView(allow, kit.lp(top = 12))
    frame.footer.addView(status, kit.lp(top = 2))
    frame.footer.addView(timer.view, kit.lp(top = 6))
    val strip = card.seeScreen?.let { SeeStrip(kit, frame, top = it == SeeScreen.TOP) }
    return MidParts(stop, allow, status, timer, see, strip)
}

/** 시작 창의 위 띠(시안 09 ①②): 돈이 든 심부름이 아니면 장밋빛 대신 보랏빛 4dp 띠. */
internal fun ApprovalViews.startBand(kit: Kit, frame: SheetFrame) {
    val base = kit.topRounded(kit.p.bg, 28f)
    frame.sheet.background = android.graphics.drawable.LayerDrawable(arrayOf(kit.topRounded(kit.p.vio, 28f), base)).apply { setLayerInset(1, 0, kit.dp(4f), 0, 0) }
}

/** 시작 창에 돈·설치·통화가 든 줄이 있나(있으면 지금처럼 장밋빛 띠 — 결제가 든 시작 창의 모양은 시안 확정 전). */
internal fun PlanSheet.hasHighLine(): Boolean = view?.items?.any { it.kind.high && !(it.moneyOut && view.moneyTap != MoneyTap.NONE) } ?: true

/** [ApprovalViews.money]가 만든, 활동이 이어 붙일 자리들. */
internal class MoneyParts(val stop: Button, val ok: Button, val status: TextView, val timer: TimerRow)

/**
 * 결제·송금 창 내용(시안 21 ③·22 ①, SA-FR-25~27): 머리 전체가 진한 보라, 금액 하나가 가장 크다. 송금은 받는 분 칸이 더해진다.
 * 금액 글이 길어도(외화·큰 숫자) 한 줄 안에서 글자가 줄어들어 잘리지 않는다.
 */
internal fun ApprovalViews.money(kit: Kit, frame: MidFrame, card: MoneyCard): MoneyParts {
    val m = frame.money; val p = kit.p
    frame.head.gravity = Gravity.CENTER_HORIZONTAL
    val chip = kit.chip(card.chip, Kit.Chip.LINE, if (card.isTransfer) R.drawable.safety_i_coin else R.drawable.safety_i_card).apply {
        background = kit.pill(m.chipBg); setTextColor(m.headText); setCompoundDrawablesRelative(kit.drawable(if (card.isTransfer) R.drawable.safety_i_coin else R.drawable.safety_i_card, 15, m.headText), null, null, null)
    }
    frame.head.addView(chip, LinearLayout.LayoutParams(-2, -2))
    frame.head.addView(kit.tv(card.title, 26f, 700, m.headText).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, kit.lp(top = 12))
    // 안내 글은 문장에서 줄을 나눈다(한 글자가 다음 줄로 떨어지지 않게, 시안 21 ③)
    frame.head.addView(kit.tv(card.body.replace(". ", ".\n"), 15f, 400, m.headSub).apply { gravity = Gravity.CENTER }.phraseBreak(), kit.lp(top = 6))
    // 가운데 정렬 본문: 앱 이름 · 큰 금액 · 승인하신 한도
    val col = frame.body; col.gravity = Gravity.CENTER_HORIZONTAL
    col.addView(kit.tv(card.appName, 16f, 500, p.sub).apply { gravity = Gravity.CENTER }, kit.lp(top = 6))
    val amount = SpannableString(card.amountText)
    val num = card.amountNumber
    if (num != null) {
        val at = card.amountText.indexOf(num)
        if (at >= 0) {
            if (at > 0) amount.setSpan(AbsoluteSizeSpan(22, true), 0, at, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (at + num.length < amount.length) amount.setSpan(AbsoluteSizeSpan(22, true), at + num.length, amount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val big = kit.tv(amount, 46f, 700, p.ink).apply {
        gravity = Gravity.CENTER; maxLines = 1; setLineSpacing(0f, 1.05f)
        // 긴 금액(외화·큰 숫자)도 한 줄에 다 보이게 줄인다
        setAutoSizeTextTypeUniformWithConfiguration(22, 46, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    col.addView(big, kit.lp(top = 4))
    card.capText?.let { cap ->
        val capView = LinearLayout(kit.ctx).apply { gravity = Gravity.CENTER; background = kit.pill(p.vioSoft); setPadding(kit.dp(14f), kit.dp(7f), kit.dp(14f), kit.dp(7f)) }
        capView.addView(kit.icon(R.drawable.safety_i_check, 16, p.vio).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(16f), kit.dp(16f)).apply { marginEnd = kit.dp(6f) } })
        capView.addView(kit.tv(cap, 14.5f, 500, p.ink))
        col.addView(capView, kit.lp(w = -2, top = 10))
    }
    if (card.payee != null) {
        val payee = kit.card(16f).apply { setPadding(kit.dp(16f), kit.dp(10f), kit.dp(16f), kit.dp(12f)) }
        payee.addView(kit.tv(card.payeeLabel.orEmpty(), 13f, 600, p.vio))
        payee.addView(kit.tv(card.payee, 20f, 700), kit.lp(top = 2))
        col.addView(payee, kit.lp(top = 18))
    }
    val timer = TimerRow(kit, stopWording = true, barColor = p.vio)
    val buttons = ButtonRow(kit, card.stop, card.confirm, R.drawable.safety_i_finger, flatVio = true).also { kit.denyEdge(it.deny) }
    val status = kit.tv("", 13.5f, 600, p.warn).apply { gravity = Gravity.CENTER; visibility = View.GONE }
    frame.footer.addView(timer.view, kit.lp(bottom = 12))
    frame.footer.addView(status, kit.lp(bottom = 8))
    frame.footer.addView(buttons.view)
    return MoneyParts(buttons.deny, buttons.ok, status, timer)
}

/** 한국어 줄바꿈이 낱말(구) 단위로 되게 하고 줄 길이를 고르게 한다(큰 글씨에서 한 글자가 홀로 다음 줄로 떨어지지 않게, API 33+). */
internal fun <T : TextView> T.phraseBreak(): T {
    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
    if (android.os.Build.VERSION.SDK_INT >= 33) setLineBreakWordStyle(android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE)
    return this
}
