package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef

import io.github.yesman9692.errandy.safety.policy.DefaultBlockList
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.Normalizer

/** phone_intent 허용 목록 항목의 모양(spec 5.15). 안드로이드 클래스를 쓰지 않아 JVM 시험이 된다. */
enum class IntentKind(val id: String) {
    ACTIVITY("activity"), SERVICE("service"), BROADCAST("broadcast");
    companion object { fun of(id: String?): IntentKind? = values().firstOrNull { it.id == id } }
}

/** 항목의 위험 등급. READ(상태를 안 바꿈) < LOW_WRITE < HIGH. 숫자가 클수록 엄격하다. */
enum class IntentRisk(val rank: Int, val toRisk: Risk) {
    READ(0, Risk.READ), LOW_WRITE(1, Risk.LOW_WRITE), HIGH(2, Risk.HIGH);
    companion object { fun of(id: String?): IntentRisk? = values().firstOrNull { it.name == id } }
}

/** extras 키 하나의 스키마. 스키마에 없는 키는 호출 때 전체 거부된다. */
sealed class ExtraSpec {
    abstract val required: Boolean
    data class Str(val max: Int, override val required: Boolean, val allowUri: Boolean) : ExtraSpec()
    data class Num(val min: Int, val max: Int, override val required: Boolean) : ExtraSpec()
    data class Flag(override val required: Boolean) : ExtraSpec()
}

/**
 * 허용 목록 항목. 정의(action·대상 앱·등급·스키마·스킴)는 폰에 저장된 글이고 PC는 바꿀 수 없다.
 * [targets]는 정규화된 패키지명이며 1개 이상이다(없으면 만들 수 없다).
 */
data class IntentEntry(
    val name: String,
    val description: String,
    val action: String,
    val kind: IntentKind,
    val targets: Set<String>,
    val risk: IntentRisk,
    val extras: Map<String, ExtraSpec>,
    val schemes: Set<String>,
    val enabled: Boolean = true,
) {
    /** 저장·표시용 정의 글(켜짐 상태 제외). 붙여넣는 글과 같은 형식이라 [IntentDefinitions.parse]로 다시 읽힌다. */
    fun definitionJson(): JSONObject {
        val o = JSONObject().put("name", name).put("description", description).put("action", action)
            .put("kind", kind.id).put("targets", JSONArray(targets.sorted())).put("risk", risk.name)
        if (extras.isNotEmpty()) {
            val e = JSONObject()
            for ((k, s) in extras) {
                e.put(k, when (s) {
                    is ExtraSpec.Str -> JSONObject().put("type", "string").put("max", s.max).put("required", s.required).put("allow_uri", s.allowUri)
                    is ExtraSpec.Num -> JSONObject().put("type", "int").put("min", s.min).put("max", s.max).put("required", s.required)
                    is ExtraSpec.Flag -> JSONObject().put("type", "bool").put("required", s.required)
                })
            }
            o.put("extras", e)
        }
        if (schemes.isNotEmpty()) o.put("schemes", JSONArray(schemes.sorted()))
        return o
    }

    /** PC에 돌려주는 읽기 전용 요약(phone_intent_list). action·대상 앱 패키지는 싣지 않는다. */
    fun publicJson(): JSONObject {
        val o = JSONObject().put("name", name).put("description", description).put("risk", risk.name).put("kind", kind.id)
        val e = JSONObject()
        for ((k, s) in extras) {
            e.put(k, when (s) {
                is ExtraSpec.Str -> JSONObject().put("type", "string").put("max_length", s.max).put("required", s.required).put("allow_uri", s.allowUri)
                is ExtraSpec.Num -> JSONObject().put("type", "int").put("min", s.min).put("max", s.max).put("required", s.required)
                is ExtraSpec.Flag -> JSONObject().put("type", "bool").put("required", s.required)
            })
        }
        o.put("extras", e)
        o.put("data_schemes", JSONArray(schemes.sorted()))
        return o
    }

    /** 폰 화면 미리보기: 어떤 앱에 무슨 요청을, 어떤 값과 함께, 어느 등급으로. [labelOf]는 패키지 → 앱 이름. */
    fun describe(t: SafetyTexts, labelOf: (String) -> String): String = buildString {
        append(t.get(R.string.safety_il_d_name, name)).append('\n')
        append(t.get(R.string.safety_intent_desc_line, description)).append('\n')
        append(t.get(R.string.safety_il_d_targets, targets.sorted().joinToString(", ") { "${labelOf(it)}($it)" })).append('\n')
        append(t.get(R.string.safety_il_d_request, action, t.get(when (kind) {
            IntentKind.ACTIVITY -> R.string.safety_il_d_kind_activity; IntentKind.SERVICE -> R.string.safety_il_d_kind_service; IntentKind.BROADCAST -> R.string.safety_il_d_kind_broadcast
        }))).append('\n')
        append(t.get(R.string.safety_il_d_risk, t.get(when (risk) {
            IntentRisk.READ -> R.string.safety_il_d_risk_read
            IntentRisk.LOW_WRITE -> R.string.safety_il_d_risk_low_write
            IntentRisk.HIGH -> R.string.safety_il_d_risk_high
        }))).append('\n')
        if (extras.isEmpty()) append(t.get(R.string.safety_il_d_extras_none)).append('\n') else {
            append(t.get(R.string.safety_il_d_extras_head)).append('\n')
            for ((k, s) in extras) append("  - ").append(k).append(": ").append(when (s) {
                is ExtraSpec.Str -> t.get(if (s.allowUri) R.string.safety_il_d_str_uri else R.string.safety_il_d_str_no_uri, s.max)
                is ExtraSpec.Num -> t.get(R.string.safety_il_d_int, s.min, s.max)
                is ExtraSpec.Flag -> t.get(R.string.safety_il_d_bool)
            }).append(if (s.required) " " + t.get(R.string.safety_il_d_required) else "").append('\n')
        }
        append(t.get(R.string.safety_il_d_data, if (schemes.isEmpty()) t.get(R.string.safety_il_d_data_none) else t.get(R.string.safety_il_d_data_only, schemes.sorted().joinToString(", ") { "$it:" }))).append('\n')
    }
}

