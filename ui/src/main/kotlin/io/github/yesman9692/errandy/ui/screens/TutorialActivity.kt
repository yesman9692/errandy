package io.github.yesman9692.errandy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Tutorial
import io.github.yesman9692.errandy.ui.core.Tutorial.Mark
import io.github.yesman9692.errandy.ui.platform.Browser
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs
import io.github.yesman9692.errandy.ui.widget.Kit
import io.github.yesman9692.errandy.ui.widget.RobotFaceView

/**
 * 튜토리얼 "한번 시켜 볼까요?"(spec-first-use 2.5, 시안 50). 표식이 없어 비서에게 보호 화면이다.
 * 할 일은 말을 복사하고 Claude를 여는 것뿐이다. 지문·승인을 건너뛰는 길은 없다.
 */
class TutorialActivity : UiActivity() {
    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout
    private var progress: Tutorial.Progress? = null
    private var viewOnly = false
    private var shownKey: Any? = null

    private data class Data(val passed: Set<Int>, val start: Tutorial.Progress?, val viewOnly: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(24), kit.dp(8), kit.dp(24), kit.dp(28))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(kit.bg)
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        applyInsets(scroll)
        setContentView(scroll)
        // 끝난 기록은 지우므로(save), 끝 화면에서 글자 크기·언어를 바꿔 다시 만들어질 때는 화면이 들고 있던 것을 쓴다
        progress = Tutorial.decode(savedInstanceState?.getString(KEY_END) ?: prefs.tutorialProgress)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        progress?.takeIf { it.current == null }?.let { outState.putString(KEY_END, it.encode()) }
    }

    override fun onResume() {
        services.tutorial.seen() // 직접 돌아왔다 — 돌아오는 작은 창은 거둔다
        super.onResume()
    }

    override fun refresh() {
        val need = progress == null
        load({
            Data(
                services.tutorial.passed(),
                if (need) Tutorial.start(services.tutorial.apps()) else null,
                services.safetyStatus.snapshot().mode == OperatingMode.READ_ONLY,
            )
        }) { d ->
            viewOnly = d.viewOnly
            val before = progress ?: d.start ?: return@load
            save(before.absorb(d.passed))
            draw()
        }
    }

    /** 보이는 동안(화면 나누기 등) 확인되면 바로 ✓. */
    override fun onTick() {
        val p = progress ?: return
        if (p.unsure && p.pressed in services.tutorial.passed()) refresh()
    }

    private fun save(p: Tutorial.Progress) {
        progress = p
        if (p.current == null) {
            prefs.tutorial = Tutorial.DONE
            prefs.tutorialProgress = null
            services.tutorial.cancel()
        } else prefs.tutorialProgress = p.encode()
    }

    private fun phrase(step: Int): String = texts.get(
        when (step) {
            1 -> R.string.ui_tut_1
            2 -> if (viewOnly) R.string.ui_tut_2_view else R.string.ui_tut_2
            else -> R.string.ui_tut_3
        },
    )

    private fun draw() {
        val p = progress ?: return
        val key = listOf(p, viewOnly)
        if (key == shownKey) return
        shownKey = key
        content.removeAllViews()
        val current = p.current
        with(kit) {
            val top = LinearLayout(this@TutorialActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                addView(small(texts.get(R.string.ui_tut_top)), LinearLayout.LayoutParams(0, -2, 1f))
                if (current != null) addView(pill(texts.get(R.string.ui_tut_quit), Kit.Style.LINK).apply { setOnClickListener { quit() } })
            }
            content.put(top, 0)
            if (current != null) content.put(title(texts.get(R.string.ui_tut_title)), 4)
            else {
                content.put(centered(RobotFaceView(this@TutorialActivity), 120, 82), 24)
                content.put(title(texts.get(if (viewOnly) R.string.ui_tut_end_view else R.string.ui_tut_end), center = true), 14)
            }
            p.steps.forEachIndexed { i, step ->
                val view = if (step == current) openRow(p, i + 1, step) else closedRow(i + 1, step, p.marks[step])
                content.put(view, if (i == 0) 18 else 10)
            }
            // 연습에서 앱을 열었으면 다시 막는 곳을 알려 준다(10.2). 건너뛴 때는 없다
            if (current == null && p.marks[3] == Mark.DONE) content.put(ConnectViews(this).note(texts.get(R.string.ui_tut_end_opened)), 12)
            if (current == null) content.put(pill(texts.get(R.string.ui_onb_finish_home)).apply { setOnClickListener { goHome() } }, 24)
        }
    }

    private fun number(n: Int, mark: Mark?, on: Boolean): View = with(kit) {
        text(if (mark == Mark.DONE) "✓" else "$n", 13f, if (mark == Mark.DONE || on) accInk else sub, 700).apply {
            gravity = Gravity.CENTER
            background = shape(if (mark == Mark.DONE) vio else if (on) acc else card, 40, if (mark == Mark.DONE || on) null else line)
            if (mark == Mark.DONE) contentDescription = texts.get(R.string.ui_tut_done_mark)
            minWidth = dp(26)
            minHeight = dp(26)
        }
    }

    private fun closedRow(n: Int, step: Int, mark: Mark?): View = with(kit) {
        val line = LinearLayout(this@TutorialActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(number(n, mark, false))
            addView(text(phrase(step), 15f, if (mark == Mark.DONE) ink else sub), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            if (mark == Mark.SKIPPED) addView(small(texts.get(R.string.ui_tut_skipped)), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        card(line)
    }

    private fun openRow(p: Tutorial.Progress, n: Int, step: Int): View = with(kit) {
        val head = LinearLayout(this@TutorialActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(number(n, null, true))
            addView(text(texts.get(R.string.ui_tut_quoted, phrase(step)), 18f, ink, 600), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }
        val box = card(head, highlight = acc, gap = 8)
        fun put(v: View, top: Int = 8) = box.addView(v, match(v, top))
        if (p.unsure) put(text(texts.get(R.string.ui_tut_unsure), 14f, acc, 600))
        else {
            put(text(texts.get(R.string.ui_tut_paste), 14f))
            put(text(texts.get(R.string.ui_tut_back), 14f), 0)
        }
        val note = when (step) {
            2 -> R.string.ui_tut_2_note
            3 -> R.string.ui_tut_3_note
            else -> null
        }
        note?.let { put(this@TutorialActivity.note(texts.get(it))) }
        if (p.unsure) {
            put(pill(texts.get(R.string.ui_tut_did)).apply { setOnClickListener { move(Mark.DONE) } }, 14)
            put(pill(texts.get(R.string.ui_tut_again), Kit.Style.OUTLINE).apply { setOnClickListener { go(step) } })
        } else {
            put(pill(texts.get(R.string.ui_tut_go)).apply { setOnClickListener { go(step) } }, 14)
        }
        put(pill(texts.get(R.string.ui_tut_skip), Kit.Style.LINK).apply { setOnClickListener { move(Mark.SKIPPED) } }, 4)
        box
    }

    private fun note(s: CharSequence): View = ConnectViews(kit).note(s)

    private fun move(mark: Mark) {
        val p = progress ?: return
        services.tutorial.cancel()
        save(p.mark(mark))
        draw()
    }

    /** 말을 복사하고 Claude를 연다. ✓는 이 뒤에 끝난 명령만 센다. */
    private fun go(step: Int) {
        val p = progress ?: return
        services.tutorial.arm(step, p.lastLeft, openedPackage())
        save(p.press()) // 다시 그리지 않는다 — 돌아왔을 때 그린다
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Errandy", phrase(step)))
        if (!Browser.openClaude(this)) Grants.toast(this, texts.get(R.string.ui_home_toast_claude_failed))
    }

    /** [Browser.openClaude]가 여는 앱: Claude 앱, 없으면 기본 브라우저. */
    private fun openedPackage(): String? =
        if (packageManager.getLaunchIntentForPackage(Browser.CLAUDE_PACKAGE) != null) Browser.CLAUDE_PACKAGE
        else packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Browser.CLAUDE_SITE)), 0)?.activityInfo?.packageName

    private fun quit() {
        services.tutorial.cancel()
        prefs.tutorialProgress = null
        goHome()
    }

    private fun goHome() {
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    companion object {
        private const val KEY_END = "end"
        /** 처음부터 시작해 연다(해 볼래요·다시 하기). */
        fun start(context: Context) {
            val prefs = Prefs(context)
            prefs.tutorialProgress = null
            if (prefs.tutorial == null) prefs.tutorial = Tutorial.SKIPPED // 골랐다 — 다시 묻지 않는다
            context.startActivity(Intent(context, TutorialActivity::class.java))
        }
    }
}
