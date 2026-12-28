package io.github.yesman9692.errandy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.ConnectGuide
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow.Page
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow.Step
import io.github.yesman9692.errandy.ui.core.ConnectScreen
import io.github.yesman9692.errandy.ui.core.GuideActions
import io.github.yesman9692.errandy.ui.platform.Browser
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * Claude 처음 연결 따라 하기(시안 41): 다섯 단계, 끝, 막혔을 때. 단계 규칙은 [ConnectGuideFlow].
 * 들어오거나 돌아오는 것만으로는 5분이 열리지 않는다. 표식 없음 = 보호 화면(Claude가 읽거나 누르지 못한다).
 */
class ConnectGuideActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var prefs: Prefs
    private lateinit var flow: ConnectGuideFlow
    private val views by lazy { ConnectViews(kit) }
    private var entered = false
    private var startAtAddress = false
    private var data: Data? = null
    private var shownKey: Any? = null
    private var shownPlace: Any? = null
    private var waitText: TextView? = null
    private var titleView: View? = null

    private data class Data(
        val facts: ConnectGuideFlow.Facts,
        val server: ServerState,
        val url: String?,
        val public: String?,
        val saved: ChannelKind?,
        val viewOnly: Boolean,
    )

    private val actions: GuideActions by lazy { object : GuideActions {
        override fun openWindow() = services.connectWindow.open()

        override fun copyAddress() {
            val d = data ?: return
            val url = d.url ?: return
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(texts.get(R.string.ui_conn_clip_label), url))
            prefs.claudeUrl = d.public
            if (d.facts.kind == ChannelKind.CLOUDFLARE_QUICK) prefs.seenQuickUrl = d.public
            Grants.toast(this@ConnectGuideActivity, texts.get(R.string.ui_conn_toast_copied))
        }

        override fun openClaudeSite() = browse(Browser.CLAUDE_SITE)
        override fun openConnectors() = browse(Browser.CLAUDE_CONNECTORS)

        private fun browse(url: String): Boolean = Browser.open(this@ConnectGuideActivity, url).also {
            if (!it) Grants.toast(this@ConnectGuideActivity, texts.get(R.string.ui_conn_toast_browser_failed))
        }
    } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        flow = ConnectGuideFlow(prefs, actions)
        startAtAddress = intent.getStringExtra(EXTRA_START) == START_ADDRESS_CHANGED
        savedInstanceState?.let { s ->
            entered = true
            flow.page = Page.values().firstOrNull { it.name == s.getString(KEY_PAGE) } ?: Page.STEPS
            flow.fromCard = s.getBoolean(KEY_CARD)
            flow.done = s.getBoolean(KEY_DONE)
            if (s.getBoolean(KEY_COPIED)) setResult(RESULT_OK)
            copied = s.getBoolean(KEY_COPIED)
        }
        val (body, bottom) = pageWithFooter(consentOnTop = true)
        content = body
        footer = bottom
    }

    private var copied = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!entered) return // 아직 읽지 못했으면 다음에 새로 들어온 것으로 친다
        outState.putString(KEY_PAGE, flow.page.name)
        outState.putBoolean(KEY_CARD, flow.fromCard)
        outState.putBoolean(KEY_DONE, flow.done)
        outState.putBoolean(KEY_COPIED, copied)
    }

    private fun read(): Data {
        val channel = services.serverSetup.channelState()
        val server = services.serverSetup.serverState()
        val url = Channels.mcpUrl(channel).takeIf { server is ServerState.Running }
        val public = (channel as? ChannelState.Up)?.publicBaseUrl
        val clients = services.clients.list()
        val https = ConnectGuide.phase(url != null, public) == ConnectGuide.Phase.HTTPS
        return Data(
            facts = ConnectGuideFlow.Facts(
                https = https,
                channel = channel,
                ids = clients.map { it.id.value }.toSet(),
                newLogins = clients.filter { it.kind == ClientKind.OAUTH }.map { it.id.value }.toSet(),
                windowOpen = services.connectWindow.remainingMs() > 0,
            ),
            server = server,
            url = url.takeIf { https },
            public = public,
            saved = services.serverSetup.savedConfig()?.kind,
            viewOnly = services.safetyStatus.snapshot().level <= SafetyLevels.MIN,
        )
    }

    override fun refresh() = load(::read) { d ->
        // 서버가 꺼졌으면 열려 있던 새 기기 받기도 닫는다(HR-FR-49)
        if (ConnectScreen.mustCloseWindow(d.server, services.connectWindow.remainingMs())) services.connectWindow.close()
        data = d
        if (!entered) {
            entered = true
            flow.enter(startAtAddress, d.facts)
        }
        draw()
    }

    private fun draw() {
        val d = data ?: return
        val step = flow.step(d.facts)
        val key = listOf(d.copy(facts = d.facts.copy(windowOpen = false)), flow.page, step)
        if (key == shownKey) {
            waitText?.text = ConnectGuideFlow.waitLine(texts, services.connectWindow.remainingMs())
            return
        }
        shownKey = key
        render(d, step)
    }

    /** 남은 시간은 1초마다 글자만 바꾼다. */
    override fun onTick() {
        waitText?.text = ConnectGuideFlow.waitLine(texts, services.connectWindow.remainingMs())
    }

    private fun changed() {
        shownKey = null
        draw()
        refresh()
    }

    private fun goBack() {
        val d = data
        if (d == null || !flow.back(d.facts)) finish() else changed()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    // ---- 그리기

    private fun render(d: Data, step: Step) = with(kit) {
        content.removeAllViews()
        footer.removeAllViews()
        waitText = null
        titleView = null
        val trouble = flow.page != Page.STEPS
        header(d, step, trouble)
        if (trouble) troublePage(d) else when (step) {
            Step.ADDRESS -> addressStep(d)
            Step.LOGIN -> loginStep(d)
            Step.PASTE -> pasteStep(d)
            Step.VISIT -> visitStep(d)
            Step.DIGITS -> digitsStep(d)
            Step.DONE -> donePage(d)
        }
        // 아래 묶음이 화면 절반을 넘으면 내용과 함께 넘긴다
        footer.post {
            val root = footer.parent as? View ?: return@post
            if (footer.height * 2 <= root.height) return@post
            val moved = (0 until footer.childCount).map { footer.getChildAt(it) }
            footer.removeAllViews()
            moved.forEach { content.addView(it) }
        }
        // 단계가 바뀌면 토크백 초점을 제목으로
        val place = step to flow.page
        if (place != shownPlace) {
            shownPlace = place
            titleView?.let { t -> t.post { t.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) } }
        }
    }

    private fun Kit.header(d: Data, step: Step, trouble: Boolean) {
        if (step != Step.DONE) {
            val bar = LinearLayout(this@ConnectGuideActivity)
            val n = flow.number(step, d.facts)
            val total = flow.total(d.facts)
            if (!trouble) {
                bar.addView(View(this@ConnectGuideActivity).apply { background = shape(vio, 2) }, LinearLayout.LayoutParams(0, dp(3), n.toFloat()))
                bar.addView(View(this@ConnectGuideActivity).apply { background = shape(line, 2) }, LinearLayout.LayoutParams(0, dp(3), (total - n).toFloat()))
                content.put(bar, 0)
            }
            val row = LinearLayout(this@ConnectGuideActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(pill(texts.get(R.string.ui_common_back), Kit.Style.LINK).apply { setOnClickListener { goBack() } },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = -dp(14) })
            row.addView(View(this@ConnectGuideActivity), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(small(if (trouble) texts.get(R.string.ui_cg_t_top) else texts.get(R.string.ui_cg_top, n, total)))
            content.put(row, 4)
        }
    }

    private fun Kit.heading(title: String, lead: String?) {
        val t = title(title).apply { isAccessibilityHeading = true; isFocusable = true }
        titleView = t
        content.put(t, 8)
        lead?.let { content.put(body(it), 8) }
    }

    private fun Kit.main(label: String, enabled: Boolean = true, outline: Boolean = false, click: () -> Unit) {
        footer.put(pill(label, if (outline) Kit.Style.OUTLINE else Kit.Style.PRIMARY, enabled).apply { setOnClickListener { click() } }, if (footer.childCount == 0) 0 else 8)
    }

    private fun Kit.link(label: String, click: () -> Unit) {
        footer.put(pill(label, Kit.Style.LINK).apply { setOnClickListener { click() } }, 4)
    }

    private fun Kit.footNote(s: CharSequence) {
        footer.put(small(s, center = true), 8)
    }

    /** 여는 중이면 그 까닭 한 줄. */
    private fun startingLine(d: Data): String? = if (!d.facts.starting) null else listOfNotNull(
        ConnectScreen.serverLine(texts, d.server, d.facts.channel), Channels.startingNote(texts, d.facts.channel),
    ).joinToString("\n")

    private fun Kit.addressStep(d: Data) {
        heading(texts.get(R.string.ui_cg_s1_title), texts.get(R.string.ui_cg_s1_lead))
        content.put(picture(texts.get(R.string.ui_cg_preview)) {
            method("ngrok", texts.get(R.string.ui_mp_pick), texts.get(R.string.ui_cg_s1_ngrok), true)
            method("Cloudflare", texts.get(R.string.ui_cn_quick_title), texts.get(R.string.ui_cg_s1_quick), false)
        }, 16)
        if (d.facts.channel is ChannelState.Failed) content.put(banner(ConnectScreen.serverLine(texts, d.server, d.facts.channel), danger = true), 12)
        // 와이파이·VPN처럼 https 주소가 없는 방식을 쓰는 채로 들어온 경우
        if (d.facts.channel is ChannelState.Up) content.put(views.note(texts.get(R.string.ui_guide_need_https)), 12)
        main(texts.get(R.string.ui_cg_s1_btn)) {
            startActivity(Intent(this@ConnectGuideActivity, ConnectMethodActivity::class.java).putExtra(From.EXTRA, From.GUIDE))
        }
    }

    private fun Kit.loginStep(d: Data) {
        heading(texts.get(R.string.ui_cg_s2_title), texts.get(R.string.ui_cg_s2_lead))
        content.put(picture(texts.get(R.string.ui_cg_preview)) {
            browser("claude.ai") {
                add(text("Claude", 17f, ink, 700, center = true))
                add(View(this@ConnectGuideActivity).apply { background = shape(line, 10) }, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(8) })
                add(fake(texts.get(R.string.ui_cg_c_login)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); gravity = Gravity.CENTER_HORIZONTAL })
            }
        }, 16)
        content.put(body(views.bold(texts.get(R.string.ui_cg_s2_hint, texts.get(R.string.ui_cg_c_login)))), 12)
        startingLine(d)?.let { content.put(small(it), 12) }
        main(texts.get(R.string.ui_cg_s2_open)) { flow.openSite() }
        main(texts.get(R.string.ui_cg_s2_done), outline = true) { flow.loggedIn(); changed() }
    }

    private fun Kit.pasteStep(d: Data) {
        heading(texts.get(R.string.ui_cg_s3_title), texts.get(R.string.ui_cg_s3_lead))
        content.put(picture(texts.get(R.string.ui_cg_s3_order)) {
            tap(1, texts.get(R.string.ui_cg_s3_1, texts.get(R.string.ui_cg_c_add)), texts.get(R.string.ui_cg_s3_connectors), texts.get(R.string.ui_cg_c_add))
            tap(2, texts.get(R.string.ui_cg_c_custom), texts.get(R.string.ui_cg_s3_menu), texts.get(R.string.ui_cg_c_custom))
            tap(3, texts.get(R.string.ui_cg_s3_3, texts.get(R.string.ui_cg_c_continue)), d.url ?: "https://…/mcp", texts.get(R.string.ui_cg_c_continue), mono = true)
        }, 16)
        content.put(body(views.bold(texts.get(R.string.ui_fs_guide_next, texts.get(R.string.ui_cg_c_confirm), texts.get(R.string.ui_cg_c_connect)))), 12)
        startingLine(d)?.let { content.put(small(it), 12) }
        main(texts.get(R.string.ui_conn_btn_copy_open), enabled = d.facts.https) { flow.paste(d.facts); changed() }
        footNote(texts.get(R.string.ui_cg_s3_five))
        link(texts.get(R.string.ui_cg_stuck)) { flow.stuck(); changed() }
    }

    private fun Kit.visitStep(d: Data) {
        heading(texts.get(R.string.ui_cg_s4_title), texts.get(R.string.ui_cg_s4_lead))
        val host = d.public?.removePrefix("https://")?.trimEnd('/')
        val line = startingLine(d)
        if (line != null) content.put(small(line), 14)
        else if (host != null) content.put(labelled(texts.get(R.string.ui_cg_s4_mine), host), 14)
        content.put(picture(texts.get(R.string.ui_cg_s4_browser)) {
            browser(host ?: "…") {
                add(text(texts.get(R.string.ui_cg_n_about), 16f, ink, 700))
                add(small(host ?: "…"), top = 4)
                add(fake(texts.get(R.string.ui_cg_n_visit)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL })
            }
        }, 14)
        content.put(body(texts.get(R.string.ui_cg_s4_warn)), 12)
        waitRow()
        main(texts.get(R.string.ui_cg_s4_btn)) { flow.visited(); changed() }
        link(texts.get(R.string.ui_cg_stuck)) { flow.stuck(); changed() }
    }

    private fun Kit.digitsStep(d: Data) {
        heading(texts.get(R.string.ui_cg_s5_title), texts.get(R.string.ui_cg_s5_lead))
        val host = d.public?.removePrefix("https://")?.trimEnd('/') ?: "…"
        startingLine(d)?.let { content.put(small(it), 12) }
        content.put(picture(texts.get(R.string.ui_cg_s5_browser)) {
            browser(host) {
                add(text(texts.get(R.string.ui_cg_s5_page), 15f, ink, 700))
                add(text("4 8 2 7", 30f, ink, 700, center = true), top = 6) // 고정된 예시 — 진짜 4자리는 보이거나 기록하지 않는다
                add(fake(texts.get(R.string.ui_cg_s5_page_btn)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
            add(small(texts.get(R.string.ui_cg_s5_pops), center = true), top = 8)
            add(text(texts.get(R.string.ui_cg_s5_win), 14f, ink, 700, center = true), top = 8)
            add(text("4 8 2 7", 24f, ink, 700, center = true), top = 4)
            add(fake(texts.get(R.string.ui_cg_s5_win_btn)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8); gravity = Gravity.CENTER_HORIZONTAL })
        }, 14)
        content.put(body(texts.get(R.string.ui_cg_s5_alert, texts.get(R.string.ui_cg_s5_win))), 12)
        waitRow()
        main(texts.get(R.string.ui_cg_stuck), outline = true) { flow.stuck(); changed() }
    }

    private fun Kit.waitRow() {
        val line = text(ConnectGuideFlow.waitLine(texts, services.connectWindow.remainingMs()), 14f, vio, 600, center = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE // 남은 시간은 저절로 읽지 않는다
        }
        waitText = line
        footer.put(line, 0)
    }

    private fun Kit.donePage(d: Data) {
        content.put(centered(text("✓", 34f, accInk, 700).apply { gravity = Gravity.CENTER; background = shape(vio, 40) }, 76, 76), 40)
        heading(texts.get(R.string.ui_cg_done_title), null)
        (titleView as? TextView)?.gravity = Gravity.CENTER_HORIZONTAL
        // 처음 안내에서 왔으면 해 볼 말은 끝 화면에서 보이고 여기서는 [다음]만
        if (intent.getStringExtra(From.EXTRA) == From.ONBOARDING) {
            content.put(small(texts.get(R.string.ui_cg_done_off), center = true), 14)
            main(texts.get(R.string.ui_common_next)) {
                startActivity(
                    Intent(this@ConnectGuideActivity, OnboardingActivity::class.java)
                        .putExtra(OnboardingActivity.EXTRA_GOTO, OnboardingActivity.GOTO_FINISH)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
                finish()
            }
            return
        }
        content.put(body(texts.get(R.string.ui_cg_done_lead), center = true), 8)
        val says = listOfNotNull(
            R.string.ui_cg_done_say,
            R.string.ui_cg_done_say_alarm.takeIf { !d.viewOnly }, // "보기만"에서는 알람을 맞출 수 없다
            R.string.ui_cg_done_say_notice,
        )
        says.forEachIndexed { i, id -> content.put(card(text(texts.get(id), 15.5f, ink, 600)), if (i == 0) 18 else 10) }
        content.put(small(texts.get(R.string.ui_cg_done_off), center = true), 14)
        main(texts.get(R.string.ui_home_btn_open_claude)) {
            if (!Browser.openClaude(this@ConnectGuideActivity)) Grants.toast(this@ConnectGuideActivity, texts.get(R.string.ui_home_toast_claude_failed))
        }
        link(texts.get(R.string.ui_cn_accept_close)) { finish() }
    }

    private fun Kit.troublePage(d: Data) {
        val changedTitle = texts.get(R.string.ui_cn_changed_title)
        when (flow.page) {
            Page.STEPS -> {}
            Page.STUCK_LIST -> {
                heading(texts.get(R.string.ui_cg_t_title), texts.get(R.string.ui_cg_t_lead))
                val closed = texts.get(R.string.ui_cg_t1_page, texts.get(R.string.ui_cn_accept))
                fun row(title: String, sub: String, to: Page) = views.row(title, sub, chevron = true) { flow.pick(to); changed() }.view
                content.put(views.group(
                    row(texts.get(R.string.ui_cg_t1_title), texts.get(R.string.ui_cg_t1_sub, closed), Page.STUCK_TIME),
                    row(texts.get(R.string.ui_cg_t2_title), texts.get(R.string.ui_cg_t2_sub), Page.STUCK_LOGIN),
                    row(changedTitle, texts.get(R.string.ui_cg_t3_sub), Page.STUCK_ADDRESS),
                ), 18)
                main(texts.get(R.string.ui_cg_t_back), outline = true) { flow.resume(); changed() }
            }
            Page.STUCK_TIME -> {
                heading(texts.get(R.string.ui_cg_t1_title), texts.get(R.string.ui_cg_t1_lead))
                numbered(texts.get(R.string.ui_cg_t1_1), texts.get(R.string.ui_cg_t1_2), texts.get(R.string.ui_cg_t1_3, texts.get(R.string.ui_cg_c_connect)))
                val host = d.public?.removePrefix("https://")?.trimEnd('/') ?: "…"
                content.put(picture(texts.get(R.string.ui_cg_t1_browser)) {
                    browser("$host  ↻") { add(text(texts.get(R.string.ui_cg_t1_page, texts.get(R.string.ui_cn_accept)), 15f, ink, 700)) }
                }, 14)
                startingLine(d)?.let { content.put(small(it), 12) }
                main(texts.get(R.string.ui_cg_t1_btn), enabled = d.facts.https) { flow.reopen(d.facts); changed() }
            }
            Page.STUCK_LOGIN -> {
                heading(texts.get(R.string.ui_cg_t2_title), texts.get(R.string.ui_cg_t2_lead))
                numbered(
                    texts.get(R.string.ui_cg_t2_1, texts.get(R.string.ui_cg_c_login)),
                    texts.get(R.string.ui_cg_t2_2, texts.get(R.string.ui_cg_c_connect)),
                    texts.get(R.string.ui_cg_t2_3),
                )
                content.put(picture(texts.get(R.string.ui_cg_t2_where)) {
                    add(text("Errandy", 15f, ink, 700))
                    add(small(texts.get(R.string.ui_cg_c_off)))
                    add(fake(texts.get(R.string.ui_cg_c_connect)), LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
                }, 14)
                startingLine(d)?.let { content.put(small(it), 12) }
                footNote(texts.get(R.string.ui_cg_t2_note))
                main(texts.get(R.string.ui_cg_t2_btn), enabled = d.facts.https) { flow.loginAgain(d.facts); changed() }
            }
            Page.STUCK_ADDRESS -> {
                heading(changedTitle, texts.get(R.string.ui_cg_t3_lead))
                numbered(texts.get(R.string.ui_cg_t3_1, texts.get(R.string.ui_cg_c_remove)), texts.get(R.string.ui_cg_t3_2))
                content.put(picture(texts.get(R.string.ui_cg_t3_where)) {
                    add(text("Errandy  ⋮", 15f, ink, 700))
                    add(fake(texts.get(R.string.ui_cg_c_remove)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8); gravity = Gravity.END })
                }, 14)
                d.url?.let { content.put(labelled(texts.get(R.string.ui_cg_t3_new), it), 12) }
                startingLine(d)?.let { content.put(small(it), 12) }
                footNote(texts.get(R.string.ui_cg_opens5))
                main(texts.get(R.string.ui_cn_changed_btn), enabled = d.facts.https) {
                    if (flow.newAddress(d.facts)) {
                        copied = true
                        setResult(RESULT_OK) // 연결 화면의 "주소가 바뀌었어요" 카드를 내린다
                    }
                    changed()
                }
            }
        }
    }

    private fun Kit.numbered(vararg lines: String) {
        lines.forEachIndexed { i, s ->
            val row = LinearLayout(this@ConnectGuideActivity)
            row.addView(number(i + 1), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
            row.addView(text(views.bold(s), 15f), LinearLayout.LayoutParams(0, -2, 1f))
            content.put(row, if (i == 0) 16 else 12)
        }
    }

    private fun Kit.number(n: Int): TextView = text("$n", 12.5f, accInk, 700).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(vio) }
    }

    private fun Kit.labelled(label: String, value: String): View = card(
        small(label),
        text(value, 14f, ink, 600).apply { typeface = Typeface.MONOSPACE },
        gap = 2,
    )

    // ---- 예시 그림: 점선 테두리에 "예시" 표. 그림 속 단추는 색을 채우지 않고 눌리지 않는다. 토크백에는 초점 하나.

    private fun Kit.picture(caption: String, build: LinearLayout.() -> Unit): View {
        val box = LinearLayout(this@ConnectGuideActivity).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this@ConnectGuideActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(texts.get(R.string.ui_cg_example), 11.5f, ink, 700).apply {
            background = dashed()
            setPadding(dp(8), dp(2), dp(8), dp(2))
        })
        head.addView(small(caption), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        box.addView(head)
        val inside = LinearLayout(this@ConnectGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = dashed()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            build()
        }
        box.addView(inside, match(inside, 6))
        val spoken = StringBuilder()
        collect(box, spoken)
        for (i in 0 until box.childCount) box.getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        box.isFocusable = true
        box.isScreenReaderFocusable = true
        box.contentDescription = spoken.toString()
        return box
    }

    private fun collect(v: View, out: StringBuilder) {
        if (v is TextView && v.text.isNotBlank()) out.append(v.text).append(". ")
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
    }

    private fun Kit.dashed(): GradientDrawable = GradientDrawable().apply {
        setColor(bg)
        cornerRadius = dp(14).toFloat()
        setStroke(dp(1), line, dp(5).toFloat(), dp(4).toFloat())
    }

    private fun LinearLayout.add(v: View, top: Int = 0) {
        addView(v, kit.match(v, top))
    }

    private fun LinearLayout.add(v: View, lp: LinearLayout.LayoutParams) {
        addView(v, lp)
    }

    /** 그림 속 단추: 테두리만. */
    private fun Kit.fake(label: String): TextView = text("▸ $label", 13.5f, ink, 700, center = true).apply {
        background = shape(card, 12, line, 2)
        setPadding(dp(14), dp(7), dp(14), dp(7))
    }

    private fun LinearLayout.browser(address: String, build: LinearLayout.() -> Unit) = with(kit) {
        val frame = LinearLayout(this@ConnectGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(card, 12, line)
            setPadding(dp(10), dp(8), dp(10), dp(12))
        }
        frame.add(small(address).apply { background = shape(bg, 20, line); setPadding(dp(10), dp(3), dp(10), dp(3)) })
        val page = LinearLayout(this@ConnectGuideActivity).apply { orientation = LinearLayout.VERTICAL; build() }
        frame.add(page, 10)
        add(frame)
    }

    /** 1단계 그림: 방식 카드 흉내. */
    private fun LinearLayout.method(name: String, tag: String, sub: String, on: Boolean) = with(kit) {
        val frame = LinearLayout(this@ConnectGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(card, 14, if (on) vio else line)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        frame.add(text("$name  ·  $tag", 14.5f, ink, 700))
        frame.add(small(sub), 2)
        add(frame, if (childCount == 0) 0 else 8)
    }

    /** 3단계 그림 한 칸. */
    private fun LinearLayout.tap(n: Int, title: String, where: String, button: String, mono: Boolean = false) = with(kit) {
        val frame = LinearLayout(this@ConnectGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(card, 12, line)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val head = LinearLayout(this@ConnectGuideActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(number(n), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        head.addView(text(title, 14f, ink, 700), LinearLayout.LayoutParams(0, -2, 1f))
        frame.add(head)
        val at = text(where, if (mono) 11.5f else 13f, sub).apply { if (mono) typeface = Typeface.MONOSPACE }
        val press = fake(button)
        // 글씨가 크면 단추를 아래 줄로
        if (resources.configuration.fontScale >= 1.25f) {
            frame.add(at, 6)
            frame.add(press, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); gravity = Gravity.END })
        } else {
            val row = LinearLayout(this@ConnectGuideActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(at, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            row.addView(press, LinearLayout.LayoutParams(-2, -2))
            frame.add(row, 6)
        }
        add(frame, if (childCount == 0) 0 else 8)
    }

    companion object {
        /** 값 [START_ADDRESS_CHANGED]면 막혔을 때의 "주소가 바뀌었어요" 쪽부터(3.1). */
        const val EXTRA_START = "start"
        const val START_ADDRESS_CHANGED = "address_changed"
        private const val KEY_PAGE = "page"
        private const val KEY_CARD = "card"
        private const val KEY_DONE = "done"
        private const val KEY_COPIED = "copied"
    }
}
