package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.AllowScope
import io.github.yesman9692.errandy.safety.policy.AppRef
import io.github.yesman9692.errandy.safety.policy.TempGrant
import io.github.yesman9692.errandy.safety.policy.BlockListStore
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.HelperScreens
import io.github.yesman9692.errandy.safety.policy.InitialAllowList
import io.github.yesman9692.errandy.safety.policy.InstalledApps
import io.github.yesman9692.errandy.safety.policy.LooseningAudit
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.SuspiciousAppScanner
import io.github.yesman9692.errandy.safety.policy.SystemComponents

/**
 * Claude가 다룰 앱 고르기 = 앱 허용 목록 화면(설계서 3.7, 기획서 14절, 시안 35·36). 계약 `SafetyScreen.APP_ACCESS`.
 * - 설치 앱 전체를 보여 준다(시스템 구성 요소 제외). 체크 = 지금 실제로 다룰 수 있는 앱. 처음 체크는 [InitialAllowList](맡길 정도와 상관없다).
 * - 앱 서랍에 없는 것은 "시스템 항목"으로 접고, 실행할 코드가 없는 꾸러미는 보이지 않는다(spec-first-use 6절).
 * - 금융·결제·인증 기본 목록 앱과 이름으로 금융 의심이 걸린 앱은 아래 묶음에 모은다. 전체 선택에 들어가지 않는다.
 * - **[저장] 전에는 아무것도 바뀌지 않고 지문도 묻지 않는다.** 저장 한 번 = 지문 한 번 = 쓰기 한 번([BlockListStore.applySelection]). 첫 저장 전에는 모든 화면 도구가 blocklist_unconfirmed.
 * 이 화면은 own_screen 표식을 달지 않는다 = 비서에게 통째로 보호(읽기·누르기·사진 모두 거부, D19). 줄의 own_masked 표식은 이중 방어.
 */
