package io.github.yesman9692.errandy.auth

/**
 * 연결(OAuth) 웹 페이지 글의 이름표(docs/spec-i18n.md 5.3). :auth는 안드로이드 리소스를 못 가지는 JVM 모듈이라
 * 글은 :app의 `res/values[-ko]/app_auth_strings.xml`에 있고(키 = `app_auth_<이름 소문자>`), :app이 [AuthTexts]로 잇는다.
 * 이름을 더하거나 바꾸면 :app의 `AppAuthTexts`와 두 언어 리소스도 함께 고친다(:app 시험이 빠진 것을 잡는다).
 */
enum class AuthText {
    START_TITLE, START_INTRO, START_STEPS, START_BUTTON, START_NOTE,
    WAIT_TITLE, WAIT_BODY, WAIT_LEFT, WAIT_LOST, WAIT_LOST_NOBTN, WAIT_AGAIN,
    FAILED_TITLE, FAILED_BODY, FAILED_BACK,
    CANNOT_CONNECT_TITLE, REFUSE_BAD_REQUEST, REFUSE_UNKNOWN_CLIENT, REFUSE_REDIRECT,
    LATER_TITLE, LATER_BUSY_TITLE, LATER_BUSY, LATER_BUSY_2, LATER_COOLDOWN, LATER_LIMITED, LATER_CROWDED,
    CLOSED_TITLE, CLOSED_BODY, FULL_TITLE, FULL_BODY, EXPIRED_TITLE, EXPIRED_BODY,

    /** 폰 화면 이름(페이지가 인용 — 폰의 실제 창 제목과 같은 글이어야 한다, T-12). */
    PHONE_REQUEST, PHONE_ACCEPT, PHONE_DEVICES,

    /** 이름이 비었을 때의 기기 이름(만들 때의 앱 언어로 한 번 정해져 저장된다, 5.9). */
    DEFAULT_DEVICE_NAME,
}

/** 수에 따라 글이 달라지는 것(영어 1 minute). 키 = `app_auth_<이름 소문자>`, `<plurals>`. */
enum class AuthPlural { LATER_BUSY_3 }

/** 지금 앱 언어의 페이지 글. 구현은 부를 때마다 지금 언어로 찾는다(결과를 담아 두지 않는다). */
interface AuthTexts {
    /** `**굵게**`는 페이지가 `<b>`로 바꾼다. 자리표시는 `%1$s` 꼴. */
    fun get(key: AuthText, vararg args: Any): String

    /** 수 [count]에 맞는 글. 자리표시는 `%1$d` 하나. */
    fun plural(key: AuthPlural, count: Int): String

    /** 페이지 `<html lang>`에 넣을 언어 태그(`en`·`ko`). */
    fun languageTag(): String
}

/**
 * 작업 기록(`ActivityEntry.action`)에 저장되는 연결 사건 코드(5.9). 글이 아니라 코드를 저장하고 :ui의 `Records`가 앱 언어로 바꾼다.
 * 옛 한국어 줄은 바꾸지 않는다(`Records`는 모르는 값을 그대로 보여 준다).
 */
object AuthEvents {
    const val CLIENT_ADDED = "client_added"
    const val CLIENT_REVOKED = "client_revoked"
    const val AUTH_FAILED_PREFIX = "auth_failed:"

    /** 인증 실패 [count]회(최근 1시간) 요약. */
    fun authFailed(count: Int): String = "$AUTH_FAILED_PREFIX$count"
}
