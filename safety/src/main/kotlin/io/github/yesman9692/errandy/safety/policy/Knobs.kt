package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef

/**
 * 폰 쪽 보안↔편의 손잡이 (spec 5.6). levels는 "더 안전한 쪽 → 더 편한 쪽" 순서다.
 * 한 칸이라도 뒤쪽(느슨한 쪽)으로 바꾸면 생체인증 증표가 필요하다.
 * 저장값이 깨졌거나 알 수 없는 값이면 가장 안전한 단계(levels 첫 칸)로 취급한다.
 */
enum class Knob(val id: String, val titleRes: Int, val levels: List<Pair<String, Int>>, val default: String) {
    K1("k1", R.string.safety_knob_k1_title,
        listOf("everything" to R.string.safety_knob_k1_v_everything, "outbound" to R.string.safety_knob_k1_v_outbound), "outbound"),
    /** 어느 값이든 Claude가 돈·설치·통화라고 답한 누르기는 승인 창을 거친다(절대 바닥 ②). 옛 `all_tap`(전부 탭)과 `minimum`(SA-FR-101)은 없앴다. */
    K2("k2", R.string.safety_knob_k2_title,
        listOf("all_bio" to R.string.safety_knob_k2_v_all_bio, "default" to R.string.safety_knob_k2_v_default), "default"),
    K5("k5", R.string.safety_knob_k5_title,
        listOf("stop_notif" to R.string.safety_knob_k5_v_stop_notif, "reject" to R.string.safety_knob_k5_v_reject, "wake" to R.string.safety_knob_k5_v_wake), "reject"),
    K6("k6", R.string.safety_knob_k6_title,
        listOf("allowlist" to R.string.safety_knob_k6_v_allowlist, "default" to R.string.safety_knob_k6_v_default), "default"),
    K7("k7", R.string.safety_knob_k7_title,
        listOf("all6" to R.string.safety_knob_k7_v_all6, "on" to R.string.safety_knob_k7_v_on, "off" to R.string.safety_knob_k7_v_off), "on"),
    /** 금융·결제·인증 기본 목록 차단 전체(설계서 3.7). `off`면 그 앱들도 허용 목록에 넣으면 다룰 수 있다(가장 큰 경고). */
    K8("k8", R.string.safety_knob_k8_title,
        listOf("on" to R.string.safety_knob_k8_v_on, "off" to R.string.safety_knob_k8_v_off), "on"),
    K9("k9", R.string.safety_knob_k9_title,
        listOf("off" to R.string.safety_knob_k9_v_off, "on" to R.string.safety_knob_k9_v_on), "on"),
    K18("k18", R.string.safety_knob_k18_title,
        listOf("30" to R.string.safety_knob_k18_v_30, "60" to R.string.safety_knob_k18_v_60, "300" to R.string.safety_knob_k18_v_300), "60"),
    K19("k19", R.string.safety_knob_k19_title,
        listOf("20" to R.string.safety_knob_k19_v_20, "60" to R.string.safety_knob_k19_v_60, "unlimited" to R.string.safety_knob_k19_v_unlimited), "60"),
    K21("k21", R.string.safety_knob_k21_title,
        listOf("off" to R.string.safety_knob_k21_v_off, "on" to R.string.safety_knob_k21_v_on), "on"),
    K22("k22", R.string.safety_knob_k22_title,
        listOf("approve_writes" to R.string.safety_knob_k22_v_approve_writes, "default" to R.string.safety_knob_k22_v_default), "default"),
    K23("k23", R.string.safety_knob_k23_title,
        listOf("front_only" to R.string.safety_knob_k23_v_front_only, "side_first" to R.string.safety_knob_k23_v_side_first), "side_first"),
    /** 운영 모드(V-FR-032). 깨진 값은 읽기 전용. 맡길 정도 1단계(보기만)의 값이다. 새 설치의 처음 값은 [SafetyBootstrap.ensureLevel]이 적는다. */
    K30("k30", R.string.safety_knob_k30_title,
        listOf("read_only" to R.string.safety_knob_k30_v_read_only, "full" to R.string.safety_knob_k30_v_full), "full"),
    /** 받는 사람 없는 보내기 범위를 계획에 넣는 것을 허용(V-FR-030). */
    K31("k31", R.string.safety_knob_k31_title,
        listOf("off" to R.string.safety_knob_k31_v_off, "on" to R.string.safety_knob_k31_v_on), "off"),
    /** Claude가 Errandy 설정 화면을 직접 누르기(설계서 3.10, V-FR-047). */
    K33("k33", R.string.safety_knob_k33_title,
        listOf("off" to R.string.safety_knob_k33_v_off, "on" to R.string.safety_knob_k33_v_on), "off"),
    /** 새로 설치된 앱 기본 차단(설계서 3.7). */
    K34("k34", R.string.safety_knob_k34_title,
        listOf("on" to R.string.safety_knob_k34_v_on, "off" to R.string.safety_knob_k34_v_off), "on"),
    /** 설치·전화 안 하기(기획서 6.2). 켜면 Claude가 설치·통화라고 답한 누르기를 승인 창 없이 거부하고 계획에도 못 넣는다. 돈은 K36이 정한다. */
    K35("k35", R.string.safety_knob_k35_title,
        listOf("on" to R.string.safety_knob_k35_v_on, "off" to R.string.safety_knob_k35_v_off), "off"),
    /** 돈이 나가는 마지막 단추(기획서 6.1·13.2): 안 함 / 사용자가 직접 / 지문을 받고 Errandy가 / 처음 계획 안이면 바로. 값 순서가 `off, user, errandy, errandy_in_plan`이라 깨진 값은 `off`로 읽힌다. */
    K36("k36", R.string.safety_knob_k36_title,
        listOf("off" to R.string.safety_knob_k36_v_off, "user" to R.string.safety_knob_k36_v_user, "errandy" to R.string.safety_knob_k36_v_errandy, "errandy_in_plan" to R.string.safety_knob_k36_v_errandy_in_plan), "user"),
    /** 시작할 때 지문(13.3). 끄면 `phone_plan`이 창 없이 시작한다. 깨진 값은 켬. */
    K37("k37", R.string.safety_knob_k37_title,
        listOf("on" to R.string.safety_knob_k37_v_on, "off" to R.string.safety_knob_k37_v_off), "on"),
    /** 계획을 바꿀 때 지문(13.3). K37이 꺼져 있을 때만 뜻이 있다. 깨진 값은 켬. */
    K38("k38", R.string.safety_knob_k38_title,
        listOf("on" to R.string.safety_knob_k38_v_on, "off" to R.string.safety_knob_k38_v_off), "on");