class BlockListActivity : Activity() {
    private val t: SafetyTexts get() = ResSafetyTexts(this)
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) AppIcons.trim() } // 검수 L-9

    /** 줄 하나: [view]는 줄 전체(걸러 숨기는 단위). [permanent]는 임시 허용을 저장 때 계속으로 바꾸겠다는 표시. */
    private class Row(val ref: AppRef, val base: Boolean, val wasAllowed: Boolean, val box: CheckBox, val view: View, val temp: TempGrant?, var permanent: Boolean, val system: Boolean) {
        val finGroup get() = ref.financial || ref.suspicious
        val helper = HelperScreens.isHelper(ref.pkg)
        var visible = true
    }
    private val rows = ArrayList<Row>()
    private enum class Filter { ALL, ALLOWED, FIN }
    /** 화면을 돌리거나 접어도 남기는 값. 앱 이름을 디스크에 적지 않고 메모리로만 넘긴다. */
    private class Kept(val checked: Map<String, Boolean>, val permanent: Set<String>, val query: String, val filter: String, val helpers: Boolean?, val notice: Boolean)
    private var kept: Kept? = null
    /** 전체 선택이 여러 줄을 바꾸는 동안에는 수를 줄마다 세지 않고 끝에 한 번 센다. */
    private var bulk = false
    private var loaded = false
    /** 앱 고르기를 한 번이라도 저장했는지. 저장 전에는 "새로 넣음"을 붙이지 않는다. */
    private var savedOnce = false
    private var filter = Filter.ALL
    private var query = ""
    private var sheet: android.app.Dialog? = null
    private lateinit var kit: Kit
    private lateinit var appsHeader: View
    private lateinit var appsCard: LinearLayout
    private lateinit var headRow: LinearLayout
    private lateinit var headCount: TextView
    private lateinit var headNote: TextView
    private lateinit var headAction: TextView
    private lateinit var headLine: View
    private lateinit var finHeader: View
    private lateinit var finCard: LinearLayout
    private lateinit var saveBtn: Button
    private lateinit var chips: Map<Filter, TextView>
    private lateinit var sysCard: LinearLayout
    private lateinit var sysHead: LinearLayout
    private var sysOpen = false
    /** 보조 화면 카드: 윗줄은 묶음을 켜고 끄고, 아랫줄은 이 폰에 있는 항목의 이름을 펼친다. */
    private lateinit var helperCard: LinearLayout
    private lateinit var helperBox: CheckBox
    private lateinit var helperHead: LinearLayout
    private lateinit var helperCount: LinearLayout
    private lateinit var helperNames: LinearLayout
    private var helperLabels: List<String> = emptyList()
    private var helperOpen = false
    /** 저장돼 있는 값(처음 정하기 전에는 꺼짐). */
    private var helperBase = false
    /** 새로 켜졌다는 안내를 이 화면에서 보이고 있다. */
    private var helperNotice = false
    /** 목록에 보이지 않는 코드 없는 꾸러미 — 저장 때 "이미 본 앱"에는 적는다. */
    private var hidden: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        PolicyRuntime.init(this)
        kit = Kit(this)
        kept = lastNonConfigurationInstance as? Kept
        kept?.let { query = it.query; filter = Filter.valueOf(it.filter) }
        val p = kit.p
        val bl = PolicyRuntime.engine.blockList
        val page = kit.page()
        page.addView(kit.header(t.get(if (bl.isReady) R.string.safety_bl_title else R.string.safety_bl_title_pick),
            t.get(R.string.safety_bl_intro)) { finish() })
        // 찾기 칸 + 거르기 칩
        val search = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = kit.shape(p.card, 99f, p.line); setPadding(kit.dp(16f), 0, kit.dp(16f), 0) }
        search.addView(kit.icon(R.drawable.safety_i_search, 20, p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(20f), kit.dp(20f)).apply { marginEnd = kit.dp(10f) } })
        val input = EditText(this).apply {
            hint = t.get(R.string.safety_bl_search_hint); setHintTextColor(p.sub); setTextColor(p.ink); textSize = 15f; background = null; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH; inputType = android.text.InputType.TYPE_CLASS_TEXT; filterTouchesWhenObscured = true
            id = R.id.own_masked // 찾는 글자도 비서에게 가린다(이중 방어)
            isSaveEnabled = false
            setText(query)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { query = s?.toString()?.trim().orEmpty(); applyFilter() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        search.addView(input, LinearLayout.LayoutParams(0, kit.dp(48f), 1f))
        // 처음 정할 때만: 무엇을 골라 뒀는지 한 줄(6.1). 글은 다 읽은 뒤에 채운다
        val first = kit.tv("", 14f, 500).apply { background = kit.shape(p.vioSoft, 16f); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)); visibility = View.GONE }
        page.addView(first, kit.lp(top = 14))
        // Errandy 줄: 지금 되는 일을 보여 줄 뿐 누를 것이 없다
        val own = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(p.card, 20f, p.line); setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)) }
        own.addView(kit.tv("Errandy · " + t.get(R.string.safety_bl_own_state), 15.5f, 600))
        own.addView(kit.tv(t.get(R.string.safety_bl_own_note), 13f, 400, p.sub), kit.lp(top = 4))
        page.addView(own, kit.lp(top = 10))
        page.addView(search, kit.lp(h = kit.dp(48f), top = 14))
        val flow = FlowLayout(this, kit.dp(6f))
        chips = Filter.values().associateWith { f -> kit.pickChip("", f == filter, 32) { filter = f; applyFilter() }.also { flow.addView(it) } }
        page.addView(flow, kit.lp(top = 10))
        appsHeader = kit.groupHeader(t.get(R.string.safety_bl_group_apps)); appsCard = kit.listCard()
        // 전체 선택 줄: 위 묶음의 첫 줄
        // 왼쪽은 지금 수, 오른쪽 글은 누르면 할 일(10.2). 줄 전체가 단추다
        headCount = kit.tv("", 15.5f, 600); headNote = kit.tv(t.get(R.string.safety_bl_count_note), 13f, 400, p.sub)
        headAction = kit.tv("", 14f, 700, p.vio)
        headRow = LinearLayout(this).apply {
            setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)); minimumHeight = kit.dp(48f); setBackgroundColor(p.vioSoft)
            isBaselineAligned = false; isClickable = true; isFocusable = true; isScreenReaderFocusable = true; filterTouchesWhenObscured = true
            val words = LinearLayout(this@BlockListActivity).apply { orientation = LinearLayout.VERTICAL }
            words.addView(headCount); words.addView(headNote, kit.lp(top = 2))
            addView(words); addView(headAction)
            setOnClickListener { toggleAll() }
        }
        headLine = divider()
        appsCard.addView(headRow); appsCard.addView(headLine)
        finHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val top = FlowLayout(this@BlockListActivity, kit.dp(6f))
            top.addView(kit.groupHeader(t.get(R.string.safety_bl_group_fin))); top.addView(kit.chip(t.get(R.string.safety_bl_chip_risk), Kit.Chip.WARN, null, 22, 11f))
            addView(top)
            addView(kit.tv(t.get(R.string.safety_bl_group_fin_note), 13f, 400, p.sub).apply { setPadding(kit.dp(4f), 0, kit.dp(4f), 0) }, kit.lp(top = 4))
        }
        finCard = kit.listCard()
        page.addView(appsHeader, kit.lp(top = 18, bottom = 8)); page.addView(appsCard)
        sysCard = kit.listCard()
        sysHead = kit.listRow("", "", chevron = false) { sysOpen = !sysOpen; applyFilter() }
        sysCard.addView(sysHead)
        helperBase = bl.helpersOn
        helperCard = kit.listCard()
        helperBox = kit.checkBox(null).apply { isChecked = kept?.helpers ?: (helperBase || !bl.isReady); isSaveEnabled = false; contentDescription = t.get(R.string.safety_bl_helper) }
        helperHead = kit.listRow(t.get(R.string.safety_bl_helper), t.get(R.string.safety_bl_helper_note), trailing = helperBox) { helperBox.toggle() }
        helperBox.setOnCheckedChangeListener { _, _ -> refreshHelperNote(); applyFilter() } // 켜져 있는 동안 이 항목들은 시스템 항목에서 빠진다
        helperCount = kit.listRow("", null, trailing = kit.tv("›", 20f, 400, p.sub).apply { rotation = 90f }) { helperOpen = !helperOpen; applyFilter() }
        helperNames = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        helperCard.addView(helperHead); helperCard.addView(divider()); helperCard.addView(helperCount); helperCard.addView(helperNames)
        page.addView(helperCard, kit.lp(top = 12))
        page.addView(sysCard, kit.lp(top = 12))
        page.addView(finHeader, kit.lp(top = 18, bottom = 8)); page.addView(finCard)
        // 아래 고정: 안내 한 줄 + 저장(무엇이 바뀌는지 미리 알린다)
        val footer = kit.footerBox()
        footer.addView(kit.tv(t.get(R.string.safety_bl_footer_note), 13f, 400, p.sub).apply { gravity = Gravity.CENTER }, kit.lp(bottom = 10))
        saveBtn = kit.primary(t.get(R.string.safety_common_save)).apply { setOnClickListener { onSave() } }
        footer.addView(saveBtn, kit.lp())
        setContentView(kit.screen(page, footer, withIme = true))

        // 설치 앱을 읽고 거르고 의심 앱을 가려내는 일은 배경 스레드에서(앱이 수백 개여도 화면이 멈추지 않게 — 검수 M-4). 다 읽기 전엔 저장을 막는다(빈 목록을 저장하지 않게).
        kit.setEnabledLook(saveBtn, false)
        headRow.visibility = View.GONE; headLine.visibility = View.GONE; sysCard.visibility = View.GONE; helperCard.visibility = View.GONE
        Thread {
            val installed = try { InstalledApps.all(this) } catch (_: Exception) { emptyList() }
            val ready = bl.isReady
            HelperScreens.refresh(this)
            val drawer = InstalledApps.launchable(this)
            val codeless = InstalledApps.codeless(this).mapNotNull { PackageNames.normalize(it) }.toSet()
            val launch = drawer.mapNotNull { PackageNames.normalize(it) }.toSet()
            val preset = if (ready) emptySet() else InitialAllowList.preset(installed.filter { PackageNames.normalize(it.first) !in codeless }, launch)
            val temps = if (ready) bl.temp.valid() else emptyMap() // 임시 허용 중인 앱(alpha.5 16번): 켜진 채로 보이고, "이번 작업 동안 허용" 같은 표시와 "계속 허용하기"가 붙는다
            val sorted = installed.mapNotNull { (pk, l) -> PackageNames.normalize(pk)?.let { it to l } }
                .filter { !SystemComponents.isSystem(it.first) }.distinctBy { it.first }.sortedBy { it.second }
            val (noCode, shownApps) = sorted.partition { it.first in codeless }
            val refs = shownApps.map { (pk, label) -> AppRef(pk, label, bl.isFinancial(pk), SuspiciousAppScanner.evaluate(pk, label).suspicious) }
            // 체크는 저장된 목록이 아니라 **지금 실제로 다룰 수 있나**로 그린다. 첫 설정에서 금융·의심 앱은 모두 꺼진 채 시작한다
            val usable = refs.filter { if (ready) (if (HelperScreens.isHelper(it.pkg)) bl.isPicked(it.pkg) else !bl.isBlocked(it.pkg)) else it.pkg in preset && !it.financial && !it.suspicious }.map { it.pkg }.toSet()
            // 고른 앱을 위로. 화면을 열 때만 정렬한다
            val ordered = refs.sortedBy { if (it.pkg in usable) 0 else 1 }
            // 서랍 목록을 못 읽었으면 접지 않는다
            val system = if (launch.isEmpty()) emptySet() else refs.filter { !it.financial && !it.suspicious && it.pkg !in launch }.map { it.pkg }.toSet()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                hidden = noCode.map { it.first }
                savedOnce = ready
                if (!ready) { first.text = t.get(if (preset.isEmpty()) R.string.safety_bl_first_none else R.string.safety_bl_first); first.visibility = View.VISIBLE }
                else if (bl.helperNoticeDue || kept?.notice == true) { first.text = t.get(R.string.safety_bl_helper_new); first.visibility = View.VISIBLE; helperNotice = true; bl.helperNoticeShown() }
                fillHelpers(refs.filter { HelperScreens.isHelper(it.pkg) })
                // 줄 뷰 수백 개를 한 번에 만들면 한 번 멈칫한다 — 나눠 그린다(검수 M-4). 다 그리기 전엔 저장을 막은 채로 둔다(일부만 저장하지 않게)
                inChunks(ordered, alive = { !isFinishing && !isDestroyed },
                    step = { ref ->
                        val tg = temps[ref.pkg]
                        addRow(ref, base = ref.pkg in usable, checked = kept?.checked?.get(ref.pkg) ?: (ref.pkg in usable), wasAllowed = ready && ref.pkg in usable, temp = tg,
                            permanent = tg != null && kept?.permanent?.contains(ref.pkg) == true, system = ref.pkg in system)
                    },
                    afterChunk = { applyFilter() },
                    onDone = { loaded = true; kit.setEnabledLook(saveBtn, true); applyFilter() })
            }
        }.apply { name = "block-list-load"; isDaemon = true }.start()
    }

    override fun onRetainNonConfigurationInstance(): Any? =
        if (!loaded) kept else Kept(AppPick.userChanges(rows.map { AppPick.Shown(it.ref.pkg, it.base, it.box.isChecked) }), rows.filter { it.permanent }.map { it.ref.pkg }.toSet(), query, filter.name,
            helperBox.isChecked.takeIf { it != (helperBase || !savedOnce) }, helperNotice)

    override fun onDestroy() { try { sheet?.dismiss() } catch (_: Exception) {}; sheet = null; super.onDestroy() }

    private fun divider() = View(this).apply { setBackgroundColor(kit.p.line); layoutParams = LinearLayout.LayoutParams(-1, kit.dp(1f).coerceAtLeast(1)) }

    /** 줄 안의 글·칸 뷰마다 own_masked 표식을 단다(앱 이름이 든 줄 — 이중 방어, 이 화면은 통째로 보호 화면이기도 하다). */
    private fun maskAll(v: View) {
        if (v is TextView || v is CheckBox || v is Button) v.id = R.id.own_masked
        if (v is android.view.ViewGroup) { v.id = R.id.own_masked; for (i in 0 until v.childCount) maskAll(v.getChildAt(i)) }
    }

    private fun addRow(ref: AppRef, base: Boolean, checked: Boolean, wasAllowed: Boolean, temp: TempGrant?, permanent: Boolean, system: Boolean) {
        val box = kit.checkBox(null).apply { isChecked = checked; isSaveEnabled = false }
        val title = if (system && ref.label == ref.pkg) t.get(R.string.safety_bl_sys_item) else ref.label
        val row = kit.listRow(title, null, lead = kit.appTile(ref.pkg, ref.label, 38, 11f), chevron = false, trailing = box) { box.toggle() }
        val r = Row(ref, base, wasAllowed, box, row, temp, permanent, system)
        rows.add(r)
        refreshNote(r)
        box.setOnCheckedChangeListener { _, on -> if (!on) r.permanent = false; refreshNote(r); if (!bulk) refreshCounts() } // 체크를 끄면 빼기가 이긴다
        maskAll(row)
        val card = if (r.finGroup) finCard else if (system) sysCard else appsCard
        if (card === sysCard || card.childCount > (if (card === appsCard) 2 else 0)) card.addView(divider().also { row.tag = it })
        card.addView(row)
    }

    /** 켜져 있는 묶음에 든 항목은 앱 줄로 따로 보이지도 세지도 않는다. */
    private fun covered(r: Row) = r.helper && helperBox.isChecked

    private fun fillHelpers(refs: List<AppRef>) {
        helperLabels = refs.map { it.label }
        ((helperCount.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text = t.get(R.string.safety_bl_helper_n, refs.size)
        helperNames.removeAllViews()
        for (ref in refs) {
            val bare = ref.label == ref.pkg
            helperNames.addView(divider())
            helperNames.addView(kit.listRow(if (bare) t.get(R.string.safety_bl_sys_item) else ref.label, if (bare) ref.pkg else null, lead = kit.appTile(ref.pkg, ref.label, 38, 11f), chevron = false).also { maskAll(it) })
        }
        refreshHelperNote()
    }

    /** 꺼 둔 묶음을 다시 켜면 이름 아래에 "새로 넣음"을 붙인다. */
    private fun refreshHelperNote() {
        val tx = helperHead.getChildAt(0) as LinearLayout
        while (tx.childCount > 2) tx.removeViewAt(1)
        if (savedOnce && helperBox.isChecked && !helperBase)
            tx.addView(kit.tv(t.get(R.string.safety_bl_status_new), 13f, 600, kit.p.acc), 1, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(2f) })
    }

    /** 줄 둘째 줄부터: 무엇이 바뀌는지·왜 금융 묶음인지. 없으면 첫 줄만. */
    private fun refreshNote(r: Row) {
        val tx = (r.view as LinearLayout).getChildAt(1) as LinearLayout
        while (tx.childCount > 1) tx.removeViewAt(1)
        val on = r.box.isChecked
        fun note(text: String, color: Int, eyeOff: Boolean = false) {
            val v = kit.tv(text, 13f, if (eyeOff) 500 else 600, color).also { it.id = R.id.own_masked }
            if (eyeOff) { v.setCompoundDrawablesRelative(kit.drawable(R.drawable.safety_i_eyeoff, 14, color), null, null, null); v.compoundDrawablePadding = kit.dp(4f) }
            tx.addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(2f) })
        }
        fun action(text: String, click: () -> Unit) =
            tx.addView(kit.textButton(text, kit.p.acc).apply { id = R.id.own_masked; setOnClickListener { click() } }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(4f) })
        fun keep(yes: Boolean) { r.permanent = yes; refreshNote(r); refreshCounts() }
        if (r.system && r.ref.label == r.ref.pkg) tx.addView(kit.tv(r.ref.pkg, 12.5f, 400, kit.p.sub).apply { id = R.id.own_masked })
        if (InitialAllowList.BROWSERS.any { PackageNames.matchesPrefix(r.ref.pkg, it) }) note(t.get(R.string.safety_bl_web_note), kit.p.sub)
        when {
            r.temp != null && on && r.permanent -> { note(t.get(R.string.safety_bl_status_will_permanent), kit.p.warn); action(t.get(R.string.safety_bl_undo)) { keep(false) } }
            r.temp != null && on -> { note(tempNote(r.temp), kit.p.acc); action(t.get(R.string.safety_blocklist_make_permanent)) { keep(true) } }
            r.finGroup && !on -> note(t.get(if (r.ref.financial) R.string.safety_bl_hidden_label else R.string.safety_bl_status_susp), kit.p.sub, eyeOff = true)
            r.finGroup && !r.wasAllowed -> note(t.get(R.string.safety_bl_status_will), kit.p.warn)
            r.finGroup -> note(t.get(if (r.ref.financial) R.string.safety_bl_status_fin else R.string.safety_bl_status_susp_open), kit.p.warn)
            savedOnce && on && !r.wasAllowed -> note(t.get(R.string.safety_bl_status_new), kit.p.acc)
        }
    }

    /** 임시 허용 줄 글: 이번 작업 동안 허용 / HH:MM까지 허용(오늘만 - 폰 시간). */
    private fun tempNote(g: TempGrant): String = when (g.scope) {
        AllowScope.TASK -> t.get(R.string.safety_blocklist_temp_task)
        else -> t.get(R.string.safety_blocklist_temp_today, java.time.LocalTime.ofInstant(java.time.Instant.ofEpochMilli(g.untilWall ?: 0L), java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)))
    }

    /** 허용 기간 칩 세 개(alpha.5 16번). [onPick]이 고른 값을 받는다. 처음 선택은 [initial]. */
    private fun scopeChips(initial: AllowScope, onPick: (AllowScope) -> Unit): View {
        var cur = initial
        val flow = FlowLayout(this, kit.dp(6f))
        val chips = ArrayList<Pair<AllowScope, TextView>>()
        fun refresh() { chips.forEach { (s, v) -> kit.setPick(v, s == cur) } }
        for ((s, res) in listOf(AllowScope.TASK to R.string.safety_settings_allow_for_task, AllowScope.TODAY to R.string.safety_settings_allow_for_today, AllowScope.ALWAYS to R.string.safety_settings_allow_for_always)) {
            val v = kit.pickChip(t.get(res), s == cur, 32) { cur = s; onPick(s); refresh() }
            chips += s to v; flow.addView(v)
        }
        return flow
    }

    /** 개발자 옵션·USB 디버깅 켜짐이면 경고 줄 하나(alpha.5 15번). 아니면 null. */
    private fun devOptionsWarning(): View? {
        val on = io.github.yesman9692.errandy.safety.policy.DevStatus.isOn { key -> android.provider.Settings.Global.getInt(contentResolver, key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } }
        return if (on == true) kit.tv(t.get(R.string.safety_settings_warn_devopts), 13.5f, 600, kit.p.warn) else null
    }

    private fun items() = rows.map { AppPick.Item(it.ref.pkg, it.finGroup, it.box.isChecked, it.visible, it.system) }

    private fun toggleAll() {
        if (!loaded) return
        val to = AppPick.toggle(items())
        bulk = true
        try { rows.forEach { r -> to[r.ref.pkg]?.let { r.box.isChecked = it } } } finally { bulk = false }
        refreshCounts()
    }

    /** [helpers]는 보조 화면 묶음의 변화(true 켬, false 끔, null 그대로). */
    private class Changes(val adds: List<AppRef>, val permanent: List<AppRef>, val removes: List<String>, val helpers: Boolean?) {
        val risky get() = adds.filter { it.financial || it.suspicious }
        val riskyPermanent get() = permanent.filter { it.financial || it.suspicious }
        fun save() = AppPick.save(adds.size - risky.size, risky.size, permanent.size - riskyPermanent.size, riskyPermanent.size, removes.size, helpers)
    }

    private fun changes() = Changes(
        adds = rows.filter { it.box.isChecked && !it.wasAllowed && !covered(it) }.map { it.ref },
        permanent = rows.filter { it.box.isChecked && it.wasAllowed && it.permanent && !covered(it) }.map { it.ref },
        removes = rows.filter { !it.box.isChecked && it.wasAllowed && !covered(it) }.map { it.ref.pkg },
        helpers = helperBox.isChecked.takeIf { it != helperBase },
    )

    private fun refreshCounts() {
        chips[Filter.ALL]?.text = t.get(R.string.safety_bl_chip_all, rows.count { !it.system && !covered(it) })
        chips[Filter.ALLOWED]?.text = t.get(R.string.safety_bl_chip_allowed, rows.count { it.box.isChecked && !covered(it) })
        chips[Filter.FIN]?.text = t.get(R.string.safety_bl_chip_fin, rows.count { it.finGroup && !covered(it) })
        refreshHead()
        refreshSystemHead()
        if (loaded) refreshSave()
    }

    private fun refreshSystemHead() {
        val sys = rows.filter { it.system && !covered(it) }
        val picked = sys.count { it.box.isChecked }
        val tx = sysHead.getChildAt(0) as LinearLayout
        (tx.getChildAt(0) as TextView).text = t.get(R.string.safety_bl_sys_head, sys.size)
        (tx.getChildAt(1) as TextView).text = if (picked == 0) t.get(R.string.safety_bl_sys_none) else t.get(R.string.safety_bl_sys_picked, picked)
    }

    /** 저장 단추의 글: 처음이면 "이 n개로 정하기", 그 뒤에는 더하고 빼는 수. */
    private fun refreshSave() {
        val c = changes()
        val s = c.save()
        val ready = PolicyRuntime.engine.blockList.isReady
        val sysAdds = rows.count { it.system && it.box.isChecked && !it.wasAllowed && !covered(it) }
        val apps = c.adds.size - sysAdds
        saveBtn.text = if (!ready) when (AppPick.first(apps, sysAdds, helperBox.isChecked)) {
            AppPick.First.APPS -> t.get(R.string.safety_bl_set_n, apps)
            AppPick.First.MIXED -> t.get(R.string.safety_bl_set_mixed, apps, sysAdds)
            AppPick.First.SYSTEM -> t.get(R.string.safety_bl_set_sys, sysAdds)
            AppPick.First.HELPERS -> t.get(R.string.safety_bl_set_helper)
            AppPick.First.ZERO -> t.get(R.string.safety_bl_set_zero)
        } else when (s.kind) {
            AppPick.Kind.NONE -> t.get(R.string.safety_bl_save_none)
            AppPick.Kind.REMOVE_ONLY -> t.get(if (c.helpers == null) R.string.safety_bl_save_removed else R.string.safety_bl_save_changed, s.count)
            AppPick.Kind.FINGERPRINT -> when {
                s.addOnly -> t.get(R.string.safety_bl_save_add, s.count)
                c.permanent.isEmpty() && c.helpers == null -> t.get(R.string.safety_bl_save_both, c.adds.size, c.removes.size)
                else -> t.get(R.string.safety_bl_save_fp_changed, s.count)
            }
            AppPick.Kind.SHEET -> t.get(R.string.safety_bl_save_changed, s.count)
        }
        kit.setEnabledLook(saveBtn, !(ready && s.kind == AppPick.Kind.NONE))
        saveBtn.setCompoundDrawablesRelative(if (s.kind == AppPick.Kind.FINGERPRINT) kit.drawable(R.drawable.safety_i_finger, 20, kit.p.accInk) else null, null, null, null)
        saveBtn.compoundDrawablePadding = kit.dp(8f)
    }

    private fun refreshHead() {
        val h = AppPick.head(items())
        headRow.visibility = if (h.show) View.VISIBLE else View.GONE; headLine.visibility = headRow.visibility
        if (!h.show) return
        val filtered = query.isNotEmpty() || filter == Filter.ALLOWED
        headAction.text = t.get(
            if (filtered) (if (h.all) R.string.safety_bl_deselect_shown else R.string.safety_bl_select_shown)
            else (if (h.all) R.string.safety_bl_deselect_all else R.string.safety_bl_select_all))
        headCount.text = t.get(if (filtered) R.string.safety_bl_count_shown else R.string.safety_bl_count_picked, h.total, h.picked)
        headNote.visibility = if (filtered) View.GONE else View.VISIBLE
        // 글이 길거나 글씨가 크면 단추가 아래 줄로 내려간다
        val stacked = filtered || resources.configuration.fontScale >= 1.5f
        headRow.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        headRow.gravity = if (stacked) Gravity.NO_GRAVITY else Gravity.CENTER_VERTICAL
        headRow.getChildAt(0).layoutParams = if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f)
        headAction.layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
            if (stacked) { gravity = Gravity.END; topMargin = kit.dp(8f) } else marginStart = kit.dp(12f)
        }
    }

    /** 찾기·거르기가 바뀔 때만 보이는 줄을 다시 정한다("허용"에서 끈 줄이 바로 사라지지 않게). */
    private fun applyFilter() {
        chips.forEach { (f, v) -> kit.setPick(v, f == filter) }
        var shownApps = 0; var shownFin = 0; var shownSys = 0
        val looking = query.isNotEmpty() || filter == Filter.ALLOWED // 찾거나 "허용"만 볼 때는 접힌 것도 보인다
        for (r in rows) {
            r.visible = (query.isEmpty() || r.ref.label.contains(query, ignoreCase = true)) && when (filter) {
                Filter.ALL -> true; Filter.ALLOWED -> r.box.isChecked; Filter.FIN -> r.finGroup
            }
            if (covered(r)) r.visible = false
            if (r.visible && r.system) shownSys++
            if (r.system) r.visible = r.visible && (sysOpen || looking)
            r.view.visibility = if (r.visible) View.VISIBLE else View.GONE
            (r.view.tag as? View)?.takeIf { r.system }?.visibility = r.view.visibility
            if (r.visible && !r.system) { if (r.finGroup) shownFin++ else shownApps++ }
        }
        appsHeader.visibility = if (shownApps > 0) View.VISIBLE else View.GONE; appsCard.visibility = appsHeader.visibility
        finHeader.visibility = if (shownFin > 0) View.VISIBLE else View.GONE; finCard.visibility = finHeader.visibility
        sysCard.visibility = if (shownSys > 0) View.VISIBLE else View.GONE
        val named = query.isEmpty() || (helperLabels + t.get(R.string.safety_bl_helper)).any { it.contains(query, ignoreCase = true) }
        helperCard.visibility = if (named && filter != Filter.FIN && (filter != Filter.ALLOWED || helperBox.isChecked)) View.VISIBLE else View.GONE
        helperNames.visibility = if (helperOpen) View.VISIBLE else View.GONE
        refreshCounts()
    }

    private fun names(refs: List<AppRef>): String {
        val all = AppPick.named(refs.map { it.pkg to it.label }, t.get(R.string.safety_bl_sys_item)) { t.get(R.string.safety_bl_sys_head, it) }
        return all.take(5).joinToString(", ") + if (all.size > 5) " " + t.get(R.string.safety_bl_more_apps, all.size - 5) else ""
    }

    private fun toast(res: Int) = Toast.makeText(this, t.get(res), Toast.LENGTH_SHORT).show()

    private fun onSave() {
        if (!loaded) return
        val bl = PolicyRuntime.engine.blockList
        val c = changes()
        val shown = rows.map { it.ref.pkg } + hidden
        fun apply(scope: AllowScope, proof: io.github.yesman9692.errandy.safety.policy.BiometricProof?) {
            val sel = BlockListStore.AppSelection(add = c.adds, scope = scope, makePermanent = c.permanent.map { it.pkg }, remove = c.removes, shown = shown, helpers = helperBox.isChecked)
            LooseningAudit.batch {
                when (bl.applySelection(sel, proof)) {
                    ChangeResult.Ok -> {
                        val opened = c.adds + c.permanent
                        opened.filter { it.financial }.forEach { LooseningAudit.report(TextRef(R.string.safety_audit_fin_allow, it.label)) }
                        opened.filter { !it.financial }.takeIf { it.isNotEmpty() }?.let { LooseningAudit.report(TextRef(R.string.safety_settings_allow_app, names(it))) }
                        if (c.helpers == true) LooseningAudit.report(TextRef(R.string.safety_settings_allow_app, t.get(R.string.safety_bl_helper)))
                        io.github.yesman9692.errandy.safety.policy.PolicyNotifier.cancel(this, PolicyRuntime.FIRST_SCAN_NOTIF_ID) // "앱을 골라 주세요"는 이제 지난 알림
                        toast(R.string.safety_bl_saved); finish()
                    }
                    ChangeResult.NeedBiometric -> toast(R.string.safety_common_auth_needed)
                    // 쓰기 실패: 성공했다고 하지 않고 목록을 저장값대로 다시 읽는다
                    else -> { toast(R.string.safety_bl_save_failed); loaded = false; kept = null; recreate() }
                }
            }
        }
        fun verify(scope: AllowScope) = BiometricGate.verify(this, t.get(R.string.safety_bl_bio_save), t.get(R.string.safety_settings_allow_app, listOfNotNull(names(c.adds + c.permanent).takeIf { it.isNotEmpty() }, t.get(R.string.safety_bl_helper).takeIf { c.helpers == true }).joinToString(", "))) { proof ->
            if (proof == null) toast(R.string.safety_common_auth_needed) else apply(scope, proof) // 취소·실패: 고른 것도 저장값도 그대로
        }
        when (c.save().kind) {
            AppPick.Kind.NONE -> if (bl.isReady) finish() else apply(AllowScope.ALWAYS, null)
            AppPick.Kind.REMOVE_ONLY -> apply(AllowScope.ALWAYS, null)
            AppPick.Kind.FINGERPRINT -> verify(AllowScope.ALWAYS)
            AppPick.Kind.SHEET -> confirmSave(c) { verify(it) }
        }
    }

    /** 저장 창(시안 36): 바뀌는 수, 금융 앱 이름과 위험, 그 밖의 앱, 기간, 개발자 옵션 경고, 확인 칸 하나. [취소]는 아무것도 바꾸지 않는다. */
    private fun confirmSave(c: Changes, onOk: (AllowScope) -> Unit) {
        val frame = SheetFrame(kit, high = true)
        val b = frame.body
        val top = FlowLayout(this, kit.dp(6f))
        top.addView(kit.chip(t.get(R.string.safety_bl_chip_risk), Kit.Chip.WARN, R.drawable.safety_i_alert))
        top.addView(kit.chip(t.get(R.string.safety_bl_sheet_once), Kit.Chip.WSOFT, R.drawable.safety_i_finger))
        b.addView(top, kit.lp(top = 6))
        val title = when {
            c.adds.isNotEmpty() && c.permanent.isNotEmpty() -> t.plural(R.plurals.safety_bl_sheet_title_both, c.adds.size, c.adds.size, c.permanent.size)
            c.adds.isNotEmpty() -> t.plural(R.plurals.safety_bl_sheet_title_add, c.adds.size)
            else -> t.plural(R.plurals.safety_bl_sheet_title_perm, c.permanent.size)
        } + if (c.removes.isEmpty()) "" else t.get(R.string.safety_bl_sheet_title_blocks, c.removes.size)
        b.addView(kit.sheetTitle(title), kit.lp(top = 12))
        val fin = c.risky + c.riskyPermanent
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.p.warnSoft, 20f, kit.p.warn, 1.5f); setPadding(kit.dp(16f), kit.dp(16f), kit.dp(16f), kit.dp(16f)) }
        val h1 = LinearLayout(this)
        h1.addView(kit.icon(R.drawable.safety_i_alert, 24, kit.p.warn).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(24f), kit.dp(24f)).apply { marginEnd = kit.dp(10f); topMargin = kit.dp(2f) } })
        h1.addView(kit.tv(t.plural(R.plurals.safety_bl_sheet_fin_title, fin.size), 18f, 700, kit.p.warn), LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(h1)
        for (ref in fin) {
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(kit.appTile(ref.pkg, ref.label, 28, 9f), kit.lp(w = kit.dp(28f), h = kit.dp(28f), end = 10))
            val aside = if (ref in c.riskyPermanent) t.get(R.string.safety_bl_sheet_note_perm) else if (!ref.financial) t.get(R.string.safety_bl_sheet_note_susp) else null
            val text = FlowLayout(this, kit.dp(6f))
            text.addView(kit.tv(ref.label, 15.5f, 600).apply { id = R.id.own_masked })
            if (aside != null) text.addView(kit.tv(aside, 13f, 400, kit.p.sub))
            line.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(line, kit.lp(top = 8))
        }
        box.addView(kit.tv(t.get(R.string.safety_bl_fin_body), 14f), kit.lp(top = 10))
        b.addView(box, kit.lp(top = 12))
        val others = (c.adds + c.permanent) - fin.toSet()
        if (others.isNotEmpty()) b.addView(kit.tv(t.plural(R.plurals.safety_bl_sheet_others, others.size) + " · " + names(others), 14f).apply { id = R.id.own_masked }, kit.lp(top = 12))
        if (c.removes.isNotEmpty()) {
            val gone = rows.filter { it.ref.pkg in c.removes }.map { it.ref }
            b.addView(kit.tv(t.plural(R.plurals.safety_bl_sheet_blocked, gone.size) + " · " + names(gone), 14f).apply { id = R.id.own_masked }, kit.lp(top = 4))
        }
        if (c.helpers == true) b.addView(kit.tv(t.get(R.string.safety_bl_helper) + " · " + t.get(R.string.safety_bl_status_new), 14f), kit.lp(top = 4))
        // 기간: 새로 넣는 금융·의심 앱에만. 처음 값은 이번 작업만. "계속으로"만 있으면 보이지 않는다
        var scope = AllowScope.TASK
        if (c.risky.isNotEmpty()) {
            b.addView(kit.tv(t.get(R.string.safety_bl_sheet_period), 15.5f, 600), kit.lp(top = 14, bottom = 6))
            val note = kit.tv("", 12.5f, 400, kit.p.sub)
            fun noteText() {
                note.text = if (scope == AllowScope.ALWAYS) t.get(R.string.safety_bl_sheet_note_always)
                else t.get(R.string.safety_bl_sheet_note_temp) + if (c.permanent.isNotEmpty()) " " + t.get(R.string.safety_bl_sheet_note_perm_apps) else ""
            }
            noteText()
            b.addView(scopeChips(AllowScope.TASK) { scope = it; noteText() })
            b.addView(note, kit.lp(top = 6))
        }
        devOptionsWarning()?.let { b.addView(it, kit.lp(top = 12)) }
        val confirm = kit.confirmBox(t.plural(R.plurals.safety_bl_sheet_confirm, fin.size))
        b.addView(confirm, kit.lp(top = 12))
        lateinit var dialog: android.app.Dialog
        val buttons = ButtonRow(kit, t.get(R.string.safety_common_cancel), t.get(R.string.safety_bl_sheet_ok), R.drawable.safety_i_finger)
        frame.footer.addView(buttons.view)
        kit.setEnabledLook(buttons.ok, false)
        confirm.setOnCheckedChangeListener { _, on -> kit.setEnabledLook(buttons.ok, on) }
        buttons.deny.setOnClickListener { dialog.dismiss() }
        buttons.ok.setOnClickListener {
            if (!confirm.isChecked) { toast(R.string.safety_bl_confirm_needed); return@setOnClickListener }
            dialog.dismiss(); onOk(scope)
        }
        dialog = showSheet(frame) // 창 만들기는 한 곳(FLAG_SECURE 포함, 검수 M-6). 표식 없음 = 보호 화면
        sheet = dialog
    }
}
