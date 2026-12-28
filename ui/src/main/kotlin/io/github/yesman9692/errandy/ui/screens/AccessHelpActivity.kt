package io.github.yesman9692.errandy.ui.screens

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Onboarding
import io.github.yesman9692.errandy.ui.core.Onboarding.AccessPage
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.platform.Prefs

/**
 * [권한 점검]에서 여는 "그림 보며 풀기"(spec-first-use 3.2). 푸는 화면·다·"아직 안 되나요?". 단추 이름이 이미 답한 셈이라 묻지 않는다(10.6의 1).
 * 켜지면 닫는다. 표식 없음 = 보호 화면.
 */
class AccessHelpActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var prefs: Prefs
    private lateinit var key: PermKey
    private var still = false
    private var shown: AccessPage? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        key = if (intent.getStringExtra(EXTRA_KEY) == PermKey.NOTIFICATION_ACCESS.name) PermKey.NOTIFICATION_ACCESS else PermKey.ACCESSIBILITY
        still = savedInstanceState?.getBoolean(KEY_STILL) ?: false
        // [그림 보며 풀기]를 새로 누르면 늘 푸는 화면부터(10.4 0-4). 설정에 갔다 온 것·다시 만들어진 것은 아니다
        if (savedInstanceState == null) prefs.accHelp = Onboarding.HELP_INFO
        val (column, bar) = pageWithFooter()
        content = column
        footer = bar.apply { setPadding(0, 0, 0, 0); visibility = View.GONE }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_STILL, still)
    }

    override fun refresh() = load({ Grants.read(this, services)[key] == true }) { on ->
        if (on) {
            prefs.accHelp = null
            finish()
            return@load
        }
        draw()
    }

    private fun draw() {
        // 동의를 받지 않고 접근성 설정으로 가는 길은 없다: 접근성을 한 번도 열지 않았으면 여기 오지 않는다
        val page = Onboarding.accessPage(false, consented = true, still = still, help = prefs.accHelp ?: Onboarding.HELP_INFO, sdk = 33)
        if (page == shown) return
        shown = page
        content.removeAllViews()
        footer.removeAllViews()
        footer.visibility = View.GONE
        content.header(texts.get(R.string.ui_chk_title))
        content.getChildAt(0).setOnClickListener { goBack() } // "‹ 뒤로"도 뒤로 가기와 같이 한 화면씩
        val bottom = AccessHelp(kit, texts).draw(content, page, key, object : AccessHelp.Moves {
            override fun appList() {
                if (!still) prefs.accHelp = Onboarding.HELP_RETRY
                Grants.openAppList(this@AccessHelpActivity)
            }

            override fun settings() = Grants.openSettingsHome(this@AccessHelpActivity)

            override fun reopen() = AccessHelp.openSettings(this@AccessHelpActivity, services, key)

            override fun stillStuck() {
                still = true
                draw()
            }
        })
        if (bottom != null) pinBottom(bottom, content, footer)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    /** 푸는 화면에서 닫으면 [권한 점검]의 [켜기]로 돌아간다(접근성은 거기서 동의를 다시 거친다). */
    private fun goBack() {
        val back = Onboarding.helpBack(shown, asks = false)
        prefs.accHelp = back?.help
        if (back?.page == null) return finish()
        still = false
        draw()
    }

    companion object {
        const val EXTRA_KEY = "key"
        private const val KEY_STILL = "still"
    }
}