sealed class DefinitionResult {
    data class Ok(val entry: IntentEntry) : DefinitionResult()
    data class Rejected(val reason: Text) : DefinitionResult()
}

/**
 * 항목 정의 글(JSON) 읽기·검증. 폰 앱에서 사람이 붙여넣는 글과, 폰에 저장된 글이 같은 검증을 거친다.
 * 이 검증은 "넣을 수 없는 것"을 저장 단계에서 거절한다: 접근성·기기 관리·출처 모르는 앱 설치·개발자 옵션·알림 접근·다른 앱 위에 표시,
 * 앱 설치·삭제, 자기 앱·금융·결제 앱·보호 앱 대상, `intent:` 스킴, 대상 앱이 비어 있는 정의.
 */
object IntentDefinitions {
    const val MAX_TEXT = 4_000
    const val MAX_DESCRIPTION = 100
    const val MAX_EXTRAS = 8
    const val MAX_TARGETS = 5
    const val MAX_SCHEMES = 5
    const val MAX_STRING_LIMIT = 500
    const val MAX_DATA = 500

    private val NAME = Regex("[a-z][a-z0-9_]{0,39}")
    private val ACTION = Regex("[A-Za-z][A-Za-z0-9_.]{2,199}")
    private val EXTRA_KEY = Regex("[A-Za-z0-9_.]{1,100}")
    private val PACKAGE = Regex("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+")
    private val SCHEME = Regex("[a-z][a-z0-9+.\\-]{0,19}")

    /** 어떤 항목에도 허용되지 않는 스킴. `intent:`는 다른 인텐트를 통째로 실어 나르는 주소라 조건 전체를 우회한다. */
    val FORBIDDEN_SCHEMES = setOf("intent", "android-app", "javascript", "file", "content", "data", "vbscript")

    /** 이런 스킴이 있는 항목은 HIGH여야 한다(전화·문자·메일·웹·스토어). */
    val HIGH_SCHEMES = setOf("tel", "sms", "smsto", "mms", "mmsto", "mailto", "voicemail", "market", "http", "https")
    val HIGH_ACTIONS = setOf(
        "android.intent.action.call", "android.intent.action.call_privileged", "android.intent.action.send", "android.intent.action.sendto",
        "android.intent.action.send_multiple", "android.intent.action.dial",
    )

