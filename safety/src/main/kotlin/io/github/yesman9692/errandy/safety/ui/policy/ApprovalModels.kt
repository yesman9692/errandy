package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.contracts.DenyReasons
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.MidCompare
import io.github.yesman9692.errandy.safety.policy.MidReason
import io.github.yesman9692.errandy.safety.policy.PlanItem
import io.github.yesman9692.errandy.safety.policy.PlanItemKind
import io.github.yesman9692.errandy.safety.policy.PlanGrant
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.tools.OutKind

/**
 * 승인 창에 그릴 내용의 **순수 모델**(안드로이드 뷰 없음 — JVM 시험 대상). 화면([ApprovalActivity])은 이 모델을 그리기만 한다.
 * 모든 값은 폰이 만든 승인 글([PromptLines]의 줄)에서 나오고, 어느 줄도 버리지 않는다: 모양을 못 알아본 줄은 [PromptCard.extras]에 그대로 남아 글로 보인다.
 */

/** 위험도 = 시트 머리 쪽 색(시안 방향 2): 높음 = 장밋빛 띠·꽉 찬 배지·금액 상자, 중간 = 호박빛 옅은 배지, 낮음 = 보랏빛 옅은 배지. 단추 자리·색은 어느 등급에서도 같다. */
enum class RiskTier { HIGH, MID, LOW;
    companion object {
        fun of(kind: OutKind?): RiskTier = when (kind) {
            OutKind.PAY, OutKind.MONEY, OutKind.INSTALL, OutKind.CALL, OutKind.ACCOUNT -> HIGH
            OutKind.SEND, OutKind.POST, OutKind.DELETE -> MID
            null -> LOW
        }
    }
}

/** 개별 승인 창(보내기·결제 등)의 내용. */
class PromptCard(
    /** 첫 줄: 앱 이름(폰이 읽은 라벨) 또는 패키지·"현재 화면". */
    val appName: String,
    /** 앱 이름 아래 작은 글씨 패키지(라벨 사칭 대비). 없을 수 있다. */
    val packageName: String?,
    /** 무엇을 하려는지 한 줄(예: `'전송' 단추 누르기`). */
    val summary: String,
    /** 종류 줄(`[라벨 · N원]`)에서 알아본 종류. 줄이 없거나 모르는 라벨이면 null. */
    val kind: OutKind?,
    /** 종류 줄의 금액 글자(`29,900`). 없으면 null. */
    val amountText: String?,
    /** 받는 사람(화면에서 읽은 대화방 이름) — 값만. */
    val recipient: String?,
    /** "받는 사람을 읽지 못했어요" 줄이 있었나. */
    val recipientUnread: Boolean,
    /** 보낼 글 앞부분 — 값만. */
    val content: String?,
    /** `(규칙)` 줄 — 왜 여쭙는지. 괄호는 뗀다. */
    val rule: String?,
    /** `작업 승인 범위 밖: ○○` 줄의 ○○. */
    val outOfPlan: String?,
    /** 위 어디에도 안 맞은 줄 — 그대로 글로 보인다(아무것도 숨기지 않는다). */
    val extras: List<String>,
    /** alpha.6 돈 단추 지킴 승인 창의 제목 줄("돈이 나갈 수 있는 단추예요"). 지킴이 아니면 null. */
    val guardTitle: String? = null,
    /** 확인 화면에서 폰이 찾은 금액 줄·받는 분 줄(승인 창에만). */
    val guardAmount: String? = null,
    val guardRecipient: String? = null,
    /** 누를 곳 주변 그림을 못 얻었다 → "이 화면은 그림을 볼 수 없어요"(A6-FR-066 ②, 그림 자체는 아직 만들지 않는다 - docs/notes/alpha6.md). */
    val guardNoPicture: Boolean = false,
) {
    val tier: RiskTier get() = RiskTier.of(kind)
    /** 돈이 나가는 종류인데 금액을 못 읽었다 → 금액 상자 자리에 경고(시안 02). */
    val amountUnread: Boolean get() = (kind == OutKind.PAY || kind == OutKind.MONEY) && amountText == null

    /** 시험용: 이 카드가 보여 주는 모든 글. 원래 승인 글의 줄마다 여기에 들어 있어야 한다(숨김 없음). */
    fun allText(t: SafetyTexts): List<String> = buildList {
        add(appName); packageName?.let { add(it) }; add(summary)
        kind?.let { add(it.label(t)) }; amountText?.let { add(it) }
        recipient?.let { add(it) }; if (recipientUnread) add(t.get(R.string.safety_prompt_recipient_unread))
        content?.let { add(it) }; rule?.let { add(it) }; outOfPlan?.let { add(it) }
        addAll(extras)
        guardTitle?.let { add(it) }; guardAmount?.let { add(it) }; guardRecipient?.let { add(it) }
        if (guardNoPicture) add(t.get(R.string.safety_prompt_no_picture))
    }

    companion object {
        /**
         * 구조([ApprovalPrompt])를 카드로. 글을 다시 읽어 줄을 나누지 않는다 — 종류·금액·받는 사람 칸은 엔진이 넣은 자리 그대로라,
         * 화면·Claude가 쓴 글이 줄 모양(`[보내기]`·`받는 사람(…): …`)을 흉내 내도 결제 배지를 낮추거나 받는 사람 칸을 만들 수 없다(T-3·AC-009).
         * 안내 글(규칙·범위 밖 사유·값 줄)만 [t]의 언어로 푼다.
         */
        fun from(prompt: ApprovalPrompt, t: SafetyTexts): PromptCard = PromptCard(
            appName = prompt.title.resolve(t), packageName = prompt.packageName, summary = prompt.summary.resolve(t),
            kind = prompt.shownKind, amountText = prompt.shownKind?.let { prompt.value?.let(t::money) },
            recipient = prompt.recipient, recipientUnread = prompt.recipient == null && prompt.recipientUnread,
            content = prompt.content, rule = prompt.rule?.resolve(t), outOfPlan = prompt.outOfPlan?.resolve(t),
            extras = prompt.extras.map { it.resolve(t) },
            guardTitle = if (prompt.moneyGuard) t.get(R.string.safety_prompt_money_guard) else null,
            guardAmount = prompt.guardAmount, guardRecipient = prompt.guardRecipient, guardNoPicture = prompt.moneyGuard,
        )
    }
}

