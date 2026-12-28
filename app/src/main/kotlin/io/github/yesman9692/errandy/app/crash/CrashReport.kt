package io.github.yesman9692.errandy.app.crash

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 크래시 기록의 형식·비밀 가리기. 안드로이드 클래스를 쓰지 않아 JVM 시험이 가능하다(옛 폰비서에서 옮김, 설계서 6.1). */
object CrashReport {
    const val MAX_ENTRY_CHARS = 6000
    const val MAX_TOTAL_CHARS = 18000

    private val SECRET_PATTERNS = listOf(
        // 머리말 값 먼저: 뒤의 key: value 규칙이 "Authorization: Bearer"까지만 지우면 값이 남는다(짧은 값)
        Regex("(?i)bearer\\s+[A-Za-z0-9._~+/\\-]{8,}=*"),       // 머리말 값
        Regex("[A-Za-z0-9_\\-]{32,}"),                         // 토큰(Bearer·OAuth)·키·서명처럼 긴 base64류 덩어리
        Regex("(?i)(token|tok|secret|password|authorization|bearer)\\s*[=:]\\s*\\S+"),
        Regex("(?i)\"(code|tok|token|access_token|refresh_token)\"\\s*:\\s*\"[^\"]*\""),   // JSON 모양
    )

    fun redact(text: String): String = SECRET_PATTERNS.fold(text) { acc, re -> re.replace(acc, "[가림]") }   // i18n:log — 오류 기록 파일 안의 표시(화면 글이 아님, docs/spec-i18n.md 5.12)

    /** 스택 트레이스 한 건. 예외 메시지에 비밀이 섞일 수 있어 가린 뒤 길이를 자른다. */
    fun format(thread: String, t: Throwable, nowMillis: Long, version: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))
        val body = redact(t.stackTraceToString())
        val head = "[$stamp] v$version 스레드=$thread\n"   // i18n:log
        return (head + body).take(MAX_ENTRY_CHARS)
    }

    /** 새 기록을 뒤에 붙이고, 전체가 너무 길면 오래된 것부터 버린다(새 기록이 항상 남는다). */
    fun append(existing: String, entry: String): String {
        val all = if (existing.isEmpty()) entry else existing.trimEnd() + "\n\n" + entry
        return if (all.length <= MAX_TOTAL_CHARS) all else all.takeLast(MAX_TOTAL_CHARS)
    }
}
