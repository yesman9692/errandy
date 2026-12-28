package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.text.Prefixed
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection
import org.json.JSONObject

/** phone_intent 전용 오류 코드(spec 5.15). 문자열 비교가 아니라 이 상수로만 쓴다. */
object IntentErrors {
    const val NOT_ALLOWED = "intent_not_allowed"
    const val EXTRAS_REJECTED = "extras_rejected"
    const val DATA_NOT_ALLOWED = "data_not_allowed"
    const val APP_NOT_FOUND = "app_not_found"
    const val AMBIGUOUS_TARGET = "ambiguous_target"
}

/** 호출 인자(경계에서 한 번 검증한 값). name·extras·data 외에는 받지 않는다 - action·대상 앱·플래그·컴포넌트를 넣을 자리가 없다. */
class IntentCall(val name: String, val extras: Map<String, Any>, val data: String?, val to: String? = null)

object IntentArgs {
    private val TOP_KEYS = setOf("name", "extras", "data", "to")

    fun parse(a: JSONObject): IntentCall {
        for (k in a.keys()) if (k !in TOP_KEYS) invalidArgs("unknown argument '$k' (only name, extras, data, to)")
        val name = a.opt("name") as? String ?: invalidArgs("name is required")
        val extras = LinkedHashMap<String, Any>()
        val raw = a.opt("extras")
        if (raw != null && raw != JSONObject.NULL) {
            val o = raw as? JSONObject ?: throw DirectToolException(IntentErrors.EXTRAS_REJECTED, "extras must be an object")
            for (k in o.keys()) {
                val v = o.get(k)
                if (v == JSONObject.NULL) throw DirectToolException(IntentErrors.EXTRAS_REJECTED, "null value for '${DirectArgs.display(k, 30)}'")
                extras[k] = v
            }
        }
        val d = a.opt("data")
        val data = when (d) {
            null, JSONObject.NULL -> null
            is String -> d
            else -> throw DirectToolException(IntentErrors.DATA_NOT_ALLOWED, "data must be a string")
        }
        val to = when (val t = a.opt("to")) {
            null, JSONObject.NULL -> null
            is String -> t.trim().takeIf { it.isNotEmpty() }
            else -> invalidArgs("to must be a string")
        }
        return IntentCall(name, extras, data, to)
    }

    /** 항목의 주소 규칙: 항목에 스킴이 적혀 있을 때만, 그 스킴만. `intent:` 등은 항목에 적혀 있어도 거부. 통과한 값(정규화 전 원문)을 돌려준다. */
    fun checkData(entry: IntentEntry, data: String?): String? {
        if (data == null) return null
        if (entry.schemes.isEmpty()) throw DirectToolException(IntentErrors.DATA_NOT_ALLOWED)
        if (data.length > IntentDefinitions.MAX_DATA || data.any { it.isWhitespace() || it == '\\' } || IntentDefinitions.hasControlOrFormat(data)) {
            throw DirectToolException(IntentErrors.DATA_NOT_ALLOWED)
        }
        val m = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):.+").find(data) ?: throw DirectToolException(IntentErrors.DATA_NOT_ALLOWED)
        val scheme = m.groupValues[1].lowercase()
        if (scheme in IntentDefinitions.FORBIDDEN_SCHEMES || scheme !in entry.schemes) throw DirectToolException(IntentErrors.DATA_NOT_ALLOWED)
        return data
    }

    /** extras가 항목의 스키마를 정확히 따르는가. 하나라도 어긋나면 전체 거부(extras_rejected). 값은 고치지 않는다. */
    fun checkExtras(entry: IntentEntry, extras: Map<String, Any>) {
        fun bad(why: String): Nothing = throw DirectToolException(IntentErrors.EXTRAS_REJECTED, why)
        for (k in extras.keys) if (k !in entry.extras) bad("key '${DirectArgs.display(k, 30)}' is not in the schema")
        for ((k, spec) in entry.extras) {
            val v = extras[k]
            if (v == null || v == JSONObject.NULL) { if (spec.required) bad("'$k' is required"); continue }
            when (spec) {
                is ExtraSpec.Str -> {
                    val s = v as? String ?: bad("'$k' must be a string")
                    if (s.length > spec.max) bad("'$k' is longer than ${spec.max}")
                    if (IntentDefinitions.hasControlOrFormat(s)) bad("'$k' has control characters")
                    val scheme = IntentDefinitions.uriScheme(s)
                    if (scheme != null) {
                        // 주소 모양의 글자: 그 키에 "주소 허용"이 있고 항목에 적힌 스킴일 때만(intent: 등은 항상 거부)
                        if (!spec.allowUri || scheme !in entry.schemes || scheme in IntentDefinitions.FORBIDDEN_SCHEMES) bad("'$k' looks like an address")
                    }
                }
                is ExtraSpec.Num -> {
                    val n: Long = when (v) { is Int -> v.toLong(); is Long -> v; else -> bad("'$k' must be an integer") }
                    if (n < spec.min || n > spec.max) bad("'$k' must be in ${spec.min}..${spec.max}")
                }
                is ExtraSpec.Flag -> if (v !is Boolean) bad("'$k' must be true or false")
            }
        }
    }
}

