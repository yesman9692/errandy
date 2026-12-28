package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.SecretNames
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.ConnectGuide
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.ConnectScreen
import io.github.yesman9692.errandy.ui.core.MethodPick
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 방식 하나의 상세와 [이 방식으로 바꾸기](시안 17·18, HR-FR-56~58). ngrok·바로 써 보기·같은 와이파이·VPN·직접 띄운 통로.
 * 토큰 칸이 보이는 동안 화면 캡처를 막고(FLAG_SECURE), 화면을 떠나면 입력을 지운다(HR-FR-57).
 */
class ConnectMethodDetailActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private lateinit var kind: ChannelKind
    private lateinit var prefs: Prefs
    private val views by lazy { ConnectViews(kit) }
    private lateinit var urlField: EditText
    private lateinit var tokenField: EditText
    private lateinit var portField: EditText
    private var bindAddress: String? = null
    private var replaceToken = false
    private var inFlight = 0
    private var last: Data? = null
    private var shownKey: Any? = null
    private var applyButton: android.widget.TextView? = null
    private var quotaOpen = false

    private data class Data(
        val candidates: List<BindCandidate>,
        val channel: ChannelState,
        val ready: Boolean,
        val hasToken: Boolean,
        val saved: ChannelConfig?,
        val supported: Set<ChannelKind>,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // 모르는 방식 이름이 오면 엉뚱한 방식으로 바꾸지 않고 닫는다(고정 터널은 첫 공개에서 뺐다)
        val known = ChannelKind.values().firstOrNull { it.name == intent.getStringExtra(EXTRA_KIND) }?.takeIf { it != ChannelKind.CLOUDFLARE_NAMED }
        kind = known ?: ChannelKind.CLOUDFLARE_QUICK
        content = page()
        urlField = field(texts.get(R.string.ui_conn_hint_url), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        // 여러 줄 플래그가 없으면 한 줄이다. isSingleLine을 켜면 비밀번호 가림이 풀린다(토큰이 그대로 보였음)
        tokenField = field(texts.get(R.string.ui_conn_hint_token), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
        }
        portField = field(ConnectActivity.DEFAULT_PORT.toString(), InputType.TYPE_CLASS_NUMBER)
        for (f in listOf(urlField, tokenField, portField)) f.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { updateApply() }
        })
        if (known == null) finish()
    }

    private fun field(hintText: String, type: Int) = EditText(this).apply {
        hint = hintText
        inputType = type
        setTextColor(kit.ink)
        setHintTextColor(kit.sub)
        background = kit.shape(kit.card, 16, kit.line)
        setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(14))
        minHeight = kit.dp(52)
    }

    private fun read() = Data(
        candidates = services.tunnel.bindCandidates(),
        channel = services.serverSetup.channelState(),
        ready = Grants.summary(this, services).ready,
        hasToken = services.secrets.get(SecretNames.NGROK_AUTHTOKEN)?.also { it.fill(0) } != null,
        saved = services.serverSetup.savedConfig(),
        supported = services.tunnel.supported(),
    )

    override fun refresh() = load(::read) { d ->
        if (last == null) {
            val saved = d.saved
            if (saved != null && saved.kind == kind) {
                saved.userPublicUrl?.let { urlField.setText(it) }
                bindAddress = saved.bindAddress
            }
            portField.setText((saved?.port ?: ConnectActivity.DEFAULT_PORT).toString())
        }
        last = d
        draw()
    }

    private fun draw() {
        val d = last ?: return
        val key = listOf(d, inFlight, replaceToken, bindAddress, quotaOpen)
        if (key == shownKey) return
        shownKey = key
        render(d)
    }

    private fun redraw() {
        shownKey = null
        draw()
    }

    private fun title() = when (kind) {
        ChannelKind.NGROK -> "ngrok"
        ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED -> "Cloudflare"
        ChannelKind.WIFI -> texts.get(R.string.ui_mp_pc_title)
        ChannelKind.VPN -> texts.get(R.string.ui_chan_vpn_title)
        ChannelKind.USER_TUNNEL -> texts.get(R.string.ui_chan_user_title)
    }

    private fun intro() = when (kind) {
        ChannelKind.NGROK -> texts.get(R.string.ui_cn_ngrok_intro)
        ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED -> texts.get(R.string.ui_cn_quick_intro)
        ChannelKind.WIFI -> texts.get(R.string.ui_cn_wifi_intro)
        ChannelKind.VPN -> texts.get(R.string.ui_cn_vpn_intro)
        ChannelKind.USER_TUNNEL -> texts.get(R.string.ui_cn_user_intro)
    }

    private fun put(v: View, top: Int = 10) = content.put(v, top)

    private fun render(d: Data) = with(kit) {
        setSecure(false)
        content.removeAllViews()
        content.header(title(), if (kind == ChannelKind.VPN || kind == ChannelKind.USER_TUNNEL) R.string.ui_cn_back_adv else R.string.ui_cn_back_method)
        if (kind == ChannelKind.CLOUDFLARE_QUICK) put(small(texts.get(R.string.ui_cn_quick_title)), 2)
        put(body(intro()), 8)
        val mine = d.candidates.filter { it.kind == kind }
        when (kind) {
            ChannelKind.NGROK -> ngrok(d)
            ChannelKind.CLOUDFLARE_QUICK, ChannelKind.CLOUDFLARE_NAMED -> {
                put(views.group(
                    views.row(texts.get(R.string.ui_cn_row_usable), value = texts.get(R.string.ui_cn_usable_both)).view,
                    passes(),
                ), 18)
                put(body(texts.get(R.string.ui_cn_quick_note)), 14)
                put(body(texts.get(R.string.ui_fs_quick_wait)), 10)
                changingNote(d)
            }
            ChannelKind.WIFI -> {
                val rows = mutableListOf<View>(views.row(texts.get(R.string.ui_cn_row_usable), value = texts.get(R.string.ui_cn_usable_pc)).view)
                if (mine.size == 1) rows += views.row(texts.get(R.string.ui_cn_row_phone_addr), value = mine[0].address).view
                rows.add(passes())
                put(views.group(*rows.toTypedArray()), 18)
                addressPicker(mine)
                put(views.warn(texts.get(R.string.ui_cn_wifi_warn_lead), texts.get(R.string.ui_cn_wifi_warn_rest)), 14)
                put(views.note(texts.get(R.string.ui_cn_wifi_cut_note)), 10)
            }
            ChannelKind.VPN -> {
                addressPicker(mine, top = 18)
                portBlock()
                put(views.warn(texts.get(R.string.ui_cn_vpn_warn_lead), texts.get(R.string.ui_cn_vpn_warn_rest)), 14)
                put(views.group(passes()), 14)
                changingNote(d)
            }
            ChannelKind.USER_TUNNEL -> {
                put(views.label(texts.get(R.string.ui_cn_user_label)), 18)
                put(urlField, 8)
                portBlock()
                put(views.note(texts.get(R.string.ui_conn_user_forward, portField.text.toString())), 10)
                put(views.group(passes()), 14)
                changingNote(d)
            }
        }
        if (!d.ready) {
            put(views.note(texts.get(R.string.ui_conn_need_setup)), 14)
            put(pill(texts.get(R.string.ui_hm_btn_finish_setup), Kit.Style.OUTLINE).apply {
                setOnClickListener { startActivity(Intent(this@ConnectMethodDetailActivity, ChecklistActivity::class.java).putExtra(ChecklistActivity.EXTRA_FROM_DETAIL, true)) }
            }, 8)
        }
        val busy = inFlight > 0
        applyButton = pill(texts.get(if (busy) R.string.ui_cn_applying else if (d.saved == null) R.string.ui_fs_apply_first else R.string.ui_cn_apply), Kit.Style.PRIMARY, enabled = canApply(d)).apply { setOnClickListener { apply() } }
        put(applyButton!!, 18)
    }

    private fun ngrok(d: Data) = with(kit) {
        val hasSaved = d.hasToken && !replaceToken
        if (hasSaved) {
            put(views.group(
                views.row(texts.get(R.string.ui_cn_token_saved_title), texts.get(R.string.ui_cn_token_saved_sub),
                    trailing = views.chip(texts.get(R.string.ui_cn_token_replace)) { replaceToken = true; redraw() }).view,
                passes(),
            ), 18)
        } else {
            setSecure(true) // 토큰 칸이 보이는 동안 화면 캡처·최근 화면 그림을 막는다(NG-FR-20)
            put(views.label(texts.get(R.string.ui_cn_ngrok_step1)), 18)
            put(signupPicture(), 8) // 누르기 전에 그림을 본다
            put(body(texts.get(R.string.ui_fs_ngrok_terms) + " " + texts.get(R.string.ui_fs_ngrok_back)), 12)
            put(pill(texts.get(R.string.ui_conn_ngrok_open), Kit.Style.OUTLINE).apply {
                setOnClickListener { open("https://dashboard.ngrok.com/signup") }
            }, 10)
            put(pill(texts.get(R.string.ui_fs_ngrok_have), Kit.Style.OUTLINE).apply {
                setOnClickListener { open("https://dashboard.ngrok.com/get-started/your-authtoken") }
            }, 8)
            if (ChannelKind.CLOUDFLARE_QUICK in d.supported) put(pill(texts.get(R.string.ui_fs_ngrok_to_cf), Kit.Style.LINK).apply {
                // 누르는 것만으로 켜지지 않는다: 방식 화면을 열 뿐. 들어온 곳(extras)은 그대로 넘긴다
                setOnClickListener {
                    startActivity(Intent(intent).putExtra(EXTRA_KIND, ChannelKind.CLOUDFLARE_QUICK.name))
                    finish()
                }
            }, 4)
            put(views.label(texts.get(R.string.ui_cn_ngrok_step2)), 18)
            put(tokenField, 8)
            put(small(views.bold(texts.get(R.string.ui_fs_ngrok_key_hint))), 6)
            put(small(texts.get(R.string.ui_conn_token_hint)), 10)
            put(views.group(passes()), 14)
        }
        put(quota(), 10)
        if (d.saved != null) put(views.note(texts.get(R.string.ui_cn_ngrok_reregister)), 14)
    }

    /** "화면 내용이 지나가는 곳" 칸. 설명 문단은 접지 않는다(7.2). */
    private fun passes(): View = with(kit) {
        val (value, more) = MethodPick.passes(texts, kind)
        LinearLayout(this@ConnectMethodDetailActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            addView(small(texts.get(R.string.ui_cn_row_passes)))
            addView(text(value, 15.5f, ink, 700))
            more?.let { addView(text(it, 14f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }) }
        }
    }

    private fun changingNote(d: Data) {
        if (d.saved != null) put(kit.small(texts.get(R.string.ui_cn_changing_note)), 8)
    }

    /** 무료 한도: 접어 둔다(2026-12-27 승인). */
    private fun quota(): View = with(kit) {
        val box = LinearLayout(this@ConnectMethodDetailActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(10), dp(4))
        }
        val head = LinearLayout(this@ConnectMethodDetailActivity).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(text(texts.get(R.string.ui_mp_quota), 14.5f, ink, 600), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(text(texts.get(if (quotaOpen) R.string.ui_mp_less else R.string.ui_mp_more), 13.5f, vio, 700).apply {
            gravity = android.view.Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(56)
            isClickable = true
            isFocusable = true
            stateDescription = texts.get(if (quotaOpen) R.string.ui_mp_opened else R.string.ui_mp_closed)
            setOnClickListener { quotaOpen = !quotaOpen; redraw() }
        })
        box.addView(head)
        if (quotaOpen) box.addView(text(texts.get(R.string.ui_fs_quota_value), 14f), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10); marginEnd = dp(8) })
        views.group(box)
    }

    /** ngrok 가입 화면의 예시 그림(영어 원문 옆에 뜻). 그림 속 단추는 눌리지 않는 테두리뿐이다. */
    private fun signupPicture(): View = with(kit) {
        val stacked = resources.configuration.fontScale >= 1.5f
        // 단추처럼 보이지 않게: 흐린 한 덩어리(왼쪽) + 뜻(바깥 오른쪽). 진짜 단추의 흰 바탕·테두리를 쓰지 않는다(10.2)
        val block = (sub and 0x00FFFFFF) or (0x22 shl 24)
        val field = (sub and 0x00FFFFFF) or (0x2E shl 24)
        val column = LinearLayout(this@ConnectMethodDetailActivity).apply { orientation = LinearLayout.VERTICAL }
        val head = text("", 13f, sub).apply {
            val bold = texts.get(R.string.ui_fs_pic_head)
            val s = android.text.SpannableString(bold + "  " + texts.get(R.string.ui_fs_pic_head_sub))
            s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, bold.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(android.text.style.ForegroundColorSpan(ink), 0, bold.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = s
        }
        column.addView(head)
        val spoken = StringBuilder(head.text).append(". ").append(texts.get(R.string.ui_fs_pic_signup))
        val rows = ArrayList<Pair<android.widget.FrameLayout, View?>>()
        fun line(left: View, meaning: String?, strong: Boolean = false) {
            val cell = android.widget.FrameLayout(this@ConnectMethodDetailActivity).apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                addView(left, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER_VERTICAL))
            }
            val right = meaning?.let { text(it, 12.5f, if (strong) acc else ink, 600) }
            val row = LinearLayout(this@ConnectMethodDetailActivity).apply {
                orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            row.addView(cell, if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -1, 1f))
            val side = right ?: View(this@ConnectMethodDetailActivity)
            if (right != null) right.gravity = android.view.Gravity.CENTER_VERTICAL
            row.addView(side, if (stacked) LinearLayout.LayoutParams(-1, if (right == null) 0 else -2) else LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(12) })
            column.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (column.childCount == 1) topMargin = dp(8) })
            rows.add(cell to right)
        }
        fun piece(english: String, boxed: Boolean) = text(english, 12f, sub).apply {
            gravity = if (boxed) android.view.Gravity.CENTER else android.view.Gravity.NO_GRAVITY
            if (boxed) background = shape(field, 6)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        fun entry(english: String, meaning: Int, boxed: Boolean = false, strong: Boolean = false, underline: Boolean = false) {
            val words = texts.get(meaning)
            spoken.append(". ").append(english).append(' ').append(words)
            val left: View = if (!underline) piece(english, boxed) else LinearLayout(this@ConnectMethodDetailActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(piece(english, false))
                addView(View(this@ConnectMethodDetailActivity).apply { setBackgroundColor(field) }, LinearLayout.LayoutParams(-1, dp(1)))
            }
            line(left, words, strong)
        }
        line(piece(texts.get(R.string.ui_fs_pic_signup), true), null)
        entry("Sign up with GitHub", R.string.ui_fs_pic_github, boxed = true)
        entry("Sign up with Google", R.string.ui_fs_pic_google, boxed = true, strong = true)
        entry("or", R.string.ui_fs_pic_or)
        entry("Name", R.string.ui_fs_pic_name, underline = true)
        entry("Email", R.string.ui_fs_pic_email, underline = true)
        entry("Password", R.string.ui_fs_pic_password, underline = true)
        entry("\u2610 I accept the terms of service and privacy policy", R.string.ui_fs_pic_accept)
        entry("Sign up", R.string.ui_fs_pic_submit, boxed = true)
        rows.forEachIndexed { i, (cell, _) ->
            val r = dp(14).toFloat()
            val top = if (i == 0) r else 0f
            val bottom = if (i == rows.lastIndex) r else 0f
            cell.background = android.graphics.drawable.GradientDrawable().apply { setColor(block); cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom) }
        }
        rows.first().first.setPadding(dp(10), dp(10), dp(10), dp(6))
        rows.last().first.setPadding(dp(10), dp(4), dp(10), dp(10))
        val note = texts.get(R.string.ui_fs_pic_note)
        spoken.append(". ").append(note)
        column.addView(small(note), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        for (i in 0 until column.childCount) column.getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        column.apply {
            isFocusable = true
            isScreenReaderFocusable = true
            contentDescription = spoken
        }
    }

    /** 와이파이·VPN 주소 후보. 하나면 그대로, 여러 개면 [자동]과 후보 고르기(HR-FR-58), 없으면 안내. */
    private fun addressPicker(mine: List<BindCandidate>, top: Int = 14) = with(kit) {
        if (mine.isEmpty()) {
            put(banner(Channels.errorText(texts, TunnelErrors.NO_INTERFACE)), top)
            return@with
        }
        if (mine.size == 1 && kind != ChannelKind.VPN) return@with
        put(views.label(texts.get(R.string.ui_conn_which_address)), top)
        val rows = mutableListOf(radio(texts.get(R.string.ui_conn_auto), texts.get(R.string.ui_conn_auto_hint), bindAddress == null) { bindAddress = null; redraw() })
        mine.forEach { c -> rows += radio(c.address, c.interfaceName, bindAddress == c.address) { bindAddress = c.address; redraw() } }
        put(views.group(*rows.toTypedArray()), 8)
    }

    private fun radio(title: String, sub: String, on: Boolean, click: () -> Unit): View {
        val dot = android.widget.RadioButton(this).apply {
            isChecked = on
            isClickable = false
            buttonTintList = android.content.res.ColorStateList.valueOf(if (on) kit.acc else kit.line)
        }
        return views.row(title, sub, leading = dot, onClick = click).view
    }

    private fun portBlock() = with(kit) {
        put(views.label(texts.get(R.string.ui_cn_port)), 18)
        put(portField, 8)
        put(small(texts.get(R.string.ui_cn_port_note)), 6)
    }

    private fun canApply(d: Data): Boolean {
        val free = Channels.acceptsRequest(d.channel, inFlight > 0)
        val hasAddr = d.candidates.any { it.kind == kind }
        return ConnectScreen.canApply(kind, d.ready, free, d.hasToken && !replaceToken, tokenField.text.isNotBlank(), urlField.text.toString(), hasAddr) &&
            (kind != ChannelKind.VPN && kind != ChannelKind.USER_TUNNEL || ConnectScreen.parsePort(portField.text.toString()) != null)
    }

    /** 입력할 때마다 화면을 다시 만들지 않고 단추만 켜고 끈다(다시 만들면 입력과 자판이 끊긴다). */
    private fun updateApply() {
        val d = last ?: return
        applyButton?.let { b -> val on = canApply(d); b.isEnabled = on; b.alpha = if (on) 1f else 0.42f }
    }

    /** [이 방식으로 바꾸기]: 토큰이 있으면 먼저 저장하고(실패하면 켜지 않고 여기 남는다), 켜기는 기다리지 않고 [연결]로 간다. */
    private fun apply() {
        val d = last ?: return
        if (!canApply(d)) return
        val port = ConnectScreen.parsePort(portField.text.toString()) ?: d.saved?.port?.takeIf { it in 1024..65535 } ?: ConnectActivity.DEFAULT_PORT
        val secretName = if (kind == ChannelKind.NGROK) SecretNames.NGROK_AUTHTOKEN else null
        val secret = tokenField.text.toString().trim().takeIf { secretName != null && it.isNotEmpty() && (!d.hasToken || replaceToken) }?.toByteArray()
        val cfg = ChannelConfig(
            kind, port,
            bindAddress = bindAddress.takeIf { kind == ChannelKind.WIFI || kind == ChannelKind.VPN },
            userPublicUrl = urlField.text.toString().trim().takeIf { kind == ChannelKind.USER_TUNNEL && it.isNotEmpty() },
            secretRef = secretName,
        )
        inFlight++
        redraw()
        if (secret == null) {
            start(cfg)
            return
        }
        val secrets = services.secrets
        // 토큰 저장(암호화·파일)도 메인 밖에서. 저장에 실패하면 켜지 않고 입력칸을 남긴다.
        Background.run({
            try { secrets.put(secretName!!, secret) } finally { secret.fill(0) }
        }) { r ->
            if (r.isSuccess) {
                tokenField.text.clear()
                start(cfg)
            } else {
                inFlight--
                if (isDestroyed) return@run
                Grants.toast(this, texts.get(R.string.ui_conn_toast_token_save_failed))
                redraw()
            }
        }
    }

    /**
     * 켜기 요청을 보내고 들어온 곳에 맞는 곳으로 간다(spec-connect-guide 13.3). 오래 걸리는 방식은 기다리지 않고,
     * PC의 Claude Code만(같은 와이파이)에서 토큰 화면으로 갈 때는 결과를 기다려 실패면 여기 남는다.
     */
    private fun start(cfg: ChannelConfig) {
        val setup = services.serverSetup
        val app = applicationContext
        val t = texts
        val prefs = this.prefs
        val from = intent.getStringExtra(From.EXTRA)
        val dest = MethodPick.destination(from, cfg.kind)
        ConnectGuide.groupFor(cfg.kind)?.let { prefs.connectGroup = it }
        Background.run({ setup.apply(cfg) }) { r ->
            val st = r.getOrNull()
            when {
                st == null -> Grants.toast(app, t.get(R.string.ui_conn_toast_start_failed))
                st is ChannelState.Failed -> Grants.toast(app, Channels.errorText(t, st.reason, st.detail))
                st is ChannelState.Up && prefs.seenQuickUrl == null && st.kind == ChannelKind.CLOUDFLARE_QUICK -> prefs.seenQuickUrl = st.publicBaseUrl
            }
            if (dest == MethodPick.Dest.TOKEN) {
                inFlight--
                if (isDestroyed) return@run
                if (st is ChannelState.Up) leave(from, dest) else redraw()
            }
        }
        if (dest == MethodPick.Dest.TOKEN) return
        inFlight--
        leave(from, dest)
    }

    private fun leave(from: String?, dest: MethodPick.Dest) {
        val back = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        fun guide() = Intent(this, ConnectGuideActivity::class.java).putExtra(From.EXTRA, from).addFlags(back)
        val connect = Intent(this, ConnectActivity::class.java).addFlags(back)
        when (dest) {
            MethodPick.Dest.GUIDE, MethodPick.Dest.BACK -> startActivity(guide())
            MethodPick.Dest.TOKEN -> {
                val token = Intent(this, TokenActivity::class.java).putExtra(From.EXTRA, from)
                if (from == From.GUIDE) startActivities(arrayOf(guide(), token)) else startActivity(token)
            }
            MethodPick.Dest.CONNECT -> startActivity(connect)
            MethodPick.Dest.CONNECT_ADVANCED -> startActivity(connect.putExtra(ConnectActivity.EXTRA_GROUP, ConnectGuide.GROUP_ADVANCED))
        }
        finish()
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Grants.toast(this, texts.get(R.string.ui_conn_toast_browser_failed))
        }
    }

    private fun setSecure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** 화면을 떠나면 입력하던 토큰을 지운다(V-AC-073). */
    override fun onStop() {
        if (::tokenField.isInitialized && !isChangingConfigurations) tokenField.text.clear()
        super.onStop()
    }

    companion object {
        const val EXTRA_KIND = "kind"
    }
}
