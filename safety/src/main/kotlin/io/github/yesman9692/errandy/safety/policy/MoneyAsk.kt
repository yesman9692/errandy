package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.text.Text

/**
 * 돈 승인 창(시안 27 안 A)과 주고받는 값(docs/spec-pay-match.md). 금액·받는 분은 **Claude가 적고 폰이 지금 화면에서 대조한 글 그대로**다
 * (통화를 바꾸거나 쉼표를 넣지 않는다). 폰은 금액을 해석해 고르지 않는다. 값은 메모리에만 있고 응답·기록에 싣지 않는다.
 */
enum class MoneyAskKind { TRANSFER, PAY }

/** 창의 까닭 한 줄(7절). 있으면 카드를 호박색으로 한다. 모두 막지 않고 지문으로 묻는다. */
enum class PlanMismatch {
    /** 승인하신 한도([MoneyAsk.limit])보다 많아요. */
    OVER_LIMIT,
    /** 승인하신 통화([MoneyAsk.limit])와 달라요. */
    OTHER_CURRENCY,
    /** 금액 숫자나 통화가 없어 승인하신 금액과 견줄 수 없어요(적은 글은 그대로 보인다). */
    UNCOUNTABLE,
    /** 승인하신 분은 [MoneyAsk.plannedTo]예요. */
    OTHER_PAYEE,
    /** 앱·종류·횟수가 다름, 계획 없음 - 지금 있는 글([MoneyAsk.planNote]) 그대로. */
    OTHER,
}

/** 화면 좌표의 네모(맞은 글자·누를 단추) - 창 자리 고르기(PM-FR-9)와 테두리(PM-FR-10)에 쓴다. */
data class ScreenBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

class MoneyAsk(
    val kind: MoneyAskKind,
    /** 앱 이름(폰이 읽은 라벨)과 패키지(라벨 사칭 대비). */
    val appName: String, val packageName: String?,
    /** 금액 글. null이면 값 없는 호박색 창(2절 4번: 이 화면에는 아직 금액이 없어요) - 이때 [to]도 null이고 네모도 없다. */
    val amount: String?,
    /** 송금이면 받는 분, 결제면 가게. */
    val to: String?,
    /** 창을 띄우기 전에 화면에서 적은 금액·받는 분을 찾았나(못 찾으면 창에 "못 찾았어요"). 막는 데 쓰지 않는다. */
    val amountFound: Boolean = false, val toFound: Boolean = false,
    val mismatch: PlanMismatch? = null,
    val limit: MoneyValue? = null, val plannedTo: String? = null, val planNote: Text? = null,
    /** 맞은 금액 전부 - 창이 하나도 가리면 안 된다. */
    val amountBoxes: List<ScreenBox> = emptyList(),
    /** 맞은 받는 분 - 적어도 한 곳은 가리면 안 된다. */
    val toBoxes: List<ScreenBox> = emptyList(),
    /** 누를 단추 - 가리면 안 된다. */
    val buttonBox: ScreenBox? = null,
    /** 화면에서 읽은 누를 단추의 글 - 값 없는 창의 "누를 단추" 줄과 지문 창에 쓴다. */
    val buttonLabel: String? = null,
    /** Claude가 `value`·`currency`로 준 견준 값. [amount] 글과 다르게 적었으면 창에서 보인다. */
    val value: MoneyValue? = null,
) {
    override fun toString() = "MoneyAsk($kind)"
}

/** 돈 승인 창의 결과. */
enum class MoneyOutcome {
    APPROVED, DENIED, TIMEOUT, STOPPED, POLICY_BLOCKED, CANCELLED,
    /** [지문으로 …]을 누른 순간 적힌 값이 이미 달라졌다(4절) - 지문을 받지 않는다. */
    CHANGED,
}
