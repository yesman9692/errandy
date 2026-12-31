package io.github.yesman9692.errandy.mcp

import io.github.yesman9692.errandy.contracts.BlockedInfo
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.HandoffAnswers
import io.github.yesman9692.errandy.contracts.InternalCommands as C
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.Base64

/** MCP `tools/call` 결과 하나(content 블록 + isError). */
internal class ToolOutput(val content: List<JsonObject>, val isError: Boolean = false, val quiet: Boolean = false) {
    fun toJson(): JsonObject = buildJsonObject {
        put("content", JsonArray(content))
        if (isError) put("isError", true)
    }

    /** 오류면 그 코드(첫 글자 줄의 `code:` 앞), 아니면 "ok". 접근 기록용. */
    val outcome: String
        get() = if (!isError) "ok" else (content.firstOrNull()?.get("text") as? JsonPrimitive)?.content?.substringBefore(':') ?: "error"

    companion object {
        fun text(vararg parts: String, isError: Boolean = false) = ToolOutput(parts.map(::textBlock), isError)
        fun textBlock(t: String): JsonObject = buildJsonObject { put("type", "text"); put("text", t) }
    }
}

/**
 * 안전 코어 결과 → MCP 결과 포장(설계서 4.2 "결과 포장"·4.2.1 "정상 결과 + 표식", V-FR-016~018).
 * 판정은 하지 않는다 — 글의 모양만 바꾼다.
 */
internal class Packer(private val nonce: () -> String = ::randomNonce) {

    /**
     * 외부 글이 담기는 내부 명령(설계서 4.2) + 폰이 알려 준 앱 이름이 담기는 성공 결과(open_app·intent·settings_get — 검수 L-6, 기준 통일:
     * 앱 이름은 설치된 앱이 스스로 붙인 글이라 외부 글로 본다).
     */
    private val externalCommands = setOf(
        C.READ_SCREEN, C.WAIT, C.NOTIFICATIONS, C.ACTIVE_NOTIFICATIONS, C.CALENDAR_LIST, C.CONTACTS_SEARCH, C.INTENT_LIST, C.SETTINGS_GET,
        C.OPEN_APP, C.INTENT,
    )
    private val screenReads = setOf(C.READ_SCREEN, C.SCREENSHOT, C.WAIT)
    private val selectorCommands = setOf(C.TAP, C.LONG_PRESS)
    private val actionCommands = setOf(C.TAP, C.LONG_PRESS, C.GESTURE, C.TYPE)
    private val warnCommands = setOf(C.OPEN_APP, C.SETTINGS_REQUEST)

    fun pack(route: ToolRoute.Core, r: CoreResult): ToolOutput = withAppNames(appNames(r), withHandoffResult(listOf(r), withAppAllowed(r, when (r) {
        is CoreResult.Err -> error(r.code, r.detail, r.press)
        is CoreResult.Ok -> packOk(route, withoutAppNames(r))
    })))

    /** 막힌 앱의 이름은 앱이 스스로 붙인 외부 글이다. 어느 포장 경로든 평문에서 빼고, 외부 글 묶음 하나로 따로 덧붙인다. */
    private fun appNames(r: CoreResult): JsonObject = when (r) {
        is CoreResult.Err -> JsonObject(if (r.blockedApps.isEmpty()) emptyMap() else mapOf(BlockedInfo.APPS to JsonArray(r.blockedApps.map(::JsonPrimitive))))
        is CoreResult.Ok -> JsonObject(parse(r.json).filterKeys { it in NAME_KEYS })
    }

    private fun withoutAppNames(r: CoreResult.Ok): CoreResult.Ok {
        val o = parse(r.json)
        return if (NAME_KEYS.none { it in o }) r else CoreResult.Ok(compact(JsonObject(o - NAME_KEYS)), r.image)
    }

    private fun withAppNames(names: JsonObject, out: ToolOutput): ToolOutput =
        if (names.isEmpty()) out else ToolOutput(out.content + ToolOutput.textBlock(wrapExternal(names)), out.isError, out.quiet)

    /** 누른 뒤 나온 막힌 앱을 사용자가 그 자리에서 허용했으면(`app_allowed:true`) 다시 읽고 이어 가라는 고정 글을 따로 덧붙인다. */
    private fun withAppAllowed(r: CoreResult, out: ToolOutput): ToolOutput =
        if (r !is CoreResult.Ok || !parse(r.json).flag("app_allowed")) out
        else ToolOutput(out.content + ToolOutput.textBlock(Texts.APP_ALLOWED), out.isError, out.quiet)

