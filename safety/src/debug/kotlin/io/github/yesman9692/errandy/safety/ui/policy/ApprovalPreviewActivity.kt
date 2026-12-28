package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.contracts.MoneyValue
import android.app.Activity
import android.os.Bundle
import android.view.View
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.policy.MidCompare
import io.github.yesman9692.errandy.safety.policy.MidReason
import io.github.yesman9692.errandy.safety.policy.MoneyTap
import io.github.yesman9692.errandy.safety.policy.PlanItem
import io.github.yesman9692.errandy.safety.policy.PlanItemKind
import io.github.yesman9692.errandy.safety.policy.PlanSheet
import io.github.yesman9692.errandy.safety.policy.PlanView
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import io.github.yesman9692.errandy.safety.tools.OutKind

/**
 * 개발판 전용 그림 미리보기(시안 비교용). **가짜 자료로 그리기만 한다** — 승인 요청·정책·저장소와 이어져 있지 않고, 단추에 동작이 없다(눌러도 아무 일도 없다).
 * 시험(StartApprovalPreviewIsolatedTest)이 이 파일에 승인 쪽 이름이 없고 단추 동작이 없음을, 그리고 개발판 매니페스트에서만 등록되고 DUMP 권한으로 막혀 있음을 못박는다.
 * 쓰는 법: `adb -s emulator-5554 shell am start -n <앱 패키지>/io.github.yesman9692.errandy.safety.ui.policy.ApprovalPreviewActivity --es scene mid_over`
 * scene = mid_over | mid_noplan | mid_amount_unread | mid_recipient_unread | start_one | start_many | start_pay_randy | start_pay_user | money_pay | money_transfer. held=1은 [화면 보기]를 누르고 있는 모양. 보이는 이름과 대화는 모두 지어낸 것이다. 실제 창의 보호 표시(FLAG_SECURE)는 건드리지 않고 이 미리보기에는 걸지 않는다(화면 캡처용).
 */
class ApprovalPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kit = Kit(this)
        val t = ResSafetyTexts(this)
        val scene = intent.getStringExtra("scene") ?: "mid_over"
        val coupang = PlanItem(PlanItemKind.PAY, "쿠팡이츠", 1, max = krw(30_000))
        val root: View = when (scene) {
            "start_one", "start_many", "start_pay_randy", "start_pay_user" -> {
                val pay = PlanItem(PlanItemKind.PAY, "쿠팡이츠", 1, max = krw(30_000), moneyOut = true)
                val tap = when (scene) { "start_pay_randy" -> MoneyTap.RANDY; "start_pay_user" -> MoneyTap.USER; else -> MoneyTap.NONE }
                val room = PlanItem(PlanItemKind.SEND, "카카오톡", 1, to = "가족")
                val items = when (scene) {
                    "start_one" -> listOf(PlanItem(PlanItemKind.SEND, "카카오톡", 1, to = "가족", text = "오늘 7시쯤 도착해요"))
                    "start_many" -> listOf(coupang, room)
                    else -> listOf(pay, room)
                }
                val sheet = PlanSheet(
                    scopeLines = emptyList(), fixedNote = Raw(""), warnings = emptyList(),
                    claudeTitle = "황금올리브를 주문하고 가족방에 도착 시간을 알려요", claudeSteps = emptyList(),
                    view = PlanView(minutes = 30, items = items, apps = items.map { it.app }, none = emptyList(), moneyTap = tap),
                )
                val frame = SheetFrame(kit, sheet.hasHighLine())
                if (!sheet.hasHighLine()) ApprovalViews.startBand(kit, frame)
                ApprovalViews.plan(kit, frame, sheet)
                val timer = TimerRow(kit, barColor = kit.p.vio); timer.update(55, 0.9f)
                frame.footer.addView(timer.view, kit.lp(bottom = 12))
                frame.footer.addView(ButtonRow(kit, getString(R.string.safety_sa_start_cancel), getString(R.string.safety_sa_start_ok), R.drawable.safety_i_finger, flatVio = true).view)
                frame.applyInsets(); frame.root
            }
            "money_pay", "money_transfer", "money_long" -> {
                val transfer = scene != "money_pay"
                val long = scene == "money_long"
                val prompt = ApprovalPrompt(
                    title = Raw(if (long) "아주아주 긴 이름의 지어낸 은행 앱 이름 열두글자 넘게" else if (transfer) "보기은행" else "쿠팡이츠"), summary = Raw(""), kind = if (transfer) OutKind.MONEY else OutKind.PAY,
                    value = krw(if (long) 1_234_567_890_123L else if (transfer) 20_000 else 27_900),
                    guardRecipient = if (long) "아주아주 긴 이름을 가진 지어낸 받는 분 이름 사십 자에 가까운 길이로 길게 적습니다" else if (transfer) "김보기" else null, compare = MidCompare(MidReason.PLANNED_MONEY, cap = krw(30_000)),
                )
                val card = MoneyCard.from(prompt, t) ?: error("preview money card")
                val frame = MidFrame(kit, sheet = true)
                val parts = ApprovalViews.money(kit, frame, card)
                parts.timer.update(48, 0.8f)
                frame.applyInsets(); frame.root
            }
            else -> {
                val compare = when (scene) {
                    "mid_noplan" -> MidCompare(MidReason.NO_PLAN)
                    "mid_amount_unread" -> MidCompare(MidReason.AMOUNT_UNREAD, approved = listOf(coupang))
                    "mid_recipient_unread" -> MidCompare(MidReason.RECIPIENT_UNREAD, approved = listOf(PlanItem(PlanItemKind.SEND, "카카오톡", 1, to = "가족")))
                    else -> MidCompare(MidReason.OVER_AMOUNT, approved = listOf(coupang), over = krw(11_900))
                }
                val sendScene = scene == "mid_recipient_unread"
                val prompt = ApprovalPrompt(
                    title = Raw(if (sendScene) "카카오톡" else "쿠팡이츠"), summary = Raw(""), kind = if (sendScene) OutKind.SEND else OutKind.PAY,
                    value = if (scene == "mid_amount_unread" || sendScene) null else krw(41_900), compare = compare,
                )
                val card = MidCard.from(prompt, true, t) ?: error("preview card")
                val frame = MidFrame(kit)
                val parts = ApprovalViews.mid(kit, frame, card)
                parts.timer.update(48, 0.8f)
                // 그림용: 누르고 있는 모양(창이 비켜나고 시간 띠만 남는다). 동작은 없다 — 모양만 정해 그린다
                if (intent.getIntExtra("held", 0) == 1) {
                    frame.card.alpha = 0f
                    parts.strip?.show(true, getString(R.string.safety_sa_c_see_release))
                    parts.strip?.update(45, 0.75f, t.plural(R.plurals.safety_sa_auto_stop, 45, 45))
                    window.setDimAmount(0f)
                }
                frame.applyInsets(); frame.root
            }
        }
        setContentView(root)
    }
}

private fun krw(v: Long) = MoneyValue(java.math.BigDecimal.valueOf(v), "KRW")
