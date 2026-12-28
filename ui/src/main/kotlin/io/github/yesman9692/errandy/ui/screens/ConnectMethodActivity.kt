package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.MethodPick
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 연결 방식 고르기(시안 42)와 고급 방법 목록(시안 18 ①, [EXTRA_ADVANCED]).
 * 카드를 고르는 것만으로는 아무것도 바뀌거나 켜지지 않는다 — 아래 단추는 다음 화면을 열 뿐이고 켜는 것은 거기서 한다(HR-FR-56).
 */
class ConnectMethodActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private lateinit var footer: LinearLayout
    private val views by lazy { ConnectViews(kit) }
    private var advanced = false
    private var shown: Any? = null
    private var choice = MethodPick.Choice()
    private var data: Data? = null

    private data class Data(val kinds: Set<ChannelKind>, val channel: ChannelState, val saved: ChannelKind?, val left: Int)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        advanced = intent.getBooleanExtra(EXTRA_ADVANCED, false)
        savedInstanceState?.let { s ->
            choice = MethodPick.Choice(
                selected = MethodPick.Card.values().firstOrNull { it.name == s.getString(KEY_SELECTED) },
                picked = s.getBoolean(KEY_PICKED),
                open = MethodPick.Card.values().filter { it.name in s.getStringArrayList(KEY_OPEN).orEmpty() }.toSet(),
            )
        }
        val (body, bottom) = pageWithFooter()
        content = body
        footer = bottom
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED, choice.selected?.name)
        outState.putBoolean(KEY_PICKED, choice.picked)
        outState.putStringArrayList(KEY_OPEN, ArrayList(choice.open.map { it.name }))
    }

    override fun refresh() = load({
        Data(
            Channels.available(texts, services.tunnel.supported()).map { it.kind }.toSet(),
            services.serverSetup.channelState(),
            services.serverSetup.savedConfig()?.kind,
            Grants.summary(this, services).pendingRequired.size,
        )
    }) { d ->
        data = d
        choice = MethodPick.refresh(choice, d.channel, d.saved, d.kinds)
        draw()
    }

    private fun draw() {
        val d = data ?: return
        val key = d to choice
        if (key == shown) return
        shown = key
        if (advanced) renderAdvanced(d) else render(d)
    }

    private fun open(kind: ChannelKind) =
        startActivity(forward(ConnectMethodDetailActivity::class.java).putExtra(ConnectMethodDetailActivity.EXTRA_KIND, kind.name))

    /** 들어온 곳을 그대로 넘긴다. */
    private fun forward(to: Class<*>) = Intent(this, to).putExtra(From.EXTRA, intent.getStringExtra(From.EXTRA))

    private fun inUseBadge(): View = views.chip(texts.get(R.string.ui_cn_in_use)).apply { setTextColor(kit.accInk); background = kit.shape(kit.vio, 40) }

    private fun render(d: Data) = with(kit) {
        content.removeAllViews()
        footer.removeAllViews()
        content.header(texts.get(R.string.ui_mp_title), R.string.ui_back_connect)
        content.put(body(texts.get(R.string.ui_mp_intro)), 4)
        if (d.left > 0) content.put(banner(texts.plural(R.plurals.ui_onb_connect_left, d.left)), 14)
        val picker = MethodPickView(
            this, texts,
            onSelect = { choice = MethodPick.select(choice, it); draw() },
            onToggle = { choice = MethodPick.toggle(choice, it); draw() },
        )
        val using = MethodPick.inUse(d.channel)
        MethodPick.cards(d.kinds).forEachIndexed { i, card ->
            content.put(picker.card(card, card == choice.selected, card == using, card in choice.open), if (i == 0) 16 else 10)
        }
        if (ChannelKind.VPN in d.kinds || ChannelKind.USER_TUNNEL in d.kinds) {
            val badge = if (MethodPick.usingAdvanced(d.channel, d.saved)) inUseBadge() else null
            content.put(views.group(views.row(texts.get(R.string.ui_cn_adv_title), texts.get(R.string.ui_cn_row_adv), chevron = true, trailing = badge) {
                startActivity(forward(ConnectMethodActivity::class.java).putExtra(EXTRA_ADVANCED, true))
            }.view), 10)
        }
        if (d.kinds.isEmpty()) content.put(banner(texts.get(R.string.ui_conn_none_available), danger = true), 18)
        else if (d.saved != null && intent.getStringExtra(From.EXTRA) == null) content.put(views.note(texts.get(R.string.ui_cn_method_note)), 14)
        footer.put(pill(texts.get(MethodPick.goLabel(choice.selected)), Kit.Style.PRIMARY, enabled = choice.selected != null).apply {
            setOnClickListener { choice.selected?.let { open(it.kind) } }
        }, 0)
    }

    private fun renderAdvanced(d: Data) = with(kit) {
        content.removeAllViews()
        footer.removeAllViews()
        content.header(texts.get(R.string.ui_cn_adv_title), R.string.ui_cn_back_method)
        content.put(body(texts.get(R.string.ui_cn_adv_intro)), 8)
        val using = if (MethodPick.usingAdvanced(d.channel, d.saved)) Channels.kindOf(d.channel) ?: d.saved else null
        fun row(kind: ChannelKind, title: String, sub: String): View {
            val badge = if (kind == using) inUseBadge() else null
            return views.row(title, sub, chevron = badge == null, trailing = badge) { open(kind) }.view
        }
        val rows = listOfNotNull(
            ChannelKind.VPN.takeIf { it in d.kinds }?.let { row(it, texts.get(R.string.ui_chan_vpn_title), texts.get(R.string.ui_cn_row_vpn)) },
            ChannelKind.USER_TUNNEL.takeIf { it in d.kinds }?.let { row(it, texts.get(R.string.ui_chan_user_title), texts.get(R.string.ui_cn_row_user)) },
        )
        if (rows.isEmpty()) content.put(banner(texts.get(R.string.ui_conn_none_available), danger = true), 18)
        else content.put(views.group(*rows.toTypedArray()), 18)
    }

    companion object {
        const val EXTRA_ADVANCED = "advanced"
        private const val KEY_SELECTED = "selected"
        private const val KEY_PICKED = "picked"
        private const val KEY_OPEN = "open"
    }
}
