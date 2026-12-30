package io.github.yesman9692.errandy.mcp

import kotlinx.serialization.json.JsonNull
import io.github.yesman9692.errandy.contracts.HandoffActions
import io.github.yesman9692.errandy.contracts.HandoffAsk
import io.github.yesman9692.errandy.contracts.HandoffChoices
import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.contracts.InternalCommands as C
import io.github.yesman9692.errandy.contracts.Scope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** 인자가 틀림 → `bad_args`. [detail]은 MCP 층이 만든 짧은 영어 이유(어느 인자가 왜). */
internal class BadArgs(val detail: String) : Exception(detail)

/** 공개 도구 하나가 안전 코어에 가는 길(설계서 4.2·4.2.1). */
internal sealed interface ToolRoute {
    /** 내부 명령 하나. */
    data class Core(val command: String, val args: JsonObject) : ToolRoute
    /** `phone_screen wait_text`: wait 뒤 찾았으면 [then](read_screen 또는 screenshot). */
    data class WaitThen(val waitArgs: JsonObject, val then: String) : ToolRoute
    /** `phone_status` — 내부 명령이 아니라 SafetyCore.status(). [ticket]이 있으면 긴 호출 결과 받기(V-FR-020 대비책). */
    data class Status(val ticket: String?) : ToolRoute
}

/**
 * 공개 도구 17개의 단일 정의(설계서 4절). 이름·설명·스키마·권한 묶음·읽기 전용 주석·내부 명령 대응이 여기 한 곳에 있다.
 * 혼합 도구(swipe·calendar·intent)는 쓰기 권한이 없는 주체에게 [narrow](보기 동작만의 설명·스키마)로 보인다 — P2 결정(설계서 4.2 `[가정]`).
 */
internal class ToolDef(
    val name: String,
    val desc: String,
    val schema: ObjectSchema,
    /** 이 도구의 어떤 동작이든 부르려면 있어야 하는 묶음(혼합 도구는 READ). */
    val baseScope: Scope,
    /** 전체(쓰기 포함) 스키마를 보려면 있어야 하는 묶음. 혼합 도구가 아니면 [baseScope]. */
    val fullScope: Scope = baseScope,
    val narrow: Pair<String, ObjectSchema>? = null,
    val readOnlyHint: Boolean = false,
    /** 인자(검사 전 날것)로 이 호출에 필요한 묶음. */
    val scopeOf: (JsonObject) -> Scope = { baseScope },
    /** 검사를 통과한 인자 → 내부 명령. 조합이 틀리면 [BadArgs]. */
    val map: (JsonObject) -> ToolRoute,
) {
    /** 주체가 가진 묶음으로 보이는 (설명, 스키마). 안 보이면 null. */
    fun view(allowed: Set<Scope>): Pair<String, ObjectSchema>? = when {
        fullScope in allowed -> desc to schema
        baseScope in allowed && narrow != null -> narrow
        baseScope in allowed && baseScope == fullScope -> desc to schema
        else -> null
    }
}

/** `does`의 값(contracts의 `Does.WIRE`와 같아야 한다 - 시험이 맞춘다). */
val DOES_VALUES: List<String> = listOf("none", "money", "send", "post", "delete", "install", "call", "other")

internal object Tools {
    private val COORD = "screen pixels"
    /** `coords=image`: x,y(와 x2,y2)를 마지막 phone_screen 사진의 픽셀로 받는다. 환산은 폰이 한다(자른 위치는 폰만 안다, alpha.5 13번). */
    private val COORDS_PROP = Prop.Str(enum = listOf("screen", "image"))

