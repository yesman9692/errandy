package io.github.yesman9692.errandy.safety.direct

/**
 * 직행 도구의 정해진 실패. 호출자(PC)는 error 문자열 앞부분의 코드로 분기한다.
 * 코드: invalid_args · range_too_long · permission_missing · clock_app_missing · no_writable_calendar
 *       no_media_session · volume_blocked · camera_in_use · notification_gone · tool_failed
 *       (정책 관문이 주는 denied_by_policy · locked · stopped_by_user · approval_denied 는 그대로 통과시킨다)
 */
class DirectToolException(val code: String, val detail: String? = null) :
    Exception(if (detail == null) code else "$code: $detail") {
    fun toErrorString(): String = message ?: code
}

fun invalidArgs(detail: String): Nothing = throw DirectToolException("invalid_args", detail)
