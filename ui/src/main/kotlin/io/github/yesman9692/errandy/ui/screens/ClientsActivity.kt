package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.ui.ErrandyUi
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.NewDevice
import io.github.yesman9692.errandy.ui.core.Records
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.widget.Kit
import io.github.yesman9692.errandy.ui.widget.NameChipRow

/** 연결 기기(V-FR-011, V-AC-063). 끊기는 인증 없이 바로(조이는 동작). 보호 화면. */
class ClientsActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private var shown: List<ConnectedClient>? = null
    /** 이번에 이 화면에서 "방금 연결"로 보인 기기. 화면을 한 번 보고 나가면 표시를 지운다(HR-FR-10). */
    private var showedNew = false
    private val marks by lazy { ErrandyUi.newDeviceMarks(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = page()
    }

    override fun refresh() = load({ services.clients.list() }) { show(it) }

    private fun show(list: List<ConnectedClient>) {
        if (list == shown) return
        shown = list
        val newIds = marks.ids()
        if (list.any { it.id.value in newIds }) showedNew = true
        content.removeAllViews()
        with(kit) {
            content.header(texts.get(R.string.ui_clients_title), R.string.ui_back_connect)
            content.put(body(texts.get(R.string.ui_clients_intro)), 8)
            if (list.isEmpty()) {
                content.put(card(heading(texts.get(R.string.ui_clients_empty_title)), small(texts.get(R.string.ui_clients_empty_hint))), 18)
            }
            // 한 카드에 기기 줄을 칸막이로 나눠 담고, 줄마다 작은 [끊기]를 오른쪽에(시안 14 ②, HR-FR-59: 확인 없이 바로 끊는다)
            if (list.isNotEmpty()) {
                // 줄이 카드 가장자리까지 차도록 안쪽 여백을 없애고 둥근 모서리로 자른다(방금 연결 줄의 바탕색이 카드 안에서 뜨지 않게)
                val group = card(gap = 0).apply { setPadding(0, 0, 0, 0); clipToOutline = true }
                marks.sortNewFirst(list).forEachIndexed { i, c ->
                    if (i > 0) group.addView(android.view.View(this@ClientsActivity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 1))
                    val isNew = c.id.value in newIds
                    // 이름이 같은 기기를 가르게 만든 날짜를 함께 보인다
                    val name = texts.get(R.string.ui_fs_device_name, c.displayName, shortDate(c.createdAtMs))
                    val badge = when {
                        !isNew -> null
                        NewDevice.unused(c) -> R.string.ui_fs_token_badge
                        else -> R.string.ui_newdev_badge
                    }
                    val left = column(if (badge != null) nameWithBadge(name, badge) else heading(name), small(Records.clientLine(texts, c)), gap = 2)
                    val cut = text(texts.get(R.string.ui_clients_disconnect), 13.5f, warn, 600).apply {
                        background = shape((warn and 0x00FFFFFF) or 0x24000000, 40)
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        setOnClickListener { revoke { services.clients.revoke(c.id) } }
                    }
                    val row = LinearLayout(this@ClientsActivity).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(dp(16), dp(12), dp(14), dp(12))
                        if (isNew) setBackgroundColor(color(R.color.ui_vglow))
                        addView(left, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(cut, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
                    }
                    group.addView(row, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                content.put(group, 14)
                content.put(small(texts.get(R.string.ui_clients_note)), 12)
                content.put(small(texts.get(R.string.ui_fs_scope_narrow)), 6)
            }
            if (list.size > 1) {
                content.put(pill(texts.get(R.string.ui_clients_disconnect_all), Kit.Style.LINK).apply {
                    setTextColor(warn)
                    setOnClickListener { revoke { services.clients.revokeAll() } }
                }, 16)
            }
        }
    }

    /**
     * 이름 바로 옆의 작은 알약(시안 25 ④). 이름이 길면 이름이 한 줄로 줄어들고(…) 알약은 잘리지 않는다. 글자 크기를 키워도 알약은 글자에 맞춰 커진다.
     */
    private fun shortDate(ms: Long): String {
        val locale = resources.configuration.locales[0]
        return java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale).format(java.util.Date(ms))
    }

    private fun nameWithBadge(name: String, badge: Int): android.view.View {
        val title = kit.heading(name).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val chip = kit.text(texts.get(badge), 12f, kit.vio, 600).apply {
            maxLines = 1
            setPadding(kit.dp(8), kit.dp(2), kit.dp(8), kit.dp(2))
            background = kit.shape(kit.color(R.color.ui_vglow), 40)
        }
        return NameChipRow(this, kit.dp(8)).set(title, chip)
    }

    /** 연결된 기기 화면을 한 번 보고 나가면 "방금 연결" 표시를 지운다. */
    override fun onStop() {
        if (showedNew) { showedNew = false; marks.clear(); shown = null } // 돌아왔을 때 다시 그려 배지가 남지 않게
        super.onStop()
    }

    /** 저장에 실패해도 메모리에서는 끊긴다(P3). 그때는 알려 주고 다시 읽는다. */
    private fun revoke(action: () -> Unit) {
        Background.run({ action() }) { r ->
            if (isDestroyed) return@run
            if (r.isFailure) Grants.toast(this, texts.get(R.string.ui_clients_save_failed))
            shown = null
            refresh()
        }
    }
}
