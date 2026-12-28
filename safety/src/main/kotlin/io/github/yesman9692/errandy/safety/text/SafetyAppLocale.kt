package io.github.yesman9692.errandy.safety.text

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build

/**
 * :ui의 `AppLocale`과 같은 것(:safety는 :ui를 모른다). `Application`·서비스의 설정이 앱 언어에서 시스템 언어로 되돌아가는
 * 일이 있어, 알림 글은 지금의 앱별 언어로 맥락을 다시 만들어 푼다. 이미 같은 언어면 받은 맥락 그대로.
 */
object SafetyAppLocale {
    /** 시스템 지역(앱별 언어와 무관). 금액을 평소 모양으로 보일지 정하는 데만 쓴다. */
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

/** 떠 있는 창의 글: 서비스의 설정이 시스템 언어로 남아 있어도 앱 언어로 읽는다. */
internal fun Context.appString(id: Int): String = SafetyAppLocale.localized(this).getString(id)
