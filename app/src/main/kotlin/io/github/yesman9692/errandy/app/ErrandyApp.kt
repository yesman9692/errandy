package io.github.yesman9692.errandy.app

import android.app.Application
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import io.github.yesman9692.errandy.app.crash.CrashLog
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.contracts.UiServicesProvider
import io.github.yesman9692.errandy.safety.SafetyHooks
import io.github.yesman9692.errandy.safety.SafetyLocale
import io.github.yesman9692.errandy.ui.ErrandyUi

/** 앱 프로세스의 시작점. 조립은 [AppGraph]가 하고, 안전 코어가 바깥에 알리는 고리([SafetyHooks])를 여기서 채운다. */
class ErrandyApp : Application(), UiServicesProvider {
    val graph: AppGraph by lazy { AppGraph(this) }
    override val uiServices: UiServices get() = graph

    private lateinit var localeWatch: LocaleWatch

    override fun onCreate() {
        super.onCreate()
        // 조립보다 먼저: 시작하면서 죽어도 기록이 남는다(설계서 6.1 — 옛 폰비서의 충돌 기록)
        CrashLog.install(this, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?")
        if (getProcessName() != packageName) return      // 오류 기록 화면 프로세스는 서버·안전 코어를 조립하지 않는다
        CrashLog.publishShortcut(this)
        localeWatch = LocaleWatch(resources.configuration.locales.toLanguageTags())
        SafetyHooks.keepServerAlive = { _, _ -> graph.keepAlive() }
        SafetyHooks.onPlanStatusChanged = { ServerService.refresh() }
        SafetyHooks.onPermissionMissing = ErrandyUi::onPermissionMissing
        graph   // 안전 코어·서버 조립을 지금(접근성·알림 서비스가 먼저 깨워도 같은 결과)
        // 켜 둔 채 프로세스가 다시 뜬 경우(앱 아이콘으로 열기 등) 서버를 되살린다
        Handler(Looper.getMainLooper()).post { graph.keepAlive() }
    }

    /**
     * 서버·접근성 서비스·작은 창이 떠 있는 동안 언어가 바뀌면 앱을 다시 켜지 않아도 새 언어로 바뀌게 한다(FR-006, 5.7):
     * 알림 채널 이름·서버 상태 알림·작은 창의 고정 글. 화면은 안드로이드가 다시 만들고, 이미 뜬 알림 글·말풍선의 "지금 동작" 줄은 옛 언어 그대로 둔다(수용).
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::localeWatch.isInitialized) return // 오류 기록 화면 프로세스는 서버·안전 코어를 조립하지 않는다
        if (localeWatch.changed(newConfig.locales.toLanguageTags())) onLocaleChanged()
    }

    private fun onLocaleChanged() {
        Notices.channels(this)
        ErrandyUi.onLocaleChanged(this)
        SafetyLocale.onLocaleChanged(this)
        CrashLog.relocalize(this)
        ServerService.refresh()
    }
}
