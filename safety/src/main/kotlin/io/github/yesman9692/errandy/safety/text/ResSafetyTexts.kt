package io.github.yesman9692.errandy.safety.text

import android.content.Context
import io.github.yesman9692.errandy.contracts.MoneyValue
import java.util.Locale

/**
 * 안드로이드 리소스로 푸는 [SafetyTexts]. 부를 때마다 [context]의 지금 설정(앱 언어)으로 찾는다 — 결과를 담아 두지 않으므로
 * 언어가 바뀐 뒤 부르면 새 언어 글이 나온다. 원문을 받아 숫자 글꼴이 고정된 로캘(ROOT)로 채운다(T-8: 아랍어 폰에서도 문장 속 숫자는 ASCII).
 */
class ResSafetyTexts(private val context: Context) : SafetyTexts {
    override val region: Locale? get() = SafetyAppLocale.systemRegion(context)

    /** 좁은 기호 꼴: 앱 언어가 지역과 달라도 자기 통화에 나라 표시가 붙지 않는다(시안 39). 자기 통화에만 불린다. */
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

    override fun get(id: Int, vararg args: Any): String {
        val raw = SafetyAppLocale.localized(context).resources.getString(id)
        return if (args.isEmpty()) raw else String.format(Locale.ROOT, raw, *args)
    }

    override fun plural(id: Int, count: Int, vararg args: Any): String {
        val raw = SafetyAppLocale.localized(context).resources.getQuantityString(id, count)
        return String.format(Locale.ROOT, raw, *(if (args.isEmpty()) arrayOf<Any>(count) else args))
    }
}
