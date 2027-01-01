package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Headed
import io.github.yesman9692.errandy.safety.text.Marked
import io.github.yesman9692.errandy.safety.text.Prefixed
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef
import org.json.JSONArray
import org.json.JSONObject

/** 허용 목록 변경 대상 앱(폰이 해석한 값). [financial] = 금융·결제·인증 기본 목록, [suspicious] = 이름으로 금융 의심. */
data class AppRef(val pkg: String, val label: String, val financial: Boolean, val suspicious: Boolean)

/** 바꿀 것 하나(폰이 해석·확정한 값 — Claude가 보낸 글이 아니다). */
sealed class SettingChange {
    abstract val loosen: Boolean
    data class KnobSet(val knob: Knob, val from: String, val to: String) : SettingChange() {
        override val loosen: Boolean get() = knob.rank(to) > knob.rank(from)
    }
    /** 단계 바꾸기 = K30·K36 두 값의 변경(6.1). 한 덩어리로 적용한다(일부만 바뀐 단계가 생기지 않게). 느슨한 손잡이가 하나라도 있으면 느슨한 변경. 단계는 저장하지 않는다. */
    data class Level(val from: Int, val to: Int, val knobs: List<KnobSet>) : SettingChange() {
        override val loosen: Boolean get() = knobs.any { it.loosen }
    }
    /** [scope]: 사람이 승인 창에서 고른 기간(alpha.5 16번). 요청을 짤 때는 계속([AllowScope.ALWAYS])이고, 창이 끝난 뒤 적용 직전에 사람이 고른 값으로 바뀐다. */
    data class AllowApps(val apps: List<AppRef>, val scope: AllowScope = AllowScope.ALWAYS) : SettingChange() { override val loosen = true }
    data class DenyApps(val apps: List<AppRef>) : SettingChange() { override val loosen = false }
}

/**
 * 설정 변경 계획(설계서 3.11·3.12). 사람이 화면에서 바꾸든 비서가 `settings_request`로 요청하든 **같은 계획·같은 규칙**이다:
 * 조이는 변경은 바로, 느슨한 변경은 "전 → 후"가 적힌 생체 창 한 번.
 */
