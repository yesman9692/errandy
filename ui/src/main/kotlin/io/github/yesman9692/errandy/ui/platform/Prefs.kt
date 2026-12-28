package io.github.yesman9692.errandy.ui.platform

import android.content.Context
import io.github.yesman9692.errandy.ui.core.GuideStore

/** :ui 자신의 작은 기록(온보딩 위치·물은 권한·본 빠른 터널 주소). 비밀은 넣지 않는다. */
class Prefs(context: Context) : GuideStore {
    private val p = context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) = p.edit().putBoolean("onboarding_done", v).apply()

    /** 처음 안내에서 가장 멀리 간 단계의 이름. */
    var onbStep: String?
        get() = p.getString("onb_step", null)
        set(v) = p.edit().putString("onb_step", v).apply()

    /** 옛 번호 기록(furthest_step)은 한 번 읽고 지운다. 없으면 0. */
    fun takeFurthestStep(): Int {
        val v = p.getInt("furthest_step", 0)
        if (v != 0) p.edit().remove("furthest_step").apply()
        return v
    }

    /** 튜토리얼을 골랐나(DONE·SKIPPED). null = 아직 안 물어봤거나 안 골랐다. */
    var tutorial: String?
        get() = p.getString("tutorial", null)
        set(v) = p.edit().putString("tutorial", v).apply()

    /** 하는 동안만 두는 하던 곳. */
    var tutorialProgress: String?
        get() = p.getString("tutorial_progress", null)
        set(v) = p.edit().putString("tutorial_progress", v).apply()

    /** 제한된 설정 도움의 어느 쪽까지 갔나(없음 = 묻는 화면, INFO = 푸는 화면, RETRY = 다). 켜지거나 설정을 새로 열면 지운다. */
    var accHelp: String?
        get() = p.getString("acc_help", null)
        set(v) = p.edit().putString("acc_help", v).apply()

    /** 온보딩에서 마지막으로 고른 연결 갈래(홈에서 연결 화면으로 들어올 때 저장된 통로가 없으면 쓴다). */
    var connectGroup: String?
        get() = p.getString("connect_group", null)
        set(v) = p.edit().putString("connect_group", v).apply()

    /** 따라 하기가 어디까지 갔나(단계 이름). */
    override var guideStep: String?
        get() = p.getString("guide_step", null)
        set(v) = p.edit().putString("guide_step", v).apply()

    /** 따라 하기를 시작할 때 연결돼 있던 기기 번호. 번호만 — 이름·주소·토큰은 적지 않는다. */
    override var guideKnownIds: Set<String>?
        get() = p.getStringSet("guide_known_ids", null)
        set(v) = p.edit().putStringSet("guide_known_ids", v?.toSet()).apply()

    /** Claude에 마지막으로 등록한 공개 주소(끝의 /는 뗀다). */
    var claudeUrl: String?
        get() = p.getString("claude_url", null)
        set(v) = p.edit().putString("claude_url", v?.trimEnd('/')).apply()

    var seenQuickUrl: String?
        get() = p.getString("seen_quick_url", null)
        set(v) = p.edit().putString("seen_quick_url", v).apply()

    /** 접근성·알림 접근 설정을 한 번이라도 열어 본 적 있는가(막혔다면 '제한된 설정' 안내를 띄울 근거). */
    fun triedSettings(key: String): Boolean = p.getBoolean("tried_$key", false)
    fun markTriedSettings(key: String) = p.edit().putBoolean("tried_$key", true).apply()
    fun forgetTriedSettings(key: String) = p.edit().remove("tried_$key").apply()

    /** 접근성이 켜진 것을 마지막으로 봤을 때의 lastUpdateTime(0 = 본 적 없음). */
    var accOnUpdateTime: Long
        get() = p.getLong("acc_on_update_time", 0L)
        set(v) = p.edit().putLong("acc_on_update_time", v).apply()

    /** "업데이트 뒤"의 기록 지우기를 마친 lastUpdateTime(업데이트마다 한 번). */
    var accUpdateHandled: Long
        get() = p.getLong("acc_update_handled", 0L)
        set(v) = p.edit().putLong("acc_update_handled", v).apply()

    fun asked(permission: String): Boolean = p.getBoolean("asked_$permission", false)
    fun markAsked(permission: String) = p.edit().putBoolean("asked_$permission", true).apply()

    /** "방금 연결" 표시가 붙은 기기 번호들(HR-FR-10). 번호만 담는다 — 기기 이름·토큰은 넣지 않는다. */
    var newDeviceIds: Set<String>
        get() = p.getStringSet("new_device_ids", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("new_device_ids", v.toSet()).apply()
}
