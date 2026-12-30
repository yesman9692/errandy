package io.github.yesman9692.errandy.safety.tools

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.AppRef
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.LevelStore
import io.github.yesman9692.errandy.safety.policy.LooseningAudit
import io.github.yesman9692.errandy.safety.policy.PlanParse
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.SettingChange
import io.github.yesman9692.errandy.safety.policy.SettingsApplier
import io.github.yesman9692.errandy.safety.policy.SettingsRequestLimiter
import io.github.yesman9692.errandy.safety.policy.SettingsRules
import io.github.yesman9692.errandy.safety.policy.SettingsSheet
import io.github.yesman9692.errandy.safety.text.Joined
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef
import org.json.JSONArray
import org.json.JSONObject

/** `settings_get`(설계서 3.12, 꼴은 기준 예시 `golden/settings_get`): 지금 단계·손잡이 값. 허용 앱은 이름 없이 수만(차단 앱을 드러내지 않는다). */
class SettingsGetTool(private val engine: PolicyEngine, private val levels: LevelStore) : PhoneTool {
    override val name = "phone_settings_get"
    override val tier = Tier.DIRECT

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        when (val d = engine.check(ActionRequest(name, null, Risk.READ, "settings_get"))) { is Decision.Deny -> return ToolResult(false, error = d.reason); else -> {} }
        return ToolResult(true, snapshot(engine, levels))
    }

    companion object {
        /** 계약 키 순서(기준 예시와 같게). */
        private val ORDER = listOf("K1", "K2", "K7", "K8", "K31", "K33", "K34", "K35", "K22", "K21", "K36", "K37", "K38")

        fun snapshot(engine: PolicyEngine, levels: LevelStore): JSONObject {
            val s = JSONObject()
            for (k in ORDER) s.put(k, engine.knobs.get(SettingsRules.KNOB_KEYS.getValue(k)))
            return JSONObject().put("level", io.github.yesman9692.errandy.contracts.SafetyLevels.nameOf(levels.current()))
                .put("customized", JSONArray(levels.customized().toList()))
                .put("settings", s)
                .put("allowed_app_count", engine.blockList.allowed().size)
        }
    }
}

/**
 * `settings_request`(설계서 3.12, V-FR-052): 비서가 설정 변경을 **요청**한다. 조이는 변경은 바로 적용, 느슨한 변경이 하나라도 있으면
 * 사람이 폰의 생체 창("비서의 요청 — 연결 기기 ○○", "전 → 후", 금융 관련은 가장 큰 경고 + 따로 확인)을 지나야 적용된다.
 * 절대 바닥·키 밖 요청은 창 없이 `setting_not_requestable`. 남용 대책은 [SettingsRequestLimiter].
 * 계획서처럼 화면을 읽거나 건드리지 않는 직행 등급이고, 읽기 전용 모드에서도 된다(적용은 사람이 하므로 — 설계서 4.3 "보기").
 */