class ChangePlan(
    val changes: List<SettingChange>,
    val devOptionsOn: Boolean = false,
    /** 계획을 짠 순간의 저장값 — 지문을 줄이는 경고(13.4)는 저장 뒤 모습으로 판정하므로 바뀌지 않는 값도 알아야 한다. 비면 "전"·기본값으로 본다. */
    private val live: Map<Knob, String> = emptyMap(),
) {
    val tighten: List<SettingChange> get() = changes.filter { !it.loosen }
    val loosen: List<SettingChange> get() = changes.filter { it.loosen }
    val needsBiometric: Boolean get() = loosen.isNotEmpty()

    /**
     * 이 계획을 **지금 저장된 값 기준으로** 다시 짠다(검수 H-2). 화면이 계획을 만든 뒤 다른 곳(다른 화면·연결 기기의 조이기)에서 값이 바뀌었으면
     * "전"이 낡아 있어 넓히기가 조이기로 보일 수 있다 — 그러면 지문이 빠진다. 그래서 적용 직전에 늘 [current]·[currentLevel](살아 있는 값)으로 "전"을 다시 맞춘다:
     * 손잡이는 지금 값이 이미 "후"와 같으면 뺀다, 단계는 고른 손잡이 묶음의 "전"을 지금 값으로 다시 맞춘다. 앱 허용·빼기는 값에 기대지 않아 그대로.
     */
    fun rebased(currentLevel: Int, current: (Knob) -> String): ChangePlan = ChangePlan(changes.mapNotNull { c ->
        when (c) {
            is SettingChange.KnobSet -> current(c.knob).let { live -> if (live == c.to) null else SettingChange.KnobSet(c.knob, live, c.to) }
            // 사람이 고른 값(c.knobs의 "후")은 그대로 두고 "전"만 지금 값으로 다시 맞춘다
            is SettingChange.Level -> c.knobs.mapNotNull { k -> current(k.knob).let { live -> if (live == k.to) null else SettingChange.KnobSet(k.knob, live, k.to) } }
                .let { ks -> if (ks.isEmpty()) null else SettingChange.Level(currentLevel, c.to, ks) }
            else -> c
        }
    }, devOptionsOn, snapshot(current))

    /** 같은 계획에 개발자 옵션 켜짐 여부만 붙인다(금융·의심 앱 허용 창에 경고 줄, alpha.5 15번). */
    fun withDevOptions(on: Boolean): ChangePlan = if (on == devOptionsOn) this else ChangePlan(changes, on, live)

    /** 앱 허용 줄마다 사람이 고른 기간을 붙인다(alpha.5 16번). 앱 허용이 없으면 그대로. */
    fun withAllowScope(scope: AllowScope): ChangePlan = ChangePlan(changes.map { if (it is SettingChange.AllowApps) it.copy(scope = scope) else it }, devOptionsOn, live)

    /** 금융·의심 앱 허용이 들어 있나(기간 기본값 "이번 작업만"·개발자 옵션 경고의 기준). */
    val hasFinancialOrSuspiciousAllow: Boolean get() = changes.any { it is SettingChange.AllowApps && it.apps.any { a -> a.financial || a.suspicious } }
    /** 앱 허용이 들어 있나(승인 창에 기간 고르기를 보인다). */
    val hasAllowApps: Boolean get() = changes.any { it is SettingChange.AllowApps }

    /** 두 계획이 같은 일을 하나(사용자에게 보여 준 것과 적용 직전 다시 짠 것 비교). */
    fun sameAs(other: ChangePlan): Boolean = changes == other.changes && fingerprintRisks == other.fingerprintRisks

    /**
     * 저장하면 지문이 줄어드는 모습에 따른 경고(13.4). 끄는 것뿐 아니라 꺼진 채로 단계를 올리는 것도 다시 알린다.
     * 돈 = K36이 "처음 계획 안이면 바로", 시작 = K37 끔, 계획 = K37·K38 끔. 돈과 시작이 함께면 하나로 합친다.
     */
    val fingerprintRisks: List<FingerprintRisk> get() {
        if (loosen.isEmpty()) return emptyList()
        val froms = changes.flatMap { when (it) { is SettingChange.KnobSet -> listOf(it); is SettingChange.Level -> it.knobs; else -> emptyList() } }.associate { it.knob to it.from }
        fun before(k: Knob): String = froms[k] ?: live[k] ?: k.default
        val after = knobsAfter { before(it) }
        fun a(k: Knob): String = after.getValue(k)
        val raised = LevelPresets.levelOf(a(Knob.K30), a(Knob.K36)) > LevelPresets.levelOf(before(Knob.K30), before(Knob.K36))
        val inPlan = a(Knob.K36) == "errandy_in_plan"
        val startOff = a(Knob.K37) == "off"
        val money = inPlan && (before(Knob.K36) != "errandy_in_plan" || raised)
        val start = startOff && (before(Knob.K37) != "off" || raised)
        val replan = startOff && a(Knob.K38) == "off" && (before(Knob.K37) != "off" || before(Knob.K38) != "off" || raised)
        if (!money && !start && !replan) return emptyList()
        if (inPlan && startOff) return listOf(if (a(Knob.K38) == "off") FingerprintRisk.ALL else FingerprintRisk.BOTH)
        return listOfNotNull(FingerprintRisk.MONEY.takeIf { money }, FingerprintRisk.START.takeIf { start }, FingerprintRisk.PLAN.takeIf { replan })
    }

    /** 지문 경고가 있을 때 창 아래 안내. 여럿이면 가장 넓은 것 하나(ALL·BOTH, 다음 PLAN > START > MONEY). */
    val riskFooter: Text? get() = fingerprintRisks.maxByOrNull { it.footerRank }?.let { TextRef(it.footer) }

    /** 가장 큰 경고(경고 색)가 필요한가: 금융·의심 앱 허용, K8(금융 앱 차단) 끄기, K7(인증번호 가림) 끄기, K34(새 앱 차단) 끄기. */
    val bigWarnings: List<Text> get() {
        val out = ArrayList<Text>()
        fingerprintRisks.forEach { out += Headed(TextRef(it.head), Marked(TextRef(it.body))) }
        for (c in loosen) when (c) {
            is SettingChange.AllowApps -> c.apps.filter { it.financial || it.suspicious }.forEach {
                out += if (it.financial) Headed(TextRef(R.string.safety_settings_warn_fin_app, it.label), TextRef(R.string.safety_ui_settings_fin_rest), restInPlain = false)
                else Headed(TextRef(R.string.safety_settings_warn_suspicious_app_head, it.label), TextRef(R.string.safety_settings_warn_suspicious_app_rest))
            }
            is SettingChange.KnobSet -> when {
                c.knob == Knob.K8 && c.to == "off" -> out += Headed(TextRef(R.string.safety_settings_warn_k8_off_head), TextRef(R.string.safety_settings_warn_k8_off_rest))
                c.knob == Knob.K7 && c.to == "off" -> out += Headed(TextRef(R.string.safety_settings_warn_k7_off_head), TextRef(R.string.safety_settings_warn_k7_off_rest))
                c.knob == Knob.K34 && c.to == "off" -> out += Headed(TextRef(R.string.safety_settings_warn_k34_off_head), TextRef(R.string.safety_settings_warn_k34_off_rest))
            }
            else -> {}
        }
        // 15번: 금융·의심 앱을 허용하는데 개발자 옵션·USB 디버깅이 켜져 있으면 알린다(끄는 것은 사람이 한다)
        if (devOptionsOn && hasFinancialOrSuspiciousAllow) out += TextRef(R.string.safety_settings_warn_devopts)
        return out
    }

    /** 창 안에서 따로 한 번 더 확인할 항목(설계서 3.7·3.12 "그 앱 하나만 따로 한 번 더 확인"). */
    val secondConfirms: List<Text> get() = fingerprintRisks.map { TextRef(it.confirm) as Text } + loosen.flatMap { c ->
        when (c) {
            is SettingChange.AllowApps -> c.apps.filter { it.financial }.map { TextRef(R.string.safety_settings_confirm_open_app, it.label) }
            is SettingChange.KnobSet -> if (c.knob == Knob.K8 && c.to == "off") listOf(TextRef(R.string.safety_settings_confirm_k8_off)) else emptyList()
            else -> emptyList()
        }
    }

    /** "전 → 후" 줄(폰이 만든 글). */
    fun lines(): List<Text> = changes.flatMap { c ->
        when (c) {
            is SettingChange.KnobSet -> listOf(SettingsRules.line(c))
            is SettingChange.Level -> if (c.from == c.to) c.knobs.map { SettingsRules.line(it) } else
                listOf<Text>(TextRef(R.string.safety_settings_level_line, c.from, LevelPresets.nameRef(c.from), c.to, LevelPresets.nameRef(c.to)))
            is SettingChange.AllowApps -> c.apps.map { TextRef(if (it.financial) R.string.safety_settings_allow_app_fin else if (it.suspicious) R.string.safety_settings_allow_app_susp else R.string.safety_settings_allow_app, it.label) }
            is SettingChange.DenyApps -> c.apps.map { TextRef(R.string.safety_settings_deny_app, it.label) }
        }
    }

    /** 설정 변경 창(시안 04)이 줄마다 "이름 · 지금 → 바뀜 · 넓어짐/좁아짐"으로 그리는 구조. [lines]와 같은 정보(K번호만 뺌). */
    fun rows(): List<SettingsRow> = changes.flatMap { c ->
        when (c) {
            is SettingChange.KnobSet -> listOf(SettingsRules.row(c))
            is SettingChange.Level -> if (c.from == c.to) c.knobs.map { SettingsRules.row(it) } else listOf(SettingsRow(TextRef(R.string.safety_settings_row_level), TextRef(R.string.safety_settings_level_value, c.from, LevelPresets.nameRef(c.from)), TextRef(R.string.safety_settings_level_value, c.to, LevelPresets.nameRef(c.to)), c.loosen))
            is SettingChange.AllowApps -> c.apps.map { SettingsRow(TextRef(R.string.safety_settings_row_allow_app, it.label), null, null, true, note = if (it.financial) TextRef(R.string.safety_settings_note_fin_app) else if (it.suspicious) TextRef(R.string.safety_settings_note_susp_app) else null, alert = it.financial || it.suspicious) }
            is SettingChange.DenyApps -> c.apps.map { SettingsRow(TextRef(R.string.safety_settings_row_deny_app, it.label), null, null, false) }
        }
    }

    /** 바뀐 뒤의 손잡이 값(바닥 검사용). */
    fun knobsAfter(current: (Knob) -> String): Map<Knob, String> {
        val m = Knob.values().associateWith { current(it) }.toMutableMap()
        for (c in changes) when (c) {
            is SettingChange.KnobSet -> m[c.knob] = c.to
            is SettingChange.Level -> c.knobs.forEach { m[it.knob] = it.to }
            else -> {}
        }
        return m
    }
}

