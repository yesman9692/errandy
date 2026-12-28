package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.text.SafetyTexts

/**
 * 보안 설정 화면(시안 05) 쪽 표: 손잡이 22개를 뜻별 묶음으로 나누고, K번호 없는 화면 이름과 짧은 값 이름을 단다.
 * **규칙·`Knob` 정의(이름·값·기본값)는 그대로** — 이 표는 그리는 글만 정한다. 긴 원래 값 설명은 값 고르기 시트의 둘째 줄에 그대로 남는다.
 */
internal object KnobPresentation {
    enum class Group(val titleRes: Int, val noteRes: Int? = null, val protect: Boolean = false) {
        APPROVAL(R.string.safety_kp_group_approval),
        MONEY(R.string.safety_kp_group_money),
        PROTECT(R.string.safety_kp_group_protect, R.string.safety_kp_group_protect_note, protect = true),
        SCREEN(R.string.safety_kp_group_screen),
        OTHER(R.string.safety_kp_group_other);

        fun title(t: SafetyTexts): String = t.get(titleRes)
        fun note(t: SafetyTexts): String? = noteRes?.let { t.get(it) }
    }

    /** 앱 묶음(세 목록 화면으로 가는 줄)은 손잡이가 아니라 화면 이름이라 따로 둔다. */
    val ORDER: List<Pair<Group, List<Knob>>> = listOf(
        Group.APPROVAL to listOf(Knob.K1, Knob.K2, Knob.K18, Knob.K22, Knob.K35, Knob.K31),
        Group.MONEY to listOf(Knob.K36, Knob.K37, Knob.K38),
        Group.PROTECT to listOf(Knob.K7, Knob.K8, Knob.K34),
        Group.SCREEN to listOf(Knob.K9, Knob.K6, Knob.K5, Knob.K23),
        Group.OTHER to listOf(Knob.K19, Knob.K21, Knob.K33),
    )

    private val TITLES: Map<Knob, Int> = mapOf(
        Knob.K1 to R.string.safety_kp_title_k1, Knob.K2 to R.string.safety_kp_title_k2, Knob.K18 to R.string.safety_kp_title_k18,
        Knob.K22 to R.string.safety_kp_title_k22, Knob.K31 to R.string.safety_kp_title_k31,
        Knob.K35 to R.string.safety_kp_title_k35, Knob.K36 to R.string.safety_kp_title_k36,
        Knob.K37 to R.string.safety_knob_k37_title, Knob.K38 to R.string.safety_knob_k38_title,
        Knob.K7 to R.string.safety_kp_title_k7, Knob.K8 to R.string.safety_kp_title_k8, Knob.K34 to R.string.safety_kp_title_k34,
        Knob.K9 to R.string.safety_kp_title_k9, Knob.K6 to R.string.safety_kp_title_k6, Knob.K5 to R.string.safety_kp_title_k5, Knob.K23 to R.string.safety_kp_title_k23,
        Knob.K19 to R.string.safety_kp_title_k19, Knob.K21 to R.string.safety_kp_title_k21, Knob.K33 to R.string.safety_kp_title_k33,
    )

    private val SHORT: Map<Knob, Map<String, Int>> = mapOf(
        Knob.K1 to mapOf("everything" to R.string.safety_kp_short_k1_everything, "outbound" to R.string.safety_kp_short_k1_outbound),
        Knob.K2 to mapOf("all_bio" to R.string.safety_kp_short_k2_all_bio, "default" to R.string.safety_kp_short_k2_default),
        Knob.K18 to mapOf("30" to R.string.safety_kp_short_k18_30, "60" to R.string.safety_kp_short_k18_60, "300" to R.string.safety_kp_short_k18_300),
        Knob.K22 to mapOf("approve_writes" to R.string.safety_kp_short_k22_approve_writes, "default" to R.string.safety_kp_short_k22_default),
        Knob.K31 to mapOf("off" to R.string.safety_kp_short_k31_off, "on" to R.string.safety_kp_short_k31_on),
        Knob.K36 to mapOf("off" to R.string.safety_kp_short_k36_off, "user" to R.string.safety_kp_short_k36_user, "errandy" to R.string.safety_kp_short_k36_errandy, "errandy_in_plan" to R.string.safety_kp_short_k36_errandy_in_plan),
        Knob.K35 to mapOf("on" to R.string.safety_kp_short_k35_on, "off" to R.string.safety_kp_short_k35_off),
        Knob.K7 to mapOf("all6" to R.string.safety_kp_short_k7_all6, "on" to R.string.safety_kp_short_k7_on, "off" to R.string.safety_kp_short_k7_off),
        Knob.K8 to mapOf("on" to R.string.safety_kp_short_k8_on, "off" to R.string.safety_kp_short_k8_off),
        Knob.K34 to mapOf("on" to R.string.safety_kp_short_k34_on, "off" to R.string.safety_kp_short_k34_off),
        Knob.K9 to mapOf("off" to R.string.safety_kp_short_k9_off, "on" to R.string.safety_kp_short_k9_on),
        Knob.K6 to mapOf("allowlist" to R.string.safety_kp_short_k6_allowlist, "default" to R.string.safety_kp_short_k6_default),
        Knob.K5 to mapOf("stop_notif" to R.string.safety_kp_short_k5_stop_notif, "reject" to R.string.safety_kp_short_k5_reject, "wake" to R.string.safety_kp_short_k5_wake),
        Knob.K23 to mapOf("front_only" to R.string.safety_kp_short_k23_front_only, "side_first" to R.string.safety_kp_short_k23_side_first),
        Knob.K19 to mapOf("20" to R.string.safety_kp_short_k19_20, "60" to R.string.safety_kp_short_k19_60, "unlimited" to R.string.safety_kp_short_k19_unlimited),
        Knob.K21 to mapOf("off" to R.string.safety_kp_short_k21_off, "on" to R.string.safety_kp_short_k21_on),
        Knob.K33 to mapOf("off" to R.string.safety_kp_short_k33_off, "on" to R.string.safety_kp_short_k33_on),
    )

    fun title(t: SafetyTexts, k: Knob): String = t.get(TITLES[k] ?: k.titleRes)
    /** 줄·시트의 짧은 값 이름. 표에 없으면 `Knob`의 원래 설명을 그대로(숨기지 않는다). */
    fun shortValue(t: SafetyTexts, k: Knob, value: String): String = SHORT[k]?.get(value)?.let { t.get(it) } ?: k.levelLabel(t, value)
    /** 값 고르기 시트의 둘째 줄(긴 원래 설명) — 짧은 이름과 같으면 생략. */
    fun detail(t: SafetyTexts, k: Knob, value: String): String? =
        k.levels.firstOrNull { it.first == value }?.second?.let { t.get(it) }?.takeIf { it != shortValue(t, k, value) }
    /**
     * "늘 켜 두는 보호" 묶음(K7·K8·K34)의 줄이 켜진 모양(체크)이어도 되나: 값이 묶음 기준값(켬)과 같거나 더 조심스러울 때만(검수 M-7).
     * 끈 값이면 false — 줄이 "보호가 켜져 있다"는 거짓 신호를 주지 못한다. 기준이 없는 손잡이는 true.
     */
    fun protectEngaged(k: Knob, value: String): Boolean = if (k == Knob.K7 || k == Knob.K8 || k == Knob.K34) k.indexOf(value) in 0..k.indexOf("on") else true
    fun group(k: Knob): Group = ORDER.first { k in it.second }.first
}