/** 인텐트가 실제로 가는 한 곳(컴포넌트). */
data class IntentTarget(val packageName: String, val className: String, val label: String)

/** 안드로이드 쪽 일(대상 해석·실행·잠금 여부). 시험에서는 가짜. */
interface IntentBackend {
    /** 이 요청을 받을 수 있는 컴포넌트를 전부(선택 창이 뜰 후보 전부). 못 알아내면 예외. */
    fun resolve(entry: IntentEntry, extras: Map<String, Any>, data: String?): List<IntentTarget>
    /** 해석된 그 컴포넌트로 고정해서 실행한다(대상이 바뀌지 않게). */
    fun launch(entry: IntentEntry, extras: Map<String, Any>, data: String?, target: IntentTarget)
    fun isLocked(): Boolean
    /** 22.1: 잠겼다는 거절 앞에서 한 번 깨워 본다. 참이면 잠금을 다시 읽는다(승인·관문은 이 뒤에 그대로 지난다). */
    suspend fun wake(): Boolean = false
}

internal object IntentPrompt {
    private fun oneLine(s: String, max: Int): String = DirectArgs.display(s, max)
        .replace(Regex("\r\n|\r|\n| | |\u0085"), "⏎").replace('「', '\'').replace('」', '\'')

    /**
     * 승인 창 문구. 폰이 해석한 대상 앱 이름·action 이름·폰에 저장된 항목 설명으로만 만들고, 보낼 값(extras·주소)은 따옴표 상자에 그대로 보인다.
     * PC가 보낸 설명 글을 받는 자리는 없다.
     */
    fun approval(appLabel: String, entry: IntentEntry, extras: Map<String, Any>, data: String?): ApprovalPrompt {
        val unknown = TextRef(R.string.safety_unknown_paren)
        val lines = ArrayList<Text>()
        lines += TextRef(R.string.safety_intent_title, entry.risk.name)
        lines += TextRef(R.string.safety_prompt_app_line, oneLine(appLabel, 40).ifEmpty { null } ?: unknown)
        lines += TextRef(R.string.safety_intent_request_line, oneLine(entry.action, 100))
        lines += TextRef(R.string.safety_intent_desc_line, oneLine(entry.description, 100))
        lines += TextRef(R.string.safety_intent_values_head)
        if (extras.isEmpty() && data == null) lines += Prefixed("  ", TextRef(R.string.safety_intent_none))
        for ((k, v) in extras) lines += Raw("  " + oneLine(k, 40) + " = 「" + oneLine(v.toString(), IntentDefinitions.MAX_STRING_LIMIT) + "」")
        if (data != null) lines += Prefixed("  ", TextRef(R.string.safety_intent_addr_line, "「" + oneLine(data, IntentDefinitions.MAX_DATA) + "」"))
        return ApprovalPrompt.ofLines(lines)
    }
}

/**
 * phone_intent의 실제 흐름: 인자 검증(경계에서 한 번) → 허용 목록 조회 → 주소·extras 검증 → 잠금 → 대상 해석(차단·보호·허용 밖·없음 = app_not_found,
 * 여럿 = ambiguous_target) → 정책 관문(+승인) → 해석된 컴포넌트로 고정 실행 → 기록. 안드로이드 조회·실행은 [backend]로 받아 시험이 같은 경로를 탄다.
 */