/** 지문을 줄일 때의 경고 하나(13.4, 시안 33). */
enum class FingerprintRisk(val head: Int, val body: Int, val footer: Int, val confirm: Int, val footerRank: Int) {
    ALL(R.string.safety_fp_warn_all_head, R.string.safety_fp_warn_all_body, R.string.safety_fp_warn_all_footer, R.string.safety_fp_warn_all_confirm, 4),
    BOTH(R.string.safety_fp_warn_all_head, R.string.safety_fp_warn_both_body, R.string.safety_fp_warn_both_footer, R.string.safety_fp_warn_both_confirm, 4),
    MONEY(R.string.safety_fp_warn_money_head, R.string.safety_fp_warn_money_body, R.string.safety_fp_warn_money_footer, R.string.safety_fp_warn_money_confirm, 1),
    START(R.string.safety_fp_warn_start_head, R.string.safety_fp_warn_start_body, R.string.safety_fp_warn_start_footer, R.string.safety_fp_warn_start_confirm, 2),
    PLAN(R.string.safety_fp_warn_plan_head, R.string.safety_fp_warn_plan_body, R.string.safety_fp_warn_plan_footer, R.string.safety_fp_warn_plan_confirm, 3),
}

private fun snapshot(current: (Knob) -> String): Map<Knob, String> = listOf(Knob.K30, Knob.K36, Knob.K37, Knob.K38).associateWith(current)

/** 요청 해석 결과. [Err.code]는 ErrorCodes(setting_not_requestable·invalid_args·app_not_found). */
sealed class PlanParse {
    /** [alreadyAllowed]: allow_apps에 적힌 순서(1부터) 가운데 이미 허용된 앱의 자리. 이름은 싣지 않는다. */
    class Ok(val plan: ChangePlan, val alreadyAllowed: List<Int> = emptyList()) : PlanParse()
    class Err(val code: String, val detail: String? = null) : PlanParse()
}

/**
 * 설정 변경 규칙(순수 — JVM 시험 대상). 절대 바닥(설계서 3.11·`RequestableSettings` 주석):
 *  ① 긴급 정지·일시정지 ② Claude가 돈·설치·통화라고 답했는데 살아 있는 계획에 없는 누르기의 승인 창 ③ 작업 승인은 끄는 설정이 없다(SA-FR-151)
 * 은 어떤 요청·설정으로도 못 바꾼다 — 셋 다 키 자체가 없다(K2는 어느 값이든 생체).
 */
object SettingsRules {
    const val MAX_KEYS = 5
    const val MAX_APPS = 3