    /**
     * 넘겨주기 "한 번 전달"(H-FR-010): 안전 코어가 정상 결과에 `handoff_result:"done"`을 실었으면 **어느 포장 경로든**(표식으로 바뀐 안내·스크린샷·외부 글 머리말 안쪽)
     * 사라지지 않게 폰이 만든 평문 블록 하나로 따로 덧붙인다. 코어가 한 번 지웠으니 여기서 잃으면 Claude는 영영 모른다.
     */
    private fun withHandoffResult(results: List<CoreResult>, out: ToolOutput): ToolOutput {
        val done = results.any { it is CoreResult.Ok && parse(it.json).text("handoff_result") == "done" }
        if (!done) return out
        val answer = results.firstNotNullOfOrNull { r -> (r as? CoreResult.Ok)?.let { parse(it.json).takeIf { o -> o.text("handoff_result") == "done" } } }
        val note = compact(buildJsonObject {
            put("handoff_result", "done")
            answer?.text("handoff_answer")?.takeIf { it in HandoffAnswers.ALL }?.let { put("answer", it) }
            answer?.int("handoff_index")?.takeIf { it in 0..3 }?.let { put("index", it) }
        })
        val auto = answer?.text("handoff_by") == "auto"
        return ToolOutput(out.content + ToolOutput.textBlock(note) + ToolOutput.textBlock(nextAfterDone(answer?.text("handoff_answer")) + if (auto) " " + Texts.HANDOFF_AUTO_AGAIN else ""), out.isError, out.quiet)
    }

    private fun packOk(route: ToolRoute.Core, r: CoreResult.Ok): ToolOutput {
        val cmd = route.command
        val o = parse(r.json)
        // ── "정상 결과 + 표식" → 오류·안내(4.2.1) ──
        if (cmd in selectorCommands && o.flag("ambiguous_selector")) {
            return errorWithExternal(ErrorCodes.AMBIGUOUS_SELECTOR, null, JsonObject(mapOf("candidates" to (o["candidates"] ?: JsonArray(emptyList())))))
        }
        if (cmd == C.PLAN && o.flag("plan_rejected")) {
            val key = o.text("key")?.take(40) ?: "?"
            val reason = o.text("reason")?.take(40) ?: "?"
            return error(ErrorCodes.PLAN_REJECTED, "$key: $reason")
        }
        if ((cmd == C.PLAN || cmd == C.OPEN_APP) && o.flag("ambiguous")) {
            return errorWithExternal(ErrorCodes.APP_AMBIGUOUS, null, JsonObject(mapOf("candidates" to (o["candidates"] ?: JsonArray(emptyList())))))
        }
        if (cmd in screenReads) {
            if (o.flag("hidden_screen")) return hiddenScreen(o)
            // 설계서 4.2.1 "정상 결과 + 표식으로 오는 오류" — 읽지 못한 것이므로 오류로 낸다(검수 L-5). 코어의 message·hint는 detail로.
            if (o.flag("claude_app_foreground")) {
                return error(ErrorCodes.CLAUDE_APP_FOREGROUND, listOfNotNull(o.text("message"), o.text("hint")).joinToString(" ").ifBlank { null })
            }
        }
        if (cmd == C.SCREENSHOT) return screenshot(o, r)
        // alpha.6: 화면 저장은 읽기 도구와 같은 "가려진 화면" 표식을 쓰고, 저장되면 사진이 아니라 저장 사실만 알린다
        if (cmd == C.CAPTURE) {
            if (o.flag("hidden_screen")) return hiddenScreen(o)
            if (o.flag("saved")) return ToolOutput.text(compact(o), Texts.CAPTURE_SAVED)
        }
        // alpha.6: 넘겨주기 done(사람이 끝냄·저절로 이어감·묻기 답)에는 :mcp가 다음 할 일 줄을 붙인다(A6-FR-016)
        if (cmd == C.HANDOFF && o.text("handoff") == "done") {
            val auto = o.text("by") == "auto"
            return ToolOutput.text(compact(o), nextAfterDone(o.text("answer")) + if (auto) " " + Texts.HANDOFF_AUTO_AGAIN else "")
        }
        if (cmd in actionCommands && o.flag("no_nodes")) return ToolOutput.text(compact(o), Texts.NO_NODES_NOTE)
        // 넘겨주기: 아직 사람 차례(waiting)인 응답은 접근 기록에 쓰지 않는다(되풀이 호출이 줄을 만들지 않게, H-FR-027)
        if (cmd == C.HANDOFF && o.text("handoff") == "waiting") return ToolOutput(listOf(ToolOutput.textBlock(compact(o))), quiet = true)
        val external = cmd in externalCommands || (cmd == C.MEDIA && (route.args["action"] as? JsonPrimitive)?.contentOrNull == "now_playing")
        val out = ToolOutput.text(if (external) wrapExternal(o) else compact(o))
        // 개발자 옵션 안내(15번): 폰이 정확히 이 낱말을 실었을 때만, 폰이 만든 고정 평문 블록을 따로 덧붙인다(외부 글 머리말 밖)
        if (cmd in warnCommands && o.text("warning") == DEVELOPER_OPTIONS_WARNING) return ToolOutput(out.content + ToolOutput.textBlock(Texts.DEVELOPER_OPTIONS_ON), out.isError, out.quiet)
        return out
    }