    fun indexOf(value: String): Int = levels.indexOfFirst { it.first == value }
    /** 느슨한 정도의 순서값(클수록 더 맡김). 알 수 없는 값은 -1. */
    fun rank(value: String): Int = indexOf(value)
    /** 값의 이름. */
    fun valueText(value: String): Text = levels.firstOrNull { it.first == value }?.let { TextRef(it.second) } ?: Raw(value)
    val safest: String get() = levels.first().first

    fun title(t: SafetyTexts): String = t.get(titleRes)
    /** 값 [value]의 이름(모르는 값은 값 그대로). */
    fun levelLabel(t: SafetyTexts, value: String): String = valueText(value).resolve(t)
}

/** 어디서 온 변경 요청인가. PC·명령 경로(REMOTE)는 어떤 경우에도 거부한다. */
enum class ChangeSource { PHONE_UI, REMOTE }

/**
 * 생체인증을 막 통과했음을 나타내는 증표. 정책 코드는 이것을 만들지 않는다 — 생체인증 화면(BiometricGate)만 만든다.
 * JSON 명령의 인자로는 만들 수 없다. 한 번 쓰면 못 쓰고, 60초가 지나면 무효다.
 */
class BiometricProof private constructor(private val issuedAtMs: Long) {
    private var used = false

    @Synchronized
    internal fun consume(nowMs: Long): Boolean {
        if (used || nowMs - issuedAtMs > VALID_MS || nowMs < issuedAtMs) return false
        used = true
        return true
    }

    companion object {
        const val VALID_MS = 60_000L
        /** BiometricGate가 사용자 인증 성공 직후에만 부른다. */
        fun issueAfterUserVerification(nowMs: Long): BiometricProof = BiometricProof(nowMs)
    }
}

sealed class ChangeResult {
    object Ok : ChangeResult()
    object NeedBiometric : ChangeResult()
    data class Rejected(val reason: String) : ChangeResult()
}

class KnobSettings(private val store: KeyValueStore, private val clock: () -> Long = System::currentTimeMillis) {
    private fun key(k: Knob) = "knob.${k.id}"

    /** 읽기. 깨진 값·알 수 없는 값은 가장 안전한 단계. 저장된 적 없으면 기본값. */
    fun get(k: Knob): String {
        val raw = try { store.getString(key(k)) } catch (e: StoreCorruptException) { return k.safest }
        if (raw == null) return k.default
        return if (k.rank(raw) >= 0) raw else k.safest
    }