    /** 계약 키 → 손잡이(K30 등). level·allow_apps·deny_apps는 손잡이가 아니다. */
    val KNOB_KEYS: Map<String, Knob> = listOf(
        RequestableSettings.SCOPE to Knob.K1, RequestableSettings.APPROVAL to Knob.K2, RequestableSettings.OTP_MASK to Knob.K7,
        RequestableSettings.FIN_BLOCK to Knob.K8,
        RequestableSettings.SEND_NO_RECIPIENT to Knob.K31, RequestableSettings.SELF_UI to Knob.K33, RequestableSettings.NEW_APP_BLOCK to Knob.K34,
        RequestableSettings.HIGH_OUT_BLOCK to Knob.K35, RequestableSettings.DIRECT to Knob.K22, RequestableSettings.RETURN_TO_CLAUDE to Knob.K21,
        RequestableSettings.FINAL_TAP to Knob.K36,
        RequestableSettings.START_FINGERPRINT to Knob.K37, RequestableSettings.REPLAN_FINGERPRINT to Knob.K38,
    ).toMap()

    /** 계약이 받는 값(손잡이에 사람 전용 값이 더 있어도 요청은 이 값만 — 예: K7 `all6`은 화면에서만). */
    val REQUESTABLE_VALUES: Map<Knob, Set<String>> = mapOf(
        Knob.K1 to setOf("everything", "outbound"),
        Knob.K2 to setOf("all_bio", "default"),
        Knob.K7 to setOf("on", "off"), Knob.K8 to setOf("on", "off"),
        Knob.K31 to setOf("off", "on"), Knob.K33 to setOf("off", "on"),
        Knob.K34 to setOf("on", "off"), Knob.K35 to setOf("on", "off"), Knob.K22 to setOf("approve_writes", "default"), Knob.K21 to setOf("off", "on"),
        Knob.K36 to setOf("off", "user", "errandy", "errandy_in_plan"),
        Knob.K37 to setOf("on", "off"), Knob.K38 to setOf("on", "off"),
    )

    /** 시안 04의 줄: 이름은 손잡이 제목(K번호는 화면에서 뺀다), 값은 [line]과 같은 이름표. */
    fun row(c: SettingChange.KnobSet, indent: Boolean = false): SettingsRow =
        SettingsRow(TextRef(c.knob.titleRes), levelText(c.knob, c.from), levelText(c.knob, c.to), c.loosen, indent = indent)

    /** 값 이름(모르는 값은 값 그대로). */
    private fun levelText(k: Knob, v: String): Text = k.valueText(v)

    fun line(c: SettingChange.KnobSet): Text =
        TextRef(R.string.safety_settings_knob_line, c.knob.id.uppercase(), TextRef(c.knob.titleRes), levelText(c.knob, c.from), levelText(c.knob, c.to))

    /**
     * 손잡이를 적는 순서(검수 L-4): ① 조이는 것(K35 켬·K30 읽기 전용·K36 안 함) 먼저 ② 그 밖의 손잡이 ③ K35 끔·K30 전체는 맨 끝.
     * 단계(level)에 든 손잡이도 낱낱이 같은 순서로.
     */
    fun orderedKnobSteps(changes: List<SettingChange>): List<SettingChange.KnobSet> {
        val all = changes.flatMap { when (it) { is SettingChange.KnobSet -> listOf(it); is SettingChange.Level -> it.knobs; else -> emptyList() } }
        fun rank(s: SettingChange.KnobSet): Int = when {
            s.knob == Knob.K35 && s.to == "on" || s.knob == Knob.K30 && s.to == "read_only" || s.knob == Knob.K36 && s.to == "off" -> 0
            s.knob == Knob.K35 || s.knob == Knob.K30 -> 2
            else -> 1
        }
        return all.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
    }

    /**
     * 단계 바꾸기 계획(사람의 화면과 Claude의 `level` 요청이 같은 길). K30·K36 두 값이 표(6.1)대로 바뀐다. 바뀌는 것이 없으면 빈 묶음.
     * 지금 단계를 다시 고르면 아무것도 바뀌지 않는다 - K36 `off`("안 함", 2단계로 보임)에서 `together`를 다시 눌러도 `user`로 바뀌지 않는다.
     */
    fun levelChange(from: Int, to: Int, current: (Knob) -> String): SettingChange.Level {
        if (from == to) return SettingChange.Level(from, to, emptyList())
        val ks = LevelPresets.apply(to).mapNotNull { (k, v) -> current(k).let { cur -> if (cur == v) null else SettingChange.KnobSet(k, cur, v) } }
        return SettingChange.Level(from, to, ks)
    }

