package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.MoneyText
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.tools.OutKind

/**
 * 승인 창에 그릴 글의 **구조**(docs/spec-i18n.md 5.11·T-3). 예전에는 줄 라벨("받는 사람(…): ")을 글자로 붙여 한 덩어리 글을 만들고
 * 화면이 같은 글자로 줄을 나눴지만, 라벨이 번역되면 만드는 순간과 그리는 순간의 언어가 다를 때 받는 사람 줄을 못 알아본다.
 * 그래서 엔진은 종류·금액·받는 사람 칸을 **칸으로** 넘기고, 라벨은 그리는 쪽이 붙인다. 칸은 서로 섞이지 않는다 —
 * 화면에서 읽은 글(요약·받는 사람·내용)이 라벨 모양을 흉내 내도 다른 칸이 되지 못한다.
 *
 * 값 글([recipient]·[content]·[packageName])은 [PromptLines.clean]을 거친 **한 줄**이다. 안내 글([rule]·[outOfPlan]·[extras])은 글 참조값이라
 * 그리는 순간의 언어로 풀린다.
 */
class ApprovalPrompt(
    /** 첫 줄: 앱 이름(폰이 읽은 라벨) 또는 패키지·"현재 화면". */
    val title: Text,
    /** 앱 이름 아래 작은 글씨 패키지(라벨 사칭 대비). 없을 수 있다. */
    val packageName: String? = null,
    /** 무엇을 하려는지 한 줄. */
    val summary: Text,
    /** 나가는 동작의 종류. 없거나 [OutKind.UNKNOWN]이면 종류 줄을 그리지 않는다. */
    val kind: OutKind? = null,
    /** 종류 줄의 금액. [kind]가 보일 때만 의미가 있다. */
    val value: MoneyValue? = null,
    /** 받는 사람(화면에서 읽은 대화방 이름) — 값만. */
    val recipient: String? = null,
    /** 보내기인데 받는 사람을 못 읽었다. */
    val recipientUnread: Boolean = false,
    /** 보낼 글 앞부분 — 값만. */
    val content: String? = null,
    /** 왜 여쭙는지(괄호 안 글). */
    val rule: Text? = null,
    /** 작업 승인 범위 밖 사유. */
    val outOfPlan: Text? = null,
    /** 위 어디에도 안 맞는 줄 — 그대로 글로 보인다(인텐트·알림 답장 승인 창의 값 줄 등). */
    val extras: List<Text> = emptyList(),
    /** 요약 줄이 있는 모양인가. 한 줄짜리 시험용 글([ofPlain])은 요약 줄 없이 제목만 낸다. */
    val hasSummary: Boolean = true,
    /** alpha.6 돈 단추 지킴이 건 승인 창이다(제목 줄 "돈이 나갈 수 있는 단추예요", A6-FR-066). */
    val moneyGuard: Boolean = false,
    /** 확인 화면에서 폰이 찾은 금액 줄·받는 분 줄(승인 창에만 보인다, 응답·기록에 없다). [PromptLines.clean]을 거친 한 줄. */
    val guardAmount: String? = null,
    /** 돈 승인 창의 값(docs/spec-pay-match.md). 있으면 시안 27의 창이다. */
    val money: MoneyAsk? = null,
    val guardRecipient: String? = null,
    /** 중간 창의 비교 칸(SA-FR-30). null이면 비교 칸이 없는 옛 모양이다. [plainText]에는 싣지 않는다. */
    val compare: MidCompare? = null,
) {
    /** 종류 줄을 그리는 종류. */
    val shownKind: OutKind? get() = kind

    /**
     * 옛 한 덩어리 글(한국어 제공자라면 작업 전 [PolicyEngine]이 만들던 글과 **글자까지 같다**). 시험과 로그용 평문 변환 —
     * 화면은 이 글을 다시 읽지 않고 구조를 그대로 그린다.
     */
    fun plainText(t: SafetyTexts): String = buildString {
        append(title.resolve(t))
        if (packageName != null) append('\n').append(PromptLines.packagePrefix(t)).append(packageName)
        if (hasSummary) append('\n').append(PromptLines.summaryLine(t, summary.resolve(t)))
        shownKind?.let { k ->
            append('\n')
            append(if (value != null) t.get(R.string.safety_prompt_kind_amount, k.label(t), t.money(value)) else t.get(R.string.safety_prompt_kind, k.label(t)))
        }
        if (recipient != null) append('\n').append(PromptLines.recipientPrefix(t)).append(recipient)
        else if (recipientUnread) append('\n').append(t.get(R.string.safety_prompt_recipient_unread))
        if (content != null) append('\n').append(PromptLines.contentPrefix(t)).append(content)
        if (rule != null) append("\n(").append(rule.resolve(t)).append(')')
        if (outOfPlan != null) append('\n').append(t.get(R.string.safety_prompt_out_of_plan, outOfPlan.resolve(t)))
        extras.forEach { append('\n').append(it.resolve(t)) }
        if (moneyGuard) {
            append('\n').append(t.get(R.string.safety_prompt_money_guard))
            guardAmount?.let { append('\n').append(it) }
            guardRecipient?.let { append('\n').append(it) }
        }
    }

    companion object {
        /** 이미 풀린 글 한 덩어리를 첫 줄(제목)과 나머지 줄로 나눠 담는다(시험용 가짜·기본 구현). */
        fun ofPlain(text: String): ApprovalPrompt = ofLines(text.split('\n').map { Raw(it) })

        /** 줄 목록을 첫 줄(제목)·둘째 줄(요약)·나머지(그대로 보이는 줄)로 담는다. 값 줄이 따로 없는 승인 창(인텐트·알림 답장·계획서)이 쓴다. */
        fun ofLines(lines: List<Text>): ApprovalPrompt = ApprovalPrompt(
            title = lines.firstOrNull() ?: Raw(""), summary = lines.getOrElse(1) { Raw("") }, extras = lines.drop(2), hasSummary = lines.size > 1,
        )

        fun ref(id: Int, vararg args: Any): Text = TextRef(id, args.toList())
    }
}

