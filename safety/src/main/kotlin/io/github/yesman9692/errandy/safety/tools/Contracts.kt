package io.github.yesman9692.errandy.safety.tools
import io.github.yesman9692.errandy.contracts.MoneyValue
import java.text.Normalizer
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.TextRef
import org.json.JSONObject
enum class Tier { DIRECT, SIDE, FULL }
enum class Risk { READ, LOW_WRITE, HIGH, BLOCKED }

/**
 * 나가는 동작의 종류 (spec 5.4, 개정 6). 판정 결과는 이 종류 이름으로 정책 관문·승인 창·기록·작업 승인 범위에 똑같이 쓰인다.
 * [biometric]: K2 기본값에서 생체인증을 요구하나(결제·주문, 돈, 설치, 통화). [labelRes]: 승인 창에 보이는 이름의 글 번호.
 */
enum class OutKind(val labelRes: Int, val biometric: Boolean) {
    PAY(R.string.safety_out_pay, true), MONEY(R.string.safety_out_money, true), SEND(R.string.safety_out_send, false), POST(R.string.safety_out_post, false),
    DELETE(R.string.safety_out_delete, false), INSTALL(R.string.safety_out_install, true), CALL(R.string.safety_out_call, true),
    ACCOUNT(R.string.safety_out_account, true);

    /** 승인 창에 보이는 이름(글 참조값 — 그리는 순간의 언어로 풀린다). 판정은 이 이름이 아니라 종류 자체로 한다. */
    val ref: TextRef get() = TextRef(labelRes)
    fun label(t: SafetyTexts): String = t.get(labelRes)
}

data class ToolResult(val ok: Boolean, val data: JSONObject? = null, val error: String? = null)

/**
 * "지금 보낼 글" - `phone_reply`만 쓴다(도구가 이미 가진 답장 글). 화면 도구는 입력 칸을 읽어 견주지 않는다(기획서 5.2).
 * 글은 기록·로그·응답에 싣지 않는다(SA-FR-21).
 */
sealed class SendText {
    /** 읽을 칸이 딱 하나였고 글이 있다. */
    class Read(val text: String) : SendText() { override fun toString() = "Read" }
    /** 입력 칸은 하나인데 비어 있다(힌트만 있는 것 포함). */
    object Empty : SendText() { override fun toString() = "Empty" }
    /** 칸이 없음·둘 이상·읽기 실패·비밀번호 칸. 글이 같은지 알 수 없다. */
    object Unreadable : SendText() { override fun toString() = "Unreadable" }

    companion object {
        /** 같은 글로 보는 기준(SA-FR-15): NFC, 줄바꿈 통일, 앞뒤 공백 제거. 대소문자·띄어쓰기·이모지는 그대로다. */
        fun normalize(s: String): String = Normalizer.normalize(s.replace("\r\n", "\n").replace('\r', '\n'), Normalizer.Form.NFC).trim()
        fun same(a: String, b: String): Boolean = normalize(a) == normalize(b)
    }
}

/**
 * 누르기·입력 완료·좌표 밀기마다 Claude가 적는 답 `does`(기획서 4절). 폰은 이 답을 뒤집지 않는다.
 * [wire]는 도구 인자에 적는 낱말이다.
 */
enum class Does(val wire: String) {
    NONE("none"), MONEY("money"), SEND("send"), POST("post"), DELETE("delete"), INSTALL("install"), CALL("call"), OTHER("other");
    companion object {
        fun parse(s: String?): Does? = values().firstOrNull { it.wire == s }
        val WIRE: List<String> = values().map { it.wire }
    }
}

/**
 * 돈 창에 보일 값: Claude가 적은 금액·받는 분과, 창을 띄우기 전에 화면에서 찾았는지(기획서 5.3). 막는 데 쓰지 않는다.
 * 값은 메모리에만 있고 응답·기록에 싣지 않는다.
 */
class MoneyClaim(
    val amount: String? = null, val to: String? = null,
    val amountFound: Boolean = false, val toFound: Boolean = false,
    val amountBoxes: List<io.github.yesman9692.errandy.safety.policy.ScreenBox> = emptyList(),
    val toBoxes: List<io.github.yesman9692.errandy.safety.policy.ScreenBox> = emptyList(),
    val buttonBox: io.github.yesman9692.errandy.safety.policy.ScreenBox? = null, val buttonLabel: String? = null,
) {
    override fun toString() = "MoneyClaim(amountFound=$amountFound, toFound=$toFound)"
}