    /**
     * `settings_request` 인자 해석(설계서 3.12): `{changes:[{key,value}], reason?}`.
     * - 키가 [RequestableSettings.KEYS] 밖이면 `setting_not_requestable`(창 없음). 값이 그 키의 허용 값이 아니면 `invalid_args`.
     * - 한 요청에 키 5개까지, 허용 앱 추가·빼기는 3개까지(`invalid_args`).
     * - `level`의 값은 숫자가 아니라 이름(`view`·`together`·`handle`)이다. 숫자는 `invalid_args`와 함께 세 이름을 알려 준다.
     * - `level`과 K36(`level`이 정하는 손잡이)을 같이 적으면 `invalid_args`(K1·K2·K7·K8·K21·K22·K31·K33·K34·K35는 단계 밖이라 같이 적을 수 있다).
     * - 앱 이름은 [resolveApp]으로 폰이 해석한다(하나라도 없으면 `app_not_found`, detail에는 이름 대신 적힌 순서만).
     */
    fun parseRequest(
        args: JSONObject, currentLevel: Int, current: (Knob) -> String, resolveApp: (String) -> AppRef?,
        /** 지금 Claude가 다룰 수 있나(허용 목록에 있어도 금융 규칙으로 막혀 있으면 false — 그 앱의 허용 요청은 금융 예외 창으로 간다). */
        isAllowed: (String) -> Boolean,
    ): PlanParse {
        val keys = args.keys().asSequence().toList()
        keys.firstOrNull { it != "changes" && it != "reason" }?.let { return PlanParse.Err(ErrorCodes.INVALID_ARGS, "Unknown argument: ${it.take(40)}") }
        val arr = args.opt("changes") as? JSONArray ?: return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes: an array is required")
        if (arr.length() < 1) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes: at least one entry")
        if (arr.length() > MAX_KEYS) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes: at most ${MAX_KEYS} per request")
        (args.opt("reason") as? String)?.let { if (it.length > 80) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "reason: up to 80 characters") }
        val seen = HashSet<String>()
        val out = ArrayList<SettingChange>()
        var alreadyAllowed = emptyList<Int>()
        for (i in 0 until arr.length()) {
            val o = arr.opt(i) as? JSONObject ?: return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes[$i]: {key, value}")
            o.keys().asSequence().firstOrNull { it != "key" && it != "value" }?.let { return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes[$i]: unknown field") }
            val key = (o.opt("key") as? String)?.trim() ?: return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes[$i].key")
            if (key !in RequestableSettings.KEYS) return PlanParse.Err(ErrorCodes.SETTING_NOT_REQUESTABLE)
            if (!seen.add(key)) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes: duplicate key ($key)")
            val value = o.opt("value")
            when (key) {
                RequestableSettings.LEVEL -> {
                    val lv = (value as? String)?.trim()?.let { SafetyLevels.levelOf(it) }
                        ?: return PlanParse.Err(ErrorCodes.INVALID_ARGS, "level: ${SafetyLevels.NAMES.joinToString("|")}")
                    out += levelChange(currentLevel, lv, current)
                }
                RequestableSettings.ALLOW_APPS, RequestableSettings.DENY_APPS -> {
                    val names = (value as? JSONArray)?.let { a -> (0 until a.length()).map { a.opt(it) as? String } }
                    if (names == null || names.isEmpty() || names.any { it.isNullOrBlank() }) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "$key: an array of app names")
                    if (names.size > MAX_APPS) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "$key: at most ${MAX_APPS}")
                    if (key == RequestableSettings.ALLOW_APPS) {
                        val found = names.map { n -> resolveApp(n!!.trim()) }
                        val missing = found.indices.filter { found[it] == null }.map { it + 1 }
                        if (missing.isNotEmpty()) return PlanParse.Err(ErrorCodes.APP_NOT_FOUND, "$key: not found: ${missing.joinToString(", ")}")
                        val refs = found.filterNotNull()
                        alreadyAllowed = refs.indices.filter { isAllowed(refs[it].pkg) }.map { it + 1 }
                        val fresh = refs.filterIndexed { n, _ -> n + 1 !in alreadyAllowed }.distinctBy { it.pkg }
                        if (fresh.isNotEmpty()) out += SettingChange.AllowApps(fresh)
                    } else {
                        // 검수 H-1: 빼기는 지금 다룰 수 있는 앱 안에서만 찾고, 못 찾은 이름은 오류 없이 무시한다(늘 같은 approval:none 응답) —
                        // 허용 안 된 앱 이름으로 "깔림/안 깔림"을 캐는 길을 없앤다
                        val present = names.mapNotNull { n -> resolveApp(n!!.trim())?.takeIf { isAllowed(it.pkg) } }.distinctBy { it.pkg }
                        if (present.isNotEmpty()) out += SettingChange.DenyApps(present)
                    }
                }
                else -> {
                    val knob = KNOB_KEYS[key] ?: return PlanParse.Err(ErrorCodes.SETTING_NOT_REQUESTABLE)
                    val v = (value as? String)?.trim() ?: (value as? Number)?.toString() ?: return PlanParse.Err(ErrorCodes.INVALID_ARGS, "$key: the value must be a string")
                    if (v !in REQUESTABLE_VALUES.getValue(knob)) return PlanParse.Err(ErrorCodes.INVALID_ARGS, "$key: ${REQUESTABLE_VALUES.getValue(knob).joinToString("|")}")
                    val cur = current(knob)
                    if (cur != v) out += SettingChange.KnobSet(knob, cur, v)
                }
            }
        }
        // 검수 L-7: level이 정하는 손잡이(K36)를 따로 또 적으면 어느 쪽이 뜻인지 알 수 없다 — 순서·지금 값과 무관하게 거절
        if (RequestableSettings.LEVEL in seen && RequestableSettings.FINAL_TAP in seen)
            return PlanParse.Err(ErrorCodes.INVALID_ARGS, "changes: '${RequestableSettings.FINAL_TAP}' is set by level and cannot be given together with it")
        // 13.5: 계획을 바꿀 때 지문(K38)은 시작할 때 지문(K37)이 꺼진 상태에서만 끌 수 있다 — 이번 요청까지 반영한 값으로 본다
        val after = ChangePlan(out).knobsAfter(current)
        val asksK38Off = (0 until arr.length()).any { (arr.opt(it) as JSONObject).let { o -> (o.opt("key") as String).trim() == RequestableSettings.REPLAN_FINGERPRINT && (o.opt("value") as String).trim() == "off" } }
        if (asksK38Off && after.getValue(Knob.K37) != "off")
            return PlanParse.Err(ErrorCodes.INVALID_ARGS, "K38 only applies when K37 is off")
        return PlanParse.Ok(ChangePlan(out, live = snapshot(current)), alreadyAllowed)
    }
}

