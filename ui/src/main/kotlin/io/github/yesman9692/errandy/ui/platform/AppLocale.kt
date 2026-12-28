package io.github.yesman9692.errandy.ui.platform

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build

/**
 * 앱별 언어(안드로이드 13+)를 따르는 글 맥락. 에뮬레이터 실측: 같은 프로세스에서 `Application`의 설정이 앱 언어(ko_KR, en_US)에서
 * 시스템 언어(en_US)로 바뀌는 일이 있어, 그 맥락으로 푼 알림 글이 영어로 나왔다(액티비티는 계속 한국어). 알림처럼 액티비티 밖에서 글을 풀 때는
 * 지금의 앱별 언어로 맥락을 새로 만든다. 앱별 언어가 없으면(12 이하·정하지 않음) 받은 맥락 그대로.
 */
object AppLocale {
    /** 시스템 지역(앱별 언어와 무관). */
    fun systemRegion(context: Context): java.util.Locale? = try {
        val list = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java)?.systemLocales
        else android.content.res.Resources.getSystem().configuration.locales
        list?.takeIf { !it.isEmpty }?.get(0)
    } catch (_: Exception) {
        null
    }

    fun localized(context: Context): Context {
        if (Build.VERSION.SDK_INT < 33) return context
        return try {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (locales == null || locales.isEmpty || context.resources.configuration.locales[0] == locales[0]) context
            else context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(locales) })
        } catch (_: Exception) {
            context
        }
    }
}
