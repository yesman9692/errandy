package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.testing.ResStrings
import io.github.yesman9692.errandy.ui.core.UiTexts
import java.io.File

/**
 * 시험용 화면 글: 소스의 `src/main/res`(values·values-ko 폴더의 xml)를 직접 읽는다(docs/spec-i18n.md 5.10).
 * 리소스 번호(`R.string.*`)는 `R$string` 클래스를 리플렉션으로 풀어 이름으로 바꾼다.
 * 언어를 시험이 직접 고른다 — JVM 기본 로캘에 기대지 않는다(T-11).
 */
class ResUiTexts(private val strings: ResStrings, override val region: java.util.Locale? = java.util.Locale.KOREA) : UiTexts {
    override fun get(id: Int, vararg args: Any): String = strings.get(STRING_NAMES.getValue(id), *args)
    override fun plural(id: Int, count: Int, vararg args: Any): String = strings.plural(PLURAL_NAMES.getValue(id), count, *args)

    companion object {
        val RES = File("src/main/res")
        val STRING_NAMES: Map<Int, String> by lazy { ResStrings.idNames(R.string::class.java) }
        val PLURAL_NAMES: Map<Int, String> by lazy { ResStrings.idNames(R.plurals::class.java) }
    }
}

object TestTexts {
    /** 한국어: 작업 전 문구와 같아야 하는 기존 단언 시험이 쓴다. */
    val ko: UiTexts by lazy { ResUiTexts(ResStrings.ko(ResUiTexts.RES)) }
    val en: UiTexts by lazy { ResUiTexts(ResStrings.en(ResUiTexts.RES)) }
}