/**
 * 승인 단추의 첫 입력 무시(검수 M-1): 시트가 뜬 순간(또는 창이 다시 포커스를 받은 순간)부터 [DELAY_MS] 동안은 승인 단추가 눌리지 않는다 —
 * 사용자가 다른 앱의 단추·키보드를 누르던 중 시트가 올라와 그 탭이 승인으로 들어가는 것을 막는다. 거절·뒤로 가기는 늘 바로 된다.
 * 값은 spec에 없던 새 규칙(시안 L-8 단추 자리 옆) — 시간 한 곳 정의.
 */
object ApprovalArming {
    const val DELAY_MS = 500L
    /** [focusedAtMs]는 마지막으로 창이 포커스를 받은 때(없으면 아직 못 받음 = 무장 안 됨). */
    fun armed(focusedAtMs: Long?, nowMs: Long): Boolean = focusedAtMs != null && nowMs - focusedAtMs >= DELAY_MS
    /** 승인 단추가 켜지는 조건: 무장됨 + 따로 확인 칸을 모두 체크함. */
    fun okEnabled(armed: Boolean, confirmsChecked: Boolean): Boolean = armed && confirmsChecked
}

/** 거절 이유 칩(V-FR-043). 칩은 고르기만 한다 — 거절은 [거절] 단추가 한다. 고른 것은 `approval_denied`의 `reason`으로만 돌아간다. */
class ReasonChoice(val code: String, val label: String)

object ApprovalReasons {
    private val LABELS = mapOf(
        DenyReasons.WRONG_RECIPIENT to R.string.safety_deny_wrong_recipient,
        DenyReasons.AMOUNT_TOO_HIGH to R.string.safety_deny_amount_too_high,
        DenyReasons.NOT_NOW to R.string.safety_deny_not_now,
        DenyReasons.OTHER_WAY to R.string.safety_deny_other_way,
    )
    fun label(t: SafetyTexts, code: String): String? = LABELS[code]?.let { t.get(it) }

