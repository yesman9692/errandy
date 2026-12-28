package io.github.yesman9692.errandy.ui.platform

import android.content.Context
import io.github.yesman9692.errandy.contracts.MoneyValue
import java.util.Locale
import io.github.yesman9692.errandy.ui.core.UiTexts

/**
 * 안드로이드 리소스로 푸는 [UiTexts]. 부를 때마다 [context]의 지금 설정(앱 언어)으로 찾는다 — 결과를 담아 두지 않으므로
 * 언어가 바뀐 뒤 부르면 새 언어 글이 나온다. 액티비티는 자기 자신을, 서비스·알림은 `applicationContext`를 넘긴다.
 */
class ResUiTexts(private val context: Context) : UiTexts {
    override val region: Locale? get() = AppLocale.systemRegion(context)

    /** safety의 ResSafetyTexts와 같다(ui는 safety를 모른다). */
    override fun usualMoney(v: MoneyValue, region: Locale): String? = try {
        val n = maxOf(v.amount.scale(), 0)
        android.icu.number.NumberFormatter.withLocale(Locale.Builder().setLocale(region).setUnicodeLocaleKeyword("nu", "latn").build())
            .unit(android.icu.util.Currency.getInstance(v.currency))
            .unitWidth(android.icu.number.NumberFormatter.UnitWidth.NARROW)
            .precision(android.icu.number.Precision.fixedFraction(n))
            .format(v.amount).toString()
    } catch (_: Exception) {
        null
    }

    // 원문을 받아 숫자 글꼴이 고정된 로캘(ROOT)로 채운다: 안드로이드가 설정의 첫 로캘로 채우면 아랍어·페르시아어 폰에서
    // 영어·한국어 문장 속 숫자가 그 언어 숫자로 찍힌다(docs/spec-i18n.md T-8).
    override fun get(id: Int, vararg args: Any): String {
        val raw = AppLocale.localized(context).resources.getString(id)
        return if (args.isEmpty()) raw else String.format(Locale.ROOT, raw, *args)
    }

    override fun plural(id: Int, count: Int, vararg args: Any): String {
        val raw = AppLocale.localized(context).resources.getQuantityString(id, count)
        return String.format(Locale.ROOT, raw, *(if (args.isEmpty()) arrayOf<Any>(count) else args))
    }
}
