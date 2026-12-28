package io.github.yesman9692.errandy.ui.screens

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.platform.Browser
import io.github.yesman9692.errandy.ui.platform.Grants

/**
 * [설정](시안 13 ③): Claude가 다룰 앱, 권한 점검, 처음 안내 다시 보기 세 줄(HR-FR-61).
 * 메인과 함께 비서 허용 표식([R.id.own_screen])을 붙이는 두 화면 중 하나다(HR-FR-24, HR-AC-22): K33이 켜진 때 Claude가 메인 → 설정으로 갈 수 있다.
 * 누를 수 있는 뷰는 [actionView]에서만 만들고 모두 `OwnUiCatalog`의 이름을 가진다. 사람 전용 줄은 [R.id.own_sensitive]로 감싼다(HR-FR-25).
 */
class SettingsActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private var shown: Int? = null
    /** 브라우저를 열지 못했다 — 주소를 보인다. 화면을 나가면 지운다. */
    private var noBrowser = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(22), kit.dp(14), kit.dp(22), kit.dp(28))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val root = FrameLayout(this).apply {
            id = R.id.own_screen
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        applyInsets(root)
        setContentView(root)
        content = column
        draw(-1)
    }

    override fun onStop() {
        super.onStop()
        if (noBrowser) {
            noBrowser = false
            shown?.let { draw(it) }
        }
    }

    override fun refresh() = load({ Grants.summary(this, services).let { if (it.ready) 0 else it.pendingRequired.size.coerceAtLeast(1) } }) { left ->
        if (left != shown) draw(left)
    }

    private fun draw(left: Int) {
        shown = left
        content.removeAllViews()
        with(kit) {
            content.header(texts.get(R.string.ui_st_title), R.string.ui_back_main)
            content.put(text(texts.get(R.string.ui_st_group_claude), 13f, sub, 600), 18)
            content.put(row("home_app_access_open", R.drawable.ui_ic_menu_apps, texts.get(R.string.ui_st_apps_title), texts.get(R.string.ui_st_apps_sub), null), 10)
            content.put(text(texts.get(R.string.ui_st_group_phone), 13f, sub, 600), 18)
            val value = when {
                left < 0 -> null
                left == 0 -> texts.get(R.string.ui_st_check_ok)
                else -> texts.get(R.string.ui_st_check_left, left)
            }
            content.put(row("home_checklist_open", R.drawable.ui_ic_menu_check, texts.get(R.string.ui_st_check_title), texts.get(R.string.ui_st_check_sub), value), 10)
            content.put(text(texts.get(R.string.ui_st_group_help), 13f, sub, 600), 18)
            content.put(row("home_intro_replay", R.drawable.ui_ic_menu_info, texts.get(R.string.ui_st_intro_title), null, null), 10)
            content.put(row("home_tutorial_open", R.drawable.ui_ic_menu_info, texts.get(R.string.ui_st_tutorial), null, null), 10)
            content.put(row("home_release_open", R.drawable.ui_ic_menu_download, texts.get(R.string.ui_st_version, versionName()), texts.get(R.string.ui_st_version_sub), texts.get(R.string.ui_st_new_version), valueStrong = true), 10)
            content.put(row("home_licenses_open", R.drawable.ui_ic_menu_info, texts.get(R.string.ui_st_licenses), null, null), 10)
            if (noBrowser) content.put(addressBox(), 14)
        }
    }

    /** 연결된 기기가 없으면 연결 안내로 간다(2.5). */
    private fun openTutorial() = load({ services.clients.list().isEmpty() }) { none ->
        if (none) startActivity(Intent(this, ConnectGuideActivity::class.java)) else TutorialActivity.start(this)
    }

    private fun versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    /** 주소는 길게 눌러 복사한다. 줄바꿈 글자가 섞이지 않게 보통 TextView를 쓴다. */
    private fun addressBox(): View = with(kit) {
        val address = android.widget.TextView(this@SettingsActivity).apply {
            text = Browser.LATEST_RELEASE
            textSize = 14f
            setTextColor(ink)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextIsSelectable(true)
        }
        val box = LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(color(R.color.ui_vglow), 16)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(text(texts.get(R.string.ui_st_no_browser), 13.5f, ink))
            addView(address)
        }
        FrameLayout(this@SettingsActivity).apply {
            id = R.id.own_sensitive
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(box)
        }
    }

    /** 한 줄(카드): 작은 그림, 이름·설명, 오른쪽 글, ›. 누를 수 있게 만드는 곳은 [actionView]뿐이다. */
    private fun row(id: String, icon: Int, title: String, subText: String?, value: String?, valueStrong: Boolean = false): View = with(kit) {
        val tile = FrameLayout(this@SettingsActivity).apply {
            background = shape(color(R.color.ui_vglow), 14)
            addView(ImageView(this@SettingsActivity).apply { setImageResource(icon); setColorFilter(vio) }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        val titleView = text(title, 16f, ink, 500)
        val valueView = value?.let { text(it, 13.5f, if (valueStrong) kit.vio else kit.sub, if (valueStrong) 700 else 400) }
        // 제목의 낱말이 가운데서 끊길 만큼 좁으면(영어·큰 글씨의 버전 줄) 오른쪽 글을 설명 아래로 내린다
        val below = valueStrong && valueView != null && run {
            val taken = dp(22 * 2 + 14 + 10 + 40 + 12 + 8 + 4 + 20) + valueView.paint.measureText(value).toInt()
            title.split(' ').maxOf { titleView.paint.measureText(it) } > resources.displayMetrics.widthPixels - taken
        }
        val texts = LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleView)
            subText?.let { addView(small(it), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) }) }
            if (below) addView(valueView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        val line = LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(card, 22, line)
            setPadding(dp(14), dp(14), dp(10), dp(14))
            addView(tile, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            if (!below) valueView?.let { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) }) }
            addView(ImageView(this@SettingsActivity).apply { setImageResource(R.drawable.ui_ic_menu_chevron); setColorFilter(kit.sub) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(4) })
        }
        actionView(id, line)
    }

    /** 누를 수 있는 요소를 만드는 유일한 곳. */
    private fun actionView(id: String, view: View): View {
        view.id = viewId(id)
        view.setOnClickListener { onAction(id) }
        if (!Home.isSensitive(id)) return view
        return FrameLayout(this).apply {
            this.id = R.id.own_sensitive
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun viewId(name: String): Int = when (name) {
        "home_app_access_open" -> R.id.home_app_access_open
        "home_checklist_open" -> R.id.home_checklist_open
        "home_intro_replay" -> R.id.home_intro_replay
        "home_licenses_open" -> R.id.home_licenses_open
        "home_release_open" -> R.id.home_release_open
        "home_tutorial_open" -> R.id.home_tutorial_open
        else -> error("등록되지 않은 설정 요소: $name")
    }

    private fun onAction(id: String) {
        when (id) {
            "home_app_access_open" -> Grants.openSafetyScreen(this, services, SafetyScreen.APP_ACCESS)
            "home_checklist_open" -> startActivity(Intent(this, ChecklistActivity::class.java).putExtra(ChecklistActivity.EXTRA_FROM_SETTINGS, true))
            "home_intro_replay" -> startActivity(Intent(this, OnboardingActivity::class.java))
            "home_release_open" -> if (!Browser.open(this, Browser.LATEST_RELEASE)) {
                noBrowser = true
                shown?.let { draw(it) }
            }
            "home_tutorial_open" -> openTutorial()
            "home_licenses_open" -> startActivity(Intent(this, LicensesActivity::class.java))
        }
    }
}
