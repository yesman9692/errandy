package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import android.app.Activity
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.contracts.ConsentPresenter
import io.github.yesman9692.errandy.contracts.ConsentRequest
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.PendingConsent
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.safety.alert.Attention
import io.github.yesman9692.errandy.safety.core.ConsentFlow
import io.github.yesman9692.errandy.safety.policy.PolicyNotifier
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** 열린 연결 승인 창 하나. 창(Activity)은 Intent가 아니라 여기서 내용을 읽는다 — 다른 앱이 가짜 창을 띄우게 할 수 없다. */
internal object ConsentBridge {
    const val NOTIF_ID = 7150
    class Pending(val flow: ConsentFlow, val cont: Continuation<ConsentResult>) {
        @Volatile var resumed = false
        // 창을 나갔다 돌아와도(다시 만들어져도) 이어지는 것
        var digits = ""
        var viewOnly = false
        /** 지금 화면에 보이는 창. 없으면 null. */
        @Volatile var shownBy: Activity? = null
        /** 지문·잠금 확인 창이 떠 있는 동안(그때는 우리 창이 멈춰 있을 수 있다). */
        @Volatile var authenticating = false
        val onScreen: Boolean get() = shownBy != null || authenticating
    }
    @Volatile var current: Pending? = null
    private val main = Handler(Looper.getMainLooper())
    /** 알림 지우기. 창(Activity)이 뜬 뒤에도 남아 있어야 해서 [finisher]와 따로 둔다. */
    @Volatile var noticeCancel: (() -> Unit)? = null
    /** 최근 앱에 남은 창 지우기(창이 안 보이는 동안 끝났을 때도). */
    @Volatile var taskRemover: (() -> Unit)? = null
    /** 떠 있는 창 닫기. */
    @Volatile var finisher: (() -> Unit)? = null

    @Synchronized fun complete(p: Pending, r: ConsentResult) {
        if (p.resumed) return
        p.resumed = true
        Attention.stop("consent")
        if (current === p) current = null
        try { noticeCancel?.invoke() } catch (_: Exception) {}
        try { finisher?.invoke() } catch (_: Exception) {}
        try { taskRemover?.invoke() } catch (_: Exception) {}
        p.cont.resume(r)
    }

    fun scheduleTimeout(p: Pending) { main.postDelayed({ if (!p.resumed) complete(p, p.flow.timeOut()) }, p.flow.timeoutMs) }
}

/**
 * 계약 [ConsentPresenter] 구현(V-FR-008·009): 보호 화면(표식 없음 + 화면 캡처 금지)에 리다이렉트 호스트를 크게, 클라이언트가 붙인 이름은 "참고용" 칸에 작게,
 * 브라우저에 뜬 4자리 입력 → 생체인증. 한 번에 하나(Busy). 최대 120초.
 *
 * 나갔다 돌아오는 길(10.6의 2)은 넷이다: 브라우저의 [reshow], 최근 앱, 알림, Errandy의 띠([open]). 모두 **같은 요청**의 창이다.
 */