/**
 * 정책 관문에 묻는 한 건. 종류는 Claude의 답([does])이나 도구 자체([kind])가 정한다 - 폰이 화면 글로 추측하지 않는다.
 * @param kind 도구 자체가 뜻인 나가는 동작(`phone_reply`·intent 등). 화면 도구의 누르기는 [does]가 정한다.
 * @param does Claude의 답. 누르기·입력 완료·좌표 밀기에서만 있다(null = 답이 필요 없는 동작).
 * @param value Claude가 `value`·`currency`로 준 금액(없거나 잘못됐으면 null - 지문을 묻는 쪽). `amount` 글에서는 뽑지 않는다
 * @param recipient Claude가 적은 `to`(받는 분·가게). 화면에서 읽은 값이 아니다
 * @param grantable false면 작업 승인(시작 계획)으로 풀 수 없다(자동화 앱 등)
 * @param appLabel 승인 창 첫 줄에 보일 앱 이름. 승인 창에만 쓴다 - 응답·작업 기록에는 싣지 않는다(V-FR-040)
 * @param preview 승인 창에만 보일 보낼 글 앞부분(인증번호 가림을 거친 값). 응답·작업 기록에는 싣지 않는다(V-FR-040)
 */
data class ActionRequest(
    val tool: String, val targetPackage: String?, val risk: Risk, val summary: String,
    val kind: OutKind? = null, val does: Does? = null,
    val value: MoneyValue? = null, val recipient: String? = null,
    val grantable: Boolean = true,
    val appLabel: String? = null, val preview: String? = null,
    /** `phone_reply`만: 답장 글(계획의 보낼 글과 견준다). */
    val sendText: SendText? = null,
    /** 입력 완료(`submit`)다. 엔터가 줄바꿈이라 안 보내졌으면 횟수를 돌려줄 수 있다. */
    val submit: Boolean = false,
    /** 돈 창에 보일 값(`does=money`일 때만). */
    val money: MoneyClaim? = null,
    /** 화면을 읽어 [money]를 만드는 일. 창을 띄울 때만 부른다(13.2: 바로 누를 때는 읽지 않는다). */
    val moneyRead: (() -> MoneyClaim)? = null,
)
sealed class Decision {
    object Allow : Decision()
    /** [cause]: 화면 도구·정책 관문 거부의 "왜"([io.github.yesman9692.errandy.contracts.DenyCauses] 닫힌 값). 없으면 null(이유를 싣지 않는 거부). */
    /** [detail]: Claude에게 그대로 돌려줄 고정 문장(돈 누름의 까닭). 화면에서 읽은 글은 넣지 않는다. */
    /** [apps]: 화면을 막은 막힌 앱의 패키지들(까닭이 blocked_app일 때). 이름은 외부 글이라 [detail]에 섞지 않는다. */
    data class Deny(val reason: String, val cause: String? = null, val detail: String? = null, val apps: List<String> = emptyList()) : Decision()
    data class NeedApproval(val prompt: ApprovalPrompt, val biometric: Boolean) : Decision()
}
enum class ApprovalResult { APPROVED, DENIED, TIMEOUT }
interface PolicyGate {
    suspend fun check(req: ActionRequest): Decision
    suspend fun requestApproval(prompt: ApprovalPrompt, biometric: Boolean): ApprovalResult
    fun isBlockedPackage(pkg: String?): Boolean
    /**
     * 홈 화면 위젯의 패키지 때문에 화면 **전체**를 가려야 하나(실기 보완 7). 금융 기본 목록·K8로 막힌 앱일 때만 true.
     * 기본은 [isBlockedPackage]와 같다(구현이 따로 좁히지 않으면 닫힌 쪽).
     */
    fun isWidgetHidingPackage(pkg: String?): Boolean = isBlockedPackage(pkg)
    fun cancelApprovals()
    /** 나가는 누르기를 보내기 직전(16.3 last_out). 이번 명령에 나가는 동작이 없으면 아무 일도 없다. */
    /** 27.3: 이 앱에서 does=none 누름은 승인 창이 뜨지 않는다. 모르면 false(창이 뜰 수 있다고 본다). */
    fun plainPressAsksNothing(pkg: String): Boolean = false
    fun notePressing() {}
    /** 그 누르기의 답이 "눌렸다"로 왔다. */
    fun notePressed() {}
    /** SA-FR-22: 글을 넣은 뒤 첫 누르기를 보내기로 셌는데 [pkg] 입력 칸의 글이 그대로 남아 있다(읽었을 때만 부른다). 횟수를 돌려준다. */
    fun refundSend(pkg: String?) {}
    /**
     * 돈 승인 창(금액·받는 분을 비교하고 지문). [onConfirm]은 [지문으로 …]을 누른 순간 부른다 - false면 화면이 바뀐 것이다.
     * 기본은 지문 창 하나로 묻는다(창을 따로 그리지 않는 구현·시험용).
     */
    suspend fun requestMoneyApproval(prompt: ApprovalPrompt, onConfirm: () -> Boolean): io.github.yesman9692.errandy.safety.policy.MoneyOutcome {
        val r = requestApproval(prompt, true)
        if (r == ApprovalResult.APPROVED && !onConfirm()) return io.github.yesman9692.errandy.safety.policy.MoneyOutcome.CHANGED
        return io.github.yesman9692.errandy.safety.policy.MoneyOutcome.valueOf(r.name)
    }
    /** 이번 명령에서 받은 승인이 그 뒤 끝났나(정지·phone_finish 등). 누르기 직전에 본다. */
    fun approvalRevoked(): Boolean = false
    /** 0.2.21 일시정지 중인가(진행 중 명령이 다음 확인 지점에서 멈춘다) */
    fun isPaused(): Boolean = false
    /** 이번 명령의 승인 창을 앱이 닫았다(대상이 바뀜·화면 회전·창을 못 띄움). 요청이 취소된 것이 아니다. */
    fun noteClosedByApp() {}
    /** 이번 명령의 승인 창을 앱이 닫았나(사용자가 거절한 것도, 요청이 취소된 것도 아니다). */
    fun approvalClosedByApp(): Boolean = false
    /** 금융·결제·인증 기본 목록 앱인가(alpha.5 리뷰 H-2: 한 번 더 누르기가 금융 앱에서는 같은 요소를 한 번 더 확인한다). 기본 false - 엔진만 안다. */
    fun isFinancialPackage(pkg: String?): Boolean = false
    /** 알림창 기다림(alpha.5 10번)이 이번 명령에서 켜져 있나. Dispatcher가 명령마다 켜고 끈다(리뷰 M-3: 전역이 아니라 명령 상태). 기본 꺼짐. */
    fun shadeWaitArmed(): Boolean = false
    /** 알림창 기다림 신호를 던질 때의 장면 열쇠를 Dispatcher에 남긴다(리뷰 H-1). */
    fun noteShadeScene(key: ShadeSceneKey) {}
    /** 알림창 기다림 뒤 다시 실행 중이면 기다리기 전의 장면 열쇠(관문이 지금 장면과 비교한다). 아니면 null. */
    fun shadeResumeKey(): ShadeSceneKey? = null
    /** 다시 실행의 첫 관문이 비교를 통과했다 - 이 열쇠로 더 비교하지 않는다(리뷰 M-5). */
    fun clearShadeResume() {}
}
/**
 * 이 도구의 오류 결과 `data.message`는 폰이 만든 고정 문장(인자 검사 이유 등 — 화면·알림 글 없음)이라 `detail`로 내보내도 된다(계약 `CoreResult.Err.detail`).
 * 화면 도구(ScreenTool)는 따로 이미 그렇게 다룬다.
 */
interface FixedErrorDetail

interface PhoneTool {
    val name: String
    val tier: Tier
    suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult
}
object ToolRegistry {
    private val tools = linkedMapOf<String, PhoneTool>()
    fun register(t: PhoneTool) { tools[t.name] = t }
    fun get(name: String): PhoneTool? = tools[name]
    fun all(): List<PhoneTool> = tools.values.toList()
}
