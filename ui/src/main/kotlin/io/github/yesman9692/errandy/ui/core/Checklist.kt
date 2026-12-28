package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.ui.R

/*
 * 권한 체크리스트 판정(설계서 1.1, 옛 폰비서 `PermissionChecklist`에서 옮김). 안드로이드 클래스를 쓰지 않아 JVM 시험이 된다.
 * "사용자가 폰에서 직접 허용"하는 길만 안내한다.
 */

/** RUNTIME·SYSTEM_POPUP = 앱 안 팝업, SETTINGS = 설정 화면, SAFETY_SCREEN = 안전 코어 화면(앱 허용 목록). */
enum class PermMode { RUNTIME, SYSTEM_POPUP, SETTINGS, SAFETY_SCREEN }

enum class PermKey {
    NOTIFICATIONS, SCREEN_LOCK, APP_ACCESS, ACCESSIBILITY, NOTIFICATION_ACCESS, BATTERY,
    BIOMETRIC, CALENDAR, CONTACTS, DND, FULL_SCREEN,
}

data class PermItem(
    val key: PermKey,
    val title: String,
    val reason: String,
    /** 설정 화면에서 무엇을 누르는지. 팝업 항목은 null. */
    val howTo: String?,
    val mode: PermMode,
    /** false = "선택": 안 줘도 서버를 켤 수 있다(그 기능만 꺼진다). */
    val required: Boolean,
)

data class ChecklistSummary(
    val done: Int,
    val total: Int,
    /** 필수 항목이 모두 됐는가 — 아니면 서버 켜기가 잠긴다(V-AC-061). */
    val ready: Boolean,
    val pending: List<PermKey>,
    val pendingRequired: List<PermKey>,
    /** 사이드로드 "제한된 설정" 안내를 함께 보여 줄 때. */
    val showRestrictedHelp: Boolean,
)

/** 런타임 권한 [허용하기]를 눌렀을 때 할 일. */
enum class RuntimeAction { ASK_POPUP, OPEN_APP_DETAILS }

object Checklist {
    /** 떠 있는 작은 창은 접근성 오버레이라 따로 받는 권한이 없다(:safety AgentOverlay). */
    fun overlayNote(t: UiTexts): String = t.get(R.string.ui_chk_overlay_note)

    fun items(t: UiTexts, sdk: Int): List<PermItem> = buildList {
        if (sdk >= 33) add(
            PermItem(PermKey.NOTIFICATIONS, t.get(R.string.ui_chk_notifications_title), t.get(R.string.ui_chk_notifications_reason), null, PermMode.RUNTIME, true),
        )
        add(
            PermItem(
                PermKey.SCREEN_LOCK, t.get(R.string.ui_chk_screen_lock_title), t.get(R.string.ui_chk_screen_lock_reason),
                t.get(R.string.ui_chk_screen_lock_howto), PermMode.SETTINGS, true,
            ),
        )
        add(
            PermItem(
                PermKey.APP_ACCESS, t.get(R.string.ui_chk_app_access_title), t.get(R.string.ui_chk_app_access_reason),
                null, PermMode.SAFETY_SCREEN, true,
            ),
        )
        add(
            PermItem(
                PermKey.ACCESSIBILITY, t.get(R.string.ui_chk_accessibility_title), t.get(R.string.ui_chk_accessibility_reason),
                t.get(R.string.ui_chk_accessibility_howto), PermMode.SETTINGS, true,
            ),
        )
        add(
            PermItem(
                PermKey.NOTIFICATION_ACCESS, t.get(R.string.ui_chk_notification_access_title), t.get(R.string.ui_chk_notification_access_reason),
                t.get(R.string.ui_chk_notification_access_howto), PermMode.SETTINGS, true,
            ),
        )
        add(
            PermItem(
                PermKey.BATTERY, t.get(R.string.ui_chk_battery_title), t.get(R.string.ui_chk_battery_reason),
                t.get(R.string.ui_chk_battery_howto), PermMode.SYSTEM_POPUP, false,
            ),
        )
        add(
            PermItem(
                PermKey.BIOMETRIC, t.get(R.string.ui_chk_biometric_title), t.get(R.string.ui_chk_biometric_reason),
                t.get(R.string.ui_chk_biometric_howto), PermMode.SETTINGS, false,
            ),
        )
        add(PermItem(PermKey.CALENDAR, t.get(R.string.ui_chk_calendar_title), t.get(R.string.ui_chk_calendar_reason), null, PermMode.RUNTIME, false))
        add(PermItem(PermKey.CONTACTS, t.get(R.string.ui_chk_contacts_title), t.get(R.string.ui_chk_contacts_reason), null, PermMode.RUNTIME, false))
        add(
            PermItem(
                PermKey.DND, t.get(R.string.ui_chk_dnd_title), t.get(R.string.ui_chk_dnd_reason),
                t.get(R.string.ui_chk_dnd_howto), PermMode.SETTINGS, false,
            ),
        )
        if (sdk >= 34) add(
            PermItem(
                PermKey.FULL_SCREEN, t.get(R.string.ui_chk_full_screen_title), t.get(R.string.ui_chk_full_screen_reason),
                t.get(R.string.ui_chk_full_screen_howto), PermMode.SETTINGS, false,
            ),
        )
    }

