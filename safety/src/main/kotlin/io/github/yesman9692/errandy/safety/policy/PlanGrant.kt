package io.github.yesman9692.errandy.safety.policy

import java.math.BigDecimal
import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.MoneyText
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.SendText
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** 작업 승인이 없어진 사유(폰 기록 `PLAN_ENDED`에 남는 닫힌 값 - 보낸 글·받는 사람은 담지 않는다). */
object PlanEnd {
    const val FINISH = "finish"
    const val EXPIRED = "expired"
    const val IDLE = "idle_5min"
    const val STOPPED = "stopped"
    const val SCREEN_OFF = "screen_off"
    const val LOCKED = "locked"
    const val INDIVIDUAL_DENIED = "individual_denied"
    const val INDIVIDUAL_TIMEOUT = "individual_timeout"
    const val PLAN_DENIED = "plan_denied"
    const val DISCONNECT = "disconnect"
    const val REPLACED = "replaced"
    const val SETTINGS = "settings_changed"
    const val USER_CANCEL = "user_cancel"
    /** 이 작업 승인을 받은 연결 기기가 끊김(V-FR-012) */
    const val CLIENT_REVOKED = "client_revoked"
    /** 서버 꺼짐·통로 전환(V-FR-034) */
    const val SERVER_STOPPED = "server_stopped"
    /** 넘겨주기에서 사람이 [그만할래요]를 누름 / 15분 시간 초과(docs/spec-handoff.md D9) */
    const val HANDOFF_CANCELLED = "handoff_cancelled"
    const val HANDOFF_TIMEOUT = "handoff_timeout"
}

/**
 * @param text 시작 창에서 승인한 보낼 글(SA-FR-10). null이면 작업 중에 정해진다. 받는 사람·글은 기록·로그에 남기지 않는다(SA-FR-21) — 그래서 [toString]이 있는지만 낸다.
 */
data class SendLine(val pkg: String, val to: String?, val count: Int, val text: String? = null) {
    override fun toString(): String = "SendLine(pkg=$pkg, to=${if (to == null) "any" else "set"}, count=$count, text=${if (text == null) "open" else "set"})"
}

/** 폰이 해석해서 확정한 범위(5.17). Claude가 보낸 글(제목·단계)은 화면 표시용이고 집행에는 쓰이지 않는다. */
data class PlanSpec(
    val apps: List<String>,
    val payPkg: String? = null, val payMax: MoneyValue? = null, val payCount: Int = 0,
    /** 13.2: 결제의 받는 곳(Claude가 적은 가게 이름). null이면 정해지지 않음. */
    val payTo: String? = null,
    val send: List<SendLine> = emptyList(),
    val postPkg: String? = null, val postCount: Int = 0,
    val deletePkg: String? = null, val deleteCount: Int = 0,
    // V-FR-054(설계서 3.11 바닥 ②): 돈(송금)·설치·통화도 계획 범위에 넣을 수 있다. 계획서 창에 경고 색 줄로 따로 보인다.
    val moneyPkg: String? = null, val moneyMax: MoneyValue? = null, val moneyCount: Int = 0,
    /** PM-FR-13: 승인하신 받는 분(Claude가 적은 이름). null이면 정해지지 않음. */
    val moneyTo: String? = null,
    val installPkg: String? = null, val installCount: Int = 0,
    /** 통화 줄: [SendLine.pkg] = 전화 앱, [SendLine.to] = 연락처 이름이나 번호(필수). */
    val call: List<SendLine> = emptyList(),
    /** 패키지 → 앱 이름(중간 창의 "승인하신 것"). */
    val labels: Map<String, String> = emptyMap(),
)

/** 시작 계획의 수명(분). 고정값이고 요청 인자도 설정도 아니다(SA-FR-150, `minutes` 인자는 없앴다). */
const val PLAN_MAX_MINUTES = 60

