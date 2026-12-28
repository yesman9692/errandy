package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.platform.AccUpdateWatch
import io.github.yesman9692.errandy.ui.core.FingerprintBox
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.BigStyle
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.core.HomeAction
import io.github.yesman9692.errandy.ui.core.HomeInput
import io.github.yesman9692.errandy.ui.core.HomeRow
import io.github.yesman9692.errandy.ui.core.RowIcon
import io.github.yesman9692.errandy.ui.core.Tone
import io.github.yesman9692.errandy.ui.core.HomeView
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.Browser
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit
import io.github.yesman9692.errandy.ui.widget.RingView
import io.github.yesman9692.errandy.ui.widget.RobotFaceView

/**
 * 홈 화면(런처). :ui에서 유일하게 비서 허용 표식([R.id.own_screen])을 붙인다(설계서 7.5).
 * 누를 수 있는 뷰는 [actionView]에서만 만들고, 모두 `OwnUiCatalog`의 id를 가진다. 사람 전용 요소는 [R.id.own_sensitive]로 감싼다.
 */
class HomeActivity : UiActivity() {
    private lateinit var prefs: Prefs
    private lateinit var ring: RingView
    private lateinit var face: RobotFaceView
    private lateinit var dynamic: LinearLayout
    /** 긴급 정지만 두는 아래 고정 막대 — 스크롤 밖이라 배너가 몇 개든, 글자가 커도 늘 같은 자리. */
    private lateinit var stopBar: FrameLayout
    private var shown: HomeView? = null
    /** 마지막으로 읽은 상태. */
    private var last: HomeInput? = null
    /** 글자만 바꿀 때 쓰는 손잡이(남은 시간 등). 화면을 다시 만들 때마다 새로 채운다. */
    private val labelViews = HashMap<String, TextView>()
    private val valueViews = HashMap<String, TextView>()
    /** 아직 안 돌아온 켜기·끄기 요청 수. */
    private var inFlight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        build()
        if (savedInstanceState == null && !prefs.onboardingDone && !offeredOnboarding) {
            offeredOnboarding = true
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
    }

    private fun build() = with(kit) {
        val column = LinearLayout(this@HomeActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(28))
        }
        val mark = gradientText(text("Errandy", 24f, ink, 300, center = true)).apply { letterSpacing = 0.06f }
        column.addView(mark, match(mark))