    /** [granted]에 없는 키는 아직 안 된 것으로 본다. */
    /**
     * [권한 점검]의 [그림 보며 풀기]가 가리킬 권한(없으면 단추 없음): 13 이상에서 꺼져 있고 설정을 한 번 열어 본 것.
     * 설정에 다녀오면 권한 값은 그대로여도 [tried]가 바뀌므로, 화면은 이 값이 바뀌면 다시 그려야 한다.
     */
    fun helpKey(granted: Map<PermKey, Boolean>, sdk: Int, tried: (PermKey) -> Boolean): PermKey? =
        if (sdk < 33) null
        else listOf(PermKey.ACCESSIBILITY, PermKey.NOTIFICATION_ACCESS).firstOrNull { granted[it] != true && tried(it) }

    fun summarize(items: List<PermItem>, granted: Map<PermKey, Boolean>): ChecklistSummary {
        val pending = items.filter { granted[it.key] != true }
        return ChecklistSummary(
            done = items.size - pending.size,
            total = items.size,
            ready = items.filter { it.required }.all { granted[it.key] == true },
            pending = pending.map { it.key },
            pendingRequired = pending.filter { it.required }.map { it.key },
            showRestrictedHelp = items.any {
                (it.key == PermKey.ACCESSIBILITY || it.key == PermKey.NOTIFICATION_ACCESS) && granted[it.key] != true
            },
        )
    }

    /** 시스템은 거절을 두 번 하면 더 묻지 않는다 → 그때는 앱 정보 화면으로. */
    fun runtimeAction(askedBefore: Boolean, shouldShowRationale: Boolean): RuntimeAction =
        if (askedBefore && !shouldShowRationale) RuntimeAction.OPEN_APP_DETAILS else RuntimeAction.ASK_POPUP

    /** enabled_accessibility_services / enabled_notification_listeners 값(콜론 구분)에 우리 컴포넌트가 있는가. */
    fun isComponentListed(list: String?, pkg: String, cls: String): Boolean {
        if (list.isNullOrEmpty()) return false
        val full = if (cls.startsWith(".")) pkg + cls else cls
        return list.split(':').any { entry ->
            val slash = entry.indexOf('/')
            if (slash <= 0) return@any false
            val p = entry.substring(0, slash)
            var c = entry.substring(slash + 1)
            if (c.startsWith(".")) c = p + c
            p == pkg && c == full
        }
    }
}

/** 도구가 권한이 없어 실패했을 때(안전 코어 `onPermissionMissing`) 어느 항목을 알릴지. */
object Nudge {
    fun keyFor(permission: String): PermKey? = when (permission.substringAfterLast('.')) {
        "READ_CALENDAR", "WRITE_CALENDAR" -> PermKey.CALENDAR
        "READ_CONTACTS" -> PermKey.CONTACTS
        "ACCESS_NOTIFICATION_POLICY" -> PermKey.DND
        else -> null
    }

    fun messageFor(t: UiTexts, key: PermKey): String? = when (key) {
        PermKey.CALENDAR -> t.get(R.string.ui_nudge_calendar)
        PermKey.CONTACTS -> t.get(R.string.ui_nudge_contacts)
        PermKey.DND -> t.get(R.string.ui_nudge_dnd)
        else -> null
    }
}

/** 같은 항목 알림은 [gapMs] 안에 한 번만. */
class NudgeLimiter(private val gapMs: Long, private val now: () -> Long) {
    private val last = HashMap<PermKey, Long>()

    @Synchronized
    fun tryAcquire(key: PermKey): Boolean {
        val t = now()
        val prev = last[key]
        if (prev != null && t - prev < gapMs) return false
        last[key] = t
        return true
    }
}
