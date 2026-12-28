package io.github.yesman9692.errandy.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 도구 인자 스키마의 작은 부분집합. 같은 정의가 `tools/list`에 나가는 JSON 스키마이자 호출 때의 검사 규칙이다(설계서 4.2 "스키마 밖 인자 거부").
 * 맨 위 인자는 엄격히(모르는 키·틀린 형·열거 밖·범위 밖 = bad_args), 중첩 객체(계획서 범위·인텐트 extras·설정 변경 목록의 값)는 형만 보고
 * 안쪽은 안전 코어가 판정한다(기준 예시 `plan_rejected`·`extras_rejected`·`setting_not_requestable`).
 */
internal sealed class Prop {
    abstract val desc: String?
    abstract fun json(): JsonObject
    /** 맞으면 null, 아니면 짧은 영어 이유. */
    abstract fun check(v: JsonElement): String?

    class Str(override val desc: String? = null, val enum: List<String>? = null, val maxLength: Int? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", "string")
            if (enum != null) put("enum", JsonArray(enum.map(::JsonPrimitive)))
            if (maxLength != null) put("maxLength", maxLength)
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? {
            val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "must be a string"
            if (enum != null && s !in enum) return "must be one of ${enum.joinToString("|")}"
            if (maxLength != null && s.length > maxLength) return "longer than $maxLength"
            return null
        }
    }

    class Integer(override val desc: String? = null, val min: Long? = null, val max: Long? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", "integer")
            if (min != null) put("minimum", min)
            if (max != null) put("maximum", max)
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? {
            val p = (v as? JsonPrimitive)?.takeIf { !it.isString } ?: return "must be an integer"
            val n = p.longOrNull ?: p.doubleOrNull?.takeIf { it % 1.0 == 0.0 && Math.abs(it) < 9e15 }?.toLong() ?: return "must be an integer"
            if (min != null && n < min) return "must be >= $min"
            if (max != null && n > max) return "must be <= $max"
            return null
        }
    }

    class Bool(override val desc: String? = null) : Prop() {
        override fun json() = buildJsonObject { put("type", "boolean"); if (desc != null) put("description", desc) }
        override fun check(v: JsonElement): String? =
            if ((v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == null) "must be true or false" else null
    }

    /** 금액 숫자: 글로 적게 하고, 숫자로 와도 받은 글자 그대로 글로 넘긴다([asText]). */
    class Decimal(override val desc: String? = null) : Prop() {
        override fun json() = buildJsonObject { put("type", "string"); if (desc != null) put("description", desc) }
        override fun check(v: JsonElement): String? = if (v is JsonPrimitive && v !is JsonNull && (v.isString || v.booleanOrNull == null)) null else "must be a number as a string"
    }

    /** 글자 또는 epoch 밀리초 정수(알림 since). */
    class StrOrInt(override val desc: String? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("integer")) })
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? = if (v is JsonPrimitive && v !is JsonNull) null else "must be a string or integer"
    }

    /** 배열. [items]가 있으면 항목마다 그 규칙으로 본다(항목이 객체면 형만). */
    class Arr(val items: Prop? = null, override val desc: String? = null, val maxItems: Int? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", "array")
            if (items != null) put("items", items.json())
            if (maxItems != null) put("maxItems", maxItems)
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? {
            val a = v as? JsonArray ?: return "must be an array"
            if (maxItems != null && a.size > maxItems) return "at most $maxItems items"
            if (items != null) a.forEachIndexed { i, e -> items.check(e)?.let { return "item $i $it" } }
            return null
        }
    }

    /** 중첩 객체 — 형만 본다(안쪽 키는 안전 코어가 판정). [shape]은 설명용으로만 스키마에 싣는 속성. */
    class Obj(override val desc: String? = null, val shape: Map<String, Prop>? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", "object")
            if (shape != null) put("properties", JsonObject(shape.mapValues { it.value.json() }))
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? {
            if (v !is JsonObject) return "must be an object"
            // 안쪽은 알려 준 키의 형만 본다(모르는 키·값의 뜻은 안전 코어가 판정)
            shape?.forEach { (k, p) -> v[k]?.takeIf { it !is JsonNull }?.let { e -> p.check(e)?.let { return "$k $it" } } }
            return null
        }
    }

    /** 아무 JSON 값(설정 변경의 value: 글자 또는 앱 이름 배열). */
    class AnyValue(override val desc: String? = null) : Prop() {
        override fun json() = buildJsonObject {
            put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("array")) })
            put("items", buildJsonObject { put("type", "string") })
            if (desc != null) put("description", desc)
        }
        override fun check(v: JsonElement): String? = when (v) {
            is JsonPrimitive -> if (v.isString) null else "must be a string or array of strings"
            is JsonArray -> if (v.all { it is JsonPrimitive && it.isString }) null else "must be a string or array of strings"
            else -> "must be a string or array of strings"
        }
    }
}

/** 도구 한 개의 맨 위 인자 스키마(모르는 키 거부). */
internal class ObjectSchema(val props: Map<String, Prop>, val required: List<String> = emptyList()) {
    fun json(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props.mapValues { it.value.json() }))
        if (required.isNotEmpty()) put("required", JsonArray(required.map(::JsonPrimitive)))
        put("additionalProperties", false)
    }

    /** 맞으면 null, 아니면 "인자: 이유". null 값은 미리 빼고 부른다. */
    fun check(args: JsonObject): String? {
        for ((k, v) in args) {
            val p = props[k] ?: return if (k in OLD_PAY_KEYS && "does" in props) "$k: replaced by does. " + Texts.DOES_ASK else "$k: unknown argument"
            p.check(v)?.let { return "$k: $it" }
        }
        for (r in required) if (r !in args) return if (r == "does") Texts.DOES_ASK else "$r: required"
        return null
    }

    fun only(keys: Collection<String>, required: List<String> = this.required.filter { it in keys }): ObjectSchema =
        ObjectSchema(props.filterKeys { it in keys }, required)
}

/** 옛 돈 답 인자. `does`로 바뀌었다고 알리고 새 값으로 옮겨 읽지 않는다. */
internal val OLD_PAY_KEYS = setOf("pay", "pay_amount", "pay_to", "pay_none", "money")

/** 명시적 null은 "없음"으로 본다(옛 bridge와 같음). */
internal fun JsonObject.withoutNulls(): JsonObject = JsonObject(filterValues { it !is JsonNull })
