package io.github.yesman9692.errandy.ui.platform

import android.content.Context
import android.content.Intent
import android.net.Uri

/** 주소를 일반 브라우저로 열거나 Claude를 연다(spec-connect-guide 4절). */
object Browser {
    /** [설정]의 [새 버전 보기]. 사용자가 누를 때만 연다. */
    const val LATEST_RELEASE = "https://github.com/yesman9692/errandy/releases/latest"
    const val CLAUDE_SITE = "https://claude.ai"
    const val CLAUDE_CONNECTORS = "https://claude.ai/customize/connectors"
    /** :safety `ClaudeApp.CANDIDATES`와 같은 값. 매니페스트 <queries>에도 있다. */
    const val CLAUDE_PACKAGE = "com.anthropic.claude"

    /**
     * Claude 앱이 있으면 https://claude.ai를 앱이 가로채므로 "http를 여는 일반 브라우저"를 selector로 붙인다.
     * 앱 이름 목록은 두지 않는다 — 사용자의 기본 브라우저가 열린다. 안 되면 selector 없이 한 번 더.
     */
    fun open(context: Context, url: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pinned = Intent(view).apply {
            selector = Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE).setData(Uri.fromParts("http", "", null))
        }
        return start(context, pinned) || start(context, view)
    }

    /** 메인의 [Claude 열기]와 같은 길: 앱이 있으면 앱. */
    fun openClaude(context: Context): Boolean =
        start(context, context.packageManager.getLaunchIntentForPackage(CLAUDE_PACKAGE) ?: Intent(Intent.ACTION_VIEW, Uri.parse(CLAUDE_SITE)))

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }
}
