package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.platform.AccUpdateWatch
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit

/** 권한 점검([설정]의 "권한 점검", 메인·연결의 "남은 설정 마치기", 안전 코어의 권한 안내에서도 연다). 표식 없음 = 보호 화면. */
class ChecklistActivity : UiActivity() {
    private lateinit var content: LinearLayout
    /** 지금 그려 둔 것: 권한 값만이 아니라 화면을 바꾸는 값 모두(설정에 다녀오면 권한은 그대로여도 [그림 보며 풀기]가 생긴다). */
    private var shown: List<Any?>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = page()
    }

    override fun refresh() = load({ Grants.read(this, services) }) { show(it) }

    private fun show(granted: Map<PermKey, Boolean>) {
        val prefs = Prefs(this)
        val helpKey = Checklist.helpKey(granted, Build.VERSION.SDK_INT) { prefs.triedSettings(it.name) }
        val afterUpdate = AccUpdateWatch.afterUpdate(this, granted[PermKey.ACCESSIBILITY] == true)
        // 서버가 켜져 있으면 "연결을 켤 수 없어요"라고 하지 않는다
        val running = services.serverSetup.serverState() is ServerState.Running
        val key = listOf(granted, helpKey, afterUpdate, running)
        if (key == shown) return
        shown = key
        content.removeAllViews()
        with(kit) {
            val items = Checklist.items(texts, Build.VERSION.SDK_INT)
            val s = Checklist.summarize(items, granted)
            content.header(texts.get(R.string.ui_chk_title), backTo())
            content.put(
                body(
                    if (s.ready) texts.get(R.string.ui_chk_ready_short, items.count { it.required })
                    else texts.plural(if (running) R.plurals.ui_chk_pending_on else R.plurals.ui_chk_pending, s.pendingRequired.size, s.pendingRequired.size),
                ),
                8,
            )
            if (afterUpdate) {
                content.put(body(ConnectViews(kit).bold(texts.get(R.string.ui_chk_acc_update))), 10)
            }
            // 막혔을 때의 그림 안내. 접근성을 한 번도 열지 않았으면 [켜기](동의 창)부터다
            if (helpKey != null) content.put(pill(texts.get(R.string.ui_fs_help_btn), Kit.Style.OUTLINE).apply {
                setOnClickListener { startActivity(Intent(this@ChecklistActivity, AccessHelpActivity::class.java).putExtra(AccessHelpActivity.EXTRA_KEY, helpKey.name)) }
            }, 14)
            // 줄마다 한 줄: 켜져 있으면 "켜짐 ›", 꺼진 것에만 [켜기]를 보인다(HR-FR-62, 시안 13 ⑤). 누르면 안드로이드 설정의 해당 화면으로 간다.
            fun section(required: Boolean, heading: Int) {
                val group = items.filter { it.required == required }
                if (group.isEmpty()) return
                content.put(text(texts.get(heading), 13f, sub, 600), if (required) 18 else 22)
                val card = card(gap = 0).also { content.put(it, 8) }
                group.forEachIndexed { i, item ->
                    val ok = granted[item.key] == true
                    if (i > 0) card.addView(android.view.View(this@ChecklistActivity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(10); bottomMargin = dp(10) })
                    val left = column(*listOfNotNull(text(item.title, 16f, ink, 500), small(item.reason).takeIf { !required || !ok }).toTypedArray())
                    val right = if (ok) text(texts.get(R.string.ui_chk_on_value) + "  ›", 13.5f, sub, 400)
                    else text(texts.get(R.string.ui_chk_turn_on), 13.5f, vio, 600).apply {
                        background = shape(color(R.color.ui_vglow), 40)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                    }
                    val row = LinearLayout(this@ChecklistActivity).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        addView(left, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(right, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
                        isClickable = true
                        setOnClickListener { Grants.request(this@ChecklistActivity, services, item.key) }
                    }
                    card.addView(row, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            section(true, R.string.ui_chk_required)
            section(false, R.string.ui_chk_optional)
            content.put(small(Checklist.overlayNote(texts)), 16)
            content.put(pill(texts.get(R.string.ui_chk_replay_intro), Kit.Style.LINK).apply {
                setOnClickListener { startActivity(Intent(this@ChecklistActivity, OnboardingActivity::class.java)) }
            }, 10)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        refresh()
    }

    /** 돌아갈 곳 이름. 연결 방식 상세에서 왔으면 제목이 방식마다 달라 "‹ 뒤로"(null). */
    private fun backTo(): Int? = when {
        intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false) -> R.string.ui_back_settings
        intent.getBooleanExtra(EXTRA_FROM_CONNECT, false) -> R.string.ui_back_connect
        intent.getBooleanExtra(EXTRA_FROM_DETAIL, false) -> null
        else -> R.string.ui_back_main
    }

    companion object {
        const val EXTRA_FROM_SETTINGS = "from_settings"
        const val EXTRA_FROM_CONNECT = "from_connect"
        const val EXTRA_FROM_DETAIL = "from_connect_detail"
    }
}