/**
 * 비서의 설정 변경 요청 남용 대책(설계서 3.12 표). 메모리 상태 — 앱을 다시 켜면 풀린다(시계는 주입).
 * 한 번에 하나(`busy`), 거절 뒤 10분(1시간에 거절 3번이면 1시간) `settings_cooldown`.
 * 느슨한 요청 1시간 3번, 앱을 못 찾은 요청은 따로 1시간 10번: 넘으면 `settings_limit`(사용자가 거절한 것이 아니다).
 */
class SettingsRequestLimiter(private val clock: () -> Long) {
    private val lock = Any()
    private val denials = ArrayDeque<Long>()
    private val loosenRequests = ArrayDeque<Long>()
    private val probes = ArrayDeque<Long>()
    private var cooldownUntil = 0L
    @Volatile var windowOpen = false; private set

    private fun trim(q: ArrayDeque<Long>, now: Long) { while (q.isNotEmpty() && now - q.first() >= HOUR) q.removeFirst() }

    fun cooldownActive(): Boolean = synchronized(lock) { clock() < cooldownUntil }

    /** 느슨한 요청을 하나 더 받을 수 있나(창을 띄우기 전). 받으면 센다. */
    fun tryBeginLoosen(): String? = synchronized(lock) {
        val now = clock()
        if (windowOpen) return ErrorCodes.BUSY
        if (now < cooldownUntil) return ErrorCodes.SETTINGS_COOLDOWN
        trim(loosenRequests, now)
        if (loosenRequests.size >= LOOSEN_PER_HOUR) return ErrorCodes.SETTINGS_LIMIT
        loosenRequests.addLast(now)
        windowOpen = true
        null
    }

    /** 창이 닫혔다. [approved]가 아니면(거절·시간 초과) 거절로 센다. [cancelled](요청이 취소됨)는 거절로 세지 않는다(설계서 7.4 취소 규칙). */
    fun end(approved: Boolean, cancelled: Boolean = false) = synchronized(lock) {
        windowOpen = false
        if (approved || cancelled) return@synchronized
        val now = clock()
        trim(denials, now)
        denials.addLast(now)
        cooldownUntil = now + if (denials.size >= 3) HOUR else 10 * MIN
    }

    /** 앱을 못 찾은 요청을 센다(느슨한 요청 3번과 따로). 이미 1시간 10번이면 true(`settings_limit`). */
    fun countProbe(): Boolean = synchronized(lock) {
        val now = clock()
        trim(probes, now)
        if (probes.size >= PROBES_PER_HOUR) return true
        probes.addLast(now)
        false
    }

    /** `settings_limit`의 detail: 다시 요청할 수 있을 때까지 남은 분(올림, 1 이상). */
    fun loosenLimitDetail(): String = limitDetail(loosenRequests)
    fun probeLimitDetail(): String = limitDetail(probes)

    private fun limitDetail(q: ArrayDeque<Long>): String = synchronized(lock) {
        val left = (q.firstOrNull() ?: 0L) + HOUR - clock()
        val min = ((left + MIN - 1) / MIN).coerceIn(1, 60)
        "limit reached; try again in $min ${if (min == 1L) "minute" else "minutes"}"
    }

    /** 이번 시간에 남은 느슨한 요청 수(결과의 `loosen_requests_left_1h`). */
    fun loosenLeft(): Int = synchronized(lock) { trim(loosenRequests, clock()); maxOf(0, LOOSEN_PER_HOUR - loosenRequests.size) }

    companion object {
        const val MIN = 60_000L
        const val HOUR = 60 * MIN
        const val LOOSEN_PER_HOUR = 3
        const val PROBES_PER_HOUR = 10
    }
}

/** 설정 변경 창의 줄 하나. [from]·[to]가 null이면 앱 허용·빼기 줄(값 없이 이름만). [indent]는 맡길 정도에 딸린 손잡이. [alert]는 금융·의심 앱(장밋빛 작은 글). */
data class SettingsRow(val name: Text, val from: Text?, val to: Text?, val loosen: Boolean, val note: Text? = null, val alert: Boolean = false, val indent: Boolean = false)

/**
 * 막힌 앱을 허용할지 여쭤보는 창에 그릴 것. [viewOnly] = 맡긴 정도가 "보기만".
 * [here]면 그 앱이 화면에 나온 자리에서 폰이 여쭤보는 창이고(계획이 이어진다), 아니면 Claude가 먼저 여쭤본 창이다. [floating]은 그 앱이 다른 앱 위에 뜬 작은 창이다.
 */
