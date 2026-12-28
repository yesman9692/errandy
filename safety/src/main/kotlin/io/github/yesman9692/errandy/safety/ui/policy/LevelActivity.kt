package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.IntentRuntime
import io.github.yesman9692.errandy.safety.policy.ChangePlan
import io.github.yesman9692.errandy.safety.policy.InstalledApps
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.LevelPresets
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.SettingChange
import io.github.yesman9692.errandy.safety.policy.SettingsSheet

/**
 * 맡길 정도와 세부 설정 한 화면(3.13, SA-FR-130~139, 시안 23·24. 계약 `SafetyScreen.LEVEL`·`POLICY_SETTINGS`).
 * 위에서부터 맡길 정도(1 보기만 · 2 함께하기 · 3 맡기기), 1단계면 [보기만 끝내기], 세부 항목, 단계로 안 움직이는 묶음, 아래 고정 [되돌리기][저장].
 * 고르는 것은 [LevelDraft]에만 담기고 [저장]에서 [SettingsUi.confirmAndApply]로 간다(좁히기 바로, 넓히기 "전 → 후" + 지문 1번).
 * `own_screen`이라 K33이 켜지면 Claude도 읽고 누를 수 있다(SA-FR-138). [보기만 끝내기]와 [정지 풀기]는 `own_sensitive`(사람만).
 */
class LevelActivity : Activity() {
    private val t: SafetyTexts get() = ResSafetyTexts(this)
    private lateinit var kit: Kit
    private lateinit var draft: LevelDraft
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var pinned: LinearLayout
    private lateinit var revert: View
    private lateinit var save: View
    private var presetCard: View? = null
    private var keepOpen = false
    private var hiddenApps = 0
    private var dialog: Dialog? = null