/** 중간 창 안내 글의 상황(spec-start-approval 3.3 표). [titleRes]·[bodyRes]는 창의 제목과 안내 글이다. */
enum class MidReason(val titleRes: Int, val bodyRes: Int) {
    /** 시작 승인이 끝난 뒤(SA-FR-56). 안내 글에 [PlanEndCause]가 붙는다. */
    PLAN_ENDED(R.string.safety_sa_title_again, R.string.safety_sa_why_plan_ended),
    NO_PLAN(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_no_plan),
    APP_DIFFERS(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_app),
    KIND_DIFFERS(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_kind),
    RECIPIENT_DIFFERS(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_recipient),
    RECIPIENT_UNREAD(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_recipient_unread),
    TEXT_DIFFERS(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_text),
    /** [MidCompare.over]가 있어야 한다. */
    OVER_AMOUNT(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_over),
    /** [MidCompare.over]·[MidCompare.spent]가 있어야 한다. */
    OVER_WITH_SPENT(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_over_with_spent),
    AMOUNT_UNREAD(R.string.safety_sa_title_unplanned, R.string.safety_sa_why_amount_unread),
    /** [MidCompare.approvedCurrency]가 있어야 한다. */
    CURRENCY_DIFFERS(R.string.safety_sa_title_unplanned, R.string.safety_pay_why_currency),
    /** [MidCompare.usedCount]가 있어야 한다(안내 글은 복수형). */
    COUNT_USED(R.string.safety_sa_title_unplanned, R.plurals.safety_sa_why_count_used),
    /**
     * 계획대로 가는 결제·송금(앱·종류·횟수가 맞고 금액을 읽었고 한도 안) — 호박색 중간 창이 아니라 별도 "마지막 확인" 창이다(SA-FR-25~28).
     * 송금의 제목은 [MidCompare.titleRes]가 고른다.
     */
    PLANNED_MONEY(R.string.safety_sa_title_pay, R.string.safety_sa_why_planned_money),
    ALWAYS_ASK(R.string.safety_sa_title_again, R.string.safety_sa_why_always),
}

/** 시작 승인이 끝난 까닭(SA-FR-56 — 보이는 글에만 쓰고 판정에는 쓰지 않는다). */
enum class PlanEndCause(val res: Int) {
    SCREEN_OFF(R.string.safety_sa_ended_screen_off),
    IDLE(R.string.safety_sa_ended_idle),
    EXPIRED(R.string.safety_sa_ended_expired),
    SETTINGS(R.string.safety_sa_ended_settings),
    WINDOW_STOPPED(R.string.safety_sa_ended_window_stopped),
    WINDOW_TIMEOUT(R.string.safety_sa_ended_window_timeout),
    NEW_PLAN_REFUSED(R.string.safety_sa_ended_new_plan_refused),
    HANDOFF_CANCELLED(R.string.safety_sa_ended_handoff_cancelled),
    HANDOFF_TIMEOUT(R.string.safety_sa_ended_handoff_timeout),
}

/**
 * 중간 창의 "승인하신 것"·"지금 하려는 것" 자료. 값은 모두 폰이 계산했거나 화면에서 읽은 것이고, 승인한 받는 사람·글만 시작 창에서 사람이 승인한 값이다(SA-FR-31).
 * "지금 하려는 것"의 앱·종류·금액·받는 사람은 [ApprovalPrompt]의 칸을 그대로 쓰고, 여기에는 그 밖의 것만 담는다.
 * data class가 아니다 — 글이 toString으로 새지 않게(SA-FR-21).
 */
class MidCompare(
    val reason: MidReason,
    /** [MidReason.PLAN_ENDED]일 때. */
    val endCause: PlanEndCause? = null,
    /** 승인하신 것. 비면 "없어요"([MidReason.PLAN_ENDED]면 "이미 끝났어요"). */
    val approved: List<PlanItem> = emptyList(),
    val over: MoneyValue? = null,
    val spent: MoneyValue? = null,
    val usedCount: Int? = null,
    /** 지금 입력 칸의 글 전문(여러 줄일 수 있다). */
    val nowText: String? = null,
    /** [MidReason.PLANNED_MONEY]의 "승인하신 한도". */
    val cap: MoneyValue? = null,
    val approvedCurrency: String? = null,
) {
    /** 창 제목. [kind]는 [ApprovalPrompt.kind]. */
    fun titleRes(kind: OutKind?): Int =
        if (reason == MidReason.PLANNED_MONEY && kind == OutKind.MONEY) R.string.safety_sa_title_transfer else reason.titleRes

    /** 안내 글. 필요한 값이 빠지면 만들 수 없다(틀린 숫자를 지어내지 않는다). */
    fun body(): Text = when (reason) {
        MidReason.PLAN_ENDED -> TextRef(reason.bodyRes, TextRef(requireNotNull(endCause).res))
        MidReason.OVER_AMOUNT, MidReason.OVER_WITH_SPENT -> TextRef(reason.bodyRes, MoneyText(requireNotNull(over)))
        MidReason.CURRENCY_DIFFERS -> TextRef(reason.bodyRes, requireNotNull(approvedCurrency))
        MidReason.COUNT_USED -> requireNotNull(usedCount).let { TextRef.plural(reason.bodyRes, it, it) }
        else -> TextRef(reason.bodyRes)
    }
}
