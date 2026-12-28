package io.github.yesman9692.errandy.app

/**
 * 앱 언어가 바뀌었는지 알아본다(docs/spec-i18n.md 5.7). `Application.onConfigurationChanged`는 화면 방향·글자 크기가 바뀔 때도 불리므로
 * 언어 목록(`Configuration.locales.toLanguageTags()`)이 **달라졌을 때만** true. 앱별 언어 설정과 폰 언어 변경 모두 이 목록에 반영된다.
 */
class LocaleWatch(initialTags: String) {
    private var last: String = initialTags

    /** [tags]가 지난번과 다르면 true(그리고 기억한다). */
    @Synchronized fun changed(tags: String): Boolean {
        if (tags == last) return false
        last = tags
        return true
    }
}
