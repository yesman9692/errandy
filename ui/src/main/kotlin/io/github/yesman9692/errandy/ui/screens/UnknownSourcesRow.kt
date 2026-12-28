package io.github.yesman9692.errandy.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import io.github.yesman9692.errandy.ui.widget.Kit

/** 글 오른쪽의 작은 글자 단추 [설정 열기]. 누를 때만 폰 설정을 연다. */
internal object UnknownSourcesRow {
    fun view(c: Context, kit: Kit, note: CharSequence, label: CharSequence): View {
        val button = kit.pill(label, Kit.Style.LINK).apply {
            textSize = 13f
            setTextColor(kit.sub)
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            minHeight = kit.dp(48)
            setPadding(kit.dp(10), 0, 0, 0)
            setOnClickListener { open(c) }
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(kit.text(note, 13.5f, kit.ink), LinearLayout.LayoutParams(0, -2, 1f))
            addView(button, LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(8) })
        }
    }

    /** 주소(data) 없이 "알 수 없는 앱 설치" 목록을 연다. 없으면 설정 첫 화면, 그것도 없으면 아무것도 열지 않는다. */
    private fun open(c: Context) {
        for (action in listOf(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Settings.ACTION_SETTINGS)) {
            try {
                c.startActivity(Intent(action))
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }
}
