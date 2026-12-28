package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.yesman9692.errandy.safety.direct.DefinitionResult
import io.github.yesman9692.errandy.safety.direct.IntentAllowList
import io.github.yesman9692.errandy.safety.direct.IntentDefinitions
import io.github.yesman9692.errandy.safety.direct.IntentEntry
import io.github.yesman9692.errandy.safety.direct.IntentRuntime
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.BiometricProof
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.InstalledApps
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime

/**
 * phone_intent 허용 목록 편집 화면(FR-043, K26, 폰에서만). PC는 이 목록을 읽을 수만 있다.
 * - 항목 추가: 정의 글을 붙여넣기 → 폰이 풀어서 보여 줌(앱·요청·값·등급) → 생체인증 → 저장. 취소하면 저장되지 않는다.
 * - 이미 있는 이름을 붙여넣어 조이면 인증 없이, 느슨하게 하면 생체인증. 삭제·끄기는 인증 없이, 켜기는 생체인증.
 */
class IntentListActivity : Activity() {
    private val t: SafetyTexts get() = ResSafetyTexts(this)
    private lateinit var kit: Kit
    private lateinit var list: LinearLayout
    private lateinit var paste: EditText
    private lateinit var preview: TextView
    private lateinit var saveBtn: Button
    private var pending: IntentEntry? = null
    private val allow: IntentAllowList get() = IntentRuntime.allowList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        PolicyRuntime.init(this)
        kit = Kit(this)
        val p = kit.p
        // 목록·붙여넣기 칸·미리보기를 한 ScrollView에 넣고, 맨 아래 저장 단추만 고정한다(키보드가 올라와도 단추가 잘리지 않게).
        val page = kit.page()
        page.addView(kit.header(t.get(R.string.safety_il_title),
            t.get(R.string.safety_il_intro)) { finish() })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(list, kit.lp(top = 16))
        page.addView(kit.groupHeader(t.get(R.string.safety_il_new_header)), kit.lp(top = 22, bottom = 8))
        paste = EditText(this).apply {
            hint = t.get(R.string.safety_il_paste_hint); setHintTextColor(p.sub); setTextColor(p.ink); textSize = 14f; typeface = android.graphics.Typeface.MONOSPACE
            background = kit.shape(p.card, 14f, p.line); setPadding(kit.dp(14f), kit.dp(11f), kit.dp(14f), kit.dp(11f)); gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3; maxLines = 6; filterTouchesWhenObscured = true
        }
        page.addView(paste, kit.lp())
        page.addView(kit.outline(t.get(R.string.safety_il_check)).apply { setOnClickListener { hideKeyboard(); onPreview() } }, kit.lp(top = 10))
        preview = kit.tv("", 13.5f)
        page.addView(preview, kit.lp(top = 12))
        val footer = kit.footerBox()
        saveBtn = kit.primary(t.get(R.string.safety_common_save), R.drawable.safety_i_finger).apply { setOnClickListener { onSave() } }
        kit.setEnabledLook(saveBtn, false)
        footer.addView(saveBtn, kit.lp())
        val outer = kit.screen(page, footer, withIme = true) // 맨 아래 단추: 내비게이션 막대·키보드에 가리지 않게 inset을 준다
        outer.id = R.id.own_screen
        outer.addView(View(this).apply { id = R.id.safety_screen }, LinearLayout.LayoutParams(1, 1)) // 안전 코어 설정 화면 표식(설계서 3.10 — 홈 규칙과 가름)
        setContentView(outer)
        render()
    }

    private fun hideKeyboard() {
        (getSystemService(android.view.inputmethod.InputMethodManager::class.java))?.hideSoftInputFromWindow(paste.windowToken, 0)
    }

    private fun labelOf(pkg: String) = InstalledApps.labelOf(this, pkg)

    private fun render() {
        list.removeAllViews()
        val st = allow.state()
        if (st.corrupt) {
            list.addView(kit.alertBox(t.get(R.string.safety_il_corrupt_title), t.get(R.string.safety_il_corrupt_body)))
            list.addView(kit.outline(t.get(R.string.safety_il_clear)).apply { setOnClickListener { report(allow.clearAll()) } }, kit.lp(top = 10))
        }
        if (!st.corrupt && st.entries.isEmpty()) list.addView(kit.tv(t.get(R.string.safety_il_empty), 14.5f, 400, kit.p.sub), kit.lp(start = 4))
        for (e in st.entries) {
            val card = kit.card().apply { setPadding(kit.dp(16f), kit.dp(14f), kit.dp(16f), kit.dp(10f)) }
            card.addView(kit.tv((if (e.enabled) "" else t.get(R.string.safety_il_off_tag) + " ") + e.describe(t, ::labelOf), 14.5f, 400, if (e.enabled) kit.p.ink else kit.p.sub))
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(kit.textButton(t.get(if (e.enabled) R.string.safety_il_turn_off else R.string.safety_il_turn_on), kit.p.vio).apply { setOnClickListener { toggle(e) } })
            row.addView(kit.textButton(t.get(R.string.safety_il_delete), kit.p.warn).apply { setOnClickListener { confirmDelete(e) } })
            card.addView(row, kit.lp(top = 6))
            list.addView(card, kit.lp(bottom = 10))
        }
    }

    private fun toggle(e: IntentEntry) {
        if (e.enabled) { allow.setEnabled(e.name, false, null); render(); return }
        BiometricGate.verify(this, t.get(R.string.safety_il_bio_on_title), t.get(R.string.safety_il_bio_on_sub, e.name, e.risk.name, e.description.take(80))) { proof ->
            if (proof == null) toast(t.get(R.string.safety_il_cancelled)) else report(allow.setEnabled(e.name, true, proof)) {
                io.github.yesman9692.errandy.safety.policy.LooseningAudit.report(TextRef(R.string.safety_audit_intent_on, e.name, e.risk.name))
            }
        }
    }

    private fun confirmDelete(e: IntentEntry) {
        ConfirmSheet.show(this, t.get(R.string.safety_il_delete_title, e.name), t.get(R.string.safety_il_delete_msg), t.get(R.string.safety_il_delete)) { report(allow.delete(e.name)) }
    }

    private fun onPreview() {
        pending = null; kit.setEnabledLook(saveBtn, false)
        when (val r = IntentDefinitions.parse(paste.text.toString())) {
            is DefinitionResult.Rejected -> preview.text = t.get(R.string.safety_il_rejected, r.reason.resolve(t))
            is DefinitionResult.Ok -> {
                pending = r.entry
                val bio = allow.needsBiometric(r.entry)
                val existing = allow.entries().any { it.name == r.entry.name }
                preview.text = t.get(if (existing) R.string.safety_il_replaces else R.string.safety_il_is_new) + "\n" + r.entry.describe(t, ::labelOf) +
                    "\n" + t.get(if (bio) R.string.safety_il_needs_bio else R.string.safety_il_tighter_saves)
                kit.setEnabledLook(saveBtn, true)
            }
        }
    }

    private fun onSave() {
        val e = pending ?: return
        val loosening = allow.needsBiometric(e)
        fun apply(proof: BiometricProof?) = report(allow.upsert(e, proof)) {
            if (loosening) io.github.yesman9692.errandy.safety.policy.LooseningAudit.report(io.github.yesman9692.errandy.safety.policy.LooseningAudit.intentChange(e.name, e.risk.name, e.description))
            paste.setText(""); preview.text = ""; pending = null; kit.setEnabledLook(saveBtn, false)
        }
        if (loosening) {
            // 0.2.21 M-1·M-2: 무엇을 허용하는지(등급·대상·바뀌는 설명)를 인증 창에 적는다
            val sub = t.get(R.string.safety_il_bio_save_sub, e.name, e.risk.name, e.description.take(80))
            BiometricGate.verify(this, t.get(R.string.safety_il_bio_save_title), sub) { proof ->
                if (proof == null) toast(t.get(R.string.safety_il_cancelled_not_saved)) else apply(proof)
            }
        } else apply(null)
    }

    private fun report(r: ChangeResult, onOk: () -> Unit = {}) {
        when (r) {
            ChangeResult.Ok -> { toast(t.get(R.string.safety_bl_saved)); onOk() }
            ChangeResult.NeedBiometric -> toast(t.get(R.string.safety_common_auth_needed))
            is ChangeResult.Rejected -> toast(t.get(R.string.safety_il_save_failed))
        }
        render()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
