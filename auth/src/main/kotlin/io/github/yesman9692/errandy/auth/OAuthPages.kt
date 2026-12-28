package io.github.yesman9692.errandy.auth

// 브라우저에 보이는 페이지. **클라이언트가 보낸 글은 넣지 않는다**(호스트는 허용 목록을 통과한 값, id·4자리는 우리가 만든 값).
// 글은 [AuthTexts](지금 앱 언어)에서 받고, 모든 글은 HTML로 바꾸기 전에 이스케이프한다([rich]).

internal object OAuthPages {
    private fun page(x: AuthTexts, title: String, body: String, refreshTo: String? = null): String = buildString {
        append("<!doctype html><html lang=\"").append(escape(x.languageTag())).append("\"><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        if (refreshTo != null) append("<meta http-equiv=\"refresh\" content=\"2;url=").append(escape(refreshTo)).append("\">")
        append("<title>Errandy</title><style>")
        append(":root{color-scheme:light dark}body{font-family:system-ui,sans-serif;max-width:26rem;margin:2rem auto;padding:0 1.25rem;line-height:1.6}")
        append("h1{font-size:1.25rem}.code{font-size:3.5rem;font-weight:700;letter-spacing:.35em;text-align:center;margin:1rem 0}")
        append("button{font:inherit;font-weight:600;width:100%;padding:.9rem;border-radius:.6rem;border:1px solid}")
        append("hr{border:0;border-top:1px solid;opacity:.3;margin:1.25rem 0}.left{text-align:center;margin:0}")
        append("</style></head><body><h1>").append(escape(title)).append("</h1>").append(body).append("</body></html>")
    }

    private fun codeBlock(code: String) = "<div class=\"code\">${escape(code)}</div>"

    /** 글을 이스케이프한 뒤 `**굵게**`만 `<b>`로 바꾼다(글에 HTML 글자가 있어도 태그가 되지 않는다). */
    internal fun rich(text: String): String =
        escape(text).replace(Regex("\\*\\*(.+?)\\*\\*")) { "<b>${it.groupValues[1]}</b>" }

    /** 4자리를 먼저 보여 주고, 사람이 읽은 뒤 단추를 누르면 폰에 승인 창을 띄운다(승인 창이 화면을 덮기 때문). */
    fun start(x: AuthTexts, t: Transaction): String = page(
        x,
        x.get(AuthText.START_TITLE),
        "<p>${rich(x.get(AuthText.START_INTRO, Redirects.host(t.request.redirectUri)))}</p>" +
            "<p>${rich(x.get(AuthText.START_STEPS))}</p>" +
            codeBlock(t.code) +
            "<form method=\"post\" action=\"/oauth/authorize/start\">" +
            "<input type=\"hidden\" name=\"tx\" value=\"${escape(t.id)}\">" +
            "<button type=\"submit\">${escape(x.get(AuthText.START_BUTTON))}</button></form>" +
            "<p>${rich(x.get(AuthText.START_NOTE))}</p>",
    )

    /** 기다리는 페이지. [canReshow]가 false면(다 썼거나 "새 기기 연결 받기"가 닫힘) 단추 없이 Errandy를 여는 길만 남는다. */
    fun waiting(x: AuthTexts, t: Transaction, leftMs: Long, canReshow: Boolean): String = page(
        x,
        x.get(AuthText.WAIT_TITLE),
        "<p>${rich(x.get(AuthText.WAIT_BODY, x.get(AuthText.PHONE_REQUEST)))}</p>" +
            codeBlock(t.code) +
            "<p class=\"left\">${escape(x.get(AuthText.WAIT_LEFT, tens(leftMs)))}</p><hr>" +
            if (canReshow) {
                "<p>${rich(x.get(AuthText.WAIT_LOST))}</p>" +
                    "<form method=\"post\" action=\"/oauth/authorize/show\">" +
                    "<input type=\"hidden\" name=\"tx\" value=\"${escape(t.id)}\">" +
                    "<button type=\"submit\">${escape(x.get(AuthText.WAIT_AGAIN))}</button></form>"
            } else {
                "<p>${rich(x.get(AuthText.WAIT_LOST_NOBTN))}</p>"
            },
        refreshTo = "/oauth/authorize/wait?tx=${t.id}",
    )

    fun failed(x: AuthTexts, returnUrl: String): String = page(
        x,
        x.get(AuthText.FAILED_TITLE),
        "<p>${rich(x.get(AuthText.FAILED_BODY))}</p>" +
            "<p><a href=\"${escape(returnUrl)}\">${escape(x.get(AuthText.FAILED_BACK))}</a></p>",
    )

    /**
     * 앞선 요청이 남아 있을 때: 돌아가는 길, 거절하고 다시 하는 길, 기다릴 시간.
     * 다시 띄우는 단추는 두지 않는다(다른 브라우저가 남의 승인 창을 띄우게 되므로).
     */
    fun earlier(x: AuthTexts, leftMs: Long): String = page(
        x,
        x.get(AuthText.LATER_BUSY_TITLE),
        "<p>${rich(x.get(AuthText.LATER_BUSY))}</p><p>${rich(x.get(AuthText.LATER_BUSY_2))}</p>" +
            "<p>${rich(x.plural(AuthPlural.LATER_BUSY_3, minutes(leftMs + ConsentGate.COOLDOWN_MS)))}</p>",
    )

    /** 남은 초를 10초 단위로 올린다(적어도 10). */
    internal fun tens(ms: Long): Int = (((ms + 9_999) / 10_000) * 10).coerceAtLeast(10).toInt()

    /** 남은 분을 올린다(적어도 1). */
    internal fun minutes(ms: Long): Int = ((ms + 59_999) / 60_000).coerceAtLeast(1).toInt()

    fun message(x: AuthTexts, title: String, text: String): String = page(x, title, "<p>${escape(text)}</p>")

    fun escape(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
