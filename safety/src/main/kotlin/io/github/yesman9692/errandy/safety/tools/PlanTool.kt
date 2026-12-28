package io.github.yesman9692.errandy.safety.tools

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.tools.screen.PayMatch
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.MoneyTap
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PlanGrant
import io.github.yesman9692.errandy.safety.policy.PlanItem
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.PlanItemKind
import io.github.yesman9692.errandy.safety.text.Headed
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.MoneyText
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.policy.PlanSheet
import io.github.yesman9692.errandy.safety.policy.PlanView
import io.github.yesman9692.errandy.safety.policy.PlanSpec
import io.github.yesman9692.errandy.safety.policy.NoWindowIssue
import io.github.yesman9692.errandy.safety.policy.PlanStart
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.SendLine
import org.json.JSONArray
import org.json.JSONObject

/** 계획서의 앱 이름 해석 결과 (`phone_open_app`과 같은 방식 - 5.17). 못 찾은 앱은 [NotFound], 이름이 정확히 맞는 완전 차단·보호 앱은 [Blocked]다. */
sealed class AppRes {
    class Found(val pkg: String, val label: String) : AppRes()
    object NotFound : AppRes()
    /** 그 이름의 앱이 있지만 사용자가 허용하지 않았다(2026-12-26 결정으로 "없음"과 나눔). */
    object Blocked : AppRes()
    class Ambiguous(val candidates: List<Pair<String, String>>) : AppRes()
    /** 자동화 앱(루틴·스마트홈): 작업 승인에 넣을 수 없다(plan_rejected app_not_grantable) */
    object NotGrantable : AppRes()
}

/** `phone_plan` 입력 검사(순수 함수, 5.17 "도구 입력"). 정의에 없는 키가 하나라도 있거나 한도를 넘으면 폰에 창을 띄우지 않고 거부한다. */
object PlanSchema {
    class PayReq(val app: String, val max: MoneyValue, val count: Int, val to: String? = null)
    class SendReq(val app: String, val to: String?, val count: Int, val text: String? = null)
    class CountReq(val app: String, val count: Int)
    class CallReq(val to: String, val count: Int)
    class Request(
        val title: String, val steps: List<String>, val apps: List<String>,
        val pay: PayReq?, val send: List<SendReq>, val post: CountReq?, val delete: CountReq?,
        /** V-FR-054: 돈(송금)·설치·통화. 계획서 창에 경고 색 줄로 따로 보인다. */
        val money: PayReq? = null, val install: CountReq? = null, val call: List<CallReq> = emptyList(),
    )

    sealed class Parsed {
        class Ok(val req: Request) : Parsed()
        /** [key]: 어느 키인지(PC에 알려 준다). [why]: 닫힌 사유. */
        class Rejected(val key: String, val why: String) : Parsed()
    }

    const val TITLE_MAX = 40
    const val STEP_MAX = 80
    const val STEPS_MAX = 10
    const val APPS_MAX = 3
    const val SEND_LINES_MAX = 3
    const val NAME_MAX = 80
    const val CALL_LINES_MAX = 3
    const val TEXT_MAX = 300

    /** SA-FR-11: 제어 문자(줄바꿈 제외)와 글 방향을 바꾸는 문자. 이모지 결합 문자(ZWJ)는 둔다. */
    private fun badTextChar(c: Char): Boolean = (Character.isISOControl(c) && c != '\n') ||
        c == '\u061C' || c == '\u200E' || c == '\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'
    /** 돈 줄의 받는 분·받는 곳 검사(`pay.to`·`money.to` 같은 규칙). */
    private fun badPayee(to: String): Boolean = to.isEmpty() || to.length > PayMatch.MAX_LEN || to.any { badTextChar(it) || it.code == 10 }
    private val TOP_KEYS = setOf("title", "steps", "apps", "pay", "send", "post", "delete", "money", "install", "call")

    private fun rej(key: String, why: String) = Parsed.Rejected(key, why)

