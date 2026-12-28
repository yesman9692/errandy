package io.github.yesman9692.errandy.ui.screens

import android.app.Activity
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.contracts.UiServicesProvider
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Onboarding
import io.github.yesman9692.errandy.ui.core.UiTexts
import io.github.yesman9692.errandy.ui.platform.Background
import io.github.yesman9692.errandy.ui.platform.ResUiTexts
import io.github.yesman9692.errandy.ui.platform.SecretClipboard
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * :ui 화면의 바탕. 구현은 `(application as UiServicesProvider).uiServices`에서 받는다.
 * 화면이 보이는 동안만 상태 리스너를 달고 [refresh]를 부른다.
 */
abstract class UiActivity : Activity() {
    protected val services: UiServices get() = (application as UiServicesProvider).uiServices
    protected lateinit var kit: Kit
    /** 지금 앱 언어의 글. 부를 때마다 이 화면의 리소스로 찾는다(결과를 담아 두지 않음). */
    protected val texts: UiTexts by lazy { ResUiTexts(this) }
    private val main = Handler(Looper.getMainLooper())
    /** 화면이 보이는 중(onStart~onStop). */
    protected var visible = false
        private set
    private var loading = false
    private var loadAgain = false

    private val safetyListener: () -> Unit = { postRefresh() }
    private val channelListener: (io.github.yesman9692.errandy.contracts.ChannelState) -> Unit = { postRefresh() }
    private val clientListener: (ClientEvent) -> Unit = { postRefresh() }

    private val tick = object : Runnable {
        override fun run() {
            if (!visible) return
            syncConsentBand()
            onTick()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Ui_Errandy)
        super.onCreate(savedInstanceState)
        kit = Kit(this)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        services.safetyStatus.addListener(safetyListener)
        services.tunnel.addListener(channelListener)
        services.clients.addListener(clientListener)
        main.postDelayed(tick, 1000)
    }

    override fun onResume() {
        super.onResume()
        syncConsentBand()
        refresh()
    }

    // ---- "연결 요청이 기다리고 있어요"(10.6의 2)

    private var consentBand: View? = null
    private var ignoreUntil = 0L
    private var ignoreExcept: View? = null
    private var ignoring = false

    protected fun consentWaiting(): Boolean = services.pendingConsent.remainingMs() > 0L

    /** 화면 맨 위(뒤로 가기보다 위)에 고정하는 띠. 누를 때만 승인 창을 연다. 저절로 열지 않는다. */
    private fun consentBand(): View = LinearLayout(this).apply {
        setPadding(kit.dp(22), kit.dp(10), kit.dp(22), kit.dp(4))
        val band = kit.banner(texts.get(R.string.ui_consent_waiting) + "  ›").apply {
            setOnClickListener { services.pendingConsent.open(); syncConsentBand() }
        }
        addView(band, kit.match(band))
        visibility = if (consentWaiting()) View.VISIBLE else View.GONE
        consentBand = this
    }

    private fun syncConsentBand() {
        val band = consentBand ?: return
        val want = if (consentWaiting()) View.VISIBLE else View.GONE
        if (band.visibility == want) return
        band.visibility = want
        ignoreTouches()
    }