data class AskApps(val apps: List<AppRef>, val viewOnly: Boolean, val here: Boolean = false, val floating: Boolean = false) {
    /** 적힌 앱이 모두 보조 화면이면 "화면"만이라고 적는다(알림은 보내지 않는다). 보통 앱이 하나라도 섞이면 "화면과 알림"이다. */
    val screenOnly: Boolean get() = apps.all { HelperScreens.isHelper(it.pkg) }
    fun title(): Int = when { apps.size > 1 -> R.string.safety_ask_app_title_n; unnamed(apps[0]) -> R.string.safety_ask_app_title_sys; else -> R.string.safety_ask_app_title }
    fun what(): Int = if (apps.size == 1) {
        if (screenOnly) (if (viewOnly) R.string.safety_ask_app_what_scr_view else R.string.safety_ask_app_what_scr)
        else (if (viewOnly) R.string.safety_ask_app_what_view else R.string.safety_ask_app_what_v)
    } else {
        if (screenOnly) (if (viewOnly) R.string.safety_ask_app_what_scr_view_n else R.string.safety_ask_app_what_scr_n)
        else (if (viewOnly) R.string.safety_ask_app_what_view_n else R.string.safety_ask_app_what_v_n)
    }
    /** 제목 아래 한 줄. Claude가 먼저 여쭤본 창에는 없다. */
    fun sub(): Int? = when { !here -> null; floating -> R.string.safety_here_sub_float; apps.size > 1 -> R.string.safety_here_sub_n; else -> R.string.safety_here_sub }
    fun morePlan(): Int = if (here) R.string.safety_here_more_plan else R.string.safety_ask_app_more_plan
    fun moreNo(): Int = if (apps.size > 1) (if (here) R.string.safety_here_more_no_n else R.string.safety_ask_app_more_no_n) else (if (here) R.string.safety_here_more_no else R.string.safety_ask_app_more_no)

    companion object {
        /** 이름을 읽지 못해 꾸러미 이름뿐인 항목인가. */
        fun unnamed(a: AppRef): Boolean = a.label == a.pkg
    }
}

/** 설정 변경 창의 내용(폰이 만든 글). [requester]가 있으면 "비서의 요청 — 연결 기기 ○○", 없으면 사람이 화면에서 바꾸는 것. */
class SettingsSheet(
    /** 비서가 요청했으면 연결 기기 이름(또는 이름 없음 글), 사람이 바꾸는 것이면 null. */
    val requester: Text?,
    val lines: List<Text>,
    val bigWarnings: List<Text>,
    val secondConfirms: List<Text>,
    /** 비서가 적은 이유(참고용 — 바꾸는 범위에 영향 없음). 외부 글이라 맨 아래 작게. */
    val reasonNote: String?,
    /** 화면(시안 04)이 줄마다 그리는 구조. [lines]와 같은 정보 — 없으면(옛 꼴·시험용) 화면이 [lines]를 글로 그린다. */
    val rows: List<SettingsRow> = emptyList(),
    /**
     * 앱 허용이 든 창이면 기간 고르기("이번 작업만 / 오늘만 / 계속")의 처음 선택값(alpha.5 Q-1: 금융·의심 앱이 하나라도 있으면 "이번 작업만", 아니면 "계속"). 앱 허용이 없으면 null(고르기 없음).
     * 기간은 사람만 정한다 - Claude의 요청에는 기간이 없다.
     */
    val allowDefault: AllowScope? = null,
    /** 지문 경고가 있을 때의 안내(13.4). 있으면 "작업 승인은 끝나요" 상자 대신 보여 준다. */
    val footer: Text? = null,
    /** 있으면 "○○ 앱이 막혀 있어요. Claude에게 허용할까요?" 창으로 그린다(6.3). 없으면 지금의 설정 변경 창. 지문·판정은 같다. */
    val ask: AskApps? = null,
    /** 막힌 앱이 나온 그 자리에서 폰이 여쭤보는 창이다. 알림 글에 쓴다. */
    val here: Boolean = false,
) {
    /** Claude가 지문을 줄여 달라고 한 창에만 붙는 한 줄(시안 33, L-13). 사람이 직접 바꿀 때는 없다. */
    val askedHint: Text? get() = if (requester != null && footer != null) TextRef(R.string.safety_fp_warn_not_asked) else null

    /** 평문 변환용 줄들(빈 줄 포함). 한국어 제공자라면 작업 전 한 덩어리 글과 글자까지 같다. */
    fun textLines(): List<Text> = buildList {
        bigWarnings.forEach { add(TextRef(R.string.safety_sheet_big_warning_line, it)) }
        add(if (requester != null) TextRef(R.string.safety_sheet_requester_line, requester) else TextRef(R.string.safety_sheet_settings_change))
        askedHint?.let { add(it) }
        lines.forEach { add(it) }
        footer?.let { add(it) }
        secondConfirms.forEach { add(TextRef(R.string.safety_sheet_confirm_line, it)) }
        if (reasonNote != null) { add(Raw("")); add(Raw("----")); add(TextRef(R.string.safety_sheet_reason_note)); add(Raw(reasonNote)) }
    }

    fun plainText(t: io.github.yesman9692.errandy.safety.text.SafetyTexts): String = buildList { textLines().forEach { add(it.resolve(t)) } }.let { l ->
        // 옛 글은 줄마다 끝에 줄바꿈이 있었다(마지막 줄 포함). 이유 칸이 있으면 그 앞 빈 줄까지.
        if (reasonNote != null) {
            val head = l.dropLast(4).joinToString("") { it + "\n" }
            head + "\n" + l.takeLast(3).joinToString("\n")
        } else l.joinToString("") { it + "\n" }
    }

    /** 승인 창 구조로(시험용 가짜·기본 구현이 일반 승인 창에 글로 보여 줄 때). */
    fun toPrompt(): ApprovalPrompt = ApprovalPrompt.ofLines(textLines())

    companion object {
        /** [unnamed]: 비서의 요청인데 연결 기기 이름을 모른다. */
        fun of(plan: ChangePlan, requester: String?, reason: String?, unnamed: Boolean = false, viewOnly: Boolean = false): SettingsSheet = SettingsSheet(
            ask = askApps(plan, fromClaude = unnamed || requester != null, viewOnly = viewOnly),
            requester = if (unnamed) TextRef(R.string.safety_settings_unnamed_device) else requester?.let { Raw(io.github.yesman9692.errandy.safety.tools.PlanTool.sanitize(it, 60)) },
            lines = plan.lines(), bigWarnings = plan.bigWarnings, secondConfirms = plan.secondConfirms, rows = plan.rows(), footer = plan.riskFooter,
            allowDefault = if (!plan.hasAllowApps) null else if (plan.hasFinancialOrSuspiciousAllow) AllowScope.TASK else AllowScope.ALWAYS,
            reasonNote = reason?.let { io.github.yesman9692.errandy.safety.tools.PlanTool.sanitize(it, 80) }?.takeIf { it.isNotEmpty() },
        )

        /**
         * 새 창은 **Claude의 요청이 앱 1~3개 허용뿐이고** 금융·의심 앱도, 경고·따로 확인도 없을 때만(6.3). 하나라도 어긋나면 null = 지금의 창(큰 경고 포함) 그대로.
         */
        private fun askApps(plan: ChangePlan, fromClaude: Boolean, viewOnly: Boolean): AskApps? {
            if (!fromClaude || plan.changes.isEmpty() || plan.changes.any { it !is SettingChange.AllowApps }) return null
            if (plan.hasFinancialOrSuspiciousAllow || plan.bigWarnings.isNotEmpty() || plan.secondConfirms.isNotEmpty() || plan.riskFooter != null) return null
            val apps = plan.changes.flatMap { (it as SettingChange.AllowApps).apps }
            return if (apps.size in 1..SettingsRules.MAX_APPS) AskApps(apps, viewOnly) else null
        }
    }
}