    private sealed class Limit {
        class Ok(val value: MoneyValue) : Limit()
        class Bad(val why: Parsed.Rejected) : Limit()
    }

    /** `max`의 꼴이 틀렸을 때의 까닭: Claude가 다음에 맞게 적을 수 있게 올바른 꼴을 알려 준다. */
    private const val PLAIN_NUMBER = "plain_number_like_75000_not_75.000"

    /** 계획의 한도 `max`·`currency`(20.1). 글과 정수만 받는다. 0은 한도가 될 수 없다. */
    private fun JSONObject.limitOf(line: String): Limit {
        fun bad(k: String, why: String) = Limit.Bad(rej("$line.$k", why))
        if (!has("max") || isNull("max")) return bad("max", "required")
        val amount = MoneyValue.amountOf(when (val v = opt("max")) { is String -> v; is Int, is Long -> v.toString(); else -> null }) ?: return bad("max", PLAIN_NUMBER)
        if (amount.signum() <= 0) return bad("max", "limit")
        if (!has("currency") || isNull("currency")) return bad("currency", "required")
        val currency = MoneyValue.currencyOf(opt("currency") as? String) ?: return bad("currency", "bad")
        if (!MoneyValue.fits(amount, currency)) return bad("max", PLAIN_NUMBER)
        return Limit.Ok(MoneyValue(amount, currency))
    }