    /**
     * 손잡이 하나 바꾸기(옛 규칙: 느슨해지면 증표). 바닥 ③ 검사가 없어 이 모듈 밖에서는 못 부른다(검수 L-1) —
     * 사람 화면·비서 요청은 [SettingsRules]·[SettingsApplier]를 거친다. 시험이 옛 규칙을 확인하려고 쓴다.
     */
    internal fun change(k: Knob, newValue: String, proof: BiometricProof?, source: ChangeSource = ChangeSource.PHONE_UI): ChangeResult {
        if (source != ChangeSource.PHONE_UI) return ChangeResult.Rejected("remote_change_forbidden")
        val newIdx = k.rank(newValue)
        if (newIdx < 0) return ChangeResult.Rejected("unknown_value")
        val old = get(k)
        val curIdx = k.rank(old)
        if (newIdx > curIdx) { // 더 느슨해짐 -> 생체인증
            if (proof == null) return ChangeResult.NeedBiometric
            if (!proof.consume(clock())) return ChangeResult.NeedBiometric
        }
        store.putString(key(k), newValue)
        noteStartAskOff(k, old, newValue)
        try { onChanged?.invoke(k) } catch (_: Exception) {}
        if (newIdx > curIdx) try { onLoosened?.invoke(k, old, newValue) } catch (_: Exception) {} // 0.2.21 M-1
        return ChangeResult.Ok
    }

    /**
     * 사람의 생체 창을 이미 지난 변경을 적는다(설계서 3.12 — [SettingsApplier]만 부른다. 이 모듈 밖에서는 못 부른다).
     * 조이는 변경도 이 길로 적는다. 알림·작업 승인 소멸은 [change]와 같다.
     */
    internal fun setVerified(k: Knob, newValue: String): Boolean {
        val newIdx = k.rank(newValue)
        if (newIdx < 0) return false
        val old = get(k)
        val curIdx = k.rank(old)
        store.putString(key(k), newValue)
        noteStartAskOff(k, old, newValue)
        try { onChanged?.invoke(k) } catch (_: Exception) {}
        if (newIdx > curIdx) try { onLoosened?.invoke(k, old, newValue) } catch (_: Exception) {}
        return true
    }

    private fun noteStartAskOff(k: Knob, old: String, new: String) {
        if (k == Knob.K37 && old != "off" && new == "off") onStartAskOff?.invoke()
    }

    /** 13.3: K37이 켬 → 끔이 됐다(사람이 방금 지문으로 정했다). 엔진이 기준 시각을 지운다. */
    @Volatile internal var onStartAskOff: (() -> Unit)? = null

    /** 0.2.21 M-1: 더 느슨하게 바뀐 뒤에 부른다(손잡이, 옛 값, 새 값). 알림·영구 감사 기록용. */
    @Volatile var onLoosened: ((Knob, String, String) -> Unit)? = null

    /** 손잡이가 바뀌면 부른다(작업 승인 소멸 - 5.17 "손잡이 변경"). */
    @Volatile var onChanged: ((Knob) -> Unit)? = null

    // --- 편의 읽기 ---
    val approvalTimeoutMs: Long get() = (get(Knob.K18).toLongOrNull() ?: 30L) * 1000L
    val ratePerMinute: Int? get() = when (val v = get(Knob.K19)) { "unlimited" -> null; else -> v.toIntOrNull() ?: 20 }
    val returnToClaude: Boolean get() = get(Knob.K21) == "on"
    val sidePreferred: Boolean get() = get(Knob.K23) == "side_first"
    val screenshotAllowed: Boolean get() = get(Knob.K9) == "on"
    /** SA-FR-150: 작업 승인 수명은 설정이 아니라 고정 상한(분)이다(K27 삭제). 5분 무명령은 따로 있다. */
    val planMinutes: Int? get() = if (readOnly) null else PLAN_MAX_MINUTES

    /** K30: 운영 모드. 깨진 값은 읽기 전용(가장 안전한 단계). */
    val readOnly: Boolean get() = get(Knob.K30) == "read_only"
    /** K35: 설치·전화 안 하기(돈은 K36이 정한다). */
    val installCallBlocked: Boolean get() = get(Knob.K35) == "on"
    /** K31: 받는 사람 없는 보내기 범위 허용. */
    val sendWithoutRecipient: Boolean get() = get(Knob.K31) == "on"
    /** K33: Claude가 Errandy 설정 화면을 직접 누르기. */
    val selfUi: Boolean get() = get(Knob.K33) == "on"
    /** K34: 새로 설치된 앱 차단. */
    val newAppBlock: Boolean get() = get(Knob.K34) != "off"
    /** K8: 금융·결제·인증 기본 목록 차단. */
    val finBlock: Boolean get() = get(Knob.K8) != "off"

    /** PC로 알려 줄 수 있는 손잡이 값(읽기 전용, phone_status용). 차단 목록은 포함하지 않는다. */
    fun snapshot(): Map<String, String> = Knob.values().associate { it.id.uppercase() to get(it) }
}
