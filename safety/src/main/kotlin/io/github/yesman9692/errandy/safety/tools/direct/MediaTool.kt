package io.github.yesman9692.errandy.safety.tools.direct

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.direct.DirectArgs.MediaAction
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.notify.PhoneNotificationListener
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject

/**
 * 재생 제어(MediaSession). 알림 접근 권한이 있어야 세션 목록을 볼 수 있다.
 * 완전 차단 앱의 재생은 목록에서 아예 제외한다 — 그 앱이 있었다는 사실도 드러내지 않는다.
 */
class MediaTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_media"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy,
        // 조회는 읽기, 재생 제어는 쓰기 등급(되돌리기 쉬워 K22 기본값에서 승인 없음)
        risk = { a -> if (a == MediaAction.NOW_PLAYING) Risk.READ else Risk.LOW_WRITE },
        parse = DirectArgs::parseMedia,
        summarize = { a -> env.texts.get(R.string.safety_sum_media, a.name.lowercase()) },
    ) { action ->
        val msm = env.context.getSystemService(MediaSessionManager::class.java)
        val listener = ComponentName(env.context, PhoneNotificationListener::class.java)
        val sessions = try {
            msm.getActiveSessions(listener)
        } catch (e: SecurityException) {
            throw DirectToolException("permission_missing", "notification access")
        }
        val usable = unblockedSessions(sessions, { it.packageName }, policy)
        val target = usable.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: usable.firstOrNull()
        if (action == MediaAction.NOW_PLAYING) return@runGuarded nowPlaying(target)
        if (target == null) throw DirectToolException("no_media_session", "Nothing is playing")
        val tc = target.transportControls
        when (action) {
            MediaAction.PLAY -> tc.play()
            MediaAction.PAUSE -> tc.pause()
            MediaAction.NEXT -> tc.skipToNext()
            MediaAction.PREVIOUS -> tc.skipToPrevious()
            MediaAction.NOW_PLAYING -> Unit
        }
        ok { put("app", target.packageName); put("action", action.name.lowercase()) }
    }

    private fun nowPlaying(c: MediaController?): ToolResult {
        if (c == null) return ok { put("playing", false); put("message", "Nothing is playing") }
        val md = c.metadata
        return ok {
            put("notice", EXTERNAL_NOTICE)
            put("playing", c.playbackState?.state == PlaybackState.STATE_PLAYING)
            put("app", c.packageName)
            md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.let { put("title", DirectArgs.display(it, 200)) }
            md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.let { put("artist", DirectArgs.display(it, 200)) }
        }
    }

}

/** 완전 차단 앱의 재생 세션은 목록에서 통째로 뺀다 - 있었다는 사실도 드러내지 않는다(AC-224). 안드로이드 클래스 없이 시험하려고 따로 뺐다. */
internal fun <T> unblockedSessions(items: List<T>, packageOf: (T) -> String, policy: PolicyGate): List<T> =
    items.filter { !policy.isBlockedPackage(packageOf(it)) }
