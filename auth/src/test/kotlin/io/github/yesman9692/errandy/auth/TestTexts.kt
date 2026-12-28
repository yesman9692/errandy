package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import java.io.File

/**
 * 시험용 연결 페이지 글: 글은 :app의 `res/values[-ko]/app_auth_strings.xml`에 있다(docs/spec-i18n.md 5.3).
 * 언어를 시험이 직접 고른다 — JVM 기본 로캘에 기대지 않는다(T-11).
 */
class ResAuthTexts(private val strings: ResStrings) : AuthTexts {
    override fun get(key: AuthText, vararg args: Any): String = strings.get(keyOf(key), *args)
    override fun plural(key: AuthPlural, count: Int): String = strings.plural(keyOf(key), count)
    override fun languageTag(): String = strings.lang

    companion object {
        fun keyOf(key: AuthPlural): String = "app_auth_" + key.name.lowercase()
        fun keyOf(key: AuthText): String = "app_auth_" + key.name.lowercase()
    }
}

object TestTexts {
    val appRes = File("../app/src/main/res")
    val ko: AuthTexts by lazy { ResAuthTexts(ResStrings.ko(appRes)) }
    val en: AuthTexts by lazy { ResAuthTexts(ResStrings.en(appRes)) }
}
