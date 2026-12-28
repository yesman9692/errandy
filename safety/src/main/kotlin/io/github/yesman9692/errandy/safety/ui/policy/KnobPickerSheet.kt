package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import android.app.Activity
import android.app.Dialog
import android.view.View
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.Knob

/**
 * 손잡이 값 고르기 시트(시안 05 셋째 그림): 드롭다운 대신 아래 시트의 라디오 목록. 값마다 **좁아짐 = 바로 / 넓어짐 = 지문**을 미리 보여 준다.
 * 둘째 줄에는 `Knob`의 긴 원래 설명을 그대로 둔다(짧은 이름이 뜻을 줄여도 정보는 그대로). 저장하면 규칙은 [SettingsUi.knob] 그대로 —
 * 좁히기는 바로, 넓히기는 "전 → 후" 시트([SettingsSheetDialog]) + 지문.
 */
internal object KnobPickerSheet {
    /**
     * [current]는 시트를 연 순간의 값(줄의 "지금 값"·넓어짐/좁아짐 표시 기준일 뿐이다). 저장은 [live](저장 순간 실제 저장된 값)로 다시 비교한다(검수 H-2):
     * 사람이 값을 직접 고르지 않았거나 이미 같은 값이면 아무것도 안 하고, 시트를 연 뒤 값이 바뀌었으면 낡은 표시로 저장하지 않고 다시 열게 한다.
     * 넘기는 것은 고른 값 하나뿐이다 — "전" 값은 계획을 짜는 쪽이 살아 있는 값으로 새로 정한다.
     */
    fun show(a: Activity, knob: Knob, current: String, live: () -> String, onSave: (to: String) -> Unit): Dialog {
        val kit = Kit(a)
        val frame = SheetFrame(kit, high = false, maxFraction = 0.85f)
        var picked: String? = null // 사람이 줄을 눌러 고른 값(안 눌렀으면 null — 저장해도 아무것도 안 바뀐다)
        val b = frame.body
        val t = ResSafetyTexts(a)
        b.addView(kit.tv(KnobPresentation.title(t, knob), 21f, 600), kit.lp(top = 8))
        if (knob.title(t) != KnobPresentation.title(t, knob)) b.addView(kit.tv(knob.title(t), 13f, 400, kit.p.sub), kit.lp(top = 4))
        // 승인 방식(K2): 시작 승인과 송금은 이 값과 상관없이 늘 지문이다(SA-FR-106)
        // 결제·송금 마지막 단추(K36): 5단계만 올려도 은행 송금이 되는 것은 아니다(SA-FR-125)
        if (knob == Knob.K36) b.addView(kit.infoBox(t.get(R.string.safety_kp_note_k36)), kit.lp(top = 10))
        val card = kit.listCard()
        val radios = ArrayList<Pair<String, android.widget.RadioButton>>()
        val rowViews = ArrayList<Pair<String, View>>()
        val rows = knob.levels.map { (value, _) ->
            val loosen = knob.rank(value) > knob.rank(current)
            val tighten = knob.rank(value) < knob.rank(current)
            val radio = android.widget.RadioButton(a).apply {
                isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; buttonTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(kit.p.acc, kit.p.line))
                isChecked = value == current
            }
            radios += value to radio
            val note = buildString {
                KnobPresentation.detail(t, knob, value)?.let { append(it) }
                val tags = listOfNotNull(if (value == knob.default) t.get(R.string.safety_kp_tag_default) else null, if (value == current) t.get(R.string.safety_kp_tag_current) else null)
                if (tags.isNotEmpty()) { if (isNotEmpty()) append(" · "); append(tags.joinToString(" · ")) }
            }
            val trailing = when {
                loosen -> kit.chip(t.get(R.string.safety_ui_chip_looser), Kit.Chip.ACC, R.drawable.safety_i_finger)
                tighten -> kit.chip(t.get(R.string.safety_kp_chip_tighter_now), Kit.Chip.VIO)
                else -> null
            }
            val row = kit.listRow(KnobPresentation.shortValue(t, knob, value), note.ifEmpty { null }, lead = radio, trailing = trailing, chevron = false) {
                picked = value; radios.forEach { (v, r) -> r.isChecked = v == value }; rowViews.forEach { (v, rv) -> kit.asRadio(rv, v == value) }
            }
            rowViews += value to row; kit.asRadio(row, value == current)
            row
        }
        kit.fill(card, rows)
        b.addView(card, kit.lp(top = 14))
        b.addView(kit.infoBox(t.get(R.string.safety_kp_note)), kit.lp(top = 12))
        lateinit var dialog: Dialog
        val buttons = ButtonRow(kit, t.get(R.string.safety_common_cancel), t.get(R.string.safety_common_save), null)
        frame.footer.addView(buttons.view)
        buttons.deny.setOnClickListener { dialog.dismiss() }
        buttons.ok.setOnClickListener {
            dialog.dismiss()
            val to = picked ?: return@setOnClickListener
            val now = live()
            when {
                now != current -> android.widget.Toast.makeText(a, t.get(R.string.safety_kp_changed), android.widget.Toast.LENGTH_LONG).show()
                to != now -> onSave(to)
            }
        }
        // 표식(own_screen + safety_screen): 옛 화면의 값 고르기(Spinner 펼침 목록)는 표식 창의 자식 창이라 K33 켬이면 비서가 값을 고를 수 있었다(V-FR-048, 개정 7 판정) — 같은 동작을 지킨다.
        // 저장 뒤 넓히기는 표식 없는 [SettingsSheetDialog](보호 화면 + 생체)로 가므로 생체 관문은 그대로(검수 M-2).
        dialog = a.showSheet(frame, mark = true, safetyScreen = true)
        return dialog
    }
}