    private fun JSONObject.int(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return when (val v = get(key)) { is Int -> v; is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else Int.MAX_VALUE; else -> Int.MIN_VALUE }
    }
    private fun JSONObject.long(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val v = get(key)) { is Int -> v.toLong(); is Long -> v; else -> Long.MIN_VALUE }
    }

    /**
     * @param sendWithoutRecipient K31: 켜져 있으면 `send` 줄의 `to`를 비워도 된다(V-FR-030). 꺼져 있으면(기본) `to` 필수.
     */
    fun parse(args: JSONObject, sendWithoutRecipient: Boolean = false): Parsed {
        val keys = args.keys().asSequence().toList()
        keys.firstOrNull { it !in TOP_KEYS }?.let { return rej(it, "unknown_key") }
        // 제목·단계 (사람용 글)
        val title = (args.opt("title") as? String)?.trim()
        if (title.isNullOrEmpty()) return rej("title", "required")
        if (title.length > TITLE_MAX) return rej("title", "too_long")
        val stepsArr = args.opt("steps") as? JSONArray ?: return rej("steps", "required")
        if (stepsArr.length() !in 1..STEPS_MAX) return rej("steps", "count")
        val steps = ArrayList<String>()
        for (i in 0 until stepsArr.length()) {
            val s = (stepsArr.opt(i) as? String)?.trim() ?: return rej("steps", "not_string")
            if (s.isEmpty()) return rej("steps", "empty")
            if (s.length > STEP_MAX) return rej("steps", "too_long")
            steps += s
        }
        // 허용 앱
        val appsArr = args.opt("apps") as? JSONArray ?: return rej("apps", "required")
        if (appsArr.length() !in 1..APPS_MAX) return rej("apps", "count")
        val apps = ArrayList<String>()
        for (i in 0 until appsArr.length()) {
            val a = (appsArr.opt(i) as? String)?.trim() ?: return rej("apps", "not_string")
            if (a.isEmpty() || a.length > NAME_MAX) return rej("apps", "bad_name")
            apps += a
        }
        // 범위 필드
        var pay: PayReq? = null
        if (args.has("pay") && !args.isNull("pay")) {
            val o = args.opt("pay") as? JSONObject ?: return rej("pay", "not_object")
            if (o.has("max_krw")) return rej("pay.max_krw", "use_max_and_currency")
            o.keys().asSequence().firstOrNull { it !in setOf("app", "max", "currency", "count", "to") }?.let { return rej("pay.$it", "unknown_key") }
            val app = (o.opt("app") as? String)?.trim()
            if (app.isNullOrEmpty() || app.length > NAME_MAX) return rej("pay.app", "required")
            val max = when (val m = o.limitOf("pay")) { is Limit.Bad -> return m.why; is Limit.Ok -> m.value }
            val count = if (o.has("count")) (o.int("count") ?: return rej("pay.count", "bad")) else 1
            if (count !in 1..3) return rej("pay.count", "limit")
            var to: String? = null
            if (o.has("to") && !o.isNull("to")) {
                to = (o.opt("to") as? String)?.trim() ?: return rej("pay.to", "not_string")
                if (badPayee(to)) return rej("pay.to", "bad")
            }
            pay = PayReq(app, max, count, to)
        }
        val send = ArrayList<SendReq>()
        if (args.has("send") && !args.isNull("send")) {
            val arr = args.opt("send") as? JSONArray ?: return rej("send", "not_array")
            if (arr.length() !in 1..SEND_LINES_MAX) return rej("send", "count")
            for (i in 0 until arr.length()) {
                val o = arr.opt(i) as? JSONObject ?: return rej("send", "not_object")
                o.keys().asSequence().firstOrNull { it !in setOf("app", "to", "count", "text") }?.let { return rej("send.$it", "unknown_key") }
                val app = (o.opt("app") as? String)?.trim()
                if (app.isNullOrEmpty() || app.length > NAME_MAX) return rej("send.app", "required")
                var to: String? = null
                if (o.has("to") && !o.isNull("to")) {
                    to = (o.opt("to") as? String)?.trim() ?: return rej("send.to", "not_string")
                    if (to.isEmpty() || to.length > TITLE_MAX) return rej("send.to", "bad")
                }
                if (to == null && !sendWithoutRecipient) return rej("send", "to_required") // V-FR-030: 받는 사람 필수(K31로만 풀림)
                val count = if (o.has("count")) (o.int("count") ?: return rej("send.count", "bad")) else 1
                if (count !in 1..5) return rej("send.count", "limit")
                var text: String? = null
                if (o.has("text") && !o.isNull("text")) {
                    val raw = (o.opt("text") as? String)?.replace("\r\n", "\n") ?: return rej("send.text", "not_string")
                    if (raw.any(::badTextChar)) return rej("send.text", "text_chars")
                    val t = SendText.normalize(raw)
                    if (t.isEmpty()) return rej("send.text", "empty")
                    if (t.codePointCount(0, t.length) > TEXT_MAX) return rej("send.text", "too_long")
                    if (count != 1) return rej("send.count", "text_count")
                    text = t
                }
                send += SendReq(app, to, count, text)
            }
        }
        fun countReq(key: String, maxCount: Int): CountReq? {
            if (!args.has(key) || args.isNull(key)) return null
            val o = args.opt(key) as? JSONObject ?: throw IllegalArgumentException("$key|not_object")
            o.keys().asSequence().firstOrNull { it !in setOf("app", "count") }?.let { throw IllegalArgumentException("$key.$it|unknown_key") }
            val app = (o.opt("app") as? String)?.trim()
            if (app.isNullOrEmpty() || app.length > NAME_MAX) throw IllegalArgumentException("$key.app|required")
            val count = if (o.has("count")) (o.int("count") ?: throw IllegalArgumentException("$key.count|bad")) else 1
            if (count !in 1..maxCount) throw IllegalArgumentException("$key.count|limit")
            return CountReq(app, count)
        }
        val post: CountReq?
        val delete: CountReq?
        try { post = countReq("post", 3); delete = countReq("delete", 10) } catch (e: IllegalArgumentException) {
            val (k, w) = (e.message ?: "?|bad").split("|", limit = 2)
            return rej(k, w)
        }
        // V-FR-054: 돈(송금)은 1회·계획에 적은 상한, 설치는 스토어 1~2회, 통화는 받는 사람 필수 1~3회
        var money: PayReq? = null
        if (args.has("money") && !args.isNull("money")) {
            val o = args.opt("money") as? JSONObject ?: return rej("money", "not_object")
            if (o.has("max_krw")) return rej("money.max_krw", "use_max_and_currency")
            o.keys().asSequence().firstOrNull { it !in setOf("app", "max", "currency", "count", "to") }?.let { return rej("money.$it", "unknown_key") }
            val app = (o.opt("app") as? String)?.trim()
            if (app.isNullOrEmpty() || app.length > NAME_MAX) return rej("money.app", "required")
            val max = when (val m = o.limitOf("money")) { is Limit.Bad -> return m.why; is Limit.Ok -> m.value }
            val count = if (o.has("count")) (o.int("count") ?: return rej("money.count", "bad")) else 1
            if (count != 1) return rej("money.count", "limit")
            var to: String? = null
            if (o.has("to") && !o.isNull("to")) {
                to = (o.opt("to") as? String)?.trim() ?: return rej("money.to", "not_string")
                if (badPayee(to)) return rej("money.to", "bad")
            }
            money = PayReq(app, max, count, to)
        }
        var install: CountReq? = null
        if (args.has("install") && !args.isNull("install")) {
            val o = args.opt("install") as? JSONObject ?: return rej("install", "not_object")
            o.keys().asSequence().firstOrNull { it !in setOf("store_app", "count") }?.let { return rej("install.$it", "unknown_key") }
            val app = (o.opt("store_app") as? String)?.trim()
            if (app.isNullOrEmpty() || app.length > NAME_MAX) return rej("install.store_app", "required")
            val count = if (o.has("count")) (o.int("count") ?: return rej("install.count", "bad")) else 1
            if (count !in 1..2) return rej("install.count", "limit")
            install = CountReq(app, count)
        }
        val call = ArrayList<CallReq>()
        if (args.has("call") && !args.isNull("call")) {
            val arr = args.opt("call") as? JSONArray ?: return rej("call", "not_array")
            if (arr.length() !in 1..CALL_LINES_MAX) return rej("call", "count")
            for (i in 0 until arr.length()) {
                val o = arr.opt(i) as? JSONObject ?: return rej("call", "not_object")
                o.keys().asSequence().firstOrNull { it !in setOf("to", "count") }?.let { return rej("call.$it", "unknown_key") }
                if (!o.has("to") || o.isNull("to")) return rej("call", "to_required")
                val to = (o.opt("to") as? String)?.trim() ?: return rej("call.to", "not_string")
                if (to.isEmpty() || to.length > TITLE_MAX) return rej("call.to", "bad")
                val count = if (o.has("count")) (o.int("count") ?: return rej("call.count", "bad")) else 1
                if (count !in 1..3) return rej("call.count", "limit")
                call += CallReq(to, count)
            }
        }
        // 하나는 있어야 한다 - 폰 안 조작은 원래 묻지 않으므로 미리 승인할 것이 없다
        if (pay == null && send.isEmpty() && post == null && delete == null && money == null && install == null && call.isEmpty()) return rej("scope", "empty")
        return Parsed.Ok(Request(title, steps, apps, pay, send, post, delete, money, install, call))
    }
}

