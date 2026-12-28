package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowInsetsController
import android.text.InputFilter
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenConfirmMethod
import io.github.yesman9692.errandy.contracts.TokenConfirmResult
import io.github.yesman9692.errandy.contracts.TokenNotConfirmedException
import io.github.yesman9692.errandy.contracts.TokenTicket
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import io.github.yesman9692.errandy.ui.ErrandyUi
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.TokenFlow
import io.github.yesman9692.errandy.ui.core.Records
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.SecretClipboard
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * PC 연결 토큰(V-FR-005, V-AC-062): `FLAG_SECURE`, 표식 없음, 평문은 한 번만 보이고 화면을 떠나면 지운다.
 * 복사는 사람이 누를 때만.
 */
class TokenActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private var token: CharArray? = null
    private var command: CharArray? = null
    /** 기본은 가장 좁은 권한(L-4). */
    private var readOnly = true
    /** 결과 화면에서 주소를 알았나(설정이 바뀌어 다시 그릴 때 씀). */
    private var shownUrl: String? = null
    private var issuing = false
    /** 화면 잠금이 없어 안내를 보여 주는 중(S-10). 잠금을 켜고 돌아오면 폼으로 돌아가며, 저절로 발급하지 않는다. */
    private var lockGuide = false
    private var keptName: String? = null
    /** 지문 확인을 마친 증표. 토큰 화면이 다시 보일 때만 쓴다(HR-FR-7). 화면을 떠나면 버린다. */
    private var pending: Pending? = null
    private var resumedNow = false
    private class Pending(val ticket: TokenTicket, val name: String, val scopes: Set<Scope>)
    private var nameField: EditText? = null
    private val shownViews = ArrayList<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        content = page()
        form()
    }

    private fun form() {
        wipe()
        content.removeAllViews()
        if (lockGuide) { lockGuideView(); return }
        with(kit) {
            content.header(texts.get(R.string.ui_token_title), backTo())
            content.put(body(texts.get(R.string.ui_token_intro)), 8)
            content.put(heading(texts.get(R.string.ui_token_name)), 20)
            val field = EditText(this@TokenActivity).apply {
                hint = texts.get(R.string.ui_token_default_name)
                isSingleLine = true
                filters = arrayOf(InputFilter.LengthFilter(40))
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                setTextColor(ink)
            }
            nameField = field
            keptName?.let { field.setText(it); keptName = null }
            content.put(field, 4)
            content.put(heading(texts.get(R.string.ui_fs_scope_label)), 16)
            content.put(small(texts.get(R.string.ui_fs_scope_narrow)), 4)
            content.put(row(scopeTile(texts.get(R.string.ui_token_scope_read), texts.get(R.string.ui_token_scope_read_sub), readOnly, true), scopeTile(texts.get(R.string.ui_token_scope_all), texts.get(R.string.ui_token_scope_all_sub), !readOnly, false)), 8)
            // 단추 글은 확인 방법에 따라 다르다(2.3): 지문이 있으면 지문, 아니면 화면 잠금(PIN·패턴), 잠금이 없으면 눌러도 토큰이 안 만들어진다
            val makeText = if (services.tokenConfirmer.method() == TokenConfirmMethod.FINGERPRINT) R.string.ui_token_make_fingerprint else R.string.ui_token_make_lock
            val fingerprint = makeText == R.string.ui_token_make_fingerprint
            content.put(pill(texts.get(makeText)).apply {
                setOnClickListener { issue() }
                if (fingerprint) { // 시안 14: 지문 아이콘이 글 앞에, 아이콘과 글이 함께 가운데(글 속 이미지라 글과 같이 정렬된다)
                    val icon = getDrawable(R.drawable.ui_ic_fingerprint)?.mutate()
                    if (icon != null) {
                        icon.setTint(currentTextColor)
                        icon.setBounds(0, 0, kit.dp(22), kit.dp(22))
                        val sp = android.text.SpannableString("  " + text)
                        sp.setSpan(android.text.style.ImageSpan(icon, android.text.style.ImageSpan.ALIGN_CENTER), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setText(sp)
                    }
                }
            }, 24)
        }
    }

    private fun scopeTile(title: String, sub: String, selected: Boolean, value: Boolean) =
        kit.tile((if (selected) "✓ " else "") + title, sub, highlight = selected).apply {
            setOnClickListener {
                if (readOnly != value) {
                    val name = nameField?.text?.toString().orEmpty()
                    readOnly = value
                    form()
                    nameField?.setText(name)
                }
            }
        }

    /**
     * 순서(HR-FR-4): 자리가 있나 → 화면 잠금이 있나 → 지문 창 → 발급. 자리가 없으면 지문을 묻지 않는다.
     * 취소·실패·시간 초과면 토큰을 만들지 않고 입력한 이름과 권한을 그대로 둔다(HR-FR-6).
     */
    private fun issue() {
        if (issuing) return // 두 번 눌러 기기 칸을 두 개 쓰지 않게
        issuing = true
        val name = Records.tokenName(texts, nameField?.text?.toString().orEmpty())
        val scopes = if (readOnly) setOf(Scope.READ) else Scope.values().toSet()
        val issuer = services.bearerIssuer
        val confirmer = services.tokenConfirmer
        Background.run({ issuer.hasRoom() }) { room ->
            if (isDestroyed) { issuing = false; return@run }
            if (room.getOrDefault(true) == false) {
                issuing = false
                Grants.toast(this, texts.get(R.string.ui_token_full, MAX_CLIENTS))
                return@run
            }
            val ask: suspend () -> TokenConfirmResult? = { TokenFlow.ask(true, confirmer, name, scopes) }
            ask.startCoroutine(Continuation(EmptyCoroutineContext) { res ->
                runOnUiThread { if (!isDestroyed) onConfirmed(name, scopes, res.getOrNull()) else issuing = false }
            })
        }
    }

    private fun onConfirmed(name: String, scopes: Set<Scope>, result: TokenConfirmResult?) {
        val d = TokenFlow.onResult(result, visible)
        val ticket = d.ticket
        if (ticket != null) { pending = Pending(ticket, name, scopes); issueIfReady(); return }
        issuing = false
        if (d.reason == TokenFlow.Reason.NO_SCREEN_LOCK) { showLockGuide(); return }
        Grants.toast(this, texts.get(when (d.reason) {
            TokenFlow.Reason.BUSY -> R.string.ui_token_confirm_busy
            else -> R.string.ui_token_not_confirmed
        }))
    }

    /** 증표가 있고 이 화면이 앞에 있을 때만 발급한다. 지문 창이 닫힌 직후에는 화면이 곧 다시 앞으로 오므로 [onResume]도 부른다. */
    private fun issueIfReady() {
        val p = pending ?: return
        if (!TokenFlow.readyToIssue(true, resumedNow, isDestroyed)) return
        pending = null
        val issuer = services.bearerIssuer
        val setup = services.serverSetup
        val clients = services.clients
        val app = applicationContext
        Background.run({
            val url = Channels.mcpUrl(setup.channelState())?.takeIf { Records.isSafeUrl(it) }
            issuer.issue(p.name, p.scopes, p.ticket) to url
        }) { r ->
            issuing = false
            val (issued, url) = r.getOrElse { e ->
                if (!isDestroyed) {
                    Grants.toast(this, when (e) {
                        is TooManyClientsException -> texts.get(R.string.ui_token_full, e.max)
                        is TokenNotConfirmedException -> texts.get(R.string.ui_token_not_confirmed)
                        else -> texts.get(R.string.ui_token_make_failed)
                    })
                }
                return@run
            }
            // 그사이 화면을 떠났으면 아무도 못 본 토큰이다 — 지우고 그 연결도 없앤다
            if (isDestroyed || !visible) {
                issued.plaintext.fill('\u0000')
                Background.run({ clients.revoke(issued.clientId) }) { r -> if (r.isFailure) ErrandyUi.notifyRevokeFailed(app) }
                return@run
            }
            val plain = issued.plaintext
            token = plain
            shownUrl = url
            command = Records.claudeCommand(url ?: "http://${texts.get(R.string.ui_token_phone_address)}:8765/mcp", plain)
            result()
        }
    }

    override fun onResume() {
        super.onResume()
        resumedNow = true
        // 잠금을 켜고 돌아왔으면 폼으로 돌아간다. 이름·권한은 그대로이고 발급은 사람이 다시 눌러야 한다(지문·PIN을 새로 받는다)
        if (lockGuide && services.tokenConfirmer.method() != TokenConfirmMethod.NONE) { lockGuide = false; form() }
        issueIfReady()
    }

    override fun onPause() {
        resumedNow = false
        super.onPause()
    }

    private fun showLockGuide() {
        keptName = nameField?.text?.toString()
        lockGuide = true
        form()
    }

    /** 처음 안내에서 왔으면 "‹ 처음 안내", 따라 하기에서 왔으면 "‹ 뒤로". */
    private fun backTo(): Int? = when (intent.getStringExtra(From.EXTRA)) {
        From.ONBOARDING -> R.string.ui_cn_back_guide
        From.GUIDE -> null
        else -> R.string.ui_back_connect
    }

    /** 화면 잠금이 없는 폰의 안내(S-10, 시안 15 맨 오른쪽). 토큰은 만들지 않는다. */
    private fun lockGuideView() {
        with(kit) {
            content.header(texts.get(R.string.ui_token_title), backTo())
            content.put(body(texts.get(R.string.ui_token_lock_lead)), 8)
            val tile = android.widget.FrameLayout(this@TokenActivity).apply {
                background = shape(color(R.color.ui_tile_warm), 15)
                val icon = android.widget.ImageView(this@TokenActivity).apply {
                    setImageResource(R.drawable.ui_ic_fingerprint)
                    setColorFilter(color(R.color.ui_tile_warm_ink))
                }
                addView(icon, android.widget.FrameLayout.LayoutParams(dp(26), dp(26), android.view.Gravity.CENTER))
            }
            val open = pill(texts.get(R.string.ui_token_lock_open)).apply { setOnClickListener { openLockSettings() } }
            val cardView = card(
                LinearLayout(this@TokenActivity).apply { addView(tile, LinearLayout.LayoutParams(dp(46), dp(46))) }, // 카드 안에서 가로로 늘어나지 않게 감싼다
                text(texts.get(R.string.ui_token_lock_title), 20f, ink, 600),
                body(texts.get(R.string.ui_token_lock_body)),
                open,
                gap = 12,
            )
            content.put(cardView, 20)
            content.put(small(texts.get(R.string.ui_token_lock_help)), 8)
        }
    }

    /** 잠금 설정 화면을 연다. 못 여는 폰이면 안내만 남기고 멈추지 않는다. */
    private fun openLockSettings() {
        for (action in listOf(android.provider.Settings.ACTION_SECURITY_SETTINGS, android.provider.Settings.ACTION_SETTINGS)) {
            try { startActivity(Intent(action)); return } catch (_: Exception) { /* 다음 길 */ }
        }
        // 설정 화면을 둘 다 못 열면 안내는 그대로 두고 손으로 켜는 길을 한 줄로 알린다
        Grants.toast(this, texts.get(R.string.ui_token_lock_cant_open))
    }

    private fun result() {
        val url = shownUrl
        val plain = token ?: return
        val cmd = command ?: return
        content.removeAllViews()
        with(kit) {
            content.header(texts.get(R.string.ui_token_shown_once), R.string.ui_back_token)
            content.put(body(texts.get(R.string.ui_token_leave_warning)), 8)
            // 더 자주 쓰는 [명령 복사]를 위로 올린다(HR-FR-63, 시안 14 ⑤). 화면과 내용은 같다.
            content.put(card(small(texts.get(R.string.ui_token_command_label)), secretText(cmd)), 16)
            content.put(pill(texts.get(R.string.ui_token_command_copy)).apply { setOnClickListener { copy(cmd) } }, 8)
            content.put(small(texts.get(R.string.ui_fs_token_messenger)), 6)
            content.put(card(small(texts.get(R.string.ui_token_label)), secretText(plain)), 16)
            content.put(pill(texts.get(R.string.ui_token_copy), Kit.Style.OUTLINE).apply { setOnClickListener { copy(plain) } }, 8)
            if (url != null && url.startsWith("http://")) content.put(banner(Channels.plainHttpNote(texts), danger = true), 12)
            if (url == null) content.put(banner(texts.get(R.string.ui_token_no_address)), 12)
            content.put(pill(texts.get(R.string.ui_token_done), Kit.Style.LINK).apply { setOnClickListener { SecretClipboard.clear(this@TokenActivity); finish() } }, 16)
        }
    }

    /** 글 뷰가 배열을 그대로 물게 해, 배열을 지우면 화면 글도 함께 지워진다. */
    private fun secretText(chars: CharArray): TextView = kit.text("", 14f).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        setText(chars, 0, chars.size)
        shownViews += this
    }

    private fun copy(chars: CharArray) {
        SecretClipboard.copy(this, chars)
        Grants.toast(this, texts.get(R.string.ui_token_copied))
    }

    /** 밝기·글자 크기·언어가 바뀌어도 토큰을 잃지 않고 같은 내용을 다시 그린다(L-5). */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        theme.applyStyle(R.style.Ui_Errandy, true)
        window.setBackgroundDrawable(ColorDrawable(getColor(R.color.ui_bg)))
        val name = nameField?.text?.toString().orEmpty()
        shownViews.clear()
        kit = Kit(this)
        content = page()
        val light = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) bars else 0, bars)
        if (token != null) result() else { form(); nameField?.setText(name) }
    }

    private fun wipe() {
        shownViews.forEach { it.text = "" }
        shownViews.clear()
        token?.fill('\u0000')
        command?.fill('\u0000')
        token = null
        command = null
    }

    /** 화면을 떠나면 평문을 지우고 처음 모양으로. */
    override fun onStop() {
        // 클립은 여기서 지우지 않는다 — 붙여넣으러 나가는 길도 onStop이다. 60초 타이머와 "다 옮겼어요"가 지운다.
        if (token != null) form()
        // 증표를 받아 놓고 화면을 떠났으면(발급 전) 버린다 — 보이지 않는 화면에서는 토큰을 만들지 않는다(HR-FR-7)
        if (pending != null) { pending = null; issuing = false }
        super.onStop()
    }

    override fun onDestroy() {
        wipe()
        super.onDestroy()
    }

    private companion object { const val MAX_CLIENTS = 5 }
}
