package io.github.yesman9692.errandy.safety.ui.policy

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
import io.github.yesman9692.errandy.safety.policy.InstalledApps
import io.github.yesman9692.errandy.safety.policy.LooseningAudit
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.SystemComponents
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TextRef

/**
 * "알림 보기 → 고른 앱만"의 앱 고르기(spec-claude-judge 22.2, 시안 40). 더할 때만 저장 때 지문 한 번. 처음에는 모두 꺼짐.
 * 막은 앱은 맨 아래 묶음에 흐리게 두고 누를 수 없다. own_screen 표식이 없어 비서에게 통째로 보호 화면이다(줄의 own_masked는 이중 방어).
 */
class NotifyAppsActivity : Activity() {
    private val t: SafetyTexts get() = ResSafetyTexts(this)

    private class Row(val pkg: String, val label: String, val blocked: Boolean, val box: CheckBox, val view: View, val divider: View)
    private class Kept(val checked: Set<String>, val query: String, val onlyPicked: Boolean)

    private val rows = ArrayList<Row>()
    private var stored: Set<String> = emptySet()
    private var kept: Kept? = null
    private var loaded = false
    private var query = ""
    private var onlyPicked = false
    private lateinit var kit: Kit
    private lateinit var warn: View
    private lateinit var appsHeader: View
    private lateinit var appsCard: LinearLayout
    private lateinit var blockedHeader: View
    private lateinit var blockedCard: LinearLayout
    private lateinit var empty: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var footNote: TextView
    private lateinit var saveBtn: Button
    private lateinit var allChip: TextView
    private lateinit var pickedChip: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        PolicyRuntime.init(this)
        kit = Kit(this)
        @Suppress("DEPRECATION")
        kept = lastNonConfigurationInstance as? Kept
        kept?.let { query = it.query; onlyPicked = it.onlyPicked }
        val p = kit.p
        val page = kit.page()
        page.addView(kit.header(t.get(R.string.safety_na_title), t.get(R.string.safety_na_picked_only)) { finish() })
        warn = kit.alertBox(t.get(R.string.safety_na_none), null).apply { visibility = View.GONE }
        page.addView(warn, kit.lp(top = 12))
        val search = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = kit.shape(p.card, 99f, p.line); setPadding(kit.dp(16f), 0, kit.dp(16f), 0) }
        search.addView(kit.icon(R.drawable.safety_i_search, 20, p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(20f), kit.dp(20f)).apply { marginEnd = kit.dp(10f) } })
        val input = EditText(this).apply {
            hint = t.get(R.string.safety_bl_search_hint); setHintTextColor(p.sub); setTextColor(p.ink); textSize = 15f; background = null; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH; inputType = android.text.InputType.TYPE_CLASS_TEXT; filterTouchesWhenObscured = true
            id = R.id.own_masked
            isSaveEnabled = false
            setText(query)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { query = s?.toString()?.trim().orEmpty(); applyFilter() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        search.addView(input, LinearLayout.LayoutParams(0, kit.dp(48f), 1f))
        page.addView(search, kit.lp(h = kit.dp(48f), top = 14))
        val flow = FlowLayout(this, kit.dp(6f))
        allChip = kit.pickChip("", !onlyPicked, 32) { onlyPicked = false; applyFilter() }
        pickedChip = kit.pickChip("", onlyPicked, 32) { onlyPicked = true; applyFilter() }
        flow.addView(allChip); flow.addView(pickedChip)
        page.addView(flow, kit.lp(top = 10))
        appsHeader = kit.groupHeader(t.get(R.string.safety_na_group_apps)); appsCard = kit.listCard()
        blockedHeader = kit.groupHeader(t.get(R.string.safety_na_group_blocked)); blockedCard = kit.listCard()
        page.addView(appsHeader, kit.lp(top = 18, bottom = 8)); page.addView(appsCard)
        page.addView(blockedHeader, kit.lp(top = 18, bottom = 8)); page.addView(blockedCard)
        emptyTitle = kit.tv("", 16f, 600).apply { gravity = Gravity.CENTER; id = R.id.own_masked }
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE
            addView(kit.icon(R.drawable.safety_i_search, 28, p.sub).also { it.layoutParams = LinearLayout.LayoutParams(kit.dp(28f), kit.dp(28f)) })
            addView(emptyTitle, kit.lp(top = 12))
            addView(kit.tv(t.get(R.string.safety_na_empty_sub), 13.5f, 400, p.sub).apply { gravity = Gravity.CENTER }, kit.lp(top = 4))
        }
        page.addView(empty, kit.lp(top = 56))
        val footer = kit.footerBox()
        footNote = kit.tv(t.get(R.string.safety_na_footer_new), 13f, 400, p.sub).apply { gravity = Gravity.CENTER }
        footer.addView(footNote, kit.lp(bottom = 10))
        saveBtn = kit.primary(t.get(R.string.safety_common_save)).apply { setOnClickListener { onSave() } }
        footer.addView(saveBtn, kit.lp())
        setContentView(kit.screen(page, footer, withIme = true))

        kit.setEnabledLook(saveBtn, false) // 다 읽기 전엔 저장을 막는다(일부만 저장하지 않게)
        Thread {
            val installed = try { InstalledApps.all(this) } catch (_: Exception) { emptyList() }
            val bl = PolicyRuntime.engine.blockList
            val saved = PolicyRuntime.notifications.picked()
            val apps = installed.mapNotNull { (pk, l) -> PackageNames.normalize(pk)?.let { it to l } }
                .filter { !SystemComponents.isSystem(it.first) }.distinctBy { it.first }.sortedBy { it.second }
                .map { (pk, label) -> Triple(pk, label, bl.isBlocked(pk)) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                stored = saved
                inChunks(apps, alive = { !isFinishing && !isDestroyed },
                    step = { (pk, label, blocked) -> addRow(pk, label, blocked, !blocked && (kept?.checked?.contains(pk) ?: (pk in saved))) },
                    afterChunk = { applyFilter() },
                    onDone = { loaded = apps.isNotEmpty(); applyFilter(); kit.setEnabledLook(saveBtn, loaded) })
            }
        }.apply { name = "notify-apps-load"; isDaemon = true }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onRetainNonConfigurationInstance(): Any? = if (!loaded) kept else Kept(checked(), query, onlyPicked)

    private fun checked(): Set<String> = rows.filter { !it.blocked && it.box.isChecked }.map { it.pkg }.toSet()
    private fun change() = NotifyPick.change(stored, checked(), rows.filter { it.blocked }.map { it.pkg }.toSet())

    private fun addRow(pkg: String, label: String, blocked: Boolean, on: Boolean) {
        val box = kit.checkBox(null).apply { isChecked = on; isSaveEnabled = false; isEnabled = !blocked; if (blocked) alpha = DIM }
        val tile = kit.appTile(pkg, label, 38, 11f).apply { if (blocked) alpha = DIM }
        val row = kit.listRow(label, if (blocked) t.get(R.string.safety_na_blocked) else null, lead = tile, chevron = false, trailing = box,
            onClick = if (blocked) null else ({ box.toggle() }))
        if (blocked) ((row.getChildAt(1) as LinearLayout).getChildAt(0) as TextView).setTextColor(kit.p.sub)
        val card = if (blocked) blockedCard else appsCard
        val line = View(this).apply { setBackgroundColor(kit.p.line); layoutParams = LinearLayout.LayoutParams(-1, kit.dp(1f).coerceAtLeast(1)) }
        val r = Row(pkg, label, blocked, box, row, line)
        rows.add(r)
        if (!blocked) { refreshNote(r); box.setOnCheckedChangeListener { _, _ -> refreshNote(r); refreshCounts() } }
        mask(row)
        card.addView(line); card.addView(row)
    }

    private fun refreshNote(r: Row) {
        val tx = (r.view as LinearLayout).getChildAt(1) as LinearLayout
        while (tx.childCount > 1) tx.removeViewAt(1)
        val on = r.box.isChecked
        if (on == (r.pkg in stored)) return
        val v = kit.tv(t.get(if (on) R.string.safety_na_will else R.string.safety_na_wont), 13f, if (on) 600 else 400, if (on) kit.p.acc else kit.p.sub)
        v.id = R.id.own_masked
        tx.addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(2f) })
    }

    private fun mask(v: View) {
        v.id = R.id.own_masked
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) mask(v.getChildAt(i))
    }

    private fun applyFilter() {
        kit.setPick(allChip, !onlyPicked); kit.setPick(pickedChip, onlyPicked)
        var apps = 0; var blocked = 0
        for (r in rows) {
            val show = (query.isEmpty() || r.label.contains(query, ignoreCase = true)) && (!onlyPicked || (!r.blocked && r.box.isChecked))
            r.view.visibility = if (show) View.VISIBLE else View.GONE
            val first = if (r.blocked) blocked == 0 else apps == 0
            r.divider.visibility = if (show && !first) View.VISIBLE else View.GONE
            if (show) { if (r.blocked) blocked++ else apps++ }
        }
        appsHeader.visibility = if (apps > 0) View.VISIBLE else View.GONE; appsCard.visibility = appsHeader.visibility
        blockedHeader.visibility = if (blocked > 0) View.VISIBLE else View.GONE; blockedCard.visibility = blockedHeader.visibility
        val none = query.isNotEmpty() && apps + blocked == 0
        empty.visibility = if (none) View.VISIBLE else View.GONE
        if (none) emptyTitle.text = t.get(R.string.safety_na_empty_title, query)
        refreshCounts()
    }

    private fun refreshCounts() {
        allChip.text = t.get(R.string.safety_na_chip_all, rows.size)
        val picked = checked().size
        pickedChip.text = t.get(R.string.safety_na_chip_picked, picked)
        warn.visibility = if (loaded && picked == 0) View.VISIBLE else View.GONE
        val c = change()
        val adds = c.added.size; val removes = c.removed.size
        footNote.text = t.get(if (adds > 0) R.string.safety_na_footer_add else if (removes > 0) R.string.safety_na_footer_remove else R.string.safety_na_footer_new)
        saveBtn.text = when {
            adds > 0 && removes > 0 -> t.get(R.string.safety_na_save_both, adds + removes)
            adds > 0 -> t.get(R.string.safety_na_save_add, adds)
            removes > 0 -> t.get(R.string.safety_na_save_remove, removes)
            else -> t.get(R.string.safety_common_save)
        }
        saveBtn.setCompoundDrawablesRelative(if (adds > 0) kit.drawable(R.drawable.safety_i_finger, 20, kit.p.accInk) else null, null, null, null)
        saveBtn.compoundDrawablePadding = kit.dp(8f)
    }

    private fun toast(res: Int) = Toast.makeText(this, t.get(res), Toast.LENGTH_SHORT).show()

    private fun onSave() {
        if (!loaded) return
        val c = change()
        val names = rows.filter { it.pkg in c.added }.map { it.label }.let { n -> n.take(5).joinToString(", ") + if (n.size > 5) " " + t.get(R.string.safety_bl_more_apps, n.size - 5) else "" }
        fun apply(proof: io.github.yesman9692.errandy.safety.policy.BiometricProof?) {
            val ok = try { PolicyRuntime.notifications.setAllowList(c.result, proof) } catch (_: Exception) { toast(R.string.safety_bl_save_failed); return }
            if (!ok) { toast(R.string.safety_common_auth_needed); return }
            if (c.added.isNotEmpty()) LooseningAudit.report(TextRef(R.string.safety_audit_notify_add, names))
            toast(R.string.safety_bl_saved); finish()
        }
        if (c.added.isEmpty()) apply(null)
        else BiometricGate.verify(this, t.get(R.string.safety_na_bio), t.get(R.string.safety_na_bio_sub, names)) { proof ->
            if (proof == null) toast(R.string.safety_common_auth_needed) else apply(proof)
        }
    }

    private companion object { const val DIM = 0.45f }
}