        ring = RingView(this@HomeActivity)
        face = RobotFaceView(this@HomeActivity)
        // 낮은 화면에서는 다섯 줄과 [긴급 정지]가 함께 보이게 고리를 줄인다(spec-first-use 2.4)
        val small = resources.configuration.screenHeightDp < TALL_DP
        val size = if (small) 150 else 232
        val stage = FrameLayout(this@HomeActivity).apply {
            addView(ring, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
            addView(face, FrameLayout.LayoutParams(dp(132 * size / 232), dp(89 * size / 232), Gravity.CENTER))
        }
        column.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(size + 8)).apply { topMargin = dp(6) })

        dynamic = LinearLayout(this@HomeActivity).apply { orientation = LinearLayout.VERTICAL }
        column.addView(dynamic, match(dynamic))

        val scroll = ScrollView(this@HomeActivity).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // 바닥 장치: 상태 읽기를 기다리지 않고 화면을 만들 때 바로 둔다
        val stop = HomeAction("home_emergency_stop", Home.emergencyStopLabel(texts))
        stopBar = FrameLayout(this@HomeActivity).apply {
            setPadding(dp(22), dp(8), dp(22), dp(10))
            addView(actionView(stop, pill(stop.label, Kit.Style.DANGER)))
        }
        val root = LinearLayout(this@HomeActivity).apply {
            id = R.id.own_screen
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            orientation = LinearLayout.VERTICAL
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(stopBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        applyInsets(root)
        setContentView(root)
    }

    /** 백그라운드에서 부른다. */
    private fun read(): HomeInput {
        val channel = services.serverSetup.channelState()
        if (channel is ChannelState.Up && channel.kind == ChannelKind.CLOUDFLARE_QUICK && prefs.seenQuickUrl == null) {
            prefs.seenQuickUrl = channel.publicBaseUrl
        }
        val checklist = Grants.summary(this, services)
        // '설정 점검'에서 필수를 마친 경우에도 온보딩이 다시 뜨지 않게(L-7)
        if (checklist.ready) prefs.onboardingDone = true
        return HomeInput(
            safety = services.safetyStatus.snapshot(),
            server = services.serverSetup.serverState(),
            channel = channel,
            clients = services.clients.list().size,
            windowMs = services.connectWindow.remainingMs(),
            usage = services.tunnel.usage(),
            checklist = checklist,
            addressChanged = Home.addressChanged(channel, prefs.seenQuickUrl),
            accAfterUpdate = AccUpdateWatch.afterUpdate(this, PermKey.ACCESSIBILITY !in checklist.pendingRequired),
            consentWaiting = consentWaiting(),
        )
    }

    /** 연결 요청이 오고 끝나는 것은 알려 주는 리스너가 없어 1초마다 본다. */
    override fun onTick() {
        val seen = last ?: return
        if (seen.consentWaiting != consentWaiting()) refresh()
    }

    override fun refresh() = load(::read) { input ->
        last = input
        show(Home.view(texts, input))
    }

    private fun show(v: HomeView) {
        val old = shown
        if (v == old) return
        shown = v
        // 글자만 달라졌으면 뷰를 다시 만들지 않는다 — 비서가 읽는 중에 화면이 갈리지 않게
        if (old != null && old.shape() == v.shape()) {
            v.notice?.let { labelViews[it.id]?.text = it.label }
            v.actions.forEach { a -> labelViews[a.id]?.text = a.label }
            v.rows.forEach { r -> r.value?.let { valueViews[r.action.id]?.text = it } }
            return
        }
        ring.setMood(v.mood)
        face.setMood(v.mood)
        render(v)
        // 띠가 생기거나 없어지면 아래가 밀린다. [긴급 정지]는 고정이라 그대로 눌린다
        if (old != null && old.consentNotice != v.consentNotice) ignoreTouches(except = stopBar)
        // 사람 전용 단추가 투명한 채 눌리는 시간을 늘리지 않게 옛 박자(짧은 지연·짧은 등장)를 쓴다
        if (old == null) kit.rise((0 until dynamic.childCount).map { dynamic.getChildAt(it) }, startDelay = 0, step = 60, duration = 420, interpolator = Kit.EASE)
    }

    private fun render(v: HomeView) = with(kit) {
        dynamic.removeAllViews()
        labelViews.clear()
        valueViews.clear()
        fun put(view: View, top: Int = 10) = dynamic.addView(view, match(view, top))

        put(text(v.headline, 24f, ink, 300, center = true), 2)
        put(small(v.subline, center = true), 4)
        // 지문 없이 돈이 나갈 수 있으면 다른 알림보다 먼저, 닫는 단추 없이(13.4)
        v.fingerprints?.let { put(fingerprintBox(it), 16) }
        // 알림 띠는 많아야 하나, 누르면 [연결]로(HR-FR-42)
        v.notice?.let { n ->
            val band = banner(n.label + "  ›", danger = false).also { labelViews[n.id] = it }
            val guarded = actionView(n, band)
            // 가린 줄 표식: K33이 켜져 있어도 Claude가 이 띠의 글을 읽지 못한다
            val shownBand = if (!v.consentNotice) guarded else FrameLayout(this@HomeActivity).apply {
                id = R.id.own_masked
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                addView(guarded)
            }
            put(shownBand, if (v.fingerprints == null) 16 else 10)
        }
        stopBar.visibility = if (v.emergencyStop != null) View.VISIBLE else View.GONE

        // 큰 단추는 늘 하나(4.1 표)
        val style = if (v.bigStyle == BigStyle.WHITE) Kit.Style.OUTLINE else Kit.Style.PRIMARY
        put(actionView(v.big, pill(v.big.label, style, v.big.enabled).also { labelViews[v.big.id] = it }), if (v.notice == null && v.fingerprints == null) 18 else 10)

        // 메뉴는 늘 다섯 줄, 같은 자리(HR-FR-40)
        val menu = LinearLayout(this@HomeActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(card, 22, line)
        }
        v.rows.forEachIndexed { i, r ->
            if (i > 0) menu.addView(View(this@HomeActivity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(64) })
            menu.addView(menuRow(r), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        put(menu, 18)
        v.selfUiNote?.let { put(small(it, center = true), 12) }
    }

    /**
     * 빨간 상자(시안 34). 글을 누르면 맡길 정도 화면, [다시 켜기]는 조이는 동작이라 지문 없이 셋을 모두 켠다.
     * 글자를 키운 폰에서는 단추가 글 밑으로 간다. 단추는 `OwnUiCatalog`의 사람 전용이라 Claude는 누르지 못한다.
     */
    private fun fingerprintBox(box: FingerprintBox): View = with(kit) {
        val large = resources.configuration.fontScale > 1.15f
        val words = LinearLayout(this@HomeActivity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            addView(text(box.title, 15f, warn, 700))
            addView(text(box.line, 13f, ink), match(this, 2))
        }
        val button = text(box.restore.label, 14f, card, 700, center = true).apply {
            background = shape(warn, 999)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isFocusable = true
        }
        val open = actionView(HomeAction("home_level_open", box.title), words)
        val guarded = actionView(box.restore, button)
        val body = LinearLayout(this@HomeActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            val alert = android.widget.ImageView(this@HomeActivity).apply {
                setImageResource(R.drawable.ui_ic_alert); setColorFilter(warn)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(alert, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            addView(open, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        LinearLayout(this@HomeActivity).apply {
            orientation = if (large) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape((warn and 0x00FFFFFF) or 0x1F000000, 18, warn)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (large) {
                addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(guarded, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            } else {
                addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(guarded, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
            }
        }
    }

    /** 메뉴 한 줄: 작은 그림, 이름, 오른쪽 글, ›. */
    private fun menuRow(r: HomeRow): View = with(kit) {
        val iconRes = when (r.icon) {
            RowIcon.LEVEL -> R.drawable.ui_ic_menu_tune
            RowIcon.APPS -> R.drawable.ui_ic_menu_apps
            RowIcon.LINK -> R.drawable.ui_ic_menu_link
            RowIcon.CLOCK -> R.drawable.ui_ic_menu_clock
            RowIcon.CHECK -> R.drawable.ui_ic_menu_check
        }
        val tile = FrameLayout(this@HomeActivity).apply {
            background = shape(color(R.color.ui_vglow), 14)
            addView(
                android.widget.ImageView(this@HomeActivity).apply { setImageResource(iconRes); setColorFilter(vio) },
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
            )
        }
        val label = text(r.action.label, 16f, ink, 500).also { labelViews[r.action.id] = it }
        val value = r.value?.let { v ->
            text(v, 13.5f, when (r.tone) { Tone.ACCENT -> vio; Tone.WARN -> acc; Tone.DANGER -> warn; Tone.PLAIN -> sub }, if (r.tone == Tone.PLAIN) 400 else 600).also { valueViews[r.action.id] = it }.apply {
                // 오른쪽 글이 길면 이름("Connection")이 낱말 가운데서 끊긴다: 이름의 가장 긴 낱말 자리를 남기고 오른쪽 글을 접는다
                val word = r.action.label.split(' ').maxOf { label.paint.measureText(it) }.toInt() + 1
                maxWidth = (dp(resources.configuration.screenWidthDp - ROW_FIXED_DP) - word).coerceAtLeast(dp(64))
                gravity = Gravity.END
            }
        }
        val chevron = android.widget.ImageView(this@HomeActivity).apply { setImageResource(R.drawable.ui_ic_menu_chevron); setColorFilter(sub) }
        val line = LinearLayout(this@HomeActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(10), dp(12))
            addView(tile, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            value?.let { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) }) }
            addView(chevron, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(4) })
        }
        actionView(r.action, line)
    }

    /** 글자(띠·단추 이름)를 뺀 화면의 뼈대. 같으면 글자만 바꾸면 된다. */
    private fun HomeView.shape() = listOf(mood, headline, subline, notice?.id, big.id to big.enabled, bigStyle, rows.map { it.action.id to it.value.isNullOrEmpty() }, accepting, selfUiNote, emergencyStop != null, fingerprints, consentNotice)

    /** 누를 수 있는 요소를 만드는 유일한 곳. */
    private fun actionView(action: HomeAction, view: View): View {
        view.id = viewId(action.id)
        view.isEnabled = action.enabled
        view.setOnClickListener { onAction(action.id) }
        if (!Home.isSensitive(action.id)) return view
        // 표식 뷰는 접근성 나무에 꼭 남아야 비서가 눌렀을 때 거부된다
        return FrameLayout(this).apply {
            id = R.id.own_sensitive
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun viewId(name: String): Int = when (name) {
        "home_server_toggle" -> R.id.home_server_toggle
        "home_channel_change" -> R.id.home_channel_change
        "home_resume_from_stop" -> R.id.home_resume_from_stop
        "home_notice_open" -> R.id.home_notice_open
        "home_activity_open" -> R.id.home_activity_open
        "home_checklist_open" -> R.id.home_checklist_open
        "home_emergency_stop" -> R.id.home_emergency_stop
        "home_open_claude" -> R.id.home_open_claude
        "home_level_open" -> R.id.home_level_open
        "home_fingerprint_restore" -> R.id.home_fingerprint_restore
        "home_settings_open" -> R.id.home_settings_open
        "home_connect_guide" -> R.id.home_connect_guide
        "home_app_access_open" -> R.id.home_app_access_open
        else -> error("등록되지 않은 홈 요소: $name")
    }

    private fun onAction(id: String) {
        when (id) {
            "home_emergency_stop" -> services.safetyStatus.emergencyStop()
            "home_server_toggle" -> toggleServer()
            // 정지 풀기는 안전 설정 화면을 열고 거기서 사람이 한 번 더 누른다(HR-FR-22)
            "home_resume_from_stop" -> Grants.openSafetyScreen(this, services, SafetyScreen.POLICY_SETTINGS)
            "home_open_claude" -> openClaude()
            // [맡길 정도]는 :safety의 맡길 정도 화면을 바로 연다(HR-FR-26)
            "home_level_open" -> Grants.openSafetyScreen(this, services, SafetyScreen.LEVEL)
            // 조이는 동작이라 지문 없이 셋을 모두 켠다(13.4)
            "home_fingerprint_restore" -> {
                services.safetyStatus.restoreFingerprints()
                Grants.toast(this, texts.get(R.string.ui_hm_fp_restored))
            }
            "home_channel_change" -> startActivity(Intent(this, ConnectActivity::class.java))
            "home_notice_open" ->
                if (shown?.consentNotice == true) services.pendingConsent.open() else startActivity(Intent(this, ConnectActivity::class.java))
            "home_connect_guide" -> connectGuide()
            "home_app_access_open" -> Grants.openSafetyScreen(this, services, SafetyScreen.APP_ACCESS)
            "home_activity_open" -> startActivity(Intent(this, ActivityLogActivity::class.java))
            "home_checklist_open" -> startActivity(Intent(this, ChecklistActivity::class.java))
            "home_settings_open" -> startActivity(Intent(this, SettingsActivity::class.java))
        }
        refresh()
    }

    private fun toggleServer() {
        if (!Channels.acceptsRequest(last?.channel ?: ChannelState.Off, inFlight > 0)) return
        inFlight++
        val setup = services.serverSetup
        Background.run({
            // 켜져 있거나 여는 중이면 끄기(= 취소), 아니면 저장된 설정으로 켜기
            val on = setup.channelState() is ChannelState.Starting || setup.serverState() is ServerState.Running
            val cfg = setup.savedConfig()
            when {
                on -> setup.stopAll()
                cfg != null -> setup.apply(cfg)
            }
            on || cfg != null
        }) { r ->
            inFlight--
            if (isDestroyed) return@run
            if (r.isFailure) Grants.toast(this, texts.get(R.string.ui_home_toast_server_failed))
            else if (r.getOrNull() == false) startActivity(Intent(this, ConnectActivity::class.java))
            refresh()
        }
    }

    /** 화면을 열 뿐이다: 누르는 것만으로 서버나 새 연결 5분이 열리지 않는다. 같은 와이파이 방식은 따라 하기가 없다. */
    private fun connectGuide() {
        Background.run({ services.serverSetup.savedConfig()?.kind }) { r ->
            if (isDestroyed) return@run
            val screen = if (r.getOrNull() == ChannelKind.WIFI) ConnectActivity::class.java else ConnectGuideActivity::class.java
            startActivity(Intent(this, screen))
        }
    }

    private fun openClaude() {
        if (!Browser.openClaude(this)) Grants.toast(this, texts.get(R.string.ui_home_toast_claude_failed))
    }

    companion object {
        /** :safety `ClaudeApp.CANDIDATES`와 같은 값. 매니페스트 <queries>에도 있다. */
        const val CLAUDE_PACKAGE = Browser.CLAUDE_PACKAGE
        /** 이보다 낮은 화면에서는 작은 고리. */
        private const val TALL_DP = 840
        /** 메뉴 줄에서 글이 아닌 너비: 화면 여백 44, 줄 여백 24, 그림 40, 사이 12·8·4, 화살표 20. */
        private const val ROW_FIXED_DP = 152
        private var offeredOnboarding = false
    }
}
