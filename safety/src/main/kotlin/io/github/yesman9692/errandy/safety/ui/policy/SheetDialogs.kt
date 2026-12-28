package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.WindowManager
import io.github.yesman9692.errandy.safety.R

/**
 * 아래에서 올라오는 시트 창을 만드는 **유일한 곳**(검수 M-6): 캡처 금지(FLAG_SECURE)·바깥 눌러도 안 닫힘·아래 붙임·여백. 시트 창을 새로 만들 땐 `Dialog(...)`를 직접 만들지 말고 이것을 쓴다 —
 * 한 곳에서만 FLAG_SECURE·뒤로 처리가 빠져도 생체 직전 창이 캡처되는 사고가 나기 때문이다.
 * - [dismissable]: 뒤로 가기로 닫히나(기본). [onBack]이 있으면 닫힘 대신 그것이 불린다(거절·취소 처리 — 이때 [dismissable]은 무시).
 * - [mark]: 비서가 K33이 켜진 때 누를 수 있는 자기 화면 표식(`own_screen`). 표식이 없으면 보호 화면(승인·설정 확인 창은 표식 없음).
 * - [safetyScreen]: 안전 설정 화면 표식(`safety_screen`)까지 — 이 창 안의 요소도 홈 규칙이 아니라 개정 7 판정(표식만 본다)을 받는다. [mark]와 함께만 뜻이 있다.
 */
internal fun Activity.showSheet(frame: SheetFrame, dismissable: Boolean = true, mark: Boolean = false, safetyScreen: Boolean = false, onBack: (() -> Unit)? = null): Dialog {
    val dialog = Dialog(this, R.style.Safety_Sheet)
    dialog.setContentView(frame.root)
    dialog.setCancelable(dismissable && onBack == null); dialog.setCanceledOnTouchOutside(false)
    if (onBack != null) dialog.setOnKeyListener { _, key, ev -> if (key == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP) { onBack(); true } else false }
    if (mark) {
        frame.root.id = R.id.own_screen // 비서가 K33이 켜진 때 누를 수 있는 자기 화면 표식(옛 목록 창과 같음)
        if (safetyScreen) frame.root.addView(View(this).apply { id = R.id.safety_screen }, FrameLayout.LayoutParams(1, 1))
    }
    dialog.window?.apply {
        setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); setGravity(Gravity.BOTTOM)
    }
    frame.applyInsets()
    dialog.show()
    return dialog
}

/** 확인 시트(삭제 등): 제목·설명 + [취소][확인]. 확인 단추는 [danger]면 장밋빛 글자의 바깥선 단추가 아니라 같은 자리·같은 색(실수 방지는 자리 고정). */
internal object ConfirmSheet {
    fun show(a: Activity, title: String, message: String, okText: String, onOk: () -> Unit) {
        val kit = Kit(a)
        val frame = SheetFrame(kit, high = false, maxFraction = 0.6f)
        frame.body.addView(kit.tv(title, 21f, 600), kit.lp(top = 8))
        frame.body.addView(kit.tv(message, 15.5f, 400, kit.p.sub), kit.lp(top = 8, bottom = 8))
        val buttons = ButtonRow(kit, a.getString(R.string.safety_common_cancel), okText, null)
        frame.footer.addView(buttons.view)
        lateinit var d: Dialog
        buttons.deny.setOnClickListener { d.dismiss() }
        buttons.ok.setOnClickListener { d.dismiss(); onOk() }
        d = a.showSheet(frame)
    }
}