internal suspend fun intentFlow(
    args: JSONObject, policy: PolicyGate, allow: IntentAllowList, backend: IntentBackend,
    record: (DirectLogEntry) -> Unit, texts: SafetyTexts,
): ToolResult {
    val call = try { IntentArgs.parse(args) } catch (e: DirectToolException) { return DirectFlow.fail(e.toErrorString()) }
    val entry = allow.find(call.name) ?: return DirectFlow.fail(IntentErrors.NOT_ALLOWED)
    val data = try {
        val d = IntentArgs.checkData(entry, call.data)
        IntentArgs.checkExtras(entry, call.extras)
        d
    } catch (e: DirectToolException) { return DirectFlow.fail(e.toErrorString()) }

    if (backend.isLocked() && !(backend.wake() && !backend.isLocked())) return DirectFlow.fail(ErrorCodes.LOCKED) // 화면을 여는 요청이라 잠겨 있으면 거부(spec이 직행 도구의 잠금을 정한 바 없어 닫힌 쪽)

    val targets = try { backend.resolve(entry, call.extras, data) } catch (e: Exception) { return DirectFlow.fail("tool_failed: resolve") }
    // 하나라도 차단·보호 앱이면 어느 앱이 있는지 드러내지 않고 똑같이 app_not_found. 대상이 없는 것과 구별되지 않는다.
    if (targets.isEmpty() || targets.any { forbidden(policy, it.packageName) }) return DirectFlow.fail(IntentErrors.APP_NOT_FOUND)
    // "후보가 여럿인가"는 항목이 허용한 대상 앱 후보만으로 센다(L-29). 허용 밖 후보(예: 다른 설치 앱)가 끼어 있다고 모호하다고 거절하지 않는다.
    // 차단·보호 검사는 위에서 후보 전체로 이미 했고, 실행은 아래에서 해석된 그 컴포넌트로 고정한다.
    val allowed = targets.filter { PackageNames.normalize(it.packageName) in entry.targets }
    if (allowed.isEmpty()) return DirectFlow.fail(IntentErrors.APP_NOT_FOUND)
    if (allowed.size > 1) return DirectFlow.fail(IntentErrors.AMBIGUOUS_TARGET) // 선택 창을 띄우지 않는다
    val target = allowed.single()

    val outKind = IntentOutKind.of(entry, data)
    val summary = texts.get(R.string.safety_sum_intent, entry.name, DirectArgs.display(target.label, 30))
    val result = DirectFlow.guarded(
        policy,
        ActionRequest("phone_intent", target.packageName, entry.risk.toRisk, summary, kind = outKind, recipient = if (outKind == io.github.yesman9692.errandy.safety.tools.OutKind.CALL) call.to?.let { DirectArgs.display(it, 60) } else null),
        // 관문이 Allow를 주는 HIGH는 계획의 call 줄과 맞은 전화뿐이다(받는 사람을 적은 때만). 나머지 HIGH는 관문이 늘 묻는다
        forceApproval = entry.risk == IntentRisk.HIGH && !(outKind == io.github.yesman9692.errandy.safety.tools.OutKind.CALL && call.to != null),
        approvalPrompt = IntentPrompt.approval(target.label, entry, call.extras, data),
    ) {
        // 승인을 기다리는 사이 차단 목록이 바뀌었을 수 있다 - 실행 직전에 한 번 더 본다.
        if (forbidden(policy, target.packageName)) throw DirectToolException(IntentErrors.APP_NOT_FOUND)
        backend.launch(entry, call.extras, data, target)
        ToolResult(true, JSONObject().put("requested", true).put("name", entry.name).put("app", target.label)
            .put("note", "The request was sent. The phone cannot confirm that the screen opened or that the app handled it."))
    }
    record(DirectLogEntry(System.currentTimeMillis(), "phone_intent", summary, result.ok, notify = entry.risk != IntentRisk.READ))
    return result
}

private fun forbidden(policy: PolicyGate, pkg: String): Boolean =
    policy.isBlockedPackage(pkg) || ProtectedScreens.isProtectedPackage(pkg) || SystemProtection.isProtectedPackage(pkg)

/** phone_intent_list: 켜진 항목의 이름·설명·extras 스키마·등급·주소 스킴(읽기 전용). 인자는 받지 않는다. 정책 관문(속도 제한·정지)은 똑같이 거친다. */
internal suspend fun intentListFlow(args: JSONObject, policy: PolicyGate, allow: IntentAllowList): ToolResult {
    if (args.length() > 0) return DirectFlow.fail("invalid_args: no arguments accepted")
    return DirectFlow.guarded(policy, ActionRequest("phone_intent_list", null, Risk.READ, "intent list")) {
        val arr = org.json.JSONArray()
        allow.entries().filter { it.enabled }.forEach { arr.put(it.publicJson()) }
        ToolResult(true, JSONObject().put("entries", arr))
    }
}

/**
 * P1(절대 바닥 ②·K35): 인텐트 항목이 무엇을 밖으로 내보내는지 종류로 정한다. 옛 앱은 종류 없이 넘겨 K2 기본값에서 통화 인텐트가 탭 승인으로 나갈 수 있었다.
 * 전화 걸기(ACTION_CALL·tel:·voicemail:) = 통화(생체, K35면 거부), 보내기(SEND·SENDTO·sms·mailto 등) = 보내기. 다이얼 화면만 여는 DIAL은 종류 없음(그 화면의 누르기가 통화로 걸린다).
 */
object IntentOutKind {
    private val CALL_ACTIONS = setOf("android.intent.action.call", "android.intent.action.call_privileged", "android.intent.action.call_emergency")
    private val SEND_ACTIONS = setOf("android.intent.action.send", "android.intent.action.sendto", "android.intent.action.send_multiple")
    private val CALL_SCHEMES = setOf("tel", "voicemail")
    private val SEND_SCHEMES = setOf("sms", "smsto", "mms", "mmsto", "mailto")

    fun of(entry: IntentEntry, data: String?): io.github.yesman9692.errandy.safety.tools.OutKind? {
        val a = entry.action.lowercase()
        val scheme = data?.substringBefore(':', "")?.lowercase()?.takeIf { it.isNotEmpty() }
        return when {
            a in CALL_ACTIONS || (scheme in CALL_SCHEMES && a != "android.intent.action.dial") -> io.github.yesman9692.errandy.safety.tools.OutKind.CALL
            a in SEND_ACTIONS || scheme in SEND_SCHEMES -> io.github.yesman9692.errandy.safety.tools.OutKind.SEND
            else -> null
        }
    }
}
