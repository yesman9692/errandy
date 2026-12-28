package io.github.yesman9692.errandy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.ConnectGuide
import io.github.yesman9692.errandy.ui.core.ConnectScreen
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 연결(시안 14 ③·19, 기획서 HR-FR-49~55): 서버 스위치, 주소와 [복사], 연결 방식, 연결된 기기, 새 기기 받기, PC 토큰.
 * 방식을 바꾸는 일은 [ConnectMethodActivity]·[ConnectMethodDetailActivity]가 한다(HR-FR-56).
 * 처음 안내에서 들어오면([EXTRA_GROUP]) 맨 위에 "다음 할 일" 순서와 Claude 등록 안내를 더한다(HR-FR-54).
 * 표식 없음 = 보호 화면.
 */
class ConnectActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private lateinit var prefs: Prefs
    private val views by lazy { ConnectViews(kit) }
    private var group: String = ConnectGuide.GROUP_NEUTRAL
    /** 부른 쪽이 갈래를 정해 줬나(온보딩). 평소 [연결]에서는 false. */
    private var groupGiven = false
    private var reconnect = false
    /** 아직 안 돌아온 켜기·끄기 요청 수. */
    private var inFlight = 0
    private var shownKey: Any? = null
    private var last: Data? = null
    private var waitingSub: TextView? = null

    private data class Data(
        val channel: ChannelState,
        val server: ServerState,
        val saved: ChannelConfig?,
        val ready: Boolean,
        val clients: Int,
        val claudeAi: Boolean,
        val usage: TunnelUsage?,
        val windowLeft: Long,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val given = intent.getStringExtra(EXTRA_GROUP)
        groupGiven = given != null
        group = ConnectGuide.resolveGroup(given, null, prefs.connectGroup)
        if (given != null) prefs.connectGroup = given
        reconnect = intent.getBooleanExtra(EXTRA_RECONNECT, false)
        content = page(consentOnTop = true)
    }

    /** 백그라운드에서 부른다(통로·서버 상태, 연결 기기 읽기). */
    private fun read(): Data {
        val list = services.clients.list()
        return Data(
        channel = services.serverSetup.channelState(),
        server = services.serverSetup.serverState(),
        saved = services.serverSetup.savedConfig(),
        ready = Grants.summary(this, services).ready,
        clients = list.size,
        claudeAi = list.any(ConnectScreen::isClaudeAi),
        usage = services.tunnel.usage(),
        windowLeft = services.connectWindow.remainingMs(),
        )
    }

    override fun refresh() = load(::read) { d ->
        // 서버가 꺼졌으면 열려 있던 새 기기 받기도 닫는다(HR-FR-49)
        if (ConnectScreen.mustCloseWindow(d.server, d.windowLeft)) services.connectWindow.close()
        if (last == null && !groupGiven) group = ConnectGuide.resolveGroup(null, d.saved?.kind, prefs.connectGroup)
        last = d
        // 이 판으로 올린 사람: 등록한 주소 기록이 없으면 지금 주소로 적는다(빠른 터널 주소가 바뀐 때는 빼고)
        val public = (d.channel as? ChannelState.Up)?.publicBaseUrl
        if (public != null && d.claudeAi && prefs.claudeUrl == null && !Home.addressChanged(d.channel, prefs.seenQuickUrl)) prefs.claudeUrl = public
        draw()
    }

    /** 읽어 둔 상태로 그린다(서비스를 읽지 않음). 남은 시간은 키에 넣지 않고 글자만 바꾼다(화면을 다시 만들면 깜박인다). */
    private fun draw() {
        val d = last ?: return
        val left = services.connectWindow.remainingMs()
        val key = listOf(d.copy(windowLeft = 0), left > 0, inFlight, group, reconnect)
        if (key == shownKey) {
            waitingSub?.text = ConnectScreen.waitingLeft(texts, left)
            return
        }
        shownKey = key
        render(d, left)
    }

    override fun onTick() {
        val d = last ?: return
        if (d.windowLeft <= 0 && services.connectWindow.remainingMs() <= 0) return
        val left = services.connectWindow.remainingMs()
        if (left <= 0) refresh() else waitingSub?.text = ConnectScreen.waitingLeft(texts, left)
    }

    private fun redraw() {
        shownKey = null
        draw()
    }

    private fun put(v: android.view.View, top: Int = 10) {
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        content.addView(v, kit.match(v, top))
    }

    private fun render(d: Data, windowLeft: Long) = with(kit) {
        content.removeAllViews()
        waitingSub = null
        content.header(texts.get(R.string.ui_conn_title), if (groupGiven) R.string.ui_cn_back_guide else R.string.ui_back_main)
        val channel = d.channel
        val server = d.server
        val running = server is ServerState.Running
        val url = Channels.mcpUrl(channel).takeIf { running }
        val public = (channel as? ChannelState.Up)?.publicBaseUrl

        // 1) 할 일을 맨 위 한 장에(HR-FR-53)
        if (url != null && ConnectScreen.showAddressChanged(channel, reconnect, prefs.seenQuickUrl, prefs.claudeUrl, d.claudeAi)) {
            val btn = pill(texts.get(R.string.ui_cn_changed_btn), Kit.Style.PRIMARY).apply { setOnClickListener { copyAndOpenClaude(url, public ?: url) } }
            // 따라 하기를 여는 것만으로는 5분이 열리지 않고 주소도 복사되지 않는다(spec-connect-guide 3.1)
            val guide = pill(texts.get(R.string.ui_cg_card_btn), Kit.Style.LINK).apply {
                setOnClickListener {
                    startActivityForResult(
                        Intent(this@ConnectActivity, ConnectGuideActivity::class.java).putExtra(ConnectGuideActivity.EXTRA_START, ConnectGuideActivity.START_ADDRESS_CHANGED),
                        REQUEST_GUIDE,
                    )
                }
            }
            put(views.warnCard(texts.get(R.string.ui_cn_changed_title), texts.get(R.string.ui_cn_changed_body), column(btn, guide, gap = 4)), 10)
        }
        if (d.clients == 0 && !groupGiven) {
            val start = pill(texts.get(R.string.ui_cg_card_btn), Kit.Style.PRIMARY).apply {
                setOnClickListener { startActivity(Intent(this@ConnectActivity, ConnectGuideActivity::class.java)) }
            }
            put(card(heading(texts.get(R.string.ui_cg_card_title)), small(texts.get(R.string.ui_cg_card_body)), start, highlight = vio, gap = 8), 10)
        }
        // 2) 처음 안내에서 들어왔을 때만 순서표(HR-FR-54)
        if (groupGiven) guide(url, public, running)

        // 3) 서버 스위치(HR-FR-50·51)
        val on = ConnectScreen.switchOn(server, channel)
        val free = Channels.acceptsRequest(channel, inFlight > 0)
        val sw = views.toggle(on, enabled = free && (d.ready || on)) { want -> if (want) turnOn() else stop() }
        val serverRow = views.row(texts.get(R.string.ui_cn_server), ConnectScreen.serverLine(texts, server, channel), trailing = sw)
        put(views.group(serverRow.view), 12)
        if (!d.ready && !on) {
            put(pill(texts.get(R.string.ui_hm_btn_finish_setup), Kit.Style.OUTLINE).apply {
                setOnClickListener { startActivity(Intent(this@ConnectActivity, ChecklistActivity::class.java).putExtra(ChecklistActivity.EXTRA_FROM_CONNECT, true)) }
            }, 8)
        }

        // 4) 주소 묶음
        put(views.label(texts.get(R.string.ui_cn_section_address)), 22)
        val addressRow = if (url != null) {
            views.row(url, mono = true, trailing = views.chip(texts.get(R.string.ui_cn_copy)) { copy(url); rememberAddress(public) })
        } else {
            views.row(texts.get(R.string.ui_cn_address_off_title), texts.get(R.string.ui_cn_address_off_sub))
        }
        val methodRow = views.row(
            texts.get(R.string.ui_cn_method),
            value = ConnectScreen.methodValue(texts, channel, d.saved?.kind),
            chevron = true,
        ) { startActivity(Intent(this@ConnectActivity, ConnectMethodActivity::class.java)) }
        put(views.group(addressRow.view, methodRow.view), 8)
        if (url != null && url.startsWith("http://")) put(small(Channels.plainHttpNote(texts)).apply { setTextColor(warn) }, 8)
        Channels.startingNote(texts, channel)?.let { put(small(it), 8) }
        d.usage?.let { put(small(Channels.usageText(texts, it)), 8) }

        // 5) 기기 묶음
        put(views.label(texts.get(R.string.ui_cn_section_devices)), 22)
        val devices = views.row(texts.get(R.string.ui_cn_devices), value = texts.get(R.string.ui_cn_devices_count, d.clients), chevron = true) {
            startActivity(Intent(this@ConnectActivity, ClientsActivity::class.java))
        }
        val accept = when {
            !running -> views.row(texts.get(R.string.ui_cn_accept), texts.get(R.string.ui_cn_accept_needs_server), dim = true)
            windowLeft > 0 -> views.row(
                texts.get(R.string.ui_cn_accept_waiting), ConnectScreen.waitingLeft(texts, windowLeft), highlight = true,
                trailing = views.chip(texts.get(R.string.ui_cn_accept_close)) { services.connectWindow.close(); refresh() },
            ).also { waitingSub = it.sub }
            else -> views.row(
                texts.get(R.string.ui_cn_accept), texts.get(R.string.ui_cn_accept_hint),
                trailing = views.chip(texts.get(R.string.ui_cn_accept_open)) { services.connectWindow.open(); refresh() },
            )
        }
        val token = views.row(texts.get(R.string.ui_home_tile_token), chevron = true) {
            startActivity(Intent(this@ConnectActivity, TokenActivity::class.java))
        }
        put(views.group(devices.view, accept.view, token.view), 8)
        if (!groupGiven && public?.startsWith("https://") == true) put(views.note(texts.get(R.string.ui_cn_footer)), 18)
    }

    /** 처음 안내에서 들어왔을 때의 "다음 할 일"·큰 단추·등록 방법(시안 19 ③). */
    private fun guide(url: String?, public: String?, running: Boolean) = with(kit) {
        val phase = ConnectGuide.phase(running && url != null, public)
        val (steps, at) = ConnectGuide.steps(texts, group, phase)
        put(views.label(texts.get(R.string.ui_cn_guide_title)), 8)
        put(card(*steps.mapIndexed { i, t -> stepRow(i, at, t) }.toTypedArray(), gap = 10), 8)
        if (url != null) {
            val tokenButton = { primary: Boolean ->
                pill(texts.get(R.string.ui_btn_token_make), if (primary) Kit.Style.PRIMARY else Kit.Style.OUTLINE).apply {
                    setOnClickListener { startActivity(Intent(this@ConnectActivity, TokenActivity::class.java)) }
                }
            }
            when (ConnectGuide.primary(group, phase)) {
                ConnectGuide.Primary.CLAUDE -> {
                    put(pill(texts.get(R.string.ui_conn_btn_copy_open), Kit.Style.PRIMARY).apply { setOnClickListener { copyAndOpenClaude(url, public ?: url) } }, 12)
                    if (ConnectGuide.showTokenToo(group, phase)) put(tokenButton(false), 8)
                }
                ConnectGuide.Primary.TOKEN -> put(tokenButton(true), 12)
                ConnectGuide.Primary.NONE -> {}
            }
        }
        ConnectGuide.needHttpsNote(texts, group, phase)?.let { put(views.note(it), 10) }
        if (ConnectGuide.showHowto(group, phase)) {
            put(views.label(texts.get(R.string.ui_cn_howto_title)), 18)
            val kind = Channels.kindOf(last?.channel ?: ChannelState.Off)
            put(card(
                text(ConnectGuide.claudeAiHowto(texts), 14.5f),
                small(ConnectGuide.claudeAiNotes(texts) + if (kind == io.github.yesman9692.errandy.contracts.ChannelKind.NGROK) "\n" + ConnectGuide.ngrokNote(texts) else ""),
            ), 8)
        }
    }

    /** 순서표 한 줄(시안 19 ③): 끝낸 단계는 ✓, 지금 단계는 보라 동그라미에 굵은 글, 앞으로는 옅은 동그라미. */
    private fun stepRow(i: Int, at: Int, label: String): android.view.View = with(kit) {
        val done = i < at
        val now = i == at
        val dot = text(if (done) "✓" else "${i + 1}", 13f, if (now) accInk else vio, 600).apply {
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (now) vio else color(R.color.ui_vglow))
            }
        }
        val line = text(label, 14.5f, if (now) ink else sub, if (now) 600 else 400)
        val r = android.widget.LinearLayout(this@ConnectActivity).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        r.addView(dot, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
        r.addView(line, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        r
    }

    /** 스위치를 켠다. 저장된 연결 방식이 없으면 방식 화면으로 간다(HR-FR-45). */
    private fun turnOn() {
        val cfg = last?.saved
        if (cfg == null) {
            startActivity(Intent(this, ConnectMethodActivity::class.java))
            redraw()
            return
        }
        if (!Channels.acceptsRequest(last?.channel ?: ChannelState.Off, inFlight > 0)) return
        inFlight++
        redraw()
        val setup = services.serverSetup
        val app = applicationContext
        Background.run({ setup.apply(cfg) }) { r ->
            inFlight--
            val st = r.getOrNull()
            when {
                st == null -> Grants.toast(app, texts.get(R.string.ui_conn_toast_start_failed))
                st is ChannelState.Failed -> Grants.toast(app, Channels.errorText(texts, st.reason, st.detail))
            }
            if (isDestroyed) return@run
            redraw()
            refresh()
        }
    }

    private fun stop() {
        inFlight++
        redraw()
        val setup = services.serverSetup
        Background.run({ setup.stopAll() }) { r ->
            inFlight--
            if (isDestroyed) return@run
            if (r.isFailure) Grants.toast(this, texts.get(R.string.ui_conn_toast_stop_failed))
            redraw()
            refresh()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        // 따라 하기에서 새 주소를 복사했다
        if (requestCode == REQUEST_GUIDE && resultCode == RESULT_OK) {
            reconnect = false
            redraw()
        }
    }

    private fun rememberAddress(public: String?) {
        if (public != null) prefs.claudeUrl = public
        val ch = last?.channel
        if (ch is ChannelState.Up && ch.kind == io.github.yesman9692.errandy.contracts.ChannelKind.CLOUDFLARE_QUICK) prefs.seenQuickUrl = public
    }

    private fun copy(s: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(texts.get(R.string.ui_conn_clip_label), s))
        Grants.toast(this, texts.get(R.string.ui_conn_toast_copied))
    }

    /** 주소를 복사하고 Claude를 연다. 새 기기도 5분 받는다(HR-FR-53). */
    private fun copyAndOpenClaude(url: String, public: String) {
        services.connectWindow.open()
        copy(url)
        rememberAddress(public)
        reconnect = false
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai")))
        } catch (_: Exception) {
            Grants.toast(this, texts.get(R.string.ui_conn_toast_browser_failed))
        }
        redraw()
    }

    companion object {
        const val EXTRA_GROUP = "group"
        const val EXTRA_RECONNECT = "reconnect"
        const val DEFAULT_PORT = 8765
        private const val REQUEST_GUIDE = 1
    }
}
