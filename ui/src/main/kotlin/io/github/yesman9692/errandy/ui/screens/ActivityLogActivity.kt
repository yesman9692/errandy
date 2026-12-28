package io.github.yesman9692.errandy.ui.screens

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Records

/** 작업 기록(V-FR-040): 시각·연결 기기·한 일·결과·나가는 동작 종류·금액. 보낸 글·받는 사람·화면 글은 없다. */
class ActivityLogActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private var shown: List<ActivityEntry>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = page()
    }

    override fun refresh() = load({ services.activityLog.recent(LIMIT) }) { show(it) }

    private fun show(list: List<ActivityEntry>) {
        if (list == shown) return
        shown = list
        content.removeAllViews()
        with(kit) {
            content.header(texts.get(R.string.ui_log_title), R.string.ui_back_main)
            content.put(body(texts.get(R.string.ui_log_intro)), 8)
            if (list.isEmpty()) content.put(card(heading(texts.get(R.string.ui_log_empty))), 18)
            // 날짜별로 한 묶음(카드 하나)에 줄을 칸막이로 나눠 담는다(HR-FR-60, 시안 13 ②). 내용은 바꾸지 않는다.
            var day = ""
            var group: LinearLayout? = null
            list.forEach { e ->
                val d = Records.day(texts, e.atMs)
                if (d != day || group == null) {
                    day = d
                    content.put(text(d, 13f, sub, 600), 20) // 시안 13의 class="h": [설정] 묶음 제목과 같은 작은 회색
                    group = card(gap = 0).also { content.put(it, 8) }
                }
                val g = group!!
                if (g.childCount > 0) g.addView(android.view.View(this@ActivityLogActivity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(10); bottomMargin = dp(10) })
                val right = text(Records.outcome(texts, e.outcome), 13f, if (Records.isOk(e.outcome)) sub else warn, 600)
                val left = column(
                    text(Records.action(texts, e.action), 15.5f, ink, 500),
                    small(listOfNotNull(Records.time(texts, e.atMs), e.clientName, Records.outText(texts, e)).joinToString(" · ")),
                )
                val row = LinearLayout(this@ActivityLogActivity).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(right, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
                }
                g.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
    }

    private companion object { const val LIMIT = 200 }
}