    private fun s(res: Int, vararg a: Any): String = getString(res, *a)
    private val knobs get() = PolicyRuntime.engine.knobs
    private fun stored(): Map<Knob, String> = Knob.values().associateWith { knobs.get(it) }
    private fun reload() { draft = LevelDraft(PolicyRuntime.levels.current(), stored()) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::draft.isInitialized) { outState.putString(STATE_DRAFT, draft.save()); outState.putBoolean(STATE_KEEP, keepOpen) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        PolicyRuntime.init(this)
        kit = Kit(this)
        val p = kit.p
        reload()
        val saved = savedInstanceState?.getString(STATE_DRAFT)
        keepOpen = savedInstanceState?.getBoolean(STATE_KEEP) == true
        // 온보딩이 고른 단계를 미리 가리킨다 — 바뀌는 것은 사람이 저장을 누른 뒤(느슨해지면 생체인증)
        val preselect = if (intent.hasExtra(EXTRA_PRESELECT_LEVEL)) intent.getIntExtra(EXTRA_PRESELECT_LEVEL, 0) else null
        if (saved != null) draft.restore(saved)
        else LevelPresets.initialChoice(null, preselect, draft.currentLevel).let { if (it != draft.currentLevel) draft.pick(it) }

        content = kit.page()
        scroll = ScrollView(this).apply { addView(content); isVerticalScrollBarEnabled = false }
        pinned = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(p.bg); setPadding(kit.dp(22f), kit.dp(8f), kit.dp(22f), kit.dp(4f)); visibility = View.GONE; elevation = kit.dp(4f).toFloat() }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updatePinned() }
        val middle = FrameLayout(this).apply { addView(scroll, FrameLayout.LayoutParams(-1, -1)); addView(pinned, FrameLayout.LayoutParams(-1, -2, Gravity.TOP)) }
        val footer = kit.footerBox()
        val row = LinearLayout(this)
        revert = kit.outline(s(R.string.safety_lv2_revert)).apply { setOnClickListener { reload(); render() } }
        save = kit.primary(s(R.string.safety_lv2_save)).apply { setOnClickListener { onSave() } }
        // 폭은 1:2 그대로. 글씨가 커서 [되돌리기]가 제 칸에 안 들어가면 낱말이 끊기지 않게 그만큼만 넓어진다(10.4 8번)
        revert.minimumWidth = (resources.displayMetrics.widthPixels - footer.paddingLeft - footer.paddingRight - kit.dp(10f)) / 3
        row.addView(revert, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(10f) })
        row.addView(save, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(row)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(p.bg); id = R.id.own_screen }
        outer.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        outer.addView(kit.hline()); outer.addView(footer)
        outer.addView(View(this).apply { id = R.id.safety_screen }, LinearLayout.LayoutParams(1, 1)) // 안전 코어 설정 화면 표식(설계서 3.10)
        io.github.yesman9692.errandy.safety.ui.SystemInsets.apply(outer)
        setContentView(outer)
        render()
        loadHiddenCount()
        // 처음 안내에서 열면 확인 창을 바로 띄운다(spec-first-use 5절). 창·지문·"전 → 후"는 그대로고, 되살아난 화면에서는 다시 부르지 않는다
        if (savedInstanceState == null && confirmNow() && draft.dirty) content.post { if (!isFinishing) onSave() }
    }

    override fun onResume() {
        super.onResume()
        if (!::content.isInitialized) return
        closeDialog()
        if (!draft.dirty) reload() // 다른 화면·Claude가 바꾼 값을 따라간다(고르던 것이 있으면 저장 때 다시 확인)
        render()
    }

    override fun onStop() { closeDialog(); super.onStop() }
    private fun closeDialog() { dialog?.let { if (it.isShowing) it.dismiss() }; dialog = null }

    private fun onSave() {
        if (draft.stale(PolicyRuntime.levels.current(), stored())) {
            Toast.makeText(this, t.get(R.string.safety_lv_changed), Toast.LENGTH_LONG).show(); reload(); render(); return
        }
        val plan = draft.plan()
        if (plan.changes.isEmpty()) return
        SettingsUi.confirmAndApply(this, plan) { ok ->
            if (!ok) { if (confirmNow()) finish(); return@confirmAndApply } // 처음 안내에서는 취소하면 바로 돌아간다
            if (intent.hasExtra(EXTRA_PRESELECT_LEVEL)) finish() else { reload(); render() }
        }
    }

    private fun confirmNow() = intent.getBooleanExtra(EXTRA_CONFIRM_NOW, false)

    // ---------- 그리기 ----------
    private fun render() {
        val p = kit.p
        content.removeAllViews()
        content.addView(kit.textButton(s(R.string.safety_lv2_back), p.vio).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(8f), kit.dp(12f), kit.dp(8f)); setOnClickListener { finish() } }, kit.lp(w = -2))
        content.addView(kit.screenTitle(t.get(R.string.safety_lv_title)), kit.lp(top = 2))
        if (PolicyRuntime.engine.isStopped()) stoppedBox()
        presetCard = preset().also { content.addView(it, kit.lp(top = 16)) }
        viewEnd()
        groupMoney(); fixedDivider(); groupApproval(); groupScreen(); groupApp(); fixedGroups()
        val dirty = draft.dirty
        kit.setEnabledLook(revert, dirty); kit.setEnabledLook(save, dirty)
        pinned.removeAllViews()
        pinned.addView(kit.tv(presetName(), 15f, 500))
        pinned.addView(levelBar())
        content.post { updatePinned() }
    }

    private fun updatePinned() {
        val card = presetCard ?: return
        pinned.visibility = if (scroll.scrollY > card.bottom) View.VISIBLE else View.GONE
    }

    private fun stoppedBox() {
        content.addView(kit.alertBox(t.get(R.string.safety_ps_stopped_title), t.get(R.string.safety_ps_stopped_body)), kit.lp(top = 14))
        content.addView(kit.outline(t.get(R.string.safety_ps_resume)).apply {
            id = R.id.own_sensitive // 정지 해제는 사람만(5.18.1)
            setOnClickListener { PolicyRuntime.engine.resumeFromStop(); Toast.makeText(context, t.get(R.string.safety_ps_resumed), Toast.LENGTH_SHORT).show(); render() }
        }, kit.lp(top = 10))
    }

    private fun presetName(): CharSequence = LevelPresets.name(t, draft.level)

    private fun levelBar(): View = NotchBar(this, kit, SafetyLevels.MAX, (draft.level - 1).toFloat(), dashed = false, gradient = true) { i -> draft.pick(i + 1); render() }

    private fun preset(): View {
        val p = kit.p
        val card = kit.card().apply { setPadding(kit.dp(16f), kit.dp(16f), kit.dp(16f), kit.dp(10f)) }
        card.addView(kit.tv(s(R.string.safety_lv2_easy), 12.5f, 700, p.acc))
        card.addView(kit.tv(presetName(), 24f, 300), kit.lp(top = 6))
        val riskyTap = draft.level == 3 && draft.value(Knob.K36) == "errandy_in_plan"
        val oneLiner = if (riskyTap) t.get(R.string.safety_sa_lv_one_3_in_plan) else ONE_LINERS[draft.level]?.let { t.get(it) } ?: ""
        card.addView(kit.tv(oneLiner, 13.5f, if (riskyTap) 700 else 400, if (riskyTap) p.warn else p.sub), kit.lp(top = 4))
        card.addView(levelBar(), kit.lp(top = 8))
        val labels = NotchLabels(this, kit.dp(12f))
        for (lv in SafetyLevels.MIN..SafetyLevels.MAX) labels.addView(notchName(LevelPresets.name(t, lv), lv == draft.level, if (lv == SafetyLevels.RECOMMENDED) s(R.string.safety_level_pick) else null) { draft.pick(lv); render() })
        card.addView(labels)
        card.addView(kit.hline(), kit.lp(h = kit.dp(1f), top = 4))
        card.addView(kit.tv(s(R.string.safety_level_floor_note), 13f, 400, p.sub), kit.lp(top = 10, bottom = 4))
        return card
    }

    /** 눈금 이름 하나(누르면 고른다, TalkBack에는 라디오). */
    private fun notchName(text: String, on: Boolean, badge: String? = null, onClick: (() -> Unit)?): TextView = kit.tv(withBadge(text, badge), 12f, if (on) 700 else 400, if (on) kit.p.acc else kit.p.sub).apply {
        gravity = Gravity.CENTER; setPadding(0, kit.dp(6f), 0, kit.dp(10f)); minHeight = kit.dp(36f)
        kit.asRadio(this, on)
        if (onClick != null) { isClickable = true; filterTouchesWhenObscured = true; setOnClickListener { onClick() } }
    }

    private fun withBadge(text: String, badge: String?): CharSequence {
        if (badge == null) return text
        val b = android.text.SpannableStringBuilder(text).append("\n")
        val from = b.length
        b.append(badge)
        b.setSpan(android.text.style.RelativeSizeSpan(0.82f), from, b.length, 0)
        b.setSpan(android.text.style.ForegroundColorSpan(kit.p.vio), from, b.length, 0)
        return b
    }

    /** 보기만(1단계)일 때만: [보기만 끝내기]. 지문 뒤 K30만 `full`로 바꿔 전에 쓰던 단계로 돌아간다(6.1). 사람만 누른다. */
    private fun viewEnd() {
        if (draft.currentLevel != SafetyLevels.MIN) return
        val p = kit.p
        val back = LevelPresets.name(t, LevelPresets.levelOf("full", knobs.get(Knob.K36)))
        val card = kit.listCard()
        val row = kit.listRow(s(R.string.safety_lv2_view_end), s(R.string.safety_lv2_view_end_sub, back)) {
            SettingsUi.knob(this, SettingChange.KnobSet(Knob.K30, knobs.get(Knob.K30), "full")) { ok -> if (ok) { reload(); render() } }
        }
        row.id = R.id.own_sensitive // 사람만 누른다
        card.addView(row)
        content.addView(card, kit.lp(top = 12))
        content.addView(kit.tv(s(R.string.safety_lv2_view_why), 12.5f, 400, p.sub), kit.lp(top = 10, start = 4))
    }

    private fun header(res: Int) = content.addView(kit.groupHeader(s(res)), kit.lp(top = 22, bottom = 8))
    private fun group(res: Int, rows: List<View>) {
        header(res)
        val card = kit.listCard(); kit.fill(card, rows); content.addView(card)
    }

    private fun groupApproval() {
        val view = draft.viewOnly
        group(R.string.safety_lv2_g_approval, listOfNotNull(
            fingerprintRow(Knob.K37, R.string.safety_lv2_k37, R.string.safety_lv2_k37_d, R.string.safety_lv2_k37_d_off, dim = view),
            if (draft.value(Knob.K37) == "off") fingerprintRow(Knob.K38, R.string.safety_lv2_k38, R.string.safety_lv2_k38_d, R.string.safety_lv2_k38_d_off, dim = view, nested = true) else null,
            knobToggle(Knob.K1, R.string.safety_lv2_k1, R.string.safety_lv2_k1_d, onValue = "everything", offValue = "outbound", dim = view),
            knobToggle(Knob.K2, R.string.safety_lv2_k2, R.string.safety_lv2_k2_d, onValue = "default", offValue = "all_bio", dim = view),
            knobToggle(Knob.K22, R.string.safety_lv2_k22, R.string.safety_lv2_k22_d, onValue = "default", offValue = "approve_writes", dim = view),
            knobToggle(Knob.K35, R.string.safety_lv2_k35, R.string.safety_lv2_k35_d, onValue = "on", offValue = "off", dim = view),
            notchRow(Knob.K18, R.string.safety_lv2_k18, listOf(R.string.safety_lv2_k18_a, R.string.safety_lv2_k18_b, R.string.safety_lv2_k18_c), desc = R.string.safety_lv2_k18_d),
            knobToggle(Knob.K31, R.string.safety_lv2_k31, R.string.safety_lv2_k31_d, onValue = "on", offValue = "off", dim = view),
        ))
    }

    private fun groupMoney() {
        val view = draft.viewOnly
        group(R.string.safety_lv2_g_money, listOf(
            finalTapRows(dim = view),
        ))
    }

    private fun groupScreen() = group(R.string.safety_lv2_g_screen, listOfNotNull(
        knobToggle(Knob.K9, R.string.safety_lv2_k9, null, onValue = "on", offValue = "off"),
        notchRow(Knob.K6, R.string.safety_lv2_k6, listOf(R.string.safety_lv2_k6_a, R.string.safety_lv2_k6_b), desc = if (draft.value(Knob.K6) == "default") R.string.safety_na_default else null),
        if (draft.value(Knob.K6) == "allowlist") notifyAppsRow() else null,
        notchRow(Knob.K5, R.string.safety_lv2_k5, listOf(R.string.safety_lv2_k5_a, R.string.safety_lv2_k5_b, R.string.safety_lv2_k5_c), desc = if (draft.value(Knob.K5) == "wake") R.string.safety_lv2_k5_wake_d else null),
        notchRow(Knob.K19, R.string.safety_lv2_k19, listOf(R.string.safety_lv2_k19_a, R.string.safety_lv2_k19_b, R.string.safety_lv2_k19_c)),
    ))

    private fun groupApp() = group(R.string.safety_lv2_g_app, listOf(knobToggle(Knob.K33, R.string.safety_lv2_k33, R.string.safety_lv2_k33_d, onValue = "on", offValue = "off")))

    /** "알림을 보여 줄 앱 · N개"(22.2, 시안 40): 누르면 고르는 화면. N은 깔려 있고 막지 않은 고른 앱 수 — 돌아오면 다시 센다. 0개면 눈에 띄게. */
    private fun notifyAppsRow(): View {
        val n = try {
            val bl = PolicyRuntime.engine.blockList
            PolicyRuntime.notifications.picked().count { pkg -> !bl.isBlocked(pkg) && try { packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false } }
        } catch (_: Exception) { 0 }
        return kit.listRow(t.get(R.string.safety_na_row, n), s(if (n == 0) R.string.safety_na_none else R.string.safety_na_picked_only),
            t2Color = if (n == 0) kit.p.warn else kit.p.sub, t2Bold = n == 0) { startActivity(android.content.Intent(this, NotifyAppsActivity::class.java)) }
            .apply { if (n == 0) setBackgroundColor(kit.p.warnSoft) }
    }

    /** 토글 줄. [locked]·[dim]이면 누를 수 없다. */
    private fun toggleRow(title: String, sub: String?, on: Boolean, color: Int, locked: Boolean = false, dim: Boolean = false, changed: Boolean = false, subColor: Int = kit.p.sub, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(60f); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)) }
        val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tx.addView(titleLine(title, changed))
        if (sub != null) tx.addView(kit.tv(sub, 13f, 400, subColor), kit.lp(top = 3))
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(SwitchDot(this, kit, on, color, locked), kit.lp(w = -2, start = 12))
        if (changed) markChanged(row)
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name; info.isCheckable = true; info.isChecked = on
            }
        }
        row.isEnabled = !locked && !dim
        if (dim) row.alpha = DIM
        if (!locked && !dim) { row.isClickable = true; row.filterTouchesWhenObscured = true; row.setOnClickListener { onClick() } }
        return row
    }

    /** 돈이 나가는 마지막 단추(시안 32): 눈금 대신 세로 네 줄. 새 값은 골랐을 때 빨갛게 "위험"을 붙인다. */
    private fun finalTapRows(dim: Boolean): View {
        val p = kit.p
        val value = draft.value(Knob.K36)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(8f), kit.dp(12f), kit.dp(8f), kit.dp(8f)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(8f), 0, kit.dp(8f), kit.dp(6f)) }
        head.addView(titleLine(s(R.string.safety_lv2_k36), draft.changed(Knob.K36)))
        head.addView(kit.tv(s(R.string.safety_lv2_k36_d), 13f, 400, p.sub), kit.lp(top = 3))
        box.addView(head)
        for ((v, texts) in FINAL_TAPS) {
            val (name, desc) = texts
            val on = v == value
            val risky = v == "errandy_in_plan"
            val strong = if (risky) p.warn else p.acc
            val row = LinearLayout(this).apply {
                minimumHeight = kit.dp(56f); setPadding(kit.dp(8f), kit.dp(9f), kit.dp(8f), kit.dp(9f))
                if (on) background = kit.shape(if (risky) p.warnSoft else p.accSoft, 14f)
            }
            row.addView(View(this).apply {
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    kit.shape(0, 999f, if (on) strong else p.sub, 2f),
                    kit.shape(if (on) strong else 0, 999f),
                )).apply { setLayerInset(1, kit.dp(5f), kit.dp(5f), kit.dp(5f), kit.dp(5f)) }
            }, LinearLayout.LayoutParams(kit.dp(20f), kit.dp(20f)).apply { marginEnd = kit.dp(12f); topMargin = kit.dp(1f) })
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val title = kit.tv(s(name), 15.5f, if (on) 700 else 500, if (on) strong else p.ink)
            tx.addView(if (risky) FlowLayout(this, kit.dp(8f)).apply { addView(title); addView(riskBadge()) } else title)
            tx.addView(kit.tv(s(desc), 13f, 400, p.sub), kit.lp(top = 2))
            row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            kit.asRadio(row, on)
            row.isEnabled = !dim
            if (!dim) { row.isClickable = true; row.filterTouchesWhenObscured = true; row.setOnClickListener { draft.set(Knob.K36, v); render() } }
            box.addView(row)
        }
        if (dim) box.alpha = DIM
        if (draft.changed(Knob.K36)) markChanged(box)
        return box
    }

    private fun riskBadge(): TextView = kit.tv(s(R.string.safety_ui_chip_risk), 11f, 700, kit.p.onWarn).apply {
        background = kit.pill(kit.p.warn); setPadding(kit.dp(7f), kit.dp(2f), kit.dp(7f), kit.dp(2f))
    }

    /** 시작할 때 지문·계획을 바꿀 때 지문(시안 32): 꺼져 있으면 빨간 바탕·"위험". [nested]는 시작 지문 밑에 들여 왼쪽 띠를 둔다. */
    private fun fingerprintRow(k: Knob, title: Int, onText: Int, offText: Int, dim: Boolean, nested: Boolean = false): View {
        val p = kit.p
        val on = draft.value(k) == "on"
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(60f); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)) }
        val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val name = kit.tv(s(title), 15.5f, 500)
        tx.addView(if (on) name else FlowLayout(this, kit.dp(8f)).apply { addView(name); addView(riskBadge()) })
        tx.addView(kit.tv(s(if (on) onText else offText), 13f, if (on) 400 else 700, if (on) p.sub else p.warn), kit.lp(top = 3))
        if (nested) row.addView(View(this).apply { setBackgroundColor(if (on) p.line else p.warn) }, LinearLayout.LayoutParams(kit.dp(3f), -1).apply { marginEnd = kit.dp(12f) })
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(SwitchDot(this, kit, on, p.acc, false), kit.lp(w = -2, start = 12))
        if (!on) row.setBackgroundColor(p.warnSoft)
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name; info.isCheckable = true; info.isChecked = on
            }
        }
        row.isEnabled = !dim
        if (dim) row.alpha = DIM
        else { row.isClickable = true; row.filterTouchesWhenObscured = true; row.setOnClickListener { draft.set(k, if (on) "off" else "on"); render() } }
        return row
    }

    private fun knobToggle(k: Knob, title: Int, sub: Int?, onValue: String, offValue: String, dim: Boolean = false): View {
        val on = draft.value(k) == onValue
        return toggleRow(s(title), sub?.let { s(it) }, on, kit.p.acc, dim = dim, changed = draft.changed(k)) { draft.set(k, if (on) offValue else onValue); render() }
    }

    private fun titleLine(title: String, changed: Boolean): View {
        if (!changed) return kit.tv(title, 15.5f, 500)
        return FlowLayout(this, kit.dp(8f)).apply {
            addView(kit.tv(title, 15.5f, 500))
            addView(kit.tv(s(R.string.safety_lv2_changed), 11f, 700, kit.p.acc).apply { background = kit.pill(0, kit.p.acc); setPadding(kit.dp(7f), kit.dp(2f), kit.dp(7f), kit.dp(2f)) })
        }
    }

    /** 바꾼 줄: 왼쪽 호박색 띠 + 옅은 바탕(SA-FR-132). */
    private fun markChanged(row: View) {
        val band = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(kit.p.acc), android.graphics.drawable.ColorDrawable(kit.p.card), android.graphics.drawable.ColorDrawable(kit.p.accSoft)))
        band.setLayerInset(1, kit.dp(3f), 0, 0, 0); band.setLayerInset(2, kit.dp(3f), 0, 0, 0)
        val l = row.paddingLeft; val t = row.paddingTop; val r = row.paddingRight; val b = row.paddingBottom
        row.background = band; row.setPadding(l, t, r, b)
    }

    private fun notchRow(k: Knob, title: Int, names: List<Int>, desc: Int? = null, dim: Boolean = false): View {
        val value = draft.value(k); val changed = draft.changed(k)
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(4f)) }
        row.addView(titleLine(s(title), changed))
        if (desc != null) row.addView(kit.tv(s(desc), 13f, 400, kit.p.sub), kit.lp(top = 3))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; if (dim) alpha = DIM }
        val pick = if (dim) null else { i: Int -> draft.set(k, k.levels[i].first); render() }
        body.addView(NotchBar(this, kit, names.size, LevelDraft.position(k, value), null, onPick = pick), kit.lp(top = 4))
        val labels = NotchLabels(this, kit.dp(12f))
        names.forEachIndexed { i, res -> labels.addView(notchName(s(res), k.levels[i].first == value, onClick = pick?.let { { it(i) } }).apply { isEnabled = !dim }) }
        body.addView(labels)
        row.addView(body)
        if (changed) markChanged(row)
        return row
    }

    // ---------- 단계를 바꿔도 그대로인 것 ----------
    /** 단계로 바뀌는 것은 맨 위 돈 묶음뿐이다(시안 30, 6.2) — 그 바로 밑 구분선. */
    private fun fixedDivider() {
        content.addView(kit.hline(), kit.lp(h = kit.dp(4f), top = 24))
        content.addView(kit.tv(s(R.string.safety_lv2_fixed), 13.5f, 700), kit.lp(top = 14, start = 4))
    }

    private fun fixedGroups() {
        val p = kit.p

        val k7 = draft.value(Knob.K7)
        val protect = ArrayList<View>()
        protect += protectRow(Knob.K7, R.string.safety_lv2_k7, null, k7 != "off", if (k7 == "off") "on" else "off")
        if (k7 != "off") protect += LinearLayout(this).apply {
            setPadding(kit.dp(16f), kit.dp(8f), kit.dp(16f), kit.dp(10f))
            val all = k7 == "all6"
            addView(kit.pickChip(s(R.string.safety_lv2_k7_all6), all, 36) { draft.set(Knob.K7, if (all) "on" else "all6"); render() })
        }
        protect += protectRow(Knob.K8, R.string.safety_lv2_k8, R.string.safety_lv2_k8_d, draft.value(Knob.K8) == "on", if (draft.value(Knob.K8) == "on") "off" else "on")
        protect += protectRow(Knob.K34, R.string.safety_lv2_k34, null, draft.value(Knob.K34) == "on", if (draft.value(Knob.K34) == "on") "off" else "on")
        group(R.string.safety_lv2_g_protect, protect)

        val k21 = draft.value(Knob.K21) == "on"
        group(R.string.safety_lv2_g_handy, listOf(
            pickerRow(Knob.K23, R.string.safety_lv2_k23),
            toggleRow(s(R.string.safety_lv2_k21), null, k21, p.vio) { draft.set(Knob.K21, if (k21) "off" else "on"); render() },
        ))

        val kept = keptRows(draft.value(Knob.K37), draft.value(Knob.K38))
        val keep = kept.take(if (keepOpen) kept.size else 1).map { (title, why) -> toggleRow(s(title), s(why), on = true, color = p.vio, locked = true) {} }.toMutableList<View>()
        keep += kit.textButton(if (keepOpen) s(R.string.safety_lv2_less) else s(R.string.safety_lv2_more, kept.size - 1), p.vio).apply { setOnClickListener { keepOpen = !keepOpen; render() } }
        group(R.string.safety_lv2_g_keep, keep)

        // 앱: 세 목록 화면으로 가는 줄. 요약 수는 비서가 읽는 화면(K33 켬)에서 설치·허용 여부를 캐는 길이 될 수 있어 `own_masked`로 가린다(검수 M-3).
        val apps = kit.listCard()
        kit.fill(apps, listOf(
            kit.listRow(t.get(R.string.safety_bl_title), s(R.string.safety_lv2_apps_sub) + appsSummary(), lead = kit.rowIcon(R.drawable.safety_i_apps), t2Masked = true) { startActivity(Intent(this, BlockListActivity::class.java)) },
            kit.listRow(t.get(R.string.safety_il_title), intentSummary(), lead = kit.rowIcon(R.drawable.safety_i_link), t2Masked = true) { startActivity(Intent(this, IntentListActivity::class.java)) },
        ))
        content.addView(apps, kit.lp(top = 22))
    }

    /** 늘 켜 두는 보호: 끄면 경고색 글(검수 M-7 — 꺼진 보호에 켜짐 모양을 남기지 않는다). */
    private fun protectRow(k: Knob, title: Int, sub: Int?, on: Boolean, to: String): View = toggleRow(
        s(title), if (!on) s(R.string.safety_lv2_protect_off) else sub?.let { s(it) }, on, kit.p.vio, subColor = if (on) kit.p.sub else kit.p.warn,
    ) { draft.set(k, to); render() }

    /** 편의의 고르기 줄: 값 고르기 시트의 [저장]은 바로 저장한다([SettingsUi] 규칙 그대로). */
    private fun pickerRow(k: Knob, title: Int): View {
        val value = knobs.get(k)
        return kit.listRow(s(title), KnobPresentation.shortValue(t, k, value)) {
            closeDialog()
            dialog = KnobPickerSheet.show(this, k, knobs.get(k), live = { knobs.get(k) }) { to ->
                SettingsUi.knob(this, SettingChange.KnobSet(k, knobs.get(k), to)) { ok -> if (ok) { draft.savedNow(k, knobs.get(k)); render() } }
            }
        }
    }

    private fun appsSummary(): String = try {
        " · " + t.plural(R.plurals.safety_ps_apps_allowed, PolicyRuntime.engine.blockList.allowed().size) + if (hiddenApps > 0) " · " + t.plural(R.plurals.safety_ps_apps_hidden, hiddenApps) else ""
    } catch (_: Exception) { "" }

    /** 설치 앱 전체를 훑는 일은 배경 스레드에서(검수 M-4). */
    private fun loadHiddenCount() {
        Thread {
            val hidden = try {
                val bl = PolicyRuntime.engine.blockList
                InstalledApps.all(this).count { (pkg, _) -> bl.isFinancial(pkg) && bl.isBlocked(pkg) }
            } catch (_: Exception) { 0 }
            if (hidden > 0) runOnUiThread { if (!isFinishing && !isDestroyed) { hiddenApps = hidden; render() } }
        }.apply { name = "policy-hidden-count"; isDaemon = true }.start()
    }


    private fun intentSummary(): String = try { IntentRuntime.allowList().state().entries.count { it.enabled }.let { if (it > 0) t.plural(R.plurals.safety_ps_intent_on, it) else t.get(R.string.safety_ps_intent_fallback) } } catch (_: Exception) { t.get(R.string.safety_ps_intent_fallback) }

    companion object {
        /** Int(SafetyLevels.MIN..MAX). :ui가 이 값을 실어 열면 그 단계를 미리 골라 둔다. */
        const val EXTRA_PRESELECT_LEVEL = "io.github.yesman9692.errandy.extra.PRESELECT_LEVEL"
        /** Boolean. 처음 안내에서만: 화면을 그린 뒤 저장을 한 번 부른다. */
        const val EXTRA_CONFIRM_NOW = "io.github.yesman9692.errandy.extra.CONFIRM_NOW"
        private const val STATE_DRAFT = "level_draft"
        private const val STATE_KEEP = "level_keep_open"
        private const val DIM = 0.42f

        private val ONE_LINERS = mapOf(1 to R.string.safety_sa_lv_one_1, 2 to R.string.safety_sa_lv_one_2, 3 to R.string.safety_sa_lv_one_3)

        private val FINAL_TAPS = listOf(
            "off" to (R.string.safety_lv2_k36_off to R.string.safety_lv2_k36_d_off),
            "user" to (R.string.safety_lv2_k36_a to R.string.safety_lv2_k36_d_user),
            "errandy" to (R.string.safety_lv2_k36_b to R.string.safety_lv2_k36_d_errandy),
            "errandy_in_plan" to (R.string.safety_lv2_k36_c to R.string.safety_lv2_k36_d_in_plan),
        )

        /** 시작·바꿀 때 지문이 모두 꺼지면 "계획에 없던 …" 두 줄은 늘 지키는 것이 아니다(Claude가 계획을 바꿔 넣을 수 있다) — 글만 숨긴다. */
        internal fun keptRows(k37: String, k38: String): List<Pair<Int, Int>> = if (k37 == "off" && k38 == "off") KEEP.drop(2) else KEEP

        /** "늘 지키는 것"(SA-FR-136, 13.6): 끄는 설정이 없는 줄과 까닭. */
        internal val KEEP: List<Pair<Int, Int>> = listOf(
            R.string.safety_lv2_keep_3 to R.string.safety_lv2_keep_3d, R.string.safety_lv2_keep_4 to R.string.safety_lv2_keep_4d,
            R.string.safety_lv2_keep_5 to R.string.safety_lv2_keep_5d, R.string.safety_lv2_keep_6 to R.string.safety_lv2_keep_6d,
            R.string.safety_lv2_keep_7 to R.string.safety_lv2_keep_7d,
        )
    }
}