    /** 이 승인 창에 보일 칩: 받는 사람이 있는 보내기엔 "받는 사람이 다름", 돈이 나가는 결제·송금엔 "금액이 큼", 그 밖엔 늘 "지금은 안 함"·"다른 방법으로". */
    fun choices(t: SafetyTexts, card: PromptCard): List<ReasonChoice> {
        val codes = buildList {
            if (card.kind == OutKind.SEND || card.recipient != null) add(DenyReasons.WRONG_RECIPIENT)
            if (card.kind == OutKind.PAY || card.kind == OutKind.MONEY) add(DenyReasons.AMOUNT_TOO_HIGH)
            add(DenyReasons.NOT_NOW); add(DenyReasons.OTHER_WAY)
        }
        return codes.map { ReasonChoice(it, t.get(LABELS.getValue(it))) }
    }
}

/** [화면 보기] 때 남는 시간 띠를 어디에 두나(SA-FR-29): 확인할 값을 가리지 않게. */
enum class SeeScreen { TOP, BOTTOM }

/**
 * 중간 창("잠깐 확인", 시안 09 ③·12)에 그릴 내용의 순수 모델(JVM 시험 대상, SA-FR-30·31).
 * **폰이 계산하거나 화면에서 읽은 값만** 쓴다: Claude가 쓴 제목·단계·까닭([ApprovalPrompt.summary]·[ApprovalPrompt.rule]·[ApprovalPrompt.extras] 등)은 이 모델에 들어오지 않는다.
 * "승인하신 것"의 받는 사람·글만 사용자가 시작 창에서 승인한 값이다. 금액을 못 읽었으면 이번 금액이나 차이를 나타내는 숫자를 만들지 않는다(SA-AC-22).
 */