    /** 답(yes·no·choice)이 있으면 그 답을 쓰라는 안내, 없으면(사람이 끝냄·self·auto) 이어서 하라는 안내. 승인이 아니라는 말은 두 안내에 다 있다. */
    private fun nextAfterDone(answer: String?): String =
        if (answer == HandoffAnswers.YES || answer == HandoffAnswers.NO || answer == HandoffAnswers.CHOICE) Texts.HANDOFF_ANSWER_NEXT else Texts.HANDOFF_DONE_NEXT

    /** 읽기 결과의 가려짐(`hidden_screen`): 일반 문장 + 닫힌 목록 안의 `reason`이 있을 때만 `reason:`·`next:` 두 줄. */
    private fun hiddenScreen(o: JsonObject): ToolOutput {
        val cause = o.text("reason")?.takeIf { it in DenyCauses.ALL }
        if (o.flag("retry_soon") && cause == DenyCauses.POLICY) return ToolOutput.text(Texts.HIDDEN_BRIEFLY)
        return ToolOutput.text(Texts.HIDDEN_SCREEN + causeLines(cause))
    }

    private fun causeLines(cause: String?): String = if (cause == null) "" else "\nreason: $cause\nnext: ${Texts.CAUSE_HELP.getValue(cause)}"

    /** wait 결과와 이어서 읽은 화면을 하나로(설계서 4.2.1). 화면이 오류·표식이면 그쪽만 포장한다. */
    fun packWaitThen(then: ToolRoute.Core, wait: CoreResult.Ok, after: CoreResult): ToolOutput =
        withHandoffResult(listOf(wait), packWaitThenInner(then, wait, after))

    private fun packWaitThenInner(then: ToolRoute.Core, wait: CoreResult.Ok, after: CoreResult): ToolOutput {
        if (after !is CoreResult.Ok) return pack(then, after)
        val read = pack(then, after)
        val a = parse(after.json)
        val marker = a.flag("hidden_screen") || a.flag("claude_app_foreground")
        if (marker) return read
        val w = parse(wait.json)
        return if (then.command == C.SCREENSHOT) {
            withAppNames(appNames(wait), ToolOutput(listOf(ToolOutput.textBlock("wait: " + compact(JsonObject(w - NAME_KEYS)))) + read.content, read.isError))
        } else {
            ToolOutput.text(wrapExternal(JsonObject(mapOf("wait" to w, "screen" to a))))
        }
    }

    /** wait만으로 끝나는 경우(찾지 못함·표식·오류). */
    fun waitNeedsFollowUp(wait: CoreResult): Boolean {
        if (wait !is CoreResult.Ok) return false
        val o = parse(wait.json)
        return o.flag("found") && !o.flag("hidden_screen") && !o.flag("claude_app_foreground")
    }

    fun status(statusJson: String, connection: JsonObject): ToolOutput =
        ToolOutput.text(wrapExternal(buildJsonObject {
            put("phone", runCatching { Json.parseToJsonElement(statusJson) }.getOrElse { JsonPrimitive(statusJson) })
            put("connection", connection)
        }))

    fun pending(ticket: String): ToolOutput =
        ToolOutput.text(compact(buildJsonObject { put("pending", true); put("ticket", ticket); put("hint", Texts.PENDING_HINT) }))