    /** 보호 화면·설치·삭제·기기 관리를 여는 요청의 낱말(소문자, 포함 검사). */
    private val FORBIDDEN_ACTION_WORDS = listOf(
        "accessib", "admin", "unknown_app", "install", "uninstall", "delete", "development", "notification_listener",
        "notification_policy_access", "overlay", "usage_access", "enabled_notification", "debug", "adb",
    )

    private val TOP_KEYS = setOf("name", "description", "action", "kind", "targets", "risk", "extras", "schemes")
    private val EXTRA_KEYS = setOf("type", "max", "min", "required", "allow_uri")

    private fun rej(id: Int, vararg args: Any) = DefinitionResult.Rejected(TextRef(id, args.toList()))

    /** 앱 자신·시스템 보호 앱·금융·결제 앱은 어떤 항목의 대상도 될 수 없다. */
    fun isForbiddenTarget(pkg: String): Boolean =
        ProtectedScreens.isProtectedPackage(pkg) || SystemProtection.isProtectedPackage(pkg) || DefaultBlockList.matches(pkg)

    fun hasControlOrFormat(s: String): Boolean = s.any {
        val t = Character.getType(it)
        t == Character.CONTROL.toInt() || t == Character.FORMAT.toInt() || t == Character.LINE_SEPARATOR.toInt() ||
            t == Character.PARAGRAPH_SEPARATOR.toInt() || t == Character.PRIVATE_USE.toInt()
    }

    fun parse(text: String): DefinitionResult {
        if (text.length > MAX_TEXT) return rej(R.string.safety_rej_0)
        val o = try { JSONObject(text.trim()) } catch (e: JSONException) { return rej(R.string.safety_rej_1) }
        for (k in o.keys()) if (k !in TOP_KEYS) return rej(R.string.safety_rej_2, k)

        val name = (o.opt("name") as? String)?.takeIf { NAME.matches(it) } ?: return rej(R.string.safety_rej_3)
        val desc = (o.opt("description") as? String)?.trim() ?: return rej(R.string.safety_rej_4)
        if (desc.isEmpty() || desc.length > MAX_DESCRIPTION || hasControlOrFormat(desc) || desc.contains('\n')) return rej(R.string.safety_rej_5, MAX_DESCRIPTION)
        val action = (o.opt("action") as? String)?.takeIf { ACTION.matches(it) } ?: return rej(R.string.safety_rej_6)
        val actionLow = action.lowercase()
        FORBIDDEN_ACTION_WORDS.firstOrNull { actionLow.contains(it) }?.let { return rej(R.string.safety_rej_7, it) }
        val kind = if (o.has("kind")) IntentKind.of(o.opt("kind") as? String) ?: return rej(R.string.safety_rej_8) else IntentKind.ACTIVITY
        val risk = IntentRisk.of(o.opt("risk") as? String) ?: return rej(R.string.safety_rej_9)

        val tArr = o.opt("targets") as? JSONArray ?: return rej(R.string.safety_rej_10)
        if (tArr.length() == 0 || tArr.length() > MAX_TARGETS) return rej(R.string.safety_rej_11, MAX_TARGETS)
        val targets = LinkedHashSet<String>()
        for (i in 0 until tArr.length()) {
            val raw = tArr.opt(i) as? String ?: return rej(R.string.safety_rej_12)
            val p = PackageNames.normalize(raw)?.takeIf { PACKAGE.matches(it) && it == raw.trim() } ?: return rej(R.string.safety_rej_13)
            if (isForbiddenTarget(p)) return rej(R.string.safety_rej_14)
            targets.add(p)
        }

        val schemes = LinkedHashSet<String>()
        if (o.has("schemes")) {
            val sArr = o.opt("schemes") as? JSONArray ?: return rej(R.string.safety_rej_15)
            if (sArr.length() > MAX_SCHEMES) return rej(R.string.safety_rej_16, MAX_SCHEMES)
            for (i in 0 until sArr.length()) {
                val s = sArr.opt(i) as? String ?: return rej(R.string.safety_rej_17)
                if (!SCHEME.matches(s)) return rej(R.string.safety_rej_18)
                if (s in FORBIDDEN_SCHEMES) return rej(R.string.safety_rej_19, s)
                schemes.add(s)
            }
        }

        val extras = LinkedHashMap<String, ExtraSpec>()
        if (o.has("extras")) {
            val e = o.opt("extras") as? JSONObject ?: return rej(R.string.safety_rej_20)
            if (e.length() > MAX_EXTRAS) return rej(R.string.safety_rej_21, MAX_EXTRAS)
            for (k in e.keys()) {
                if (!EXTRA_KEY.matches(k)) return rej(R.string.safety_rej_22)
                val spec = e.opt(k) as? JSONObject ?: return rej(R.string.safety_rej_23, k)
                for (sk in spec.keys()) if (sk !in EXTRA_KEYS) return rej(R.string.safety_rej_24, k, sk)
                val required = if (spec.has("required")) spec.opt("required") as? Boolean ?: return rej(R.string.safety_rej_25) else false
                val allowUri = if (spec.has("allow_uri")) spec.opt("allow_uri") as? Boolean ?: return rej(R.string.safety_rej_26) else false
                when (spec.opt("type")) {
                    "string" -> {
                        if (spec.has("min")) return rej(R.string.safety_rej_27)
                        val max = (spec.opt("max") as? Int) ?: return rej(R.string.safety_rej_28)
                        if (max < 1 || max > MAX_STRING_LIMIT) return rej(R.string.safety_rej_29, MAX_STRING_LIMIT)
                        if (allowUri && schemes.isEmpty()) return rej(R.string.safety_rej_30)
                        extras[k] = ExtraSpec.Str(max, required, allowUri)
                    }
                    "int" -> {
                        if (allowUri) return rej(R.string.safety_rej_31)
                        val min = (spec.opt("min") as? Int) ?: return rej(R.string.safety_rej_32)
                        val max = (spec.opt("max") as? Int) ?: return rej(R.string.safety_rej_33)
                        if (min > max) return rej(R.string.safety_rej_34)
                        extras[k] = ExtraSpec.Num(min, max, required)
                    }
                    "bool" -> {
                        if (allowUri || spec.has("min") || spec.has("max")) return rej(R.string.safety_rej_35)
                        extras[k] = ExtraSpec.Flag(required)
                    }
                    else -> return rej(R.string.safety_rej_36, k)
                }
            }
        }

        // 등급 하한: 화면 열기가 아닌 요청은 READ일 수 없고, 전화·문자·메일·웹·스토어를 부르는 항목은 HIGH여야 한다.
        if (kind != IntentKind.ACTIVITY && risk == IntentRisk.READ) return rej(R.string.safety_rej_37)
        if ((actionLow in HIGH_ACTIONS || schemes.any { it in HIGH_SCHEMES }) && risk != IntentRisk.HIGH) return rej(R.string.safety_rej_38)

        return DefinitionResult.Ok(IntentEntry(name, desc, action, kind, targets, risk, extras, schemes))
    }