class ActivityConsentPresenter(private val app: Context) : ConsentPresenter, PendingConsent {
    private val window get() = Intent(app, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 창을 앞으로 가져온다. 안드로이드가 막아도(뒤에서 띄우기) 알림으로 갈 수 있다. */
    private fun show() {
        val i = window
        try { app.startActivity(i) } catch (_: Exception) {}
        val pi = PendingIntent.getActivity(app, ConsentBridge.NOTIF_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = ResSafetyTexts(app)
        PolicyNotifier.post(app, ConsentBridge.NOTIF_ID, t.get(R.string.safety_con_title), t.get(R.string.safety_con_notif_text), pi, fullScreen = true, autoCancel = false) // 숫자를 보러 나갔다 다시 돌아올 길 — 끝나면 지운다
    }

    private fun removeTasks() {
        val am = app.getSystemService(ActivityManager::class.java) ?: return
        for (task in am.appTasks) {
            if (task.taskInfo.baseIntent.component?.className == ConsentActivity::class.java.name) task.finishAndRemoveTask()
        }
    }

    /** 끝내기([ConsentBridge.complete])와 같은 잠금 안에서 본다: 끝난 요청의 창이나 알림을 되살리지 않게. */
    override fun reshow(requestId: String): Boolean = synchronized(ConsentBridge) {
        val p = ConsentBridge.current ?: return false
        if (!p.flow.mayReshow(requestId, p.onScreen)) return false
        show()
        true
    }

    override fun remainingMs(): Long = ConsentBridge.current?.flow?.takeIf { it.waiting() }?.remainingMs() ?: 0L

    override fun open() = synchronized(ConsentBridge) {
        if (remainingMs() > 0L) try { app.startActivity(window) } catch (_: Exception) {}
    }

    override suspend fun ask(req: ConsentRequest): ConsentResult {
        synchronized(ConsentBridge) { if (ConsentBridge.current != null) return ConsentResult.Busy }
        return suspendCancellableCoroutine { cont ->
            val p = ConsentBridge.Pending(ConsentFlow(req, System::currentTimeMillis), cont)
            synchronized(ConsentBridge) {
                if (ConsentBridge.current != null) { cont.resume(ConsentResult.Busy); return@suspendCancellableCoroutine }
                ConsentBridge.current = p
            }
            ConsentBridge.finisher = null
            ConsentBridge.taskRemover = ::removeTasks
            ConsentBridge.noticeCancel = { PolicyNotifier.cancel(app, ConsentBridge.NOTIF_ID) }
            ConsentBridge.scheduleTimeout(p)
            Attention.init(app); Attention.start("consent")
            cont.invokeOnCancellation { ConsentBridge.complete(p, p.flow.deny()) } // :auth가 기다림을 그만두면 창을 닫는다
            synchronized(ConsentBridge) { if (!p.resumed) show() }
        }
    }
}

/**
 * 연결 승인 창(시안 08). 표식이 없어 비서에게 보호 화면이다(V-FR-033). 화면 캡처 금지, 가려진 상태의 터치 무시.
 * 가운데 정렬: 돌아갈 주소를 카드 속 크게, 클라이언트가 붙인 이름은 점선 "참고용" 한 줄로 격을 낮춘다. 4자리는 칸 넷(숨은 입력칸 하나 + 칸 그림),
 * 범위는 고르는 카드 둘. 4자리를 다 넣기 전엔 지문 단추가 꺼져 있다(눌러도 아무 일 없고, 누를 때도 한 번 더 확인한다). 뒤로 가기는 거절.
 * 홈·최근 앱으로 나가면 요청이 끝날 때까지 최근 앱에 남고(미리 보기는 비어 있다), 돌아오면 넣던 숫자와 고른 범위가 그대로다.
 */
class ConsentActivity : Activity() {
    private val t: SafetyTexts get() = ResSafetyTexts(this)
    private var mine: ConsentBridge.Pending? = null

    override fun onUserInteraction() { super.onUserInteraction(); Attention.touched() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val p = ConsentBridge.current
        if (p == null) { PolicyNotifier.cancel(this, ConsentBridge.NOTIF_ID); finishAndRemoveTask(); return } // 검수 L-1: 지난 요청의 알림이 남아 있지 않게
        mine = p
        ConsentBridge.finisher = { runOnUiThread { if (!isFinishing) finishAndRemoveTask() } }
        val req = p.flow.req
        val kit = Kit(this)
        val c = kit.p
        val page = kit.page().apply { gravity = Gravity.CENTER_HORIZONTAL }
        // 머리: 링크 아이콘 원 + 제목
        page.addView(FrameLayout(this).apply {
            background = GradientShape.oval(c.accSoft)
            addView(kit.icon(R.drawable.safety_i_link, 28, c.acc).apply { layoutParams = FrameLayout.LayoutParams(kit.dp(28f), kit.dp(28f), Gravity.CENTER) })
        }, kit.lp(w = kit.dp(56f), h = kit.dp(56f), top = 14).apply { gravity = Gravity.CENTER_HORIZONTAL })
        page.addView(kit.tv(t.get(R.string.safety_con_title), 24f, 600).apply { gravity = Gravity.CENTER }, kit.lp(top = 8))
        // 돌아갈 주소(폰이 읽은 값)가 주인공
        val host = kit.card().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(kit.dp(16f), kit.dp(12f), kit.dp(16f), kit.dp(12f)) }
        host.addView(kit.tv(t.get(R.string.safety_con_return_label), 12.5f, 600, c.sub).apply { gravity = Gravity.CENTER })
        host.addView(kit.tv(ConsentFlow.displayHost(req.redirectHost), 28f, 700).apply { gravity = Gravity.CENTER }, kit.lp(top = 2))
        page.addView(host, kit.lp(top = 14))
        page.addView(kit.tv(t.get(R.string.safety_con_deny_hint), 13f, 400, c.sub).apply { gravity = Gravity.CENTER }, kit.lp(top = 8, start = 6, end = 6))
        // 클라이언트가 스스로 붙인 이름 = 바깥 글 → 점선 "참고용" 한 줄
        page.addView(kit.refBox(t.get(R.string.safety_con_ref), ConsentFlow.displayClientName(req.clientName)), kit.lp(top = 10))
        // 4자리: 숨은 입력칸 하나 위에 칸 그림 넷
        page.addView(kit.tv(t.get(R.string.safety_con_digits), 16f, 600).apply { gravity = Gravity.CENTER }, kit.lp(top = 16, bottom = 8))
        val boxes = (0 until 4).map { kit.tv("", 28f, 700).apply { gravity = Gravity.CENTER; includeFontPadding = false } }
        val pinRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        boxes.forEachIndexed { i, b -> pinRow.addView(b, LinearLayout.LayoutParams(kit.dp(56f), kit.dp(64f)).apply { if (i > 0) marginStart = kit.dp(10f) }) }
        val code = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; filterTouchesWhenObscured = true
            background = null; setTextColor(0); isCursorVisible = false; setPadding(0, 0, 0, 0); contentDescription = t.get(R.string.safety_con_digits)
            // 칸에는 ASCII 숫자만 남긴다(바꾸는 필터가 숫자 키 필터보다 먼저 돈다)
            filters = arrayOf(InputFilter { source, start, end, _, _, _ ->
                val part = source.subSequence(start, end)
                ConsentFlow.toAsciiDigits(part).takeIf { it != part.toString() }
            }, InputFilter.LengthFilter(4))
        }
        page.addView(FrameLayout(this).apply {
            addView(pinRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)); addView(code, FrameLayout.LayoutParams(-1, kit.dp(64f), Gravity.CENTER))
        }, kit.lp(h = kit.dp(64f)))
        // 같은 폰의 브라우저에서 연결하면 이 창이 숫자를 가린다. 뒤로 가기는 거절이므로 나가는 길을 알려 준다.
        val help = kit.tv(t.get(R.string.safety_con_digits_help), 13f, 400, c.sub).apply { gravity = Gravity.CENTER }
        page.addView(help, kit.lp(top = 8))
        // 범위: 고르는 카드 둘
        val scopeCards = ArrayList<Pair<LinearLayout, Boolean>>()
        if (req.requestedScopes != setOf(Scope.READ)) {
            page.addView(kit.label(t.get(R.string.safety_con_scope_label)), kit.lp(top = 14, bottom = 6, start = 2).apply { gravity = Gravity.START })
            val grid = LinearLayout(this)
            fun scopeCard(title: String, sub: String, isView: Boolean): LinearLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12f), kit.dp(10f), kit.dp(12f), kit.dp(10f)); isClickable = true; filterTouchesWhenObscured = true
                addView(kit.tv(title, 14.5f, 600)); addView(kit.tv(sub, 12f, 400, c.sub), kit.lp(top = 2))
                setOnClickListener { p.viewOnly = isView; scopeCards.forEach { (v, iv) -> v.background = scopeBg(kit, iv == p.viewOnly); kit.asRadio(v, iv == p.viewOnly) } }
            }.also { scopeCards += it to isView }
            grid.addView(scopeCard(t.get(R.string.safety_con_scope_all), t.get(R.string.safety_con_scope_all_sub), false), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = kit.dp(4f) })
            grid.addView(scopeCard(t.get(R.string.safety_con_scope_view), t.get(R.string.safety_con_scope_view_sub), true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = kit.dp(4f) })
            scopeCards.forEach { (v, iv) -> v.background = scopeBg(kit, iv == p.viewOnly); kit.asRadio(v, iv == p.viewOnly) } // TalkBack이 무엇이 골라져 있는지 읽게(검수 M-5)
            page.addView(grid)
        }
        // 아래 고정: 거절 1 : 지문으로 승인 2
        val footer = kit.footerBox()
        val status = kit.tv("", 13.5f, 600, c.warn).apply { gravity = Gravity.CENTER }
        footer.addView(status, kit.lp(bottom = 8))
        val buttons = ButtonRow(kit, t.get(R.string.safety_common_decline), t.get(R.string.safety_common_approve_fingerprint), R.drawable.safety_i_finger)
        footer.addView(buttons.view)
        buttons.deny.setOnClickListener { answer(p.flow.deny()) }
        fun refresh() { kit.setEnabledLook(buttons.ok, code.text.length == 4) }
        code.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val d = s?.toString().orEmpty()
                p.digits = d
                boxes.forEachIndexed { i, b ->
                    b.text = d.getOrNull(i)?.toString() ?: ""
                    val filled = i < d.length; val current = i == d.length
                    b.background = kit.shape(c.card, 14f, if (filled) c.ink else if (current) c.acc else c.line, 2f)
                }
                refresh()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        code.setText(p.digits) // 넣던 숫자(처음에는 빈칸)로 칸 그림을 맞춘다
        code.setSelection(code.text.length)
        buttons.ok.setOnClickListener {
            if (code.text.length != 4) return@setOnClickListener
            if (!p.flow.submitCode(code.text.toString())) {
                p.flow.result?.let { answer(it); return@setOnClickListener }
                status.text = t.plural(R.plurals.safety_con_wrong, ConsentFlow.MAX_WRONG - p.flow.wrongCodes); code.setText(""); return@setOnClickListener
            }
            p.authenticating = true
            BiometricGate.verify(this@ConsentActivity, t.get(R.string.safety_con_bio), ConsentFlow.displayHost(req.redirectHost)) { proof ->
                p.authenticating = false
                if (proof == null) { status.text = t.get(R.string.safety_common_auth_failed); return@verify }
                p.flow.biometricPassed(p.viewOnly)?.let { answer(it) }
            }
        }
        val root = kit.screen(page, footer, withIme = true)
        keepHelpVisible(root.getChildAt(0) as ScrollView, pinRow, help, kit.dp(8f))
        setContentView(root)
        setFinishOnTouchOutside(false)
    }

    private fun scopeBg(kit: Kit, on: Boolean) = if (on) kit.shape(kit.p.accSoft, 16f, kit.p.acc, 1.5f) else kit.shape(kit.p.card, 16f, kit.p.line, 1.5f)

    /** 숫자 자판이 올라와 자리가 줄면 숫자 칸 아래 도움말의 끝까지 보이게 넘긴다. 숫자 칸이 위로 넘어가지는 않게 한다. */
    private fun keepHelpVisible(scroll: ScrollView, pins: View, help: View, gap: Int) {
        fun top(v: View): Int = Rect().also { v.getDrawingRect(it); scroll.offsetDescendantRectToMyCoords(v, it) }.top
        scroll.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            if (b - t >= oldB - oldT) return@addOnLayoutChangeListener
            scroll.post {
                if (window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != true) return@post
                val y = ConsentFlow.scrollToShow(scroll.scrollY, scroll.height, top(pins) - gap, top(help) + help.height + gap)
                if (y != scroll.scrollY) scroll.smoothScrollTo(0, y)
            }
        }
    }

    override fun onStart() { super.onStart(); mine?.shownBy = this }
    override fun onStop() { super.onStop(); mine?.let { if (it.shownBy === this) it.shownBy = null } }

    override fun onResume() { super.onResume(); val m = mine; if ((m == null || ConsentBridge.current !== m) && !isFinishing) finishAndRemoveTask() }

    private fun answer(r: ConsentResult) { mine?.let { ConsentBridge.complete(it, r) }; finishAndRemoveTask() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { mine?.let { answer(it.flow.deny()) } ?: finishAndRemoveTask() }
}