/**
 * `phone_plan` - 계획 미리 승인 (5.17, FR-056~057). 화면을 읽거나 건드리지 않는 직행 등급으로 등록된다.
 * 범위는 정해진 필드만 받고, 폰이 자기가 해석한 값(앱 이름·금액·횟수)으로 계획서를 다시 써서 보여 준다 - Claude가 쓴 글은 "참고용" 칸에만 들어간다.
 * 생체인증을 통과하면 [PlanGrant] 하나가 발급된다(요청한 MCP 창구에만 적용).
 */
class PlanTool(
    private val engine: PolicyEngine,
    private val resolver: (String) -> AppRes,
    private val clock: () -> Long = System::currentTimeMillis,
) : PhoneTool, FixedErrorDetail { // 오류 설명은 화면을 못 읽는 까닭 하나뿐(L-24)
    override val name = "phone_plan"
    override val tier = Tier.DIRECT

    private fun err(code: String) = ToolResult(false, error = code)

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
        // 속도 제한·꺼 둔 도구·정지 같은 앞 단계(5.17 순서 1)
        when (val d = engine.check(ActionRequest(name, null, Risk.LOW_WRITE, "plan request"))) {
            is Decision.Deny -> return err(d.reason)
            else -> {}
        }
        // SA-FR-151: 보기만(K30, 단계 1 포함)이면 작업 승인을 쓸 수 없다. 전체 권한이면 늘 쓸 수 있다
        if (engine.knobs.planMinutes == null) return err(ErrorCodes.PLAN_DISABLED)
        // 인증을 받을 수 없고, 잠기면 작업 승인이 없어지므로 잠금 중에는 거부한다(DIRECT 등급은 preflight가 잠금을 보지 않는다)
        if (engine.deviceLockedNow() && !engine.unreadableOnly() && engine.wake?.wakeToWork() == true) {
            (engine.preflight(name, tier, args) as? io.github.yesman9692.errandy.safety.policy.Preflight.Reject)?.let { return err(it.code) } // 깨우는 사이의 정지·일시정지
        }
        if (engine.deviceLockedNow()) return if (engine.unreadableOnly()) ToolResult(false, JSONObject().put("message", io.github.yesman9692.errandy.contracts.DenyCauses.detail(io.github.yesman9692.errandy.contracts.DenyCauses.SCREEN_UNAVAILABLE)), ErrorCodes.DENIED_BY_POLICY) else err(ErrorCodes.LOCKED)
        if (engine.planCooldownActive()) return err(ErrorCodes.PLAN_COOLDOWN)
        if (engine.commandChannel.isEmpty()) return rejected("ch", "no_channel")

        val req = when (val p = PlanSchema.parse(args, engine.knobs.sendWithoutRecipient)) {
            is PlanSchema.Parsed.Rejected -> return rejected(p.key, p.why)
            is PlanSchema.Parsed.Ok -> p.req
        }
        // 단계 1·K36=끔이면 돈은, K35=켬이면 설치·전화는 계획에도 못 넣는다(turned_off - 넘겨주지 않는다)
        if (engine.knobs.get(Knob.K36) == "off") {
            val k = when { req.pay != null -> "pay"; req.money != null -> "money"; else -> null }
            if (k != null) return rejected(k, "turned_off")
        }
        if (engine.knobs.installCallBlocked) {
            val k = when { req.install != null -> "install"; req.call.isNotEmpty() -> "call"; else -> null }
            if (k != null) return rejected(k, "turned_off")
        }

        // 앱 해석: 이름이 같아도 앱마다 한 번만 풀어서 쓴다
        val resolved = HashMap<String, AppRes.Found>()
        val names = LinkedHashSet<String>().apply {
            addAll(req.apps); req.pay?.let { add(it.app) }; req.send.forEach { add(it.app) }; req.post?.let { add(it.app) }; req.delete?.let { add(it.app) }
            req.money?.let { add(it.app) }; req.install?.let { add(it.app) }
        }
        for (n in names) {
            when (val r = resolver(n)) {
                is AppRes.Found -> resolved[n] = r
                AppRes.NotFound -> return err(io.github.yesman9692.errandy.safety.tools.screen.ErrorCode.APP_NOT_FOUND)
                AppRes.Blocked -> return err(io.github.yesman9692.errandy.safety.tools.screen.ErrorCode.APP_BLOCKED)
                is AppRes.Ambiguous -> return ambiguous(r)
                AppRes.NotGrantable -> return rejected("apps", "app_not_grantable")
            }
            if (!engine.isOperable(resolved[n]!!.pkg)) return rejected("apps", "app_not_allowed") // 앱 허용 목록 밖
        }
        val allowed = req.apps.map { PackageNames.normalize(resolved[it]!!.pkg)!! }.toSet()
        fun pkgOf(name: String, key: String): String {
            val p = PackageNames.normalize(resolved[name]!!.pkg)!!
            if (p !in allowed) throw IllegalArgumentException(key)
            return resolved[name]!!.pkg
        }
        // SA-FR-19: 한 대화방에 글 정한 줄과 미정인 줄을 섞거나, 글 정한 줄이 있는 앱에 받는 사람 없는 줄을 두지 못한다
        for ((_, lines) in req.send.groupBy { PackageNames.normalize(resolved[it.app]!!.pkg) }) {
            if (lines.none { it.text != null }) continue
            if (lines.any { it.to == null }) return rejected("send", "text_mixed")
            if (lines.groupBy { PlanGrant.normRecipient(it.to) }.values.any { g -> g.any { it.text != null } && g.any { it.text == null } }) return rejected("send", "text_mixed")
        }
        // SA-FR-95·96·98: 마지막 단추를 누가 누르나
        val finalTap = engine.knobs.get(Knob.K36)
        val moneyPkgs = listOfNotNull(req.pay?.app, req.money?.app).map { resolved[it]!!.pkg }
        val moneyTap = when {
            moneyPkgs.isEmpty() -> MoneyTap.NONE
            finalTap == "user" -> MoneyTap.USER
            finalTap == "errandy_in_plan" -> MoneyTap.IN_PLAN
            else -> MoneyTap.RANDY
        }
        val spec: PlanSpec
        try {
            spec = PlanSpec(
                apps = allowed.toList(),
                payPkg = req.pay?.let { pkgOf(it.app, "pay.app") }, payMax = req.pay?.max, payCount = req.pay?.count ?: 0, payTo = req.pay?.to,
                send = req.send.map { SendLine(pkgOf(it.app, "send.app"), it.to, it.count, it.text) },
                postPkg = req.post?.let { pkgOf(it.app, "post.app") }, postCount = req.post?.count ?: 0,
                deletePkg = req.delete?.let { pkgOf(it.app, "delete.app") }, deleteCount = req.delete?.count ?: 0,
                moneyPkg = req.money?.let { pkgOf(it.app, "money.app") }, moneyMax = req.money?.max, moneyCount = req.money?.count ?: 0, moneyTo = req.money?.to,
                installPkg = req.install?.let { pkgOf(it.app, "install.store_app") }, installCount = req.install?.count ?: 0,
                call = req.call.map { SendLine(allowed.first(), it.to, it.count) },
                labels = resolved.values.associate { it.pkg to sanitize(it.label, 40) },
            )
        } catch (e: IllegalArgumentException) {
            return rejected(e.message ?: "apps", "app_not_in_apps") // 범위 줄의 앱은 apps 안에 있어야 한다
        }

        val granted = spec
        val channel = engine.commandChannel
        val born = engine.generation(channel)
        var start = engine.planStartAsk()
        // 13.3: 시작 지문을 껐으면 창과 지문만 건너뛴다(위의 검사는 모두 거쳤다)
        if (start == PlanStart.NO_WINDOW) {
            val grant = PlanGrant(granted, channel, clock())
            when (engine.issuePlanWithoutWindow(grant, born)) {
                NoWindowIssue.ISSUED -> return grantedResult(grant)
                NoWindowIssue.REFUSED -> return err(ErrorCodes.APPROVAL_DENIED)
                NoWindowIssue.NEEDS_WINDOW -> start = PlanStart.ASK_AGAIN
            }
        }
        val sheet = buildSheet(req, spec, resolved, moneyTap, replacing = engine.livePlan()?.channel == channel, askingAgain = start == PlanStart.ASK_AGAIN)
        val res = engine.requestPlanApproval(sheet)
        return when (res) {
            ApprovalResult.APPROVED -> {
                val grant = PlanGrant(granted, channel, clock())
                if (!engine.issuePlan(grant, born)) return err(ErrorCodes.APPROVAL_DENIED) // SA-FR-52: 창이 떠 있는 동안 끝나는 일이 있었다
                grantedResult(grant)
            }
            ApprovalResult.TIMEOUT -> err(ErrorCodes.APPROVAL_TIMEOUT)
            ApprovalResult.DENIED -> err(ErrorCodes.APPROVAL_DENIED)
        }
    }

    private fun grantedResult(grant: PlanGrant) =
        ToolResult(true, JSONObject().put("granted", true).put("expires_in_s", grant.secondsLeft(clock())).put("scope", grant.scopeJson()))

    /** 오류 응답에는 내용이 실리지 않으므로 ok 결과에 표식을 실어 MCP 창구가 plan_rejected 오류로 바꾼다(`ambiguousApps`와 같은 방식). */
    private fun rejected(key: String, why: String) = ToolResult(true, JSONObject().put("plan_rejected", true).put("key", key).put("reason", why).also {
        // 미리 승인할 것이 없으면 계획 없이 시작하라고 알려 준다(기획서 7.1: 안내 4번과 부딪치지 않게)
        if (key == "scope" && why == "empty") it.put("message", "Nothing to approve here: start without a plan.")
        if (why == "app_not_allowed") it.put("message", "Not allowed yet. If the user's errand needs it, ask once first: phone_settings request allow_apps. Not for bank, payment or sign-in apps.")
    })

    private fun ambiguous(a: AppRes.Ambiguous): ToolResult {
        val arr = JSONArray()
        a.candidates.take(8).forEach { arr.put(JSONObject().put("app", it.second).put("package", it.first)) }
        return ToolResult(true, JSONObject().put("ambiguous", true).put("candidates", arr).put("message", "Several apps match that name. Specify it again with package"))
    }

    // ---------------- 계획서 화면의 글 ----------------

    private fun buildSheet(
        req: PlanSchema.Request, spec: PlanSpec, resolved: Map<String, AppRes.Found>,
        moneyTap: MoneyTap, replacing: Boolean, askingAgain: Boolean,
    ): PlanSheet {
        fun label(pkg: String): String = resolved.values.firstOrNull { PackageNames.normalize(it.pkg) == PackageNames.normalize(pkg) }?.label ?: pkg
        val lines = ArrayList<Text>()
        lines += TextRef(R.string.safety_plan_apps, spec.apps.joinToString(", ") { sanitize(label(it), 40) })
        lines += if (spec.payPkg != null) TextRef.plural(R.plurals.safety_plan_pay, spec.payCount, sanitize(label(spec.payPkg), 40), MoneyText(spec.payMax!!), spec.payCount) else TextRef(R.string.safety_plan_pay_none)
        val warnings = ArrayList<Text>()
        if (spec.send.isEmpty()) lines += TextRef(R.string.safety_plan_send_none) else {
            spec.send.forEach { s ->
                lines += if (s.to != null) TextRef.plural(R.plurals.safety_plan_send_to, s.count, sanitize(label(s.pkg), 40), sanitize(s.to, 40), s.count)
                else TextRef.plural(R.plurals.safety_plan_send_any, s.count, sanitize(label(s.pkg), 40), s.count)
                s.text?.let { lines += Raw("「$it」") } // SA-FR-12: 전문 그대로(줄이지 않는다)
                if (s.to == null) warnings += Headed(TextRef(R.string.safety_plan_warn_any_recipient_head), TextRef(R.string.safety_plan_warn_any_recipient_rest, sanitize(label(s.pkg), 40)))
            }
        }
        if (spec.send.any { it.to != null }) lines += TextRef(R.string.safety_plan_recipient_check)
        lines += if (spec.postPkg != null) TextRef.plural(R.plurals.safety_plan_post, spec.postCount, sanitize(label(spec.postPkg), 40), spec.postCount) else TextRef(R.string.safety_plan_post_none)
        lines += if (spec.deletePkg != null) TextRef.plural(R.plurals.safety_plan_delete, spec.deleteCount, sanitize(label(spec.deletePkg), 40), spec.deleteCount) else TextRef(R.string.safety_plan_delete_none)
        lines += TextRef(R.string.safety_plan_valid)
        // V-FR-054: 돈·설치·통화는 경고 색 줄로 따로(폰이 만든 글)
        val red = ArrayList<Text>()
        if (spec.moneyPkg != null) red += TextRef.plural(R.plurals.safety_plan_money, spec.moneyCount, sanitize(label(spec.moneyPkg), 40), MoneyText(spec.moneyMax!!), spec.moneyCount)
        if (spec.installPkg != null) red += TextRef.plural(R.plurals.safety_plan_install, spec.installCount, sanitize(label(spec.installPkg), 40), spec.installCount)
        spec.call.forEach { c -> red += TextRef.plural(R.plurals.safety_plan_call, c.count, sanitize(c.to ?: "", 40), c.count) }
        if (spec.call.isNotEmpty()) red += TextRef(R.string.safety_plan_call_check)
        // 시안 03: 같은 정보를 종류별 카드 구조로도 싣는다(글 줄은 그대로 — 시험·기본 구현이 쓴다)
        val items = ArrayList<PlanItem>()
        if (spec.payPkg != null) items += PlanItem(PlanItemKind.PAY, sanitize(label(spec.payPkg), 40), spec.payCount, max = spec.payMax, moneyOut = true, to = spec.payTo?.let { sanitize(it, 40) })
        if (spec.moneyPkg != null) items += PlanItem(PlanItemKind.MONEY, sanitize(label(spec.moneyPkg), 40), spec.moneyCount, max = spec.moneyMax, moneyOut = true, to = spec.moneyTo?.let { sanitize(it, PayMatch.MAX_LEN) })
        if (spec.installPkg != null) items += PlanItem(PlanItemKind.INSTALL, sanitize(label(spec.installPkg), 40), spec.installCount)
        spec.call.forEach { c -> items += PlanItem(PlanItemKind.CALL, "", c.count, to = sanitize(c.to ?: "", 40)) }
        spec.send.forEach { s -> items += PlanItem(PlanItemKind.SEND, sanitize(label(s.pkg), 40), s.count, to = s.to?.let { sanitize(it, 40) }, anyRecipient = s.to == null, text = s.text) }
        if (spec.postPkg != null) items += PlanItem(PlanItemKind.POST, sanitize(label(spec.postPkg), 40), spec.postCount)
        if (spec.deletePkg != null) items += PlanItem(PlanItemKind.DELETE, sanitize(label(spec.deletePkg), 40), spec.deleteCount)
        val none = ArrayList<PlanItemKind>()
        if (spec.payPkg == null) none += PlanItemKind.PAY
        if (spec.send.isEmpty()) none += PlanItemKind.SEND
        if (spec.postPkg == null) none += PlanItemKind.POST
        if (spec.deletePkg == null) none += PlanItemKind.DELETE
        val view = PlanView(
            io.github.yesman9692.errandy.safety.policy.PLAN_MAX_MINUTES, items, spec.apps.map { sanitize(label(it), 40) }, none,
            replacing = replacing, moneyTap = moneyTap,
        )
        return PlanSheet(
            scopeLines = lines,
            fixedNote = PlanSheet.DEFAULT_FIXED_NOTE,
            warnings = warnings,
            redLines = red,
            claudeTitle = sanitize(req.title, PlanSchema.TITLE_MAX),
            claudeSteps = req.steps.take(PlanSchema.STEPS_MAX).map { sanitize(it, PlanSchema.STEP_MAX) },
            view = view, askingAgain = askingAgain,
        )
    }

    companion object {
        private val URL = Regex("""(?i)\b[a-z][a-z0-9+.-]*://\S+|\bwww\.\S+""")
        /** 화면에 보일 글에서 주소·제어 문자를 지우고 한도를 넘으면 자른다. */
        fun sanitize(s: String, max: Int): String =
            s.replace(URL, "").replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").replace("「", "'").replace("」", "'").trim().let { if (it.length > max) it.substring(0, max) else it } // 「」는 화면에서 읽은 값 전용 표시라 Claude가 적은 글에서는 '로(시안 README 6장, 검수 L-2)
    }
}
