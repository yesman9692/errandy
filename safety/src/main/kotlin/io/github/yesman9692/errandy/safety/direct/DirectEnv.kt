package io.github.yesman9692.errandy.safety.direct

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import android.content.pm.PackageManager
import android.app.Notification
import android.os.Handler
import android.os.Looper
import io.github.yesman9692.errandy.safety.R
import org.json.JSONArray
import org.json.JSONObject

/** 폰 앱 설정에서 오는 값. 구현은 정책/설정 담당(A·C·M1)이 붙인다. */
interface DirectSettings {
    /** 일정을 넣을 캘린더 ID. null 이면 쓰기 가능한 기본 캘린더를 고른다. */
    fun calendarId(): Long?
}

/** 직행 도구 실행 기록(FR-034, T15). 알림 한 줄은 notify=true 이고 성공했을 때만 띄운다. */
data class DirectLogEntry(val timeMillis: Long, val tool: String, val summary: String, val ok: Boolean, val notify: Boolean)

interface DirectLog {
    fun record(entry: DirectLogEntry)
}

/**
 * 직행 도구가 쓰는 환경.
 * afterForeignUi: 시계 앱 등에 요청을 보낸 뒤 호출(약 2초 지연). 구현이 "Claude 앱이 앞이 아니면 복귀"를 처리한다(AC-220).
 */
class DirectEnv(
    val context: Context,
    val settings: DirectSettings,
    val log: DirectLog,
    val afterForeignUi: () -> Unit = {},
    /** 권한이 없어 도구가 실패할 때 폰에 알림을 띄우는 훅(권한 이름 끝부분, 예: "READ_CALENDAR"). PC 응답에는 영향이 없다. */
    val onPermissionMissing: (String) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())

    /** 도구가 사람에게 보일 글(승인 창 요약·알림)을 만들 때 쓰는 글 제공자. 부를 때마다 지금 앱 언어로 찾는다. */
    val texts: SafetyTexts get() = ResSafetyTexts(context)

    fun scheduleAfterForeignUi() {
        main.postDelayed({ runCatching { afterForeignUi() } }, 2_000L)
    }

    fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun requirePermission(permission: String) {
        if (!hasPermission(permission)) {
            val short = permission.substringAfterLast('.')
            runCatching { onPermissionMissing(short) }
            throw DirectToolException("permission_missing", short)
        }
    }
}

/** 기본 기록 구현: 최근 200건을 SharedPreferences 에 두고, 쓰는 동작은 폰 알림 한 줄로 알린다. */
class AndroidDirectLog(private val ctx: Context) : DirectLog {
    private val prefs = ctx.getSharedPreferences("phoneagent_direct_log", Context.MODE_PRIVATE)

    override fun record(entry: DirectLogEntry) {
        synchronized(LOCK) {
            val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
            val next = JSONArray()
            val start = maxOf(0, arr.length() - (MAX_ENTRIES - 1))
            for (i in start until arr.length()) next.put(arr.get(i))
            next.put(
                JSONObject().put("t", entry.timeMillis).put("tool", entry.tool)
                    .put("s", entry.summary).put("ok", entry.ok),
            )
            prefs.edit().putString(KEY, next.toString()).apply()
        }
        if (entry.notify && entry.ok) postLine(entry)
    }

    /** 폰 앱 기록 화면용(최근 것이 뒤). */
    fun recent(limit: Int = 50): List<DirectLogEntry> = synchronized(LOCK) {
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        (maxOf(0, arr.length() - limit) until arr.length()).map {
            val o = arr.getJSONObject(it)
            DirectLogEntry(o.getLong("t"), o.getString("tool"), o.getString("s"), o.getBoolean("ok"), false)
        }
    }

    private fun postLine(e: DirectLogEntry) {
        if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.direct_log_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(io.github.yesman9692.errandy.safety.text.SafetyAppLocale.localized(ctx).getString(R.string.direct_log_title))
            .setContentText(e.summary)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setTimeoutAfter(5 * 60_000L)
            .build()
        nm.notify((e.timeMillis % 1_000_000_000L).toInt(), n)
    }

    internal companion object {
        const val CHANNEL = "safety.direct_log"
        const val KEY = "entries"
        const val MAX_ENTRIES = 200
        val LOCK = Any()
    }
}