    /** [press]: 누르기가 나갔는지(닫힌 값). 값에 맞는 고정 글을 한 줄로 붙인다. */
    fun error(code: String, detail: String?, press: String? = null): ToolOutput {
        val pressLine = Texts.PRESS_HELP[press]?.let { "\npress: $press. $it" }.orEmpty()
        // 11번: 폰이 정확히 `reason=<닫힌 목록의 값>`만 보냈을 때는 detail 대신 reason·next 두 줄. 그 밖의 모양(목록 밖 값·줄바꿈 섞임)은 지금처럼 detail로.
        val cause = if (code == ErrorCodes.DENIED_BY_POLICY) DenyCauses.parse(detail) else null
        if (cause != null) return ToolOutput.text("$code: ${Texts.help(code)}" + causeLines(cause) + pressLine, isError = true)
        val d = detail?.let(::cleanDetail)?.takeIf { it.isNotEmpty() }
        // 카드 글 검사에 걸렸으면 한 번에 고쳐 쓰도록 되는 것과 안 되는 것을 알린다(검사는 그대로)
        val next = if (code == ErrorCodes.BAD_ARGS && d != null && Texts.CARD_TEXT_REJECTS.any { it in d }) "\nnext: ${Texts.CARD_TEXT_HELP}" else ""
        return ToolOutput.text("$code: ${Texts.help(code)}" + next + (if (d != null) "\ndetail: $d" else "") + pressLine, isError = true)
    }

    private fun errorWithExternal(code: String, detail: String?, external: JsonObject): ToolOutput {
        val e = error(code, detail)
        return ToolOutput(e.content + ToolOutput.textBlock(wrapExternal(external)), isError = true)
    }

    private fun screenshot(o: JsonObject, r: CoreResult.Ok): ToolOutput {
        val img = r.image ?: return ToolOutput.text(wrapExternal(o))
        val image = buildJsonObject {
            put("type", "image")
            put("data", Base64.getEncoder().encodeToString(img.jpeg))
            put("mimeType", "image/jpeg")
        }
        return ToolOutput(listOf(image, ToolOutput.textBlock(screenshotNote(o, img.width, img.height))))
    }

    /** 사진 크기·제스처 좌표 기준 크기·환산 비율·가린 창(옛 bridge `phone_screenshot` 안내, 숫자만). */
    private fun screenshotNote(o: JsonObject, imgW: Int, imgH: Int): String {
        val w = o.int("width") ?: imgW
        val h = o.int("height") ?: imgH
        val sw = o.int("screen_width")
        val sh = o.int("screen_height")
        val sb = StringBuilder("Screenshot ${w}x$h. To tap or swipe a point in this image, pass its x,y with coords=image.")
        if (sw != null && sh != null && w > 0) {
            if (o.flag("cropped")) sb.append(" Cropped (split screen): use coords=image; the ratio alone does not apply.")
            else sb.append(" (Screen coordinates ${sw}x$sh; ratio ${"%.3f".format(java.util.Locale.ROOT, sw.toDouble() / w)}.)")
        } else if (o.flag("cropped")) sb.append(" Cropped (split screen): use coords=image; the ratio alone does not apply.")
        (o["masked"] as? JsonObject)?.let { m ->
            sb.append(" Masked windows: Claude ${m.int("claude") ?: 0}, Errandy ${m.int("own") ?: 0}, keyboard ${m.int("keyboard") ?: 0}.")
            if (m.flag("keyboard_unknown")) sb.append(" Keyboard state unknown, not masked.")
        }
        return sb.toString()
    }

    fun wrapExternal(e: JsonElement): String {
        val n = nonce()
        return Texts.externalHeader(n) + "\n" + compact(e) + "\n" + Texts.externalFooter(n)
    }

    companion object {
        private val NAME_KEYS = setOf(BlockedInfo.APPS, BlockedInfo.BOUNCED_APPS)
        private val rnd = SecureRandom()
        fun randomNonce(): String = buildString { repeat(4) { append("%02x".format(rnd.nextInt(256))) } }

        fun compact(e: JsonElement): String = e.toString()

        fun parse(json: String): JsonObject =
            runCatching { Json.parseToJsonElement(json).jsonObject }.getOrElse { JsonObject(mapOf("raw" to JsonPrimitive(json))) }

        /** 폰이 보낸 짧은 설명: 제어문자 지우고 [MAX_DETAIL]자. 옛 bridge는 160자였으나 영어 안내문(M4)이 한국어보다 길어 message+hint가 잘려 hint가 사라지므로 300자로 늘렸다. */
        const val MAX_DETAIL = 300

        /** 폰이 개발자 옵션·USB 디버깅 켜짐을 알리는 닫힌 낱말(`open_app`·`allow_apps` 결과의 `warning`). */
        const val DEVELOPER_OPTIONS_WARNING = "developer_options_on"

        fun cleanDetail(d: String): String =
            d.replace(Regex("[\\x00-\\x1f\\x7f\\u2028\\u2029]"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_DETAIL)
    }
}

private fun JsonObject.flag(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.text(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
