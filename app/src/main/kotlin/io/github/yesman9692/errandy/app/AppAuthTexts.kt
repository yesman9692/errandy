package io.github.yesman9692.errandy.app

import android.content.Context
import java.util.Locale
import io.github.yesman9692.errandy.auth.AuthPlural
import io.github.yesman9692.errandy.auth.AuthText
import io.github.yesman9692.errandy.auth.AuthTexts

/**
 * 연결(OAuth) 웹 페이지 글을 앱 리소스(`res/values[-ko]/app_auth_strings.xml`)에 잇는다(docs/spec-i18n.md 5.3·5.8).
 * 부를 때마다 지금 앱 언어로 찾는다 — 결과를 담아 두지 않는다. 페이지 언어는 폰의 앱 언어(사용자 결정 ②).
 * 번호 맞춤은 [idOf]의 `when`이 컴파일러 검사(빠진 이름이 있으면 빌드 오류)를 받는다.
 */
internal class AppAuthTexts(context: Context) : AuthTexts {
    private val resources = context.applicationContext.resources

    /** 원문을 받아 숫자 글꼴이 고정된 로캘(ROOT)로 채운다(설정의 첫 로캘이 아랍어여도 숫자는 ASCII, docs/spec-i18n.md T-8). */
    override fun get(key: AuthText, vararg args: Any): String {
        val raw = resources.getString(idOf(key))
        return if (args.isEmpty()) raw else String.format(Locale.ROOT, raw, *args)
    }

    override fun plural(key: AuthPlural, count: Int): String =
        String.format(Locale.ROOT, resources.getQuantityText(idOf(key), count).toString(), count)

    /** 지금 앱 언어의 태그. 폰 언어 목록이 아니라 리소스가 실제로 고른 언어를 따른다(예: [프랑스어, 한국어]면 `ko`). */
    override fun languageTag(): String = resources.getString(R.string.app_language_tag)

    companion object {
        fun idOf(key: AuthPlural): Int = when (key) {
            AuthPlural.LATER_BUSY_3 -> R.plurals.app_auth_later_busy_3
        }

        fun idOf(key: AuthText): Int = when (key) {
            AuthText.START_TITLE -> R.string.app_auth_start_title
            AuthText.START_INTRO -> R.string.app_auth_start_intro
            AuthText.START_STEPS -> R.string.app_auth_start_steps
            AuthText.START_BUTTON -> R.string.app_auth_start_button
            AuthText.START_NOTE -> R.string.app_auth_start_note
            AuthText.WAIT_TITLE -> R.string.app_auth_wait_title
            AuthText.WAIT_BODY -> R.string.app_auth_wait_body
            AuthText.WAIT_LEFT -> R.string.app_auth_wait_left
            AuthText.WAIT_LOST -> R.string.app_auth_wait_lost
            AuthText.WAIT_LOST_NOBTN -> R.string.app_auth_wait_lost_nobtn
            AuthText.WAIT_AGAIN -> R.string.app_auth_wait_again
            AuthText.FAILED_TITLE -> R.string.app_auth_failed_title
            AuthText.FAILED_BODY -> R.string.app_auth_failed_body
            AuthText.FAILED_BACK -> R.string.app_auth_failed_back
            AuthText.CANNOT_CONNECT_TITLE -> R.string.app_auth_cannot_connect_title
            AuthText.REFUSE_BAD_REQUEST -> R.string.app_auth_refuse_bad_request
            AuthText.REFUSE_UNKNOWN_CLIENT -> R.string.app_auth_refuse_unknown_client
            AuthText.REFUSE_REDIRECT -> R.string.app_auth_refuse_redirect
            AuthText.LATER_TITLE -> R.string.app_auth_later_title
            AuthText.LATER_BUSY_TITLE -> R.string.app_auth_later_busy_title
            AuthText.LATER_BUSY -> R.string.app_auth_later_busy
            AuthText.LATER_BUSY_2 -> R.string.app_auth_later_busy_2
            AuthText.LATER_COOLDOWN -> R.string.app_auth_later_cooldown
            AuthText.LATER_LIMITED -> R.string.app_auth_later_limited
            AuthText.LATER_CROWDED -> R.string.app_auth_later_crowded
            AuthText.CLOSED_TITLE -> R.string.app_auth_closed_title
            AuthText.CLOSED_BODY -> R.string.app_auth_closed_body
            AuthText.FULL_TITLE -> R.string.app_auth_full_title
            AuthText.FULL_BODY -> R.string.app_auth_full_body
            AuthText.EXPIRED_TITLE -> R.string.app_auth_expired_title
            AuthText.EXPIRED_BODY -> R.string.app_auth_expired_body
            AuthText.PHONE_REQUEST -> R.string.app_auth_phone_request
            AuthText.PHONE_ACCEPT -> R.string.app_auth_phone_accept
            AuthText.PHONE_DEVICES -> R.string.app_auth_phone_devices
            AuthText.DEFAULT_DEVICE_NAME -> R.string.app_auth_default_device_name
        }
    }
}
