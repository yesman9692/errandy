package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.MoneyValue

/**
 * 화면 글 제공자(docs/spec-i18n.md 5.3). 안드로이드 `Context` 없이 도는 순수 로직(`Home`·`Channels`·`Checklist`…)이
 * "지금 앱 언어의 글"을 얻는 통로다. 순수 로직은 `R.string.*`·`R.plurals.*` 번호만 알고, 글은 이 제공자가 푼다.
 *
 * 구현은 부를 때마다 지금 앱 언어로 찾는다(결과를 담아 두지 않는다). 전역 보관소에 넣지 않고
 * 생성자나 함수 인자로 받는다. 안드로이드 구현은 `platform/ResUiTexts`, 시험 구현은 소스의 res xml을 읽는다.
 */
interface UiTexts {
    /** 문자열 리소스 [id]. [args]가 있으면 `%1$s` 꼴 자리표시를 채운다. */
    fun get(id: Int, vararg args: Any): String

    /** 복수형 리소스 [id]. [args]가 없으면 [count]가 첫 자리표시를 채운다. */
    fun plural(id: Int, count: Int, vararg args: Any): String

    /** 폰의 시스템 지역(앱 언어가 아니다). 모르면 null - 금액은 통화 코드로 보인다. */
    val region: java.util.Locale? get() = null

    /** 내장 통화 표시. */
    fun usualMoney(v: MoneyValue, region: java.util.Locale): String? = v.jdkUsual(region)
}