    /** 도구 정의. `phone_tap`의 `does`는 필수다. 입력 완료·좌표 밀기도 `does` 없이는 받지 않는다. */
    private fun build(): List<ToolDef> {
        // 누르거나 밀 때마다 Claude가 적는 답 `does`와, 돈이면 화면에 적힌 그대로의 금액·받는 분(docs/spec-claude-judge.md 4절)
        val doesProps: Map<String, Prop> = mapOf("does" to Prop.Str(enum = DOES_VALUES), "amount" to Prop.Str(), "value" to Prop.Decimal(), "currency" to Prop.Str(), "to" to Prop.Str())
        val doesLite: Map<String, Prop> = mapOf("does" to Prop.Str(), "amount" to Prop.Str(), "value" to Prop.Decimal(), "currency" to Prop.Str(), "to" to Prop.Str()) // phone_tap과 같은 값(검사는 checkDoes)
        fun does(a: JsonObject) = arrayOf("does" to a["does"], "amount" to a["amount"], "value" to asText(a["value"]), "currency" to a["currency"], "to" to a["to"])
        fun needDoes(a: JsonObject) { if ("does" !in a) throw BadArgs(Texts.DOES_ASK) }
        /** 답이 어긋나면 아무것도 누르지 않는다: 보내기·통화는 `to`가 있어야 하고, `amount`는 돈에만 쓴다. */
        fun checkDoes(a: JsonObject) {
            val d = a.str("does") ?: return
            if ((d == "send" || d == "call") && a.str("to").isNullOrBlank()) throw BadArgs("to: required with does=$d - nothing was pressed. Write who it goes to, the same name as in your plan.")
            for (k in listOf("amount", "value", "currency")) if (k in a && d != "money") throw BadArgs("$k: goes only with does=money - nothing was pressed.")
        }
        // 좌표로 누를 때 누르려는 것의 이름(폰이 그 자리와 대조한다)
        val labelProp: Map<String, Prop> = mapOf("label" to Prop.Str())
        fun needLabel(a: JsonObject) { if (a.str("label").isNullOrBlank()) throw BadArgs(Texts.LABEL_ASK) }
        return listOf(
        ToolDef(
            "phone_status",
            "Phone state: stop/pause, mode, lock, front app, settings, screen size, connection. " +
                "ticket: collect a long call that returned pending. last_block: why the last blocked call was refused. last_out: your last outbound press.",
            ObjectSchema(mapOf("ticket" to Prop.Str())),
            Scope.READ, readOnlyHint = true,
        ) { ToolRoute.Status(it.str("ticket")) },

        ToolDef(
            "phone_screen",
            "Read the screen. mode=text (default): elements with index for phone_tap/phone_type. " +
                "mode=image: screenshot, only if text won't do. wait_text: first wait (timeout_s, default 10) " +
                "for that text (gone=true: until gone).",
            ObjectSchema(mapOf(
                "mode" to Prop.Str(enum = listOf("text", "image")),
                "wait_text" to Prop.Str(),
                "gone" to Prop.Bool(),
                "timeout_s" to Prop.Integer(min = 1, max = 30),
            )),
            Scope.READ, readOnlyHint = true,
        ) { a ->
            val then = if (a.str("mode") == "image") C.SCREENSHOT else C.READ_SCREEN
            val text = a.str("wait_text")
            if (text == null) {
                if ("gone" in a || "timeout_s" in a) throw BadArgs("gone/timeout_s need wait_text")
                ToolRoute.Core(then, obj())
            } else {
                ToolRoute.WaitThen(obj("text" to a["wait_text"], "gone" to a["gone"], "timeout_s" to a["timeout_s"]), then)
            }
        },

        ToolDef(
            "phone_tap",
            "Tap by index or text (from phone_screen; partial, any case; exact=true: whole) " +
                "or x,y in $COORD with label = its text, or (none). long=true: long press. " +
                "coords=image: last phone_screen pixels." +
                Texts.DOES_TOOL,
            ObjectSchema(mapOf(
                "index" to Prop.Integer(min = 0), "text" to Prop.Str(), "exact" to Prop.Bool(),
                "x" to Prop.Integer(min = 0, max = 10000), "y" to Prop.Integer(min = 0, max = 10000), "long" to Prop.Bool(), "coords" to COORDS_PROP,
            ) + labelProp + doesProps, required = listOf("does")),
            Scope.ACT,
        ) { a ->
            val long = a.bool("long") == true
            checkDoes(a)
            when (oneTarget(a, "index", "text", xy = true)) {
                "index" -> ToolRoute.Core(if (long) C.LONG_PRESS else C.TAP, obj("index" to a["index"], *does(a))).also { noKeys(a, "exact", "coords", "label") }
                "text" -> ToolRoute.Core(if (long) C.LONG_PRESS else C.TAP, obj("text" to a["text"], "exact" to a["exact"], *does(a))).also { noKeys(a, "coords", "label") }
                else -> {
                    noKeys(a, "exact")
                    needLabel(a)
                    ToolRoute.Core(C.GESTURE, obj("kind" to JsonPrimitive("tap"), "x" to a["x"], "y" to a["y"], "coords" to a["coords"], "label" to a["label"], *does(a),
                        "duration_ms" to if (long) JsonPrimitive(LONG_PRESS_MS) else null))
                }
            }
        },

        ToolDef(
            "phone_type",
            "Type into a field by index, target=focused, or x,y (tapped first). append=true keeps old text. " +
                "submit=true presses enter. coords as in phone_tap." +
                " Needs does (as in phone_tap) for submit, x,y (with label) or a line break in a one-line field.",
            ObjectSchema(mapOf(
                "text" to Prop.Str(), "index" to Prop.Integer(min = 0), "target" to Prop.Str(enum = listOf("focused")),
                "x" to Prop.Integer(min = 0, max = 10000), "y" to Prop.Integer(min = 0, max = 10000),
                "submit" to Prop.Bool(), "append" to Prop.Bool(), "coords" to COORDS_PROP,
            ) + labelProp + doesLite, required = listOf("text")),
            Scope.ACT,
        ) { a ->
            val base = arrayOf("text" to a["text"], "submit" to a["submit"], "append" to a["append"], *does(a))
            if (a.bool("submit") == true || "x" in a || "y" in a) needDoes(a)
            checkDoes(a)
            when (oneTarget(a, "index", "target", xy = true)) {
                "index" -> ToolRoute.Core(C.TYPE, obj(*base, "index" to a["index"])).also { noKeys(a, "coords", "label") }
                "target" -> ToolRoute.Core(C.TYPE, obj(*base, "target" to a["target"])).also { noKeys(a, "coords", "label") }
                else -> { needLabel(a); ToolRoute.Core(C.TYPE, obj(*base, "x" to a["x"], "y" to a["y"], "coords" to a["coords"], "label" to a["label"])) }
            }
        },

        ToolDef(
            "phone_swipe",
            "Scroll by direction (index optional), or swipe x,y to x2,y2 in $COORD (duration_ms 50-2000). " +
                "moved=null: not confirmed. A coordinate swipe needs does (as in phone_tap).",
            ObjectSchema(SWIPE_PROPS + labelProp + doesLite),
            baseScope = Scope.READ, fullScope = Scope.ACT,
            narrow = "Scroll by direction (optional element index). moved=null means not confirmed." to
                ObjectSchema(SWIPE_PROPS + doesLite).only(listOf("direction", "index", "does")),
            scopeOf = { a -> if (SWIPE_XY.any { it in a } || a.str("does").let { it != null && it != "none" }) Scope.ACT else Scope.READ },
        ) { a ->
            val hasXy = SWIPE_XY.any { it in a }
            when {
                "direction" in a && hasXy -> throw BadArgs("give direction or coordinates, not both")
                "direction" in a -> { noKeys(a, "coords", "amount", "value", "currency", "to", "label"); checkDoes(a); ToolRoute.Core(C.SCROLL, obj("direction" to a["direction"], "index" to a["index"], "does" to a["does"])) }
                hasXy -> {
                    noKeys(a, "index")
                    for (k in listOf("x", "y", "x2", "y2")) if (k !in a) throw BadArgs("$k: required for a coordinate swipe")
                    needDoes(a)
                    checkDoes(a)
                    ToolRoute.Core(C.GESTURE, obj("kind" to JsonPrimitive("swipe"), "x" to a["x"], "y" to a["y"],
                        "x2" to a["x2"], "y2" to a["y2"], "duration_ms" to a["duration_ms"], "coords" to a["coords"], "label" to a["label"], *does(a)))
                }
                else -> throw BadArgs("direction or x,y,x2,y2 required")
            }
        },

        ToolDef(
            "phone_navigate",
            NAVIGATE_DESC + NAVIGATE_CAPTURE_DESC,
            ObjectSchema(navigateProps(withCapture = true), required = listOf("action")),
            baseScope = Scope.READ, fullScope = Scope.ACT,
            narrow = NAVIGATE_DESC to ObjectSchema(navigateProps(withCapture = false), required = listOf("action")),
            scopeOf = { a -> if (a.str("action") == "capture") Scope.ACT else Scope.READ },
        ) { a ->
            if (a.str("action") == "capture") {
                noKeys(a, "app", "place")
                ToolRoute.Core(C.CAPTURE, obj())
            } else if (a.str("action") == "open_app") {
                if (a.str("app").isNullOrBlank()) throw BadArgs("app: required for open_app")
                ToolRoute.Core(C.OPEN_APP, obj("app" to a["app"], "place" to (a["place"] ?: JsonPrimitive("auto"))))
            } else {
                noKeys(a, "app", "place")
                ToolRoute.Core(C.GLOBAL, obj("action" to a["action"]))
            }
        },

        ToolDef(
            "phone_notifications",
            "source=stored (default): kept on the phone (500, 24 h); since = ISO time or epoch ms, app = name part. " +
                "source=active: shown now (ids for phone_reply), app = package. Blocked apps are dropped and codes masked.",
            ObjectSchema(mapOf(
                "source" to Prop.Str(enum = listOf("stored", "active")), "since" to Prop.StrOrInt(),
                "app" to Prop.Str(), "limit" to Prop.Integer(min = 1),
            )),
            Scope.READ, readOnlyHint = true,
        ) { a ->
            val since = a["since"]?.let { JsonPrimitive(sinceToEpochMs(it)) }
            if (a.str("source") == "active") {
                ToolRoute.Core(C.ACTIVE_NOTIFICATIONS, obj("limit" to a["limit"], "package" to a["app"], "since" to since))
            } else {
                ToolRoute.Core(C.NOTIFICATIONS, obj("since" to since, "app" to a["app"], "limit" to a["limit"]))
            }
        },

        ToolDef(
            "phone_reply",
            "Reply to a notification (id from phone_notifications source=active). Sent unasked if a plan's send line matches; else the phone asks.",
            ObjectSchema(mapOf("id" to Prop.Str(), "text" to Prop.Str()), required = listOf("id", "text")),
            Scope.ACT,
        ) { a -> ToolRoute.Core(C.REPLY_NOTIFICATION, obj("id" to a["id"], "text" to a["text"])) },

        ToolDef(
            "phone_plan",
            "Pre-approve what will go out, with one fingerprint, before it does. title/steps are just shown; " +
                "the phone enforces only: apps (1-3), pay{app,max,currency,count,to}, send[{app,to,count,text}], post{app,count}, " +
                "delete{app,count}, money{app,max,currency,count,to (payee)}, install{store_app,count}, call[{to,count}]. " +
                "pay and money take to: the shop or recipient as the app shows it. " +
                "max = like value, currency = ISO code the user means (from chat and shop, never assumed). The phone does not convert: if the app charges another, convert max. " +
                "Each scoped app must be in apps (any app in apps can install or call); to is required. Bad input: plan_rejected, nothing shown.",
            ObjectSchema(mapOf(
                "title" to Prop.Str(), "steps" to Prop.Arr(Prop.Str()), "apps" to Prop.Arr(Prop.Str()),
                "pay" to Prop.Obj(), "send" to Prop.Arr(Prop.Obj()), "post" to Prop.Obj(), "delete" to Prop.Obj(),
                "money" to Prop.Obj(), "install" to Prop.Obj(), "call" to Prop.Arr(Prop.Obj()),
            ), required = listOf("title", "steps", "apps")),
            Scope.ACT,
        ) { a -> ToolRoute.Core(C.PLAN, limitsAsText(a)) },

        ToolDef(
            "phone_finish",
            "End screen work: close overlay, return to Claude, end plan approvals.",
            ObjectSchema(emptyMap()),
            Scope.READ,
        ) { ToolRoute.Core(C.FINISH, obj()) },

        ToolDef(
            "phone_handoff",
            "Give the phone to the user, then resume: when only a human can do a step, " +
                "or to ask what you must ask: reason=confirm, ask = question, choices = 2-4 answers (default yes/no). " +
                "reason picks the card's fixed wording; ask (max 60; write it for reason=other) and choices (max 20 each) are your words: no links or long numbers, never screen text. " +
                "Returns handoff=waiting (call action=wait again) or done (+answer; read the screen and continue). " +
                "Done and answers are not approvals.",
            ObjectSchema(mapOf(
                "action" to Prop.Str(enum = HandoffActions.ALL),
                "reason" to Prop.Str(enum = HandoffReasons.ALL),
                "ask" to Prop.Str(maxLength = HandoffAsk.MAX_CHARS),
                "choices" to Prop.Arr(items = Prop.Str(maxLength = HandoffChoices.MAX_CHARS), maxItems = HandoffChoices.MAX, desc = "no ~ / : or dates"),
                "wait_s" to Prop.Integer(min = HandoffActions.WAIT_S_MIN.toLong(), max = HandoffActions.WAIT_S_MAX.toLong()),
            )),
            Scope.READ,
        ) { a ->
            if ((a.str("action") ?: HandoffActions.START) == HandoffActions.WAIT) {
                allowOnly(a, "action", "wait_s")
                ToolRoute.Core(C.HANDOFF, obj("action" to a["action"], "wait_s" to a["wait_s"]))
            } else {
                if (a.str("reason").isNullOrBlank()) throw BadArgs("reason: required for start")
                if (a.str("reason") == HandoffReasons.CONFIRM) {
                    val raw = (a["choices"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw BadArgs("choices: must be strings") }
                    when (val c = HandoffChoices.check(a.str("ask"), raw)) {
                        is HandoffChoices.Result.Rejected -> throw BadArgs(c.why)
                        is HandoffChoices.Result.Ok -> ToolRoute.Core(C.HANDOFF, obj(
                            "action" to JsonPrimitive(HandoffActions.START), "reason" to a["reason"], "ask" to JsonPrimitive(c.ask),
                            "choices" to if (c.choices.isEmpty()) null else JsonArray(c.choices.map(::JsonPrimitive)), "wait_s" to a["wait_s"]))
                    }
                } else {
                    if ("choices" in a) throw BadArgs("choices: only for reason=confirm")
                    val ask = a.str("ask")?.let { raw ->
                        when (val c = HandoffAsk.check(raw)) {
                            is HandoffAsk.Result.Ok -> JsonPrimitive(c.text)
                            is HandoffAsk.Result.Rejected -> throw BadArgs("ask: ${c.why}")
                        }
                    }
                    ToolRoute.Core(C.HANDOFF, obj("action" to JsonPrimitive(HandoffActions.START), "reason" to a["reason"], "ask" to ask, "wait_s" to a["wait_s"]))
                }
            }
        },

        ToolDef(
            "phone_alarm",
            "set: hour, minute, label?, days? (mon..sun, weekly) or date? (YYYY-MM-DD, next 24h). timer: seconds, label?. " +
                "dismiss: stop a ringing/next alarm by label or hour+minute (asks first; no delete).",
            ObjectSchema(mapOf(
                "action" to Prop.Str(enum = listOf("set", "dismiss", "timer")),
                "hour" to Prop.Integer(min = 0, max = 23), "minute" to Prop.Integer(min = 0, max = 59),
                "label" to Prop.Str(), "days" to Prop.Arr(Prop.Str()), "date" to Prop.Str(), "seconds" to Prop.Integer(min = 1),
            ), required = listOf("action")),
            Scope.DIRECT_WRITE,
        ) { a ->
            when (a.str("action")) {
                "set" -> {
                    allowOnly(a, "action", "hour", "minute", "label", "days", "date")
                    ToolRoute.Core(C.ALARM_SET, obj("hour" to a["hour"], "minute" to a["minute"], "label" to a["label"], "days" to a["days"], "date" to a["date"]))
                }
                "dismiss" -> {
                    allowOnly(a, "action", "label", "hour", "minute")
                    ToolRoute.Core(C.ALARM_DISMISS, obj("label" to a["label"], "hour" to a["hour"], "minute" to a["minute"]))
                }
                else -> {
                    allowOnly(a, "action", "seconds", "label")
                    ToolRoute.Core(C.TIMER_SET, obj("seconds" to a["seconds"], "label" to a["label"]))
                }
            }
        },

        ToolDef(
            "phone_calendar",
            "list: events from start to end (ISO date or time, max 31 days), limit?. " +
                "add: title, start, end?, location?, notes?.",
            ObjectSchema(CAL_PROPS, required = listOf("action")),
            baseScope = Scope.READ, fullScope = Scope.DIRECT_WRITE,
            narrow = "List events from start to end (ISO date or time, max 31 days), limit?." to
                ObjectSchema(CAL_PROPS + ("action" to Prop.Str(enum = listOf("list"))), required = listOf("action"))
                    .only(listOf("action", "start", "end", "limit")),
            scopeOf = { a -> if (a.str("action") == "list") Scope.READ else Scope.DIRECT_WRITE },
        ) { a ->
            if (a.str("action") == "list") {
                allowOnly(a, "action", "start", "end", "limit")
                ToolRoute.Core(C.CALENDAR_LIST, obj("start" to a["start"], "end" to a["end"], "limit" to a["limit"]))
            } else {
                allowOnly(a, "action", "title", "start", "end", "location", "notes")
                ToolRoute.Core(C.CALENDAR_ADD, obj("title" to a["title"], "start" to a["start"], "end" to a["end"],
                    "location" to a["location"], "notes" to a["notes"]))
            }
        },

        ToolDef(
            "phone_contacts",
            "Search contacts by name or number (2+ chars, max 10).",
            ObjectSchema(mapOf("query" to Prop.Str()), required = listOf("query")),
            Scope.READ, readOnlyHint = true,
        ) { a -> ToolRoute.Core(C.CONTACTS_SEARCH, obj("query" to a["query"])) },

        ToolDef(
            "phone_device",
            "kind/op: media play|pause|next|previous|now_playing; volume get|set (stream, level or percent); " +
                "flashlight on|off; dnd on|off|status (mode).",
            ObjectSchema(mapOf(
                "kind" to Prop.Str(enum = DEVICE_OPS.keys.toList()),
                "op" to Prop.Str(enum = DEVICE_OPS.values.flatten().distinct()),
                "stream" to Prop.Str(enum = listOf("media", "ring", "notification")),
                "level" to Prop.Integer(min = 0), "percent" to Prop.Integer(min = 0, max = 100),
                "mode" to Prop.Str(enum = listOf("priority", "alarms", "none")),
            ), required = listOf("kind", "op")),
            Scope.DIRECT_WRITE,
        ) { a ->
            val kind = a.str("kind")!!
            val op = a["op"]
            if (a.str("op") !in DEVICE_OPS.getValue(kind)) throw BadArgs("op: ${kind} takes ${DEVICE_OPS.getValue(kind).joinToString("|")}")
            when (kind) {
                "media" -> { allowOnly(a, "kind", "op"); ToolRoute.Core(C.MEDIA, obj("action" to op)) }
                "volume" -> {
                    allowOnly(a, "kind", "op", "stream", "level", "percent")
                    ToolRoute.Core(C.VOLUME, obj("action" to op, "stream" to a["stream"], "level" to a["level"], "percent" to a["percent"]))
                }
                "flashlight" -> { allowOnly(a, "kind", "op"); ToolRoute.Core(C.FLASHLIGHT, obj("state" to op)) }
                else -> { allowOnly(a, "kind", "op", "mode"); ToolRoute.Core(C.DND, obj("state" to op, "mode" to a["mode"])) }
            }
        },

        ToolDef(
            "phone_intent",
            "list: shortcuts (name, extras schema, risk). run: start by name with extras/data. " +
                "HIGH asks, except a call whose to matches your plan's call line.",
            ObjectSchema(mapOf(
                "action" to Prop.Str(enum = listOf("list", "run")), "name" to Prop.Str(), "extras" to Prop.Obj(), "data" to Prop.Str(), "to" to Prop.Str(maxLength = 60),
            ), required = listOf("action")),
            baseScope = Scope.READ, fullScope = Scope.DIRECT_WRITE,
            narrow = "List shortcuts the user allowed (name, extras schema, risk)." to
                ObjectSchema(mapOf("action" to Prop.Str(enum = listOf("list"))), required = listOf("action")),
            scopeOf = { a -> if (a.str("action") == "list") Scope.READ else Scope.DIRECT_WRITE },
        ) { a ->
            if (a.str("action") == "list") {
                allowOnly(a, "action")
                ToolRoute.Core(C.INTENT_LIST, obj())
            } else {
                if (a.str("name").isNullOrBlank()) throw BadArgs("name: required for run")
                ToolRoute.Core(C.INTENT, obj("name" to a["name"], "extras" to a["extras"], "data" to a["data"], "to" to a["to"]))
            }
        },

        ToolDef(
            "phone_settings",
            "get: level and settings. request: only what the user asked, or allow_apps their errand needs. " +
                "changes=[{key,value}] with keys level (view|together|handle, not a number), K1, K2, K7, K8, K21, K22, K31, K33-K38 (K36 off|user|errandy|errandy_in_plan, K37/K38 on|off), allow_apps, deny_apps (max 3 apps); " +
                "K36 errandy_in_plan, K37 off and K38 off remove fingerprints. Only if the user asks for exactly that; never suggest them. " +
                "reason is shown to the user. Loosening needs their fingerprint.",
            ObjectSchema(mapOf(
                "action" to Prop.Str(enum = listOf("get", "request")),
                "changes" to Prop.Arr(Prop.Obj(shape = mapOf("key" to Prop.Str(), "value" to Prop.AnyValue())), maxItems = 5),
                "reason" to Prop.Str(maxLength = 80),
            ), required = listOf("action")),
            Scope.READ,
        ) { a ->
            if (a.str("action") == "get") {
                allowOnly(a, "action")
                ToolRoute.Core(C.SETTINGS_GET, obj())
            } else {
                val ch = a["changes"] as? kotlinx.serialization.json.JsonArray
                if (ch.isNullOrEmpty()) throw BadArgs("changes: required for request")
                ToolRoute.Core(C.SETTINGS_REQUEST, obj("changes" to ch, "reason" to a["reason"]))
            }
        },
    )
    }

    val ALL: List<ToolDef> = build()
    val BY_NAME: Map<String, ToolDef> = ALL.associateBy { it.name }

    // ── 도움 함수 ──
    const val LONG_PRESS_MS = 600   // 설계서 4.2.1 [가정]

    private const val NAVIGATE_DESC =
        "back, home, recents, notifications, or open_app: app = name, package or \"last\" " +
            "(used within 60 min); place = auto (side first), side, front. " +
            "Returns placement, side_verified; note=side_unavailable: side was not possible."
    /** 화면 저장(alpha.6 18번): 이 동작만 쓰기(파일)라 보기 전용 연결에는 이 문장과 `capture` 값이 보이지 않는다. */
    private const val NAVIGATE_CAPTURE_DESC = " capture: save a screenshot to the gallery."
    private fun navigateProps(withCapture: Boolean): Map<String, Prop> = mapOf(
        "action" to Prop.Str(enum = listOf("back", "home", "recents", "notifications", "open_app") + (if (withCapture) listOf("capture") else emptyList())),
        "app" to Prop.Str(), "place" to Prop.Str(enum = listOf("auto", "side", "front")),
    )

    private val SWIPE_XY = listOf("x", "y", "x2", "y2", "duration_ms")
    private val SWIPE_PROPS: Map<String, Prop>
        get() = mapOf(
            "direction" to Prop.Str(enum = listOf("up", "down", "left", "right")), "index" to Prop.Integer(min = 0),
            "x" to Prop.Integer(min = 0, max = 10000), "y" to Prop.Integer(min = 0, max = 10000),
            "x2" to Prop.Integer(min = 0, max = 10000), "y2" to Prop.Integer(min = 0, max = 10000),
            "duration_ms" to Prop.Integer(min = 50, max = 2000), "coords" to COORDS_PROP,
        )
    private val CAL_PROPS: Map<String, Prop>
        get() = mapOf(
            "action" to Prop.Str(enum = listOf("list", "add")), "start" to Prop.Str(), "end" to Prop.Str(),
            "limit" to Prop.Integer(min = 1), "title" to Prop.Str(), "location" to Prop.Str(), "notes" to Prop.Str(),
        )
    private val DEVICE_OPS: Map<String, List<String>>
        get() = linkedMapOf(
            "media" to listOf("play", "pause", "next", "previous", "now_playing"),
            "volume" to listOf("get", "set"),
            "flashlight" to listOf("on", "off"),
            "dnd" to listOf("on", "off", "status"),
        )
}

/** JSON 숫자는 받은 글자 그대로 글로 바꾼다(`12.50`이 `Double`을 거치지 않게, spec 20.1). */
internal fun asText(v: JsonElement?): JsonElement? =
    if (v is JsonPrimitive && v !is JsonNull && !v.isString && v.booleanOrNull == null) JsonPrimitive(v.content) else v

/** 계획의 `pay.max`·`money.max`도 같다. */
private fun limitsAsText(a: JsonObject): JsonObject = JsonObject(a.mapValues { (k, v) ->
    if ((k == "pay" || k == "money") && v is JsonObject && "max" in v) JsonObject(v + ("max" to asText(v["max"])!!)) else v
})

/** null 값은 빼고 JSON 객체를 만든다. */
internal fun obj(vararg kv: Pair<String, JsonElement?>): JsonObject =
    JsonObject(kv.filter { it.second != null }.associate { it.first to it.second!! })

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
internal fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

/** 대상 지정이 정확히 하나인지: 키 [a]·[b] 중 하나 또는 (xy면) x·y 둘 다. 고른 것의 이름("x" = 좌표)을 돌려준다. */
private fun oneTarget(args: JsonObject, a: String, b: String, xy: Boolean): String {
    val hasX = "x" in args || "y" in args
    val picked = listOfNotNull(a.takeIf { it in args }, b.takeIf { it in args }, "x".takeIf { xy && hasX })
    if (picked.size != 1) throw BadArgs("give exactly one target: $a, $b" + if (xy) " or x,y" else "")
    if (picked[0] == "x" && ("x" !in args || "y" !in args)) throw BadArgs("x and y go together")
    if (picked[0] == b && b == "text" && args.str("text").isNullOrBlank()) throw BadArgs("text: empty")
    return picked[0]
}

private fun noKeys(args: JsonObject, vararg keys: String) {
    for (k in keys) if (k in args) throw BadArgs("$k: not used here")
}

private fun allowOnly(args: JsonObject, vararg keys: String) {
    for (k in args.keys) if (k !in keys) throw BadArgs("$k: not used with this action")
}

/** 알림 since: epoch 밀리초(정수·숫자 글자) 또는 ISO 시각·날짜(오프셋 없으면 폰 시간대) → epoch 밀리초(설계서 4.2.1). */
internal fun sinceToEpochMs(v: JsonElement, zone: ZoneId = ZoneId.systemDefault()): Long {
    val p = v.jsonPrimitive
    p.takeIf { !it.isString }?.longOrNull?.let { return it }
    val s = p.content.trim()
    if (s.isNotEmpty() && s.all { it.isDigit() } && s.length <= 15) return s.toLong()
    return try {
        when {
            s.length == 10 -> LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli()
            s.endsWith("Z") || s.endsWith("z") -> Instant.parse(s.uppercase()).toEpochMilli()
            Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(s.substring(10.coerceAtMost(s.length))) -> OffsetDateTime.parse(s).toInstant().toEpochMilli()
            else -> LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        }
    } catch (_: DateTimeParseException) {
        throw BadArgs("since: use an ISO time (2026-12-17T09:00+09:00) or epoch milliseconds")
    }
}
