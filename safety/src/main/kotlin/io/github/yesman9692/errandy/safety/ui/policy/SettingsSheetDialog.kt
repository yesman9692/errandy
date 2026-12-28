package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.app.Dialog
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.SettingsSheet
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts

/**
 * 사람이 화면에서 설정을 넓힐 때의 확인 시트(시안 04 — 비서가 요청할 때와 **같은 시트**). 같은 글·같은 가장 큰 경고·따로 확인 칸([ApprovalViews.settings]),
 * 다만 출처 줄은 "직접 바꿈", 남은 시간 막대는 없다(사람이 직접 연 창이라 시간 초과가 없다). 확인 칸을 다 체크하기 전엔 지문 단추가 꺼져 있다.
 * 취소·뒤로 가기는 아무것도 바꾸지 않는다. 화면 캡처 금지.
 */
internal object SettingsSheetDialog {
    /** [onVerified]: 지문 인증을 통과한 뒤 적용할 일(적용 직전 재검사 포함). [onCancel]: 닫음(인증 실패·취소 포함 — 적용 안 됨). */
    fun show(a: Activity, sheet: SettingsSheet, onCancel: () -> Unit, onVerified: () -> Unit) {
        val kit = Kit(a)
        val t = ResSafetyTexts(a)
        val frame = SheetFrame(kit, high = sheet.bigWarnings.isNotEmpty())
        val confirms = ApprovalViews.settings(kit, frame, sheet)
        lateinit var dialog: Dialog
        var closed = false
        fun close(cancelled: Boolean) { if (closed) return; closed = true; dialog.dismiss(); if (cancelled) onCancel() }
        val status = kit.tv("", 13.5f, 600, kit.p.warn)
        val buttons = ButtonRow(kit, t.get(R.string.safety_common_cancel), t.get(R.string.safety_ui_apply_fingerprint), R.drawable.safety_i_finger)
        frame.footer.addView(status, kit.lp(bottom = 8))
        frame.footer.addView(buttons.view)
        fun refresh() { kit.setEnabledLook(buttons.ok, confirms.all { it.isChecked }) }
        confirms.forEach { it.setOnCheckedChangeListener { _, _ -> refresh() } }
        refresh()
        buttons.deny.setOnClickListener { close(true) }
        buttons.ok.setOnClickListener {
            if (confirms.any { !it.isChecked }) { status.text = t.get(R.string.safety_common_check_confirms); return@setOnClickListener }
            BiometricGate.verify(a, t.get(R.string.safety_ui_bio_settings), sheet.lines.take(3).joinToString(" / ") { it.resolve(t) }) { proof ->
                if (proof == null) { status.text = t.get(R.string.safety_common_auth_failed); return@verify }
                close(false); onVerified()
            }
        }
        // 창 만들기는 [showSheet] 한 곳(FLAG_SECURE 포함, 검수 M-6). 바깥을 눌러도 닫히지 않고 뒤로 가기만 취소. 표식 없음 = 보호 화면(비서가 못 누름)
        dialog = a.showSheet(frame, onBack = { close(true) })
    }
}