    /** 새 정의가 옛 정의보다 같거나 더 조이는가(삭제·조이기는 생체인증 없이, 그 밖은 생체인증). */
    fun isNotLooser(old: IntentEntry, new: IntentEntry): Boolean {
        if (old.action != new.action || old.kind != new.kind) return false
        if (old.description != new.description) return false // 0.2.21 M-2: 설명은 승인 창에 그대로 보이는 글이라 바꾸는 것도 완화(생체인증)
        if (!old.targets.containsAll(new.targets) || !old.schemes.containsAll(new.schemes)) return false
        if (new.risk.rank < old.risk.rank) return false
        if (!old.extras.keys.containsAll(new.extras.keys)) return false
        for ((k, n) in new.extras) {
            val o = old.extras.getValue(k)
            if (!n.required && o.required) return false
            val ok = when {
                n is ExtraSpec.Str && o is ExtraSpec.Str -> n.max <= o.max && (!n.allowUri || o.allowUri)
                n is ExtraSpec.Num && o is ExtraSpec.Num -> n.min >= o.min && n.max <= o.max
                n is ExtraSpec.Flag && o is ExtraSpec.Flag -> true
                else -> false
            }
            if (!ok) return false
        }
        return true
    }

    /** 글자가 "낱말:" 꼴의 주소 모양인가(전각 콜론 등은 정규화해서 본다). */
    fun uriScheme(s: String): String? {
        val t = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()
        val m = Regex("^([\\p{L}][\\p{L}\\p{N}+.\\-]*):").find(t) ?: return null
        return m.groupValues[1].lowercase()
    }
}