/**
 * 작업 승인(PlanGrant, 5.17). 메모리에만 둔다. 범위 안인지의 판정·사용량 차감·수명을 맡는다. 시계는 주입 가능 - 시험이 시간을 건너뛴다.
 * 수명(발급 뒤 고정 [PLAN_MAX_MINUTES]분, SA-FR-150)과 5분 무명령은 게으르게 판정한다([alive]): UI 타이머에 기대지 않는다.
 */
class PlanGrant(val spec: PlanSpec, val channel: String, private val issuedAt: Long) {
    companion object {
        const val IDLE_MS = 5 * 60_000L
        /** 작업 승인으로 덮을 수 있는 종류. 계정 탈퇴·해지(ACCOUNT)는 늘 개별 승인. */
        val PLANNABLE = setOf(OutKind.PAY, OutKind.SEND, OutKind.POST, OutKind.DELETE, OutKind.MONEY, OutKind.INSTALL, OutKind.CALL)

        fun normRecipient(s: String?): String? = s?.let { Normalizer.normalize(it, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { c -> !c.isWhitespace() } }?.takeIf { it.isNotEmpty() }
    }

    sealed class Eval {
        /** 범위 안. [lineIndex]: 보내기 줄 번호(그 밖에는 -1). */
        class Covered(val kind: OutKind, val pkg: String, val value: MoneyValue?, val lineIndex: Int) : Eval()
        /** 범위 밖 - [reason]은 승인 창에 한 줄로, [why]와 숫자는 중간 창의 안내 글에 쓴다. */
        class Out(val reason: Text, val why: MidReason, val over: MoneyValue? = null, val spent: MoneyValue? = null, val usedCount: Int? = null) : Eval()
    }

    private val lock = Any()
    private val expiresAt = issuedAt + PLAN_MAX_MINUTES * 60_000L
    @Volatile private var lastCommandAt = issuedAt
    private var payLeft = spec.payCount
    private var payUsed = BigDecimal.ZERO
    private val sendLeft = IntArray(spec.send.size) { spec.send[it].count }
    private var postLeft = spec.postCount
    private var deleteLeft = spec.deleteCount
    private var moneyLeft = spec.moneyCount
    private var moneyUsed = BigDecimal.ZERO
    private var installLeft = spec.installCount
    /** 금액을 세지 못한 결제·송금이 있었다(남은 금액을 모른다, 7절). */
    @Volatile var uncounted = false
        private set
    private val callLeft = IntArray(spec.call.size) { spec.call[it].count }
    /** [value]를 [max]의 줄에 더할 수 있나: 통화가 같을 때만(두 통화는 더하지 않는다). */
    private fun counted(value: MoneyValue?, max: MoneyValue?): BigDecimal? = value?.takeIf { it.currency == max?.currency }?.amount
    /** 결제·송금은 한 지갑: 두 줄의 통화가 같으면 둘을 더한 사용액이 두 상한의 합을 넘지 않는다(종류별 상한도 그대로). */
    private fun wallet(): MoneyValue? {
        val a = spec.payMax.takeIf { spec.payPkg != null }
        val b = spec.moneyMax.takeIf { spec.moneyPkg != null }
        return if (a != null && b != null && a.currency == b.currency) MoneyValue(a.amount + b.amount, a.currency) else null
    }
    private fun limit(max: MoneyValue?): JSONObject = JSONObject().also { o -> max?.let { o.put("max", it.amount.toPlainString()).put("currency", it.currency) } }
    private fun left(count: Int, max: MoneyValue?, used: BigDecimal): JSONObject =
        JSONObject().put("left", count).also { o -> max?.let { o.put("amount_left", it.amount.subtract(used).max(BigDecimal.ZERO).toPlainString()).put("currency", it.currency) } }

    /** 넘겨주기 중(사람 차례)에는 5분 무명령 시계를 세지 않는다. 절대 만료([expiresAt])는 그대로다(docs/spec-handoff.md H-FR-009). */
    @Volatile private var idleFrozen = false
    fun aliveAt(now: Long): Boolean = now < expiresAt && (idleFrozen || now - lastCommandAt <= IDLE_MS)
    /** 폰 명령이 왔다(읽기 포함). 5분 무명령 시계를 다시 센다. 이미 지났으면 false(소멸해야 함). */
    fun touch(now: Long): Boolean { if (!aliveAt(now)) return false; lastCommandAt = now; return true }
    /** 넘겨주기 시작: 무명령 시계를 멈춘다. */
    fun freezeIdle() { idleFrozen = true }
    /** 넘겨주기가 [다 했어요]로 끝났다: 그 시각을 "마지막 명령"으로 삼아 시계를 다시 센다(H-FR-019). */
    fun unfreezeIdle(now: Long) { lastCommandAt = now; idleFrozen = false }
    fun expiryReason(now: Long): String = if (now >= expiresAt) PlanEnd.EXPIRED else PlanEnd.IDLE
    fun secondsLeft(now: Long): Long = maxOf(0L, (expiresAt - now) / 1000)

    private fun out(res: Int, why: MidReason, vararg args: Any, over: MoneyValue? = null, spent: MoneyValue? = null, used: Int? = null) =
        Eval.Out(TextRef(res, args.toList()), why, over, spent, used)

    private fun notInPlan() = out(R.string.safety_plan_out_kind_not_in_plan, MidReason.KIND_DIFFERS)

    /** 결제·송금은 한 지갑: 종류별 상한과 합산 상한을 함께 본다. 통화가 다르면 견주지 않고 묻는다. */
    private fun money(k: OutKind, p: String, value: MoneyValue?, max: MoneyValue?, used: BigDecimal, left: Int, count: Int, usedUp: Int): Eval {
        if (left <= 0) return out(usedUp, MidReason.COUNT_USED, used = count)
        if (value == null || max == null) return out(R.string.safety_plan_out_amount_unread, MidReason.AMOUNT_UNREAD)
        if (value.currency != max.currency) return out(R.string.safety_plan_out_currency, MidReason.CURRENCY_DIFFERS, max.code)
        fun over(cap: MoneyValue, total: BigDecimal, res: Int): Eval.Out =
            out(res, if (total.signum() > 0) MidReason.OVER_WITH_SPENT else MidReason.OVER_AMOUNT, MoneyText(cap),
                over = MoneyValue(total + value.amount - cap.amount, cap.currency), spent = total.takeIf { it.signum() > 0 }?.let { MoneyValue(it, cap.currency) })
        if (used + value.amount > max.amount) return over(max, used, R.string.safety_plan_out_over_cap)
        val both = wallet()
        if (both != null && payUsed + moneyUsed + value.amount > both.amount) return over(both, payUsed + moneyUsed, R.string.safety_plan_out_over_total_cap)
        return Eval.Covered(k, p, value, -1)
    }

    /** 결제와 송금은 같은 지갑이라, 그 종류 줄이 없고 같은 앱의 다른 돈 줄이 있으면 그 줄로 본다. */
    private fun moneyKind(k: OutKind, p: String): OutKind = when {
        k == OutKind.PAY && !same(spec.payPkg, p) && same(spec.moneyPkg, p) -> OutKind.MONEY
        k == OutKind.MONEY && !same(spec.moneyPkg, p) && same(spec.payPkg, p) -> OutKind.PAY
        else -> k
    }

    /** [kind] 줄의 받는 분(결제·송금만). [kind]는 [Eval.Covered.kind](줄을 바꿔 본 뒤의 종류)다. */
    fun payeeOf(kind: OutKind): String? = when (kind) {
        OutKind.PAY -> spec.payTo
        OutKind.MONEY -> spec.moneyTo
        else -> null
    }

    /** [kind]·[pkg] 줄의 금액 한도(결제·송금만). */
    fun capOf(kind: OutKind, pkg: String): MoneyValue? = when {
        kind == OutKind.PAY && same(spec.payPkg, pkg) -> spec.payMax
        kind == OutKind.MONEY && same(spec.moneyPkg, pkg) -> spec.moneyMax
        else -> null
    }

    /**
     * 범위 안인지 본다(순서 7 - 하나라도 어긋나면 범위 밖). 상태를 바꾸지 않는다.
     * 받는 사람은 Claude가 누를 때 적은 `to`이고 화면에서 읽은 값이 아니다. 보낼 글은 [sendText]가 있을 때(`phone_reply`)만 견준다.
     */
    fun evaluate(kind: OutKind, pkg: String?, value: MoneyValue?, recipient: String?, sendText: SendText? = null): Eval = synchronized(lock) {
        val p = PackageNames.normalize(pkg) ?: return out(R.string.safety_plan_out_app_not_in_plan, MidReason.APP_DIFFERS)
        if (spec.apps.none { PackageNames.normalize(it) == p }) return out(R.string.safety_plan_out_app_not_in_plan, MidReason.APP_DIFFERS)
        val k = moneyKind(kind, p)
        when (k) {
            OutKind.PAY -> if (!same(spec.payPkg, p)) notInPlan() else money(k, p, value, spec.payMax, payUsed, payLeft, spec.payCount, R.string.safety_plan_out_pay_used_up)
            OutKind.MONEY -> if (!same(spec.moneyPkg, p)) notInPlan() else money(k, p, value, spec.moneyMax, moneyUsed, moneyLeft, spec.moneyCount, R.string.safety_plan_out_money_used_up)
            OutKind.SEND -> evaluateSend(p, recipient, sendText)
            OutKind.POST -> when {
                !same(spec.postPkg, p) -> notInPlan()
                postLeft <= 0 -> out(R.string.safety_plan_out_post_used_up, MidReason.COUNT_USED, used = spec.postCount)
                else -> Eval.Covered(k, p, null, -1)
            }
            OutKind.DELETE -> when {
                !same(spec.deletePkg, p) -> notInPlan()
                deleteLeft <= 0 -> out(R.string.safety_plan_out_delete_used_up, MidReason.COUNT_USED, used = spec.deleteCount)
                else -> Eval.Covered(k, p, null, -1)
            }
            OutKind.INSTALL -> when {
                !same(spec.installPkg, p) -> notInPlan()
                installLeft <= 0 -> out(R.string.safety_plan_out_install_used_up, MidReason.COUNT_USED, used = spec.installCount)
                else -> Eval.Covered(k, p, null, -1)
            }
            OutKind.CALL -> {
                val idx = spec.call.indices.toList() // 5.2: 전화는 계획의 허용 앱 어디서든(앱 안 여부는 앞에서 확인)
                if (idx.isEmpty()) return notInPlan()
                val open = idx.filter { callLeft[it] > 0 }
                if (open.isEmpty()) return out(R.string.safety_plan_out_call_used_up, MidReason.COUNT_USED, used = idx.sumOf { spec.call[it].count })
                val want = normRecipient(recipient) ?: return out(R.string.safety_plan_out_recipient_unread, MidReason.RECIPIENT_UNREAD)
                val hit = open.firstOrNull { want == normRecipient(spec.call[it].to) } ?: return out(R.string.safety_plan_out_recipient_differs, MidReason.RECIPIENT_DIFFERS)
                Eval.Covered(k, p, null, hit)
            }
            else -> out(R.string.safety_plan_out_unplannable, MidReason.KIND_DIFFERS) // 계정 탈퇴·해지는 언제나 범위 밖
        }
    }

    /** 보내기 줄 고르기: 받는 사람이 맞는 줄(받는 사람 제한이 없는 줄 포함). 보낼 글은 [sendText]가 있을 때만 견준다(`phone_reply`). */
    private fun evaluateSend(p: String, recipient: String?, sendText: SendText?): Eval {
        val idx = spec.send.indices.filter { same(spec.send[it].pkg, p) }
        if (idx.isEmpty()) return notInPlan()
        val open = idx.filter { sendLeft[it] > 0 }
        if (open.isEmpty()) return out(R.string.safety_plan_out_send_used_up, MidReason.COUNT_USED, used = idx.sumOf { spec.send[it].count })
        val want = normRecipient(recipient)
        val hits = open.filter { spec.send[it].to == null || (want != null && want == normRecipient(spec.send[it].to)) }
        if (hits.isEmpty()) {
            return if (want == null) out(R.string.safety_plan_out_recipient_unread, MidReason.RECIPIENT_UNREAD)
            else out(R.string.safety_plan_out_recipient_differs, MidReason.RECIPIENT_DIFFERS)
        }
        if (sendText !is SendText.Read) return Eval.Covered(OutKind.SEND, p, null, hits.first())
        hits.firstOrNull { i -> spec.send[i].text?.let { SendText.same(it, sendText.text) } == true }?.let { return Eval.Covered(OutKind.SEND, p, null, it) }
        hits.firstOrNull { spec.send[it].text == null }?.let { return Eval.Covered(OutKind.SEND, p, null, it) }
        return out(R.string.safety_sa_why_text, MidReason.TEXT_DIFFERS)
    }

    /** SA-FR-22: 보낸 것이 아니었다 — [line]의 횟수를 돌려준다. */
    fun refundSend(line: Int) = synchronized(lock) { if (line in sendLeft.indices && sendLeft[line] < spec.send[line].count) sendLeft[line]++ }

    /** 승인하신 것(중간 창). 받는 사람·글은 시작 창에서 사람이 승인한 값이다. */
    fun items(): List<PlanItem> {
        fun label(pkg: String) = spec.labels[pkg] ?: pkg
        return buildList {
            spec.payPkg?.let { add(PlanItem(PlanItemKind.PAY, label(it), spec.payCount, max = spec.payMax, moneyOut = true, to = spec.payTo)) }
            spec.moneyPkg?.let { add(PlanItem(PlanItemKind.MONEY, label(it), spec.moneyCount, max = spec.moneyMax, moneyOut = true, to = spec.moneyTo)) }
            spec.installPkg?.let { add(PlanItem(PlanItemKind.INSTALL, label(it), spec.installCount)) }
            spec.call.forEach { add(PlanItem(PlanItemKind.CALL, "", it.count, to = it.to)) }
            spec.send.forEach { add(PlanItem(PlanItemKind.SEND, label(it.pkg), it.count, to = it.to, anyRecipient = it.to == null, text = it.text)) }
            spec.postPkg?.let { add(PlanItem(PlanItemKind.POST, label(it), spec.postCount)) }
            spec.deletePkg?.let { add(PlanItem(PlanItemKind.DELETE, label(it), spec.deleteCount)) }
        }
    }

    /** 통과를 결정하는 순간 차감한다. 누르기를 보낸 뒤에는 실패해도 돌려주지 않는다(돌려주는 함수는 보내지 않고 끝난 명령에만 쓴다, 27.4). */
    fun consume(c: Eval.Covered): () -> Unit = synchronized(lock) { apply(c.kind, c.value, c.lineIndex) }

    /**
     * 범위 밖 동작을 개별 승인으로 실행했을 때: 같은 종류·같은 앱이면 횟수를 센다(금액은 읽은 것만 더한다).
     * 보내기·전화는 계획 줄의 받는 사람(보내기는 글도)과 맞을 때만 센다 - 다른 곳·다른 글을 따로 허락받은 것은 계획한 1건을 먹지 않는다.
     */
    fun recordIndividual(kind: OutKind, pkg: String?, value: MoneyValue?, recipient: String? = null, sendText: SendText? = null): (() -> Unit)? = synchronized(lock) {
        val p = PackageNames.normalize(pkg) ?: return@synchronized null
        when (val k = moneyKind(kind, p)) {
            OutKind.PAY -> if (same(spec.payPkg, p)) apply(k, value, -1) else null
            OutKind.SEND -> {
                val want = normRecipient(recipient)
                val text = (sendText as? SendText.Read)?.text
                spec.send.indices.firstOrNull { i ->
                    val line = spec.send[i]
                    same(line.pkg, p) && sendLeft[i] > 0 && (line.to == null || (want != null && want == normRecipient(line.to))) &&
                        (sendText == null || line.text == null || (text != null && SendText.same(line.text, text)))
                }?.let { apply(k, null, it) }
            }
            OutKind.POST -> if (same(spec.postPkg, p)) apply(k, null, -1) else null
            OutKind.DELETE -> if (same(spec.deletePkg, p)) apply(k, null, -1) else null
            OutKind.MONEY -> if (same(spec.moneyPkg, p)) apply(k, value, -1) else null
            OutKind.INSTALL -> if (same(spec.installPkg, p)) apply(k, null, -1) else null
            OutKind.CALL -> { // 받는 사람이 계획 줄과 맞을 때만 센다 - 다른 곳에 건 전화는 계획한 횟수를 먹지 않는다
                val want = normRecipient(recipient)
                spec.call.indices.firstOrNull { callLeft[it] > 0 && want != null && want == normRecipient(spec.call[it].to) }?.let { apply(k, null, it) }
            }
            else -> null
        }
    }

    /** 세고, 그 센 것만 그대로 되돌리는 함수를 돌려준다(27.4: 누르기를 보내지 않고 끝난 명령). */
    private fun apply(kind: OutKind, value: MoneyValue?, line: Int): () -> Unit {
        val pay = payLeft; val post = postLeft; val del = deleteLeft; val money = moneyLeft; val install = installLeft
        val sent = sendLeft.getOrNull(line); val called = callLeft.getOrNull(line)
        val paid = payUsed; val moved = moneyUsed; val unknown = uncounted
        when (kind) {
            OutKind.PAY -> { if (payLeft > 0) payLeft--; val add = counted(value, spec.payMax); if (add != null) payUsed += add else uncounted = true }
            OutKind.SEND -> if (line in sendLeft.indices && sendLeft[line] > 0) sendLeft[line]--
            OutKind.POST -> if (postLeft > 0) postLeft--
            OutKind.DELETE -> if (deleteLeft > 0) deleteLeft--
            OutKind.MONEY -> { if (moneyLeft > 0) moneyLeft--; val add = counted(value, spec.moneyMax); if (add != null) moneyUsed += add else uncounted = true }
            OutKind.INSTALL -> if (installLeft > 0) installLeft--
            OutKind.CALL -> if (line in callLeft.indices && callLeft[line] > 0) callLeft[line]--
            else -> {}
        }
        val dPay = pay - payLeft; val dPost = post - postLeft; val dDel = del - deleteLeft; val dMoney = money - moneyLeft; val dInstall = install - installLeft
        val dSend = if (kind == OutKind.SEND) (sent ?: 0) - (sendLeft.getOrNull(line) ?: 0) else 0
        val dCall = if (kind == OutKind.CALL) (called ?: 0) - (callLeft.getOrNull(line) ?: 0) else 0
        val dPaid = payUsed - paid; val dMoved = moneyUsed - moved; val marked = uncounted && !unknown
        return {
            synchronized(lock) {
                payLeft += dPay; postLeft += dPost; deleteLeft += dDel; moneyLeft += dMoney; installLeft += dInstall
                if (dSend != 0) sendLeft[line] += dSend
                if (dCall != 0) callLeft[line] += dCall
                payUsed -= dPaid; moneyUsed -= dMoved
                if (marked) uncounted = false
            }
        }
    }

    private fun same(a: String?, normalized: String): Boolean = a != null && PackageNames.normalize(a) == normalized

    /**
     * 작은 창용 승인 범위 사용 횟수(실기 보완 8): 종류 이름 -> (쓴 횟수, 허용 횟수). 폰이 센 숫자뿐이다 - Claude가 계획서에 쓴 제목·단계 글은 쓰지 않는다.
     * 허용한 나가는 동작이 하나도 없으면 빈 목록.
     */
    fun usage(): List<Triple<PlanItemKind, Int, Int>> = synchronized(lock) {
        val out = ArrayList<Triple<PlanItemKind, Int, Int>>()
        if (spec.payPkg != null) out += Triple(PlanItemKind.PAY, spec.payCount - payLeft, spec.payCount)
        if (spec.send.isNotEmpty()) { val t = spec.send.sumOf { it.count }; out += Triple(PlanItemKind.SEND, t - sendLeft.sum(), t) }
        if (spec.postPkg != null) out += Triple(PlanItemKind.POST, spec.postCount - postLeft, spec.postCount)
        if (spec.deletePkg != null) out += Triple(PlanItemKind.DELETE, spec.deleteCount - deleteLeft, spec.deleteCount)
        if (spec.moneyPkg != null) out += Triple(PlanItemKind.MONEY, spec.moneyCount - moneyLeft, spec.moneyCount)
        if (spec.installPkg != null) out += Triple(PlanItemKind.INSTALL, spec.installCount - installLeft, spec.installCount)
        if (spec.call.isNotEmpty()) { val t = spec.call.sumOf { it.count }; out += Triple(PlanItemKind.CALL, t - callLeft.sum(), t) }
        out.map { Triple(it.first, it.second.coerceIn(0, it.third), it.third) }
    }

    /** phone_status·떠 있는 창용 남은 사용량(앱 이름·받는 사람 없이 숫자만). */
    fun remainingJson(now: Long): JSONObject = synchronized(lock) {
        val o = JSONObject().put("expires_in_s", secondsLeft(now))
        if (spec.payPkg != null) o.put("pay", left(payLeft, spec.payMax, payUsed))
        if (spec.send.isNotEmpty()) o.put("send_left", sendLeft.sum())
        if (spec.postPkg != null) o.put("post_left", postLeft)
        if (spec.deletePkg != null) o.put("delete_left", deleteLeft)
        if (spec.moneyPkg != null) o.put("money", left(moneyLeft, spec.moneyMax, moneyUsed))
        if (spec.installPkg != null) o.put("install_left", installLeft)
        if (spec.call.isNotEmpty()) o.put("call_left", callLeft.sum())
        o
    }

    /** 발급 기록(`PLAN_ISSUED`)용: 앱 수·종류별 한도·수명만. */
    fun issuedSummary(): String = buildString {
        append("apps=").append(spec.apps.size)
        if (spec.payPkg != null) append(" pay=").append(spec.payCount).append('x').append(spec.payMax)
        if (spec.send.isNotEmpty()) append(" send=").append(spec.send.sumOf { it.count })
        if (spec.postPkg != null) append(" post=").append(spec.postCount)
        if (spec.deletePkg != null) append(" delete=").append(spec.deleteCount)
        if (spec.moneyPkg != null) append(" money=").append(spec.moneyCount).append('x').append(spec.moneyMax)
        if (spec.installPkg != null) append(" install=").append(spec.installCount)
        if (spec.call.isNotEmpty()) append(" call=").append(spec.call.sumOf { it.count })
    }

    fun scopeJson(): JSONObject {
        val o = JSONObject().put("apps", spec.apps.size)
        if (spec.payPkg != null) o.put("pay", limit(spec.payMax).put("count", spec.payCount))
        if (spec.send.isNotEmpty()) o.put("send", JSONArray().also { a -> spec.send.forEach { a.put(JSONObject().put("count", it.count).put("to_limited", it.to != null)) } })
        if (spec.postPkg != null) o.put("post", spec.postCount)
        if (spec.deletePkg != null) o.put("delete", spec.deleteCount)
        if (spec.moneyPkg != null) o.put("money", limit(spec.moneyMax).put("count", spec.moneyCount))
        if (spec.installPkg != null) o.put("install", spec.installCount)
        if (spec.call.isNotEmpty()) o.put("call", JSONArray().also { a -> spec.call.forEach { a.put(JSONObject().put("count", it.count).put("to_limited", true)) } })
        return o
    }
}