/**
 * 확정된 변경을 적는 곳(사람의 생체 창을 지난 뒤 또는 조이는 변경). 손잡이는 [KnobSettings.setVerified](단계는 K30·K36이라 따로 적지 않는다),
 * 허용 목록은 [BlockListStore.allowVerified]·[BlockListStore.disallow]. 느슨해진 것은 [LooseningAudit]로 알림·영구 기록에 남는다.
 */
class SettingsApplier(private val knobs: KnobSettings, private val blockList: BlockListStore) {
    /** 적고, 결과의 `applied` 줄(키·전·후 — 앱은 이름 없이 수만)을 돌려준다. */
    fun apply(changes: List<SettingChange>): JSONArray = LooseningAudit.batch { write(changes) }

    private fun write(changes: List<SettingChange>): JSONArray {
        // 손잡이는 바닥을 깨지 않는 고정 순서로 먼저 적는다(검수 L-4 — [SettingsRules.orderedKnobSteps])
        val steps = SettingsRules.orderedKnobSteps(changes)
        steps.forEach { knobs.setVerified(it.knob, it.to) }
        // 13.4: 시작할 때 지문을 켜면 계획을 바꿀 때 지문도 함께 켠다
        if (steps.any { it.knob == Knob.K37 && it.to == "on" }) knobs.setVerified(Knob.K38, "on")
        val out = JSONArray()
        for (c in changes) when (c) {
            is SettingChange.KnobSet -> out.put(JSONObject().put("key", c.knob.id.uppercase()).put("from", c.from).put("to", c.to))
            is SettingChange.Level -> out.put(JSONObject().put("key", RequestableSettings.LEVEL).put("from", SafetyLevels.nameOf(c.from)).put("to", SafetyLevels.nameOf(c.to)))
            is SettingChange.AllowApps -> {
                blockList.allowVerified(c.apps, c.scope)
                LooseningAudit.report(TextRef(R.string.safety_settings_allow_app, c.apps.joinToString(", ") { it.label }))
                out.put(JSONObject().put("key", RequestableSettings.ALLOW_APPS).put("added", c.apps.size).put("until", c.scope.word))
            }
            is SettingChange.DenyApps -> {
                blockList.disallow(c.apps.map { it.pkg })
                out.put(JSONObject().put("key", RequestableSettings.DENY_APPS).put("removed", c.apps.size))
            }
        }
        return out
    }
}