class MidCard(
    val chip: String,
    val title: String,
    val body: String,
    val approvedLabel: String,
    val approvedLines: List<String>,
    val nowLabel: String,
    /** "지금 하려는 것" 줄들. 글 전문 그대로(자르지 않는다) — 화면이 창 안에서 스크롤한다. */
    val nowLines: List<String>,
    /** [nowLines]의 첫 줄 안에서 크게 강조할 이번 결제 금액 글자(없으면 null). */
    val nowAmount: String?,
    val stop: String,
    val allow: String,
    /** 지문으로 받는 허용인가(작은 단추에 지문 그림을 붙인다, SA-FR-104). */
    val biometric: Boolean,
    /** [nowLines] 가운데 호박빛으로 크게 보일 줄 번호(금액을 못 읽었어요 — 시안 22 ②). 없으면 null. */
    val emphasizeLine: Int? = null,
    /** [화면 보기] 단추(SA-FR-29): 금액이나 대화방 이름을 못 읽었을 때만. 누르는 동안 뜨는 시간 띠의 자리(금액이 먼저라 금액을 못 읽었으면 위, 대화방만 못 읽었으면 아래). */
    val seeScreen: SeeScreen? = null,
) {
    /** 시험용: 이 창이 보여 주는 모든 글. */
    fun allText(): List<String> = buildList { add(chip); add(title); add(body); add(approvedLabel); addAll(approvedLines); add(nowLabel); addAll(nowLines); add(stop); add(allow) }

    companion object {
        /** 한 줄 설명: 승인한 줄 하나를 "앱 종류 [범위]"로. 받는 사람·글은 승인한 값 그대로다. */
        private fun approvedLine(t: SafetyTexts, it: PlanItem): List<String> {
            val kind = it.kind.label(t)
            val head = StringBuilder("${it.app} $kind")
            when (it.kind) {
                PlanItemKind.PAY, PlanItemKind.MONEY -> it.max?.let { k -> head.append(' ').append(t.get(R.string.safety_sa_item_up_to, t.money(k))) }
                PlanItemKind.SEND -> it.to?.let { to -> head.append(' ').append(t.get(R.string.safety_sa_item_room, to)) }
                PlanItemKind.CALL -> it.to?.let { to -> head.append(" '").append(to).append("'") }
                else -> {}
            }
            val out = arrayListOf(head.toString())
            it.text?.let { txt -> out += txt }
            return out
        }

        /** [prompt]에 [ApprovalPrompt.compare]가 있어야 한다(없으면 null — 옛 개별 승인 창). [biometric]은 폰이 정한 승인 방법. */
        fun from(prompt: ApprovalPrompt, biometric: Boolean, t: SafetyTexts): MidCard? {
            val c: MidCompare = prompt.compare ?: return null
            val app = prompt.title.resolve(t)
            // 시안은 "쿠팡이츠 결제"처럼 짧은 이름이다 — 시작 창의 종류 이름([PlanItemKind])이 있으면 그것을, 없으면(약정·계정 삭제 등) 종류 이름을 쓴다
            val kindL = prompt.shownKind?.let { k ->
                when (k) {
                    OutKind.PAY -> PlanItemKind.PAY; OutKind.MONEY -> PlanItemKind.MONEY; OutKind.INSTALL -> PlanItemKind.INSTALL; OutKind.CALL -> PlanItemKind.CALL
                    OutKind.SEND -> PlanItemKind.SEND; OutKind.POST -> PlanItemKind.POST; OutKind.DELETE -> PlanItemKind.DELETE; else -> null
                }?.label(t) ?: k.label(t)
            }
            val appKind = listOfNotNull(app, kindL).joinToString(" ")
            val amount = prompt.shownKind?.let { prompt.value }?.let(t::money)
            val now = ArrayList<String>()
            var highlight: String? = null
            var emphasize: Int? = null
            when (c.reason) {
                MidReason.RECIPIENT_DIFFERS -> now += (prompt.recipient?.let { t.get(R.string.safety_sa_now_to, clip(it, 40)) } ?: t.get(R.string.safety_sa_now_recipient_unread))
                MidReason.RECIPIENT_UNREAD -> now += t.get(R.string.safety_sa_now_recipient_unread)
                MidReason.TEXT_DIFFERS -> now += (c.nowText ?: t.get(R.string.safety_sa_now_text_unread))
                MidReason.OVER_AMOUNT, MidReason.OVER_WITH_SPENT -> {
                    // 금액을 읽었을 때만 이 이유가 나온다. 못 읽었으면 금액 줄을 만들지 않는다(틀린 숫자를 지어내지 않는다)
                    if (amount != null) { now += "$appKind $amount"; highlight = amount } else now += appKind
                    if (c.reason == MidReason.OVER_WITH_SPENT) c.spent?.let { now += t.get(R.string.safety_sa_now_spent, t.money(it)) }
                }
                MidReason.CURRENCY_DIFFERS -> { if (amount != null) { now += "$appKind $amount"; highlight = amount } else now += appKind }
                MidReason.AMOUNT_UNREAD -> { now += appKind; now += t.get(R.string.safety_sa_now_amount_unread); emphasize = 1 }
                // 결제·송금 창(SA-FR-25~28)의 시안이 확정되기 전까지는 이 창 모양으로 보이되 지문은 그대로 받는다
                MidReason.PLANNED_MONEY -> {
                    now += appKind
                    now += prompt.guardAmount ?: amount ?: t.get(R.string.safety_sa_now_amount_unread)
                    now += prompt.guardRecipient ?: prompt.recipient ?: t.get(R.string.safety_sa_now_payee_unread)
                }
                else -> {
                    // 계획 없는 보내기·게시·전화: 받는 사람(보내기·전화)과 글 앞부분(보내기·게시)을 지금 있는 줄 모양으로 더한다. 모르는 값은 줄을 뺀다.
                    now += appKind
                    val k = prompt.shownKind
                    if (k == OutKind.SEND || k == OutKind.CALL) prompt.recipient?.let { now += t.get(R.string.safety_sa_now_to, clip(it, 40)) }
                    if (k == OutKind.SEND || k == OutKind.POST) prompt.content?.takeIf { it.isNotBlank() }?.let { now += t.get(R.string.safety_sa_now_text_head, clip(it, 60)) }
                }
            }
            val approved = when {
                c.reason == MidReason.PLAN_ENDED -> listOf(t.get(R.string.safety_sa_approved_ended))
                c.approved.isEmpty() -> listOf(t.get(R.string.safety_sa_approved_none))
                else -> c.approved.flatMap { approvedLine(t, it) }
            }
            return MidCard(
                chip = t.get(R.string.safety_sa_chip_check), title = t.get(c.titleRes(prompt.shownKind)), body = c.body().resolve(t),
                approvedLabel = t.get(R.string.safety_sa_label_approved), approvedLines = approved,
                nowLabel = t.get(R.string.safety_sa_label_now), nowLines = now, nowAmount = highlight,
                stop = t.get(R.string.safety_sa_stop), allow = t.get(if (biometric) R.string.safety_sa_allow_once_fp else R.string.safety_sa_allow_once_tap),
                biometric = biometric, emphasizeLine = emphasize,
                // 받는 분을 못 읽은 송금은 창을 띄우지 않고 넘기므로(SA-FR-122) 보내기 종류의 대화방 이름에만 둔다
                seeScreen = when (c.reason) {
                    MidReason.AMOUNT_UNREAD -> SeeScreen.TOP
                    MidReason.RECIPIENT_UNREAD -> if (prompt.shownKind == OutKind.MONEY) null else SeeScreen.BOTTOM
                    else -> null
                },
            )
        }
        /** 긴 이름·글은 줄임표로. */
        private fun clip(s: String, max: Int): String = if (s.length > max) s.take(max).trimEnd() + "…" else s
    }
}