/** 사람이 화면에서 바꾸는 설정의 공통 흐름 — 비서 요청([io.github.yesman9692.errandy.safety.tools.SettingsRequestTool])과 같은 계획·같은 규칙(설계서 3.12). */
object SettingsUi {
    /**
     * 조이는 변경은 바로 적용한다. 느슨한 변경이 있으면 "전 → 후" 창(가장 큰 경고·따로 확인 칸 포함)을 보여 주고 생체인증을 지나야 적용한다.
     */
    fun confirmAndApply(a: Activity, requested: ChangePlan, done: (Boolean) -> Unit) {
        val engine = PolicyRuntime.engine
        val t = ResSafetyTexts(a)
        // 검수 H-2: 화면이 들고 온 "전" 값은 낡았을 수 있다(시트를 연 뒤 다른 곳에서 조여졌다면 넓히기가 조이기로 보인다). 저장 순간 살아 있는 값으로 계획을 다시 짜서
        // 넓히기 판정·지문·"전 → 후" 글이 모두 지금 값 기준이 되게 한다. 적용 직전에도 한 번 더 같은 방식으로 다시 짜서 보여 준 것과 다르면 적용하지 않는다.
        fun fresh(): ChangePlan = requested.rebased(PolicyRuntime.levels.current()) { engine.knobs.get(it) }
        val plan = fresh()
        if (plan.changes.isEmpty()) { Toast.makeText(a, t.get(R.string.safety_lv_already), Toast.LENGTH_SHORT).show(); done(true); return }
        val applier = PolicyRuntime.settingsApplier
        if (!plan.needsBiometric) { applier.apply(plan.changes); Toast.makeText(a, t.get(R.string.safety_bl_saved), Toast.LENGTH_SHORT).show(); done(true); return }
        // 느슨한 변경이 섞이면 생체 통과 뒤 한꺼번에(검수 C-1 — 비서 요청과 같은 규칙)
        val sheet = SettingsSheet.of(plan, null, null)
        SettingsSheetDialog.show(a, sheet, onCancel = { done(false) }) {
            // 검수 L-6·H-2: 창이 떠 있는 동안 다른 곳에서 설정이 바뀌었을 수 있다 — 지금 값으로 다시 짜서 보여 준 것과 같을 때만 적용
            val now = fresh()
            if (!now.sameAs(plan)) {
                Toast.makeText(a, t.get(R.string.safety_lv_changed), Toast.LENGTH_LONG).show(); done(false); return@show
            }
            io.github.yesman9692.errandy.safety.policy.LooseningAudit.batch { // 알림 하나로(손잡이별 기록은 그대로)
                applier.apply(now.changes)
                io.github.yesman9692.errandy.safety.policy.LooseningAudit.report(TextRef(R.string.safety_audit_human_change, io.github.yesman9692.errandy.safety.text.Joined(now.lines().take(5))), lead = true)
            }
            Toast.makeText(a, t.get(R.string.safety_lv_applied), Toast.LENGTH_SHORT).show(); done(true)
        }
    }

    /** 손잡이 하나 바꾸기(보기만 스위치·편의 시트). */
    fun knob(a: Activity, change: SettingChange.KnobSet, done: (Boolean) -> Unit) = confirmAndApply(a, ChangePlan(listOf(change)), done)
}
