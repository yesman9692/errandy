package io.github.yesman9692.errandy.ui.screens

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.AutoBlockNote
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.Consent
import io.github.yesman9692.errandy.ui.core.LevelInfo
import io.github.yesman9692.errandy.ui.core.Levels
import io.github.yesman9692.errandy.ui.core.MethodPick
import io.github.yesman9692.errandy.ui.core.Onboarding
import io.github.yesman9692.errandy.ui.core.Onboarding.AccessPage
import io.github.yesman9692.errandy.ui.core.Onboarding.ConnectAction
import io.github.yesman9692.errandy.ui.core.Onboarding.Ending
import io.github.yesman9692.errandy.ui.core.PermItem
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.Step
import io.github.yesman9692.errandy.ui.core.Tutorial
import io.github.yesman9692.errandy.ui.core.UnknownSourcesNote
import io.github.yesman9692.errandy.ui.platform.Browser
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.NameTagRow
import io.github.yesman9692.errandy.ui.widget.AuroraView
import io.github.yesman9692.errandy.ui.widget.Kit
import io.github.yesman9692.errandy.ui.widget.RobotFaceView

/**
 * 첫 설치 안내(docs/spec-first-use.md 2~5절). 표식이 없어 비서에게 보호 화면이다.
 * 느슨하게 바꾸는 것(맡길 정도·다룰 앱)은 안전 코어 화면을 열 뿐이다. 연결 단계는 카드를 고를 뿐 아무것도 켜지 않는다.
 */
class OnboardingActivity : UiActivity() {
    private lateinit var prefs: Prefs
    private lateinit var aurora: AuroraView
    private lateinit var progress: View
    private lateinit var topLabel: android.widget.TextView
    private lateinit var topSkip: android.widget.TextView
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    /** 이번에 그린 화면의 [나중에 할게요]를 오른쪽 위에 둔다. */
    private var skipOnTop = false
    private var moreBar: View? = null
    /** 끝 화면의 단추 칸: 아래에 고정하고 위쪽만 스크롤한다(spec-install 6절). */
    private lateinit var footer: LinearLayout
    private var shownEnding: Ending? = null
    /** 끝 화면에서 펼친 카드(늘 접힌 채로 시작). */
    private val unfolded = HashSet<Int>()
    private val views by lazy { ConnectViews(kit) }
    private var index = 0
    private var steps = Onboarding.steps(false)
    private var lockMissing = false
    private var shownKey: Any? = null
    private var animated: Any? = null
    private var previewLevel = SafetyLevels.RECOMMENDED
    /** 안전 화면에 넘긴 단계(눌러 본 적이 없으면 null). */
    private var requestedLevel: Int? = null
    /** 앱 고르기를 열었다 — 저장하고 돌아오면 한 번 넘어간다. */
    private var appsRequested = false
    private var consented = false
    private var still = false
    /** 알림 읽기의 설명 쪽을 보는 중. */
    private var alertsPage = false
    private var alertsTried = false
    private var choice = MethodPick.Choice()
    private var state: State? = null
    /** 처음 읽은 뒤 "끝내지 못한 첫 단계"로 맞춘다. */
    private var needResume = false
    private var reveal: Kit.Reveal? = null

    private data class State(
        val granted: Map<PermKey, Boolean>,
        val level: Int,
        val customized: Set<String>,
        val inPlanTap: Boolean,
        val channel: ChannelState,
        val saved: ChannelKind?,
        val supported: Set<ChannelKind>,
        val serverOn: Boolean,
        val oauth: Boolean,
        val pcToken: Boolean,
        val pcUsed: Boolean,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val s = savedInstanceState
        lockMissing = s?.getBoolean(KEY_LOCK) ?: !getSystemService(KeyguardManager::class.java).isDeviceSecure
        steps = Onboarding.steps(lockMissing)
        index = s?.getInt(KEY_INDEX) ?: 0
        needResume = s == null
        requestedLevel = s?.getInt(KEY_LEVEL, 0)?.takeIf { it > 0 }
        requestedLevel?.let { previewLevel = it }
        appsRequested = s?.getBoolean(KEY_APPS) ?: false
        consented = s?.getBoolean(KEY_CONSENTED) ?: false
        still = s?.getBoolean(KEY_STILL) ?: false
        alertsPage = s?.getBoolean(KEY_ALERTS_PAGE) ?: false
        alertsTried = s?.getBoolean(KEY_ALERTS_TRIED) ?: false
        s?.getString(KEY_CARD)?.let { name -> MethodPick.Card.values().firstOrNull { it.name == name }?.let { choice = MethodPick.select(choice, it) } }
        choice = choice.copy(open = MethodPick.Card.values().filter { it.name in s?.getStringArrayList(KEY_OPEN).orEmpty() }.toSet())
        build()
        handleGoto(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleGoto(intent)
    }

    /** 따라 하기의 [다음]으로 돌아왔다 → 끝 화면. */
    private fun handleGoto(i: Intent) {
        if (i.getStringExtra(EXTRA_GOTO) != GOTO_FINISH) return
        i.removeExtra(EXTRA_GOTO)
        needResume = false
        index = steps.indexOf(Step.FINISH)
        shownKey = null
    }

    override fun onDestroy() {
        reveal?.cancel()
        reveal = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_INDEX, index)
        outState.putBoolean(KEY_LOCK, lockMissing)
        requestedLevel?.let { outState.putInt(KEY_LEVEL, it) }
        outState.putBoolean(KEY_APPS, appsRequested)
        outState.putBoolean(KEY_CONSENTED, consented)
        outState.putBoolean(KEY_STILL, still)
        outState.putBoolean(KEY_ALERTS_PAGE, alertsPage)
        outState.putBoolean(KEY_ALERTS_TRIED, alertsTried)
        if (choice.picked) outState.putString(KEY_CARD, choice.selected?.name)
        outState.putStringArrayList(KEY_OPEN, ArrayList(choice.open.map { it.name }))
    }