class SettingsRequestTool(
    private val engine: PolicyEngine,
    private val levels: LevelStore,
    private val applier: SettingsApplier,
    private val limiter: SettingsRequestLimiter,
    /** 개발자 옵션·USB 디버깅 켜짐(모르면 null, alpha.5 15번). 금융·의심 앱 허용 창의 경고 줄과 결과의 `warning`에 쓴다. */
    private val devOptionsOn: () -> Boolean? = { null },
    /** 앱 이름 → 폰이 해석한 앱(허용 안 된 앱도 찾는다 — 허용 추가가 목적이므로). 없으면 null. */
    private val resolveApp: (String) -> AppRef?,
) : PhoneTool, FixedErrorDetail {
    override val name = "phone_settings_request"
    override val tier = Tier.DIRECT

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        when (val d = engine.check(ActionRequest(name, null, Risk.READ, "settings_request"))) { is Decision.Deny -> return ToolResult(false, error = d.reason); else -> {} }
        if (engine.deviceLockedNow()) return ToolResult(false, error = ErrorCodes.LOCKED) // 사람이 없다(DIRECT 등급은 전역 관문이 잠금을 보지 않는다)
        val devOn = try { devOptionsOn() == true } catch (_: Exception) { false }
        val already: List<Int>
        val plan = when (val p = SettingsRules.parseRequest(args, levels.current(), { engine.knobs.get(it) }, resolveApp) { !engine.blockList.isBlocked(it) }) {
            is PlanParse.Err -> {
                // 앱 이름으로 설치 여부를 캐는 시도는 느슨한 요청 3번과 따로 센다(1시간 10번)
                if (p.code == ErrorCodes.APP_NOT_FOUND && limiter.countProbe()) return limited(limiter.probeLimitDetail())
                return ToolResult(false, error = p.code, data = p.detail?.let { JSONObject().put("message", it) })
            }
            is PlanParse.Ok -> { already = p.alreadyAllowed; p.plan.withDevOptions(devOn) }
        }
        val planBefore = engine.hasPlan()
        // 조이기만 있으면 창 없이 바로
        if (!plan.needsBiometric) {
            val applied = applier.apply(plan.changes)
            return ToolResult(true, JSONObject().put("approval", "none").put("applied", applied).put("plan_ended", planBefore && !engine.hasPlan()).putAlready(already))
        }
        // 느슨한 변경이 섞이면 아무것도 먼저 적용하지 않는다(검수 C-1 — 일부만 적용된 상태·응답을 없앤다). 생체 통과 뒤 조이기·느슨하게를 한꺼번에.
        limiter.tryBeginLoosen()?.let { return if (it == ErrorCodes.SETTINGS_LIMIT) limited(limiter.loosenLimitDetail()) else ToolResult(false, error = it) }
        val reason = (args.opt("reason") as? String)?.trim()
        val sheet = SettingsSheet.of(plan, engine.commandClientName, reason, unnamed = engine.commandClientName == null, viewOnly = engine.knobs.readOnly)
        var res: ApprovalResult? = null
        try { res = engine.requestSettingsApproval(sheet) } finally {
            limiter.end(approved = res == ApprovalResult.APPROVED, cancelled = res == null || engine.lastOutcome == io.github.yesman9692.errandy.safety.policy.ApprovalOutcome.CANCELLED)
        }
        val who = engine.commandClientName ?: "?"
        return when (res!!) {
            ApprovalResult.APPROVED -> {
                // 16번: 허용 기간은 사람이 창에서 고른 값. 값이 비면(창이 다시 만들어진 경우 등) 가장 좁은 "이번 작업만"으로 떨어진다(리뷰 M-1: 닫힌 쪽). Claude는 기간을 정하지 못한다
                val finalPlan = plan.withAllowScope(engine.lastAllowScope ?: io.github.yesman9692.errandy.safety.policy.AllowScope.TASK)
                val applied = LooseningAudit.batch { // 알림 하나로(손잡이별 기록은 그대로)
                    applier.apply(finalPlan.changes).also {
                        LooseningAudit.report(TextRef(R.string.safety_audit_req_applied, who, Joined(plan.loosen.map { c -> describe(c) })), lead = true)
                    }
                }
                ToolResult(true, JSONObject().put("approval", "biometric").put("applied", applied)
                    .put("plan_ended", planBefore && !engine.hasPlan()).put("loosen_requests_left_1h", limiter.loosenLeft()).putAlready(already).also {
                        // 15번: 금융·의심 앱을 허용했는데 개발자 옵션·USB 디버깅이 켜져 있으면 알린다(끄는 것은 사람이 한다)
                        if (plan.hasFinancialOrSuspiciousAllow && devOn) it.put("warning", io.github.yesman9692.errandy.safety.policy.DevOptionsRules.WARNING)
                    })
            }
            ApprovalResult.TIMEOUT -> { LooseningAudit.report(TextRef(R.string.safety_audit_req_timeout, who), lead = true, applied = false); ToolResult(false, error = ErrorCodes.APPROVAL_TIMEOUT) }
            ApprovalResult.DENIED -> {
                // 검수 L-5: 요청이 취소돼 창이 닫힌 것은 거절이 아니다(기록·알림에 '취소')
                val cancelled = engine.lastOutcome == io.github.yesman9692.errandy.safety.policy.ApprovalOutcome.CANCELLED
                LooseningAudit.report(TextRef(if (cancelled) R.string.safety_audit_req_cancelled else R.string.safety_audit_req_denied, who), lead = true, applied = false)
                ToolResult(false, error = ErrorCodes.APPROVAL_DENIED)
            }
        }
    }

    private fun limited(detail: String) = ToolResult(false, JSONObject().put("message", detail), ErrorCodes.SETTINGS_LIMIT)

    /** 이미 허용돼 있던 앱의 자리(적힌 순서, 1부터). 없으면 싣지 않는다. */
    private fun JSONObject.putAlready(at: List<Int>): JSONObject = if (at.isEmpty()) this else put("already_allowed", JSONArray(at))

    private fun describe(c: SettingChange): Text = when (c) {
        is SettingChange.KnobSet -> Raw("${c.knob.id.uppercase()} ${c.from}→${c.to}")
        is SettingChange.Level -> Raw("${RequestableSettings.LEVEL} ${c.from}→${c.to}")
        is SettingChange.AllowApps -> TextRef(R.string.safety_audit_allow_apps_n, c.apps.size)
        is SettingChange.DenyApps -> TextRef(R.string.safety_audit_deny_apps_n, c.apps.size)
    }
}