    /** 화면이 밀린 직후 [SHIFT_GUARD_MS] 동안 시작한 누르기를 버린다(밀려 온 다른 것을 누르지 않게). [except]는 늘 눌린다. */
    protected fun ignoreTouches(except: View? = null) {
        ignoreUntil = SystemClock.uptimeMillis() + SHIFT_GUARD_MS
        ignoreExcept = except
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) ignoring = ev.eventTime < ignoreUntil && !hits(ignoreExcept, ev)
        return ignoring || super.dispatchTouchEvent(ev)
    }

    private fun hits(v: View?, ev: MotionEvent): Boolean {
        val r = Rect()
        return v != null && v.getGlobalVisibleRect(r) && r.contains(ev.x.toInt(), ev.y.toInt())
    }

    /** 다른 창(팝업·안전 화면)이 닫히고 돌아왔을 때도 다시 읽는다. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // 앱이 얼었거나 죽어 타이머가 못 돌았으면 지금 지운다(초점이 있어야 클립 주인을 확인할 수 있다)
            SecretClipboard.clearIfDue(this, focused = true)
            refresh()
        }
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(tick)
        services.safetyStatus.removeListener(safetyListener)
        services.tunnel.removeListener(channelListener)
        services.clients.removeListener(clientListener)
        super.onStop()
    }

    protected fun postRefresh() = main.post { if (visible) refresh() }

    /**
     * 서비스 읽기([read])는 백그라운드에서, 그리기([show])만 메인에서(M-1). 읽는 중에 또 부르면 끝난 뒤
     * 한 번 더 읽는다. 화면이 안 보이면 버린다 — 다시 보일 때 [refresh]가 또 불린다.
     */
    protected fun <T> load(read: () -> T, show: (T) -> Unit) {
        if (loading) {
            loadAgain = true
            return
        }
        loading = true
        Background.run({ read() }) { r ->
            loading = false
            if (!visible || isDestroyed) return@run
            r.onSuccess(show).onFailure { Log.w("ErrandyUi", "상태를 읽지 못함: ${it.javaClass.simpleName}") }
            if (loadAgain) {
                loadAgain = false
                refresh()
            }
        }
    }

    /** 상태를 다시 읽어 화면을 맞춘다. */
    protected open fun refresh() {}

    /** 1초마다(남은 시간 표시 등). */
    protected open fun onTick() {}

    /** 시스템 막대·자판만큼 안쪽 여백(안드로이드 15는 화면 끝까지 그림). */
    protected fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
    }

    /** 세로로 넘기는 한 쪽. 돌려주는 값 = 내용을 담는 칸(부모가 ScrollView). */
    protected fun page(consentOnTop: Boolean = false): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(22), kit.dp(14), kit.dp(22), kit.dp(28))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val root = if (!consentOnTop) scroll else LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(consentBand(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        applyInsets(root)
        setContentView(root)
        return column
    }

    /** 넘기는 글 아래에 고정 칸이 있는 쪽. (글 칸, 아래 칸). */
    protected fun pageWithFooter(consentOnTop: Boolean = false): Pair<LinearLayout, LinearLayout> {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(22), kit.dp(14), kit.dp(22), kit.dp(16))
        }
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(22), kit.dp(10), kit.dp(22), kit.dp(14))
        }
        val scroll = ScrollView(this).apply {
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (consentOnTop) addView(consentBand(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        applyInsets(root)
        setContentView(root)
        return column to footer
    }

    /**
     * [bottom]을 [footer]에 고정한다. 화면 높이의 2/3를 넘으면(아주 큰 글씨, 가로 화면)
     * 고정을 풀고 본문([content]) 끝에 붙여 화면 전체를 스크롤한다.
     */
    protected fun pinBottom(bottom: LinearLayout, content: LinearLayout, footer: LinearLayout) {
        val metrics = resources.displayMetrics
        bottom.setPadding(kit.dp(24), kit.dp(2), kit.dp(24), kit.dp(14))
        bottom.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val screen = (resources.configuration.screenHeightDp * metrics.density).toInt()
        if (Onboarding.pinned(bottom.measuredHeight, screen)) {
            footer.addView(View(this).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(1)))
            footer.addView(bottom)
            footer.visibility = View.VISIBLE
        } else {
            bottom.setPadding(0, 0, 0, 0)
            content.addView(bottom)
        }
    }

    protected fun LinearLayout.put(v: View, top: Int = 12): View {
        addView(v, kit.match(v, top))
        return v
    }

    /** 뒤로 글 단추 + 화면 제목. */
    protected fun LinearLayout.header(title: String, backTo: Int? = null) {
        // 시안처럼 돌아갈 곳의 이름을 보인다("‹ 메인"). 이름을 안 주면 "‹ 뒤로"
        val backText = if (backTo != null) "‹ " + texts.get(backTo) else texts.get(R.string.ui_common_back)
        val back = kit.pill(backText, Kit.Style.LINK).apply { setOnClickListener { finish() } }
        addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = -kit.dp(14) })
        put(kit.title(title), 4)
    }

    private companion object {
        const val SHIFT_GUARD_MS = 500L
    }
}