    private fun build() = with(kit) {
        aurora = AuroraView(this@OnboardingActivity)
        content = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(28))
        }
        scroll = ScrollView(this@OnboardingActivity).apply {
            isFillViewport = true
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        progress = View(this@OnboardingActivity).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(vio, acc))
                .apply { cornerRadius = dp(2).toFloat() }
            pivotX = 0f
        }
        topLabel = small("")
        topSkip = pill(texts.get(R.string.ui_fs_skip), Kit.Style.LINK)
        val topRow = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(24), dp(4), dp(10), 0)
            addView(topLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(topSkip)
        }

        footer = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateMore() }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> content.post { updateMore() } }

        val frame = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
            addView(topRow)
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(footer)
        }
        applyInsets(frame)
        val root = FrameLayout(this@OnboardingActivity).apply {
            setBackgroundColor(bg)
            addView(aurora, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(frame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
    }

    override fun refresh() = load({
        val snap = services.safetyStatus.snapshot()
        val clients = services.clients.list()
        val bearer = clients.filter { it.kind == ClientKind.BEARER }
        State(
            granted = Grants.read(this, services),
            level = snap.level,
            customized = snap.customized,
            inPlanTap = snap.inPlanTap,
            channel = services.serverSetup.channelState(),
            saved = services.serverSetup.savedConfig()?.kind,
            supported = services.tunnel.supported(),
            serverOn = services.serverSetup.serverState() is ServerState.Running,
            oauth = clients.any { it.kind == ClientKind.OAUTH },
            pcToken = bearer.isNotEmpty(),
            pcUsed = bearer.any { it.lastUsedAtMs != null },
        )
    }) {
        state = it
        if (needResume) {
            needResume = false
            index = Onboarding.resume(steps, prefs.onbStep, prefs.takeFurthestStep(), it.granted, Build.VERSION.SDK_INT)
        }
        choice = MethodPick.refresh(choice, it.channel, it.saved, it.supported)
        draw()
    }

    /** PC에서 붙여넣기를 기다리는 끝 화면은 접속하면 저절로 바뀐다(2.3). */
    override fun onTick() {
        if (shownEnding == Ending.WAITING_PC) refresh()
    }

    private fun accessPage(s: State): AccessPage =
        Onboarding.accessPage(s.granted[PermKey.ACCESSIBILITY] == true, consented, still, prefs.accHelp, Build.VERSION.SDK_INT)

    /** 알림 읽기를 열어 봤는데도 꺼져 있으면(13 이상) 같은 "막혔을 때" 쪽을 쓴다. */
    private fun alertsBlocked(s: State): AccessPage? {
        if (!alertsTried || Build.VERSION.SDK_INT < 33 || s.granted[PermKey.NOTIFICATION_ACCESS] == true) return null
        return Onboarding.accessPage(false, true, still, prefs.accHelp, Build.VERSION.SDK_INT)
    }

    /** 읽어 둔 상태로 그린다(서비스를 읽지 않음). */
    private fun draw() {
        val s = state ?: return
        val step = steps[index]
        // 고른 단계·앱 목록이 저장돼 돌아왔으면 저절로 다음으로(한 번만). 취소했으면 그 자리에 남는다
        if (step == Step.LEVEL && requestedLevel != null && requestedLevel == s.level) {
            requestedLevel = null
            forward()
            return
        }
        if (step == Step.APPS && appsRequested && s.granted[PermKey.APP_ACCESS] == true) {
            appsRequested = false
            forward()
            return
        }
        if (Onboarding.clearsHelp(step, s.granted)) prefs.accHelp = null
        if (s.granted[PermKey.NOTIFICATION_ACCESS] == true) alertsPage = false
        val access = if (step == Step.ACCESSIBILITY) accessPage(s) else null
        val blocked = if (step == Step.ALERTS) alertsBlocked(s) else null
        val key = listOf(index, s, previewLevel, requestedLevel, access, blocked, alertsPage, choice, unfolded.toSet())
        if (key == shownKey) return
        shownKey = key
        if (step.ordinal > (Step.values().firstOrNull { it.name == prefs.onbStep }?.ordinal ?: -1)) prefs.onbStep = step.name
        aurora.animate().alpha(if (step == Step.HELLO) 1f else 0.3f).setDuration(600).start()
        progress.animate().scaleX((index + 1f) / steps.size).setDuration(500).setInterpolator(Kit.EASE).start()
        val numbered = Onboarding.numbered(steps)
        topLabel.text = if (step in numbered) texts.get(R.string.ui_onb_top_label, texts.get(step.labelRes), numbered.indexOf(step) + 1, numbered.size) else ""
        skipOnTop = false
        moreBar = null

        content.setOnClickListener(null)
        content.isClickable = false
        reveal?.cancel() // 뷰를 지우기 전에 기다리던 줄·돌던 애니메이션부터 멈춘다
        reveal = null
        content.removeAllViews()
        footer.removeAllViews()
        footer.visibility = View.GONE
        shownEnding = null
        render(step, s, access, blocked)
        topSkip(step, access ?: blocked)
        content.post { updateMore() }
        val place = listOf(index, access, blocked, alertsPage)
        if (animated != place) {
            animated = place
            scroll.scrollTo(0, 0)
            val children = (0 until content.childCount).map { content.getChildAt(it) }
            if (step == Step.HELLO) {
                // 늘려 주는 빈칸(spacer)은 등장 순서에서 뺀다. 다섯 줄이 시안 박자(0.7/2.4/4.3/5.9/6.9초)로 하나씩 뜬다.
                val lines = children.filter { it.tag != SPACER }
                val startBtn = lines.lastOrNull()
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) startBtn?.isClickable = false // 단추는 뜨기 전엔 눌리지 않게
                reveal = kit.reveal(lines, Kit.helloDelays(lines.size)) { v -> if (v === startBtn) v.isClickable = true }
                children.filter { it.tag == SPACER }.forEach { it.alpha = 1f }
            } else kit.rise(children)
        }
    }

    /** 오른쪽 위 [나중에 할게요]: 그 단계에 자기 건너뛰기가 없을 때만. 막혔을 때 쪽에서는 그 단계를 건너뛴다. */
    private fun topSkip(step: Step, help: AccessPage?) {
        val inHelp = help == AccessPage.ASK || help == AccessPage.BLOCKED || help == AccessPage.RETRY || help == AccessPage.STILL
        val whole = step == Step.HELLO || step == Step.PROMISES || step == Step.LEVEL
        topSkip.visibility = if (inHelp || whole || skipOnTop) View.VISIBLE else View.INVISIBLE
        topSkip.setOnClickListener { if (inHelp || skipOnTop) forward() else finishToHome() }
    }

    private fun add(v: View, top: Int = 12) = content.addView(v, kit.match(v, top))

    private fun spacer() = content.addView(View(this).apply { tag = SPACER }, LinearLayout.LayoutParams(1, 0, 1f))

    private fun button(label: String, style: Kit.Style = Kit.Style.PRIMARY, onClick: () -> Unit) =
        kit.pill(label, style).apply { setOnClickListener { onClick() } }

    /** 건너뛰기와 그 뜻. */
    private fun skip(top: Int = 4) {
        skipOnTop = true // [나중에 할게요]는 오른쪽 위(10.2), 까닭 한 줄만 아래에
        add(kit.small(texts.get(R.string.ui_fs_skip_note), center = true), top + 8)
    }

    /** 카드 안 구분선. 높이를 꼭 정한다: 정하지 않은 View는 남는 높이를 다 차지한다. */
    private fun hairline(): View = View(this).apply {
        setBackgroundColor(kit.line)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(1))
    }

    /** "아래에 더 있어요": 글을 가리지 않게 아래 칸에 따로. 아래에 안 보이는 글이 있을 때만(10.2). */
    private fun showMoreBar() {
        val bar = kit.pill(texts.get(R.string.ui_fs_more_below), Kit.Style.LINK)
        bar.setOnClickListener { scroll.smoothScrollBy(0, (scroll.height * 0.85f).toInt()) }
        bar.visibility = View.GONE
        moreBar = bar
        footer.addView(bar, kit.match(bar, 0))
        footer.visibility = View.VISIBLE
    }

    /** 이 줄이 없을 때의 보이는 높이로 잰다(보였다 숨었다를 되풀이하지 않게). */
    private fun updateMore() {
        val bar = moreBar ?: return
        val room = scroll.height + if (bar.visibility == View.VISIBLE) bar.height else 0
        val more = content.height - scroll.scrollY - room > kit.dp(8)
        val want = if (more) View.VISIBLE else View.GONE
        if (bar.visibility != want) bar.visibility = want
    }

    private fun redraw() {
        shownKey = null
        draw()
    }

    private fun go(next: Int) {
        if (next !in steps.indices) {
            finishToHome()
            return
        }
        index = next
        consented = false // 접근성은 새로 들어오면 동의부터
        still = false
        alertsPage = false
        alertsTried = false
        redraw()
        refresh()
    }

    private fun forward() = go(index + 1)

    /** 필수 설정이 남아 있으면 "끝남"으로 적지 않는다 — 다음에 켜면 끝내지 못한 단계부터 다시(L-7). */
    private fun finishToHome() {
        if (Onboarding.complete(texts, state?.granted.orEmpty(), Build.VERSION.SDK_INT)) prefs.onboardingDone = true
        finish()
    }

    /** 끝 화면의 [홈으로]·[안 할래요]: 설정에서 다시 보러 왔어도 첫 화면으로 간다. */
    private fun goHome() {
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finishToHome()
    }

    /** 지금 보이는 막혔을 때 쪽. 아니면 null. */
    private fun helpPage(): AccessPage? {
        val s = state ?: return null
        return when (steps[index]) {
            Step.ACCESSIBILITY -> accessPage(s)
            Step.ALERTS -> alertsBlocked(s)
            else -> null
        }
    }

    /** [아니요, 안 떴어요]와 묻는 화면의 뒤로 가기: 접근성은 가로, 알림 읽기는 알림 단계의 목록으로. */
    private fun leaveHelp() {
        consented = false
        alertsTried = false
        alertsPage = false
        still = false
        prefs.accHelp = null
        redraw()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val help = Onboarding.helpBack(helpPage(), asks = true)
        when {
            help != null && help.page == null -> leaveHelp()
            help != null -> { still = false; prefs.accHelp = help.help; redraw() }
            alertsPage -> { alertsPage = false; redraw() }
            index == 0 -> finishToHome()
            else -> go(index - 1)
        }
    }

    private fun render(step: Step, s: State, access: AccessPage?, blocked: AccessPage?) {
        when (step) {
            Step.HELLO -> hello()
            Step.PROMISES -> promises()
            Step.SCREEN_LOCK -> screenLock(s)
            Step.LEVEL -> level()
            Step.APPS -> apps(s)
            Step.ACCESSIBILITY -> accessibility(access!!)
            Step.ALERTS -> when {
                blocked != null -> help(blocked, PermKey.NOTIFICATION_ACCESS)
                alertsPage -> alertsRead()
                else -> alerts(s)
            }
            Step.CONNECT -> connect(s)
            Step.FINISH -> finishStep(s)
        }
    }

    private fun item(key: PermKey): PermItem = Checklist.items(texts, Build.VERSION.SDK_INT).first { it.key == key }

    private fun hello() = with(kit) {
        spacer()
        add(text(texts.get(R.string.ui_onb_hello_1), 34f, ink, 300))
        add(gradientText(text(texts.get(R.string.ui_onb_hello_2), 34f, ink, 300)), 6)
        add(text(texts.get(R.string.ui_onb_hello_3), 20f, ink, 300), 26)
        add(body(texts.get(R.string.ui_onb_hello_4)), 10)
        spacer()
        add(button(texts.get(R.string.ui_onb_start)) { forward() }, 24)
        // 화면을 누르면 기다리지 않고 다음 줄 하나가 바로 뜬다
        content.setOnClickListener { reveal?.next() }
    }

    private fun promises() = with(kit) {
        add(title(texts.get(R.string.ui_onb_promises_title)), 18)
        add(card(heading(texts.get(R.string.ui_onb_promise_1_head)), body(texts.get(R.string.ui_onb_promise_1_body))), 20)
        add(card(heading(texts.get(R.string.ui_onb_promise_2_head)), body(texts.get(R.string.ui_onb_promise_2_body))), 10)
        add(card(heading(texts.get(R.string.ui_onb_promise_3_head)), body(texts.get(R.string.ui_onb_promise_3_body))), 10)
        spacer()
        add(button(texts.get(R.string.ui_onb_promises_ok)) { forward() }, 24)
    }

    private fun statusChip(ok: Boolean): View = with(kit) {
        val chip = text(texts.get(if (ok) R.string.ui_onb_chip_on else R.string.ui_onb_chip_off), 14f, if (ok) acc else sub, 600).apply {
            background = shape(card, 40, if (ok) acc else line)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        LinearLayout(this@OnboardingActivity).apply { addView(chip) }
    }

    private fun screenLock(s: State) = with(kit) {
        val item = item(PermKey.SCREEN_LOCK)
        val ok = s.granted[PermKey.SCREEN_LOCK] == true
        add(title(item.title), 30)
        add(body(item.reason), 12)
        add(statusChip(ok), 20)
        if (!ok) item.howTo?.let { add(card(small(it)), 14) }
        add(small(texts.get(if (s.granted[PermKey.BIOMETRIC] == true) R.string.ui_onb_bio_on else R.string.ui_onb_bio_off)), 10)
        spacer()
        if (ok) add(button(texts.get(R.string.ui_common_next)) { forward() }, 24)
        else {
            add(button(texts.get(R.string.ui_btn_open_settings)) { Grants.request(this@OnboardingActivity, services, PermKey.SCREEN_LOCK) }, 24)
            skip()
        }
    }

    private fun apps(s: State) = with(kit) {
        val item = item(PermKey.APP_ACCESS)
        val ok = s.granted[PermKey.APP_ACCESS] == true
        add(title(item.title), 30)
        add(body(item.reason), 12)
        add(statusChip(ok), 20)
        spacer()
        if (ok) add(button(texts.get(R.string.ui_common_next)) { forward() }, 24)
        else {
            add(button(texts.get(R.string.ui_onb_btn_pick_apps)) {
                appsRequested = true
                Grants.request(this@OnboardingActivity, services, PermKey.APP_ACCESS)
            }, 24)
            skip()
        }
    }

    private fun accessibility(page: AccessPage) = with(kit) {
        when (page) {
            AccessPage.CONSENT -> {
                add(title(texts.get(R.string.ui_fs_acc_title)), 18)
                add(this@OnboardingActivity.views.note(this@OnboardingActivity.views.bold(texts.get(R.string.ui_fs_acc_window))), 14)
                // 항목 사이에 간격과 선, "읽는 것"은 문장마다 띄운다(10.2). 글자는 바꾸지 않는다
                val lines = Consent.accessibility(texts).flatMapIndexed { i, (head, body) ->
                    val shown = if (i == 0) body.replace(". ", ".\n\n") else body
                    listOfNotNull(if (i == 0) null else hairline(), small(head), text(shown, 14.5f))
                }
                add(card(*lines.toTypedArray(), gap = 10), 12)
                add(body(texts.get(R.string.ui_fs_acc_bank)), 12)
                item(PermKey.ACCESSIBILITY).howTo?.let { add(card(small(it)), 12) }
                // 막히는 창은 13부터. 뜰 수 있다고만 알리고 다른 길로 보내지 않는다(10.6의 1)
                if (Build.VERSION.SDK_INT >= 33) add(body(texts.get(R.string.ui_fs_acc_may_block)), 12)
                // 단추는 아래에 고정하지 않고 글 끝에(7.2): 동의 글을 지나야 누를 수 있다
                add(button(Consent.button(texts)) {
                    consented = true
                    prefs.accHelp = null // 지난번에 남은 값으로 묻는 화면을 건너뛰지 않게
                    Grants.request(this@OnboardingActivity, services, PermKey.ACCESSIBILITY, consented = true)
                }, 18)
                skip()
                showMoreBar()
            }
            AccessPage.ON -> {
                add(centered(text("✓", 34f, accInk, 700).apply { gravity = Gravity.CENTER; background = shape(vio, 40) }, 76, 76), 60)
                add(title(texts.get(R.string.ui_fs_acc_on_title), center = true), 16)
                add(card(heading(texts.get(R.string.ui_fs_acc_on_bank_head)), body(texts.get(R.string.ui_fs_acc_on_bank))), 18)
                spacer()
                add(button(texts.get(R.string.ui_common_next)) { forward() }, 24)
            }
            else -> help(page, PermKey.ACCESSIBILITY)
        }
    }

    private fun help(page: AccessPage, key: PermKey) {
        val bottom = AccessHelp(kit, texts).draw(content, page, key, object : AccessHelp.Moves {
            override fun appList() {
                if (!still) prefs.accHelp = Onboarding.HELP_RETRY
                Grants.openAppList(this@OnboardingActivity)
            }

            override fun settings() = Grants.openSettingsHome(this@OnboardingActivity)

            override fun reopen() = AccessHelp.openSettings(this@OnboardingActivity, services, key)

            override fun blocked() {
                prefs.accHelp = Onboarding.HELP_INFO
                redraw()
            }

            override fun notBlocked() = leaveHelp()

            override fun stillStuck() {
                still = true
                redraw()
            }
        })
        if (bottom != null) pinBottom(bottom, content, footer)
    }

    private fun alerts(s: State) = with(kit) {
        add(title(texts.get(R.string.ui_fs_alerts_title)), 18)
        add(body(texts.get(R.string.ui_fs_alerts_sub)), 8)
        val required = Onboarding.required(Step.ALERTS, Build.VERSION.SDK_INT)
        val current = required.firstOrNull { s.granted[it] != true }
        Onboarding.alertRows(Build.VERSION.SDK_INT).forEach { key ->
            val (name, why) = when (key) {
                PermKey.NOTIFICATIONS -> R.string.ui_fs_alerts_show to R.string.ui_fs_alerts_show_why
                PermKey.NOTIFICATION_ACCESS -> R.string.ui_fs_alerts_read to R.string.ui_fs_alerts_read_why
                else -> R.string.ui_fs_alerts_batt to R.string.ui_fs_alerts_batt_why
            }
            add(alertRow(texts.get(name), texts.get(why), key in required, s.granted[key] == true, key == current) {
                if (key == PermKey.NOTIFICATION_ACCESS) {
                    alertsPage = true
                    redraw()
                } else {
                    if (key == PermKey.BATTERY) prefs.markTriedSettings(key.name)
                    Grants.request(this@OnboardingActivity, services, key)
                }
            }, 10)
        }
        // 절전 앱 안내는 눌러 본 뒤에도 남아 있을 때만
        if (s.granted[PermKey.BATTERY] != true && prefs.triedSettings(PermKey.BATTERY.name)) item(PermKey.BATTERY).howTo?.let { add(small(it), 10) }
        spacer()
        if (current == null) add(button(texts.get(R.string.ui_common_next)) { forward() }, 24) else skip(24)
    }

    /** 알림·배터리 한 줄. 글씨가 크면 [켜기]가 글 아래로 내려간다. */
    private fun alertRow(name: String, why: String, required: Boolean, ok: Boolean, current: Boolean, click: () -> Unit): View = with(kit) {
        val stacked = resources.configuration.fontScale >= 1.25f
        val tag = text(texts.get(if (required) R.string.ui_chk_required else R.string.ui_chk_optional), 12f, if (required) vio else sub, 700).apply {
            background = if (required) shape(color(R.color.ui_vglow), 40) else shape(0, 40, line)
            setPadding(dp(9), dp(2), dp(9), dp(2))
        }
        val words = column(NameTagRow(this@OnboardingActivity, dp(8)).set(heading(name), tag), small(why), gap = 4)
        val right: View = if (ok) text(texts.get(R.string.ui_fs_alerts_on), 13.5f, vio, 700) else
            pill(texts.get(R.string.ui_chk_turn_on), if (current) Kit.Style.PRIMARY else Kit.Style.OUTLINE).apply {
                minHeight = dp(48)
                contentDescription = name + ", " + texts.get(R.string.ui_chk_turn_on)
                setOnClickListener { click() }
            }
        LinearLayout(this@OnboardingActivity).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(card, 22, if (current) vio else line, if (current) 2 else 1)
            setPadding(dp(18), dp(14), dp(14), dp(14))
            if (stacked) {
                addView(words, kit.match(words, 0))
                addView(right, kit.match(right, 10))
            } else {
                addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
            }
        }
    }

    /** 알림 읽기: 곧 뜰 창의 글을 먼저 알린다(3.3). */
    private fun alertsRead() = with(kit) {
        add(button(texts.get(R.string.ui_common_back), Kit.Style.LINK) { alertsPage = false; redraw() }, 0)
        add(title(texts.get(R.string.ui_fs_alerts_read)), 4)
        add(this@OnboardingActivity.views.note(texts.get(R.string.ui_fs_alerts_read_window)), 14)
        spacer()
        add(button(texts.get(R.string.ui_btn_open_settings)) {
            alertsPage = false
            alertsTried = true
            prefs.accHelp = null
            Grants.request(this@OnboardingActivity, services, PermKey.NOTIFICATION_ACCESS)
        }, 24)
    }

    private fun level() = with(kit) {
        val saved = state?.level ?: SafetyLevels.MIN
        add(title(texts.get(R.string.ui_onb_level_title)), 18)
        add(body(texts.get(R.string.ui_onb_level_intro)), 8)
        for (info in Levels.all(texts, startOff = "K37" in state?.customized.orEmpty(), inPlan = state?.inPlanTap == true)) add(levelCard(info, info.level == previewLevel), if (info.level == SafetyLevels.MIN) 18 else 10)
        add(small(Levels.floorNote(texts)), 10)
        add(small(texts.get(R.string.ui_onb_level_later)), 6)
        if (previewLevel == saved) {
            add(button(texts.get(R.string.ui_common_next)) { forward() }, 18)
        } else {
            add(button(texts.get(R.string.ui_fs_level_set, Levels.of(texts, previewLevel).name)) {
                requestedLevel = previewLevel
                redraw()
                Grants.openLevel(this@OnboardingActivity, services, previewLevel)
            }.apply { setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ui_ic_fingerprint, 0, 0, 0) }, 18)
            add(button(texts.get(R.string.ui_fs_level_keep, Levels.of(texts, saved).name), Kit.Style.LINK) { forward() }, 4)
        }
    }

    /** 단계 카드 하나(시안 31). 고른 카드만 할 수 있는 것·여쭤보는 것·하지 않는 것을 펼친다. 이름·한 줄 소개는 늘 보인다. */
    private fun levelCard(info: LevelInfo, on: Boolean): View = with(kit) {
        val title = text(texts.get(R.string.ui_onb_level_name, info.level, info.name), 18f, if (on) acc else ink, 600)
        val head = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title)
            if (info.level == SafetyLevels.RECOMMENDED) addView(text(texts.get(R.string.ui_onb_level_pick), 12f, acc, 600).apply {
                background = shape(bg, 40, line)
                setPadding(dp(10), dp(3), dp(10), dp(3))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(View(this@OnboardingActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(View(this@OnboardingActivity).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (on) acc else bg); setStroke(dp(if (on) 6 else 2), if (on) acc else line)
                }
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
        }
        val rows = ArrayList<View>()
        rows += head
        rows += text(info.oneLine, 15f, if (on) ink else sub)
        if (on) {
            rows += small(texts.get(R.string.ui_lv_can)); rows += text(info.can, 14.5f)
            rows += small(texts.get(R.string.ui_lv_ask)); rows += text(info.ask, 14.5f)
            rows += small(texts.get(R.string.ui_lv_never)); rows += text(info.never, 14.5f)
        }
        card(*rows.toTypedArray(), highlight = if (on) acc else null, gap = 6).apply {
            isClickable = true; isFocusable = true
            // 토크백: 카드 하나가 초점 하나, "고르는 단추(라디오)"와 골라짐 여부로 읽힌다. 보이는 모양은 그대로(이름·추천·한 줄 소개)
            isScreenReaderFocusable = true
            isSelected = on
            contentDescription = Levels.cardSpeech(texts, info, on)
            stateDescription = texts.get(if (on) R.string.ui_onb_level_selected else R.string.ui_onb_level_not_selected)
            for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // 카드 하나가 초점 하나
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, nodeInfo: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, nodeInfo)
                    nodeInfo.className = android.widget.RadioButton::class.java.name; nodeInfo.isCheckable = true; nodeInfo.isChecked = host.isSelected
                }
            }
            setOnClickListener { previewLevel = info.level; redraw() }
        }
    }

    /** 연결 방식 고르기(시안 42, 13.2). 고르기만으로는 아무것도 켜지지 않는다 — 단추는 다음 화면을 열 뿐이다. */
    private fun connect(s: State) = with(kit) {
        add(title(texts.get(R.string.ui_mp_title)), 18)
        add(body(texts.get(R.string.ui_mp_intro)), 8)
        val left = Checklist.summarize(Checklist.items(texts, Build.VERSION.SDK_INT), s.granted).pendingRequired.size
        if (left > 0) add(banner(texts.plural(R.plurals.ui_onb_connect_left, left)), 14)
        val picker = MethodPickView(
            this, texts,
            onSelect = { choice = MethodPick.select(choice, it); redraw() },
            onToggle = { choice = MethodPick.toggle(choice, it); redraw() },
        )
        val using = MethodPick.inUse(s.channel)
        MethodPick.cards(s.supported).forEachIndexed { i, card ->
            add(picker.card(card, card == choice.selected, card == using, card in choice.open), if (i == 0) 16 else 10)
        }
        if (ChannelKind.VPN in s.supported || ChannelKind.USER_TUNNEL in s.supported) {
            val views = this@OnboardingActivity.views
            add(views.group(views.row(texts.get(R.string.ui_cn_adv_title), texts.get(R.string.ui_cn_row_adv), chevron = true) {
                startActivity(Intent(this@OnboardingActivity, ConnectMethodActivity::class.java)
                    .putExtra(ConnectMethodActivity.EXTRA_ADVANCED, true).putExtra(From.EXTRA, From.ONBOARDING))
            }.view), 10)
        }
        spacer()
        val action = Onboarding.connectAction(choice.selected, using, s.oauth, s.pcToken)
        val label = if (action == ConnectAction.NEXT) R.string.ui_common_next else MethodPick.goLabel(choice.selected)
        add(pill(texts.get(label), Kit.Style.PRIMARY, enabled = choice.selected != null).apply {
            setOnClickListener {
                val card = choice.selected ?: return@setOnClickListener
                val host = this@OnboardingActivity
                when (action) {
                    ConnectAction.NEXT -> forward()
                    ConnectAction.GUIDE -> startActivity(Intent(host, ConnectGuideActivity::class.java).putExtra(From.EXTRA, From.ONBOARDING))
                    ConnectAction.TOKEN -> startActivity(Intent(host, TokenActivity::class.java).putExtra(From.EXTRA, From.ONBOARDING))
                    ConnectAction.DETAIL -> startActivity(Intent(host, ConnectMethodDetailActivity::class.java)
                        .putExtra(ConnectMethodDetailActivity.EXTRA_KIND, card.kind.name).putExtra(From.EXTRA, From.ONBOARDING))
                }
            }
        }, 24)
        add(button(texts.get(R.string.ui_fs_skip), Kit.Style.LINK) { forward() }, 4)
    }

    private fun finishStep(s: State) = with(kit) {
        val views = this@OnboardingActivity.views
        val summary = Checklist.summarize(Checklist.items(texts, Build.VERSION.SDK_INT), s.granted)
        val ending = Onboarding.ending(!summary.ready, s.serverOn, s.oauth, s.pcToken, s.pcUsed)
        if (ending == Ending.CONNECTED) add(centered(text("✓", 34f, accInk, 700).apply { gravity = Gravity.CENTER; background = shape(vio, 40) }, 76, 76), 36)
        else add(centered(RobotFaceView(this@OnboardingActivity), 120, 82), 36)
        val (head, under) = when (ending) {
            Ending.SETUP_LEFT -> R.string.ui_fs_end_left to R.string.ui_fs_end_left_sub
            Ending.CONNECTED -> R.string.ui_onb_finish_title to R.string.ui_onb_finish_try.takeUnless { prefs.tutorial == null }
            Ending.WAITING_PC -> R.string.ui_fs_end_pc to R.string.ui_fs_end_pc_body
            Ending.LATER -> R.string.ui_fs_end_later to R.string.ui_fs_end_later_body
        }
        add(title(texts.get(head), center = true), 14)
        under?.let { add(body(texts.get(it), center = true), 8) }
        val offerTutorial = ending == Ending.CONNECTED && prefs.tutorial == null
        if (offerTutorial) add(card(text(texts.get(R.string.ui_tut_title), 18f, ink, 600, center = true), small(texts.get(R.string.ui_tut_sub), center = true)), 18)
        if (ending == Ending.SETUP_LEFT) {
            val rows = Checklist.items(texts, Build.VERSION.SDK_INT).filter { it.required && s.granted[it.key] != true }
                .map { views.row(it.title, value = texts.get(R.string.ui_fs_end_not_yet)).view }
            add(views.group(*rows.toTypedArray()), 18)
        }
        if (UnknownSourcesNote.shows(ending)) add(undoCard(ending), 18) // [자세히]로 접는 카드보다 위
        if (ending == Ending.CONNECTED || ending == Ending.WAITING_PC) {
            val info = Levels.of(texts, s.level)
            add(foldCard(R.string.ui_onb_finish_now, texts.get(R.string.ui_onb_finish_now, info.name), texts.get(R.string.ui_onb_finish_can, info.can), texts.get(R.string.ui_onb_finish_ask, info.ask), texts.get(R.string.ui_onb_finish_never, info.never)), 18)
            add(foldCard(R.string.ui_onb_finish_stop_head, texts.get(R.string.ui_onb_finish_stop_head), texts.get(R.string.ui_onb_finish_stop_body)), 10)
        }
        shownEnding = ending
        spacer()
        val bottom = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL }
        fun add(v: View, top: Int) = bottom.addView(v, kit.match(v, top))
        if (offerTutorial) {
            add(button(texts.get(R.string.ui_tut_yes)) {
                if (Onboarding.complete(texts, s.granted, Build.VERSION.SDK_INT)) prefs.onboardingDone = true
                TutorialActivity.start(this@OnboardingActivity)
                finish()
            }, 24)
            add(button(texts.get(R.string.ui_tut_no), Kit.Style.OUTLINE) {
                prefs.tutorial = Tutorial.SKIPPED
                goHome()
            }, 10)
        } else when (ending) {
            Ending.SETUP_LEFT -> add(button(texts.get(R.string.ui_fs_end_left_btn)) {
                val first = Onboarding.firstUnfinished(steps, s.granted, Build.VERSION.SDK_INT)
                // 이번 순서에 없는 것(화면 잠금)만 남았으면 권한 점검에서 마친다
                if (first != null) go(steps.indexOf(first)) else startActivity(Intent(this@OnboardingActivity, ChecklistActivity::class.java))
            }, 24)
            Ending.CONNECTED -> add(button(texts.get(R.string.ui_home_btn_open_claude)) {
                if (!Browser.openClaude(this@OnboardingActivity)) Grants.toast(this@OnboardingActivity, texts.get(R.string.ui_home_toast_claude_failed))
            }, 24)
            Ending.WAITING_PC -> add(button(texts.get(R.string.ui_fs_end_pc_btn)) {
                startActivity(Intent(this@OnboardingActivity, TokenActivity::class.java).putExtra(From.EXTRA, From.ONBOARDING))
            }, 24)
            Ending.LATER -> add(button(texts.get(R.string.ui_fs_end_later_btn)) { go(steps.indexOf(Step.CONNECT)) }, 24)
        }
        if (!offerTutorial) add(button(texts.get(R.string.ui_onb_finish_home), Kit.Style.LINK) { goHome() }, 4)

        pinBottom(bottom, content, footer)
    }

    /** 설치할 때 바꾼 것을 되돌리는 카드 한 장(spec-install 6절 A-6): Play 프로텍트, 알 수 없는 앱 설치, 자동 차단(삼성만). */
    private fun undoCard(ending: Ending): View = with(kit) {
        val rows = ArrayList<View>()
        fun row(v: View) {
            rows.add(hairline())
            rows.add(v)
        }
        row(text(views.bold(texts.get(R.string.ui_fin_play_protect)), 13.5f, ink))
        row(UnknownSourcesRow.view(this@OnboardingActivity, this, views.bold(texts.get(R.string.ui_fin_unknown_src)), texts.get(R.string.ui_fin_unknown_src_btn)))
        if (AutoBlockNote.shows(ending, Build.MANUFACTURER)) row(text(views.bold(texts.get(R.string.ui_fin_autoblock)), 13.5f, ink))
        card(heading(texts.get(R.string.ui_fin_undo_title)), *rows.toTypedArray(), gap = 10)
    }

    /** 제목 한 줄과 [자세히]. 누르면 아래 글이 펼쳐진다. 카드 하나가 초점 하나. */
    private fun foldCard(id: Int, head: String, vararg lines: String): View = with(kit) {
        val open = id in unfolded
        val row = LinearLayout(this@OnboardingActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(28)
            addView(heading(head), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(texts.get(if (open) R.string.ui_mp_less else R.string.ui_mp_more), 13.5f, vio, 700),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        }
        val body = if (open) lines.map { small(it) } else emptyList()
        card(row, *body.toTypedArray()).apply {
            isClickable = true
            isFocusable = true
            isScreenReaderFocusable = true
            stateDescription = texts.get(if (open) R.string.ui_mp_opened else R.string.ui_mp_closed)
            setOnClickListener {
                if (!unfolded.add(id)) unfolded.remove(id)
                redraw()
            }
        }
    }

    companion object {
        /** 값 [GOTO_FINISH]면 끝 화면으로. */
        const val EXTRA_GOTO = "goto"
        const val GOTO_FINISH = "finish"
        private const val KEY_INDEX = "index"
        private const val KEY_LOCK = "lock_missing"
        private const val KEY_LEVEL = "requested_level"
        private const val KEY_APPS = "apps_requested"
        private const val KEY_CONSENTED = "consented"
        private const val KEY_STILL = "still"
        private const val KEY_ALERTS_PAGE = "alerts_page"
        private const val KEY_ALERTS_TRIED = "alerts_tried"
        private const val KEY_CARD = "card"
        private const val KEY_OPEN = "open"
        private const val SPACER = "spacer"
    }
}

/** 켜거나 토큰을 만드는 화면에 어디서 들어왔는지(spec-connect-guide 13.3). 없으면 [연결] 화면. */
internal object From {
    const val EXTRA = "from"
    const val ONBOARDING = "onboarding"
    const val GUIDE = "guide"
}