/**
 * 결제·송금 창("마지막 확인", 시안 21 ③·22 ①, SA-FR-25~27)의 순수 모델. 돈이 나가는 일이 계획과 맞을 때(앱·종류·횟수, 읽은 금액, 한도 안)만 뜬다.
 * 값은 모두 폰이 읽거나 계산한 것이다(Claude가 쓴 글·말한 금액은 없다). 송금은 받는 분 칸이 더해진다. 지문은 늘 받는다.
 */
class MoneyCard(
    val chip: String,
    val title: String,
    val body: String,
    val appName: String,
    /** 읽은 금액 글자 전체("KRW 27,900")와 그 안의 숫자("27,900") — 숫자만 가장 크게 그린다. */
    val amountText: String,
    val amountNumber: String?,
    /** "승인하신 한도 KRW 30,000까지". 한도를 모르면 null. */
    val capText: String?,
    /** 송금의 받는 분(폰이 화면에서 읽은 값). 결제는 null. */
    val payeeLabel: String?,
    val payee: String?,
    val stop: String,
    val confirm: String,
    val isTransfer: Boolean,
) {
    fun allText(): List<String> = listOfNotNull(chip, title, body, appName, amountText, capText, payeeLabel, payee, stop, confirm)

    companion object {
        /** [prompt]의 비교 자료가 [MidReason.PLANNED_MONEY]일 때만 만든다. 아니면 null(호박색 중간 창이 맡는다). */
        fun from(prompt: ApprovalPrompt, t: SafetyTexts): MoneyCard? {
            val c = prompt.compare ?: return null
            if (c.reason != MidReason.PLANNED_MONEY) return null
            val transfer = prompt.shownKind == OutKind.MONEY
            val amountNum = prompt.value?.let { MoneyValue.digitsIn(t.money(it)) }
            val amountText = prompt.value?.let(t::money) ?: t.get(R.string.safety_sa_now_amount_unread)
            val payee = if (transfer) (prompt.guardRecipient ?: prompt.recipient) else null
            return MoneyCard(
                chip = t.get(R.string.safety_sa_chip_last), title = t.get(c.titleRes(prompt.shownKind)), body = c.body().resolve(t),
                appName = prompt.title.resolve(t), amountText = amountText, amountNumber = amountNum,
                capText = c.cap?.let { k -> t.get(R.string.safety_sa_c_cap_chip, t.get(R.string.safety_sa_item_up_to, t.money(k))) },
                payeeLabel = if (transfer) t.get(R.string.safety_sa_c_label_payee) else null, payee = payee,
                stop = t.get(R.string.safety_sa_stop), confirm = t.get(if (transfer) R.string.safety_sa_transfer_fp else R.string.safety_sa_pay_fp), isTransfer = transfer,
            )
        }
    }
}
