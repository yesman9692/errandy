package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.SafetyTexts

import java.io.File

/**
 * 폰 로컬 감사 기록 파일 하나. 쓰는 곳 둘: `plan_audit.log`(작업 승인 PLAN_*, 0.2.18 M-2) · `click_audit.log`(탭 `CLICK ...` — 승인 없이 통과한 것과 승인·거절·시간 초과된 것,
 * 거절된 앱 열기 `OPEN_APP_REFUSED`, 홈 위젯 때문에 가린 `SCREEN_HIDDEN_BY_WIDGET`; 0.2.18 M-5 + 실기 보완 1·6·7).
 * 직행 도구 기록(200건 고리)과 **분리된** 파일이라 읽기 도구를 많이 불러도 밀려나지 않는다. 최근 [keep]줄(기본 [KEEP])을 지키고, [maxAgeMs]가 있으면 그보다 오래된 줄은 버린다
 * (두 기록 모두 30일). PC로 나가지 않는다 - PC로 가는 코드는 이 파일을 만지지 않는다(시험이 확인).
 * 줄에는 종류·앱·금액·사유·단추 이름(40자)·앱 열기에 준 이름(40자)·위젯 패키지 이름만 있고 보낸 글·받는 사람은 없다(K16).
 */
class PlanAuditLog(
    private val file: File, private val clock: () -> Long = System::currentTimeMillis,
    private val keep: Int = KEEP, private val maxAgeMs: Long = 0L,
) {
    companion object { const val KEEP = 1000 }
    private val trimAt get() = keep + keep * 3 / 10
    private val lock = Any()
    private var writes = 0

    fun record(line: String) {
        synchronized(lock) {
            try {
                file.parentFile?.mkdirs()
                file.appendText("${clock()} ${line.replace('\n', ' ').take(200)}\n", Charsets.UTF_8)
                if (++writes % 100 == 0 || writes == 1) trimIfNeeded()
            } catch (_: Exception) { /* 기록 실패가 동작을 막지 않는다 */ }
        }
    }

    private fun trimIfNeeded() {
        var lines = file.readLines(Charsets.UTF_8)
        // 기간으로도 자른다(0.2.19 M-3): maxAgeMs가 있으면 그보다 오래된 줄은 버리고, 개수 상한은 그다음에 적용한다
        if (maxAgeMs > 0) { val limit = clock() - maxAgeMs; lines = lines.filter { (it.substringBefore(' ').toLongOrNull() ?: Long.MAX_VALUE) >= limit } }
        if (lines.size > trimAt) lines = lines.takeLast(keep)
        file.writeText(lines.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
    }

    fun recent(limit: Int = 100): List<String> = synchronized(lock) {
        try { if (file.exists()) file.readLines(Charsets.UTF_8).takeLast(limit) else emptyList() } catch (_: Exception) { emptyList() }
    }
}

/** 작업 승인이 살아 있는 동안 작은 창에 보이는 한 줄 (0.2.18 M-3, 실기 보완 8·피드백 9번). */
object PlanStatusLine {
    /**
     * "승인 중 · 보내기 1/3 · 9분": 승인 범위를 종류별로 쓴 횟수/허용 횟수로, 남은 분은 숫자만. 말풍선 한 줄([TextFit.LINE_UNITS])에 들어가도록 앞에서부터 담다가 넘치면 뒤를 뺀다
     * (종류가 여럿이면 앞의 것만 보인다). 숫자는 전부 폰이 센 값이다 - 계획서에 Claude가 쓴 제목·단계 글은 넣지 않는다. 탐색 동작(앱 열기·스크롤)은 세지 않는다.
     * 읽기 전용이다: 승인이 만료됐어도 여기서 없애지 않는다(메인 스레드에서 호출돼도 기록 파일을 쓰지 않는다, [PolicyEngine.peekPlan]).
     */
    fun of(t: SafetyTexts, engine: PolicyEngine): String? {
        val p = engine.peekPlan() ?: return null
        val mins = (engine.planSecondsLeft(p) + 59) / 60 // 같은 승인 p 기준(peek를 두 번 불러 사이에 승인이 바뀌면 사용 횟수와 남은 분이 어긋난다)
        return fit(t.get(R.string.safety_overlay_plan_head), p.usage().map { (k, used, total) -> t.get(R.string.safety_overlay_plan_part, t.get(overlayKindRes(k)), used, total) }, t.get(R.string.safety_overlay_plan_minutes, mins))
    }

    /** 말풍선 한 줄에 맞게 짧게 쓴 종류 이름(계획서의 [PlanItemKind.label]보다 짧다). */
    private fun overlayKindRes(k: PlanItemKind): Int = when (k) {
        PlanItemKind.PAY -> R.string.safety_overlay_use_pay
        PlanItemKind.MONEY -> R.string.safety_overlay_use_money
        PlanItemKind.INSTALL -> R.string.safety_overlay_use_install
        PlanItemKind.CALL -> R.string.safety_overlay_use_call
        PlanItemKind.SEND -> R.string.safety_overlay_use_send
        PlanItemKind.POST -> R.string.safety_overlay_use_post
        PlanItemKind.DELETE -> R.string.safety_overlay_use_delete
    }

    /**
     * [head]에 [parts]를 앞에서부터 한 줄에 들어가는 만큼 " · "로 이어 붙이고, [tail](남은 분)은 **자리를 먼저 확보**해 둬서 앞 항목이 많아도 꼬리가 밀려나지 않는다(L-6).
     * 꼬리조차 head와 함께 안 들어가면 꼬리를 뺀다.
     */
    fun fit(head: String, parts: List<String>, tail: String?): String {
        val tailPart = tail?.let { " · $it" }.orEmpty()
        val tailFits = tailPart.isNotEmpty() && TextFit.units(head + tailPart) <= TextFit.LINE_UNITS
        val budget = TextFit.LINE_UNITS - if (tailFits) TextFit.units(tailPart) else 0.0
        var line = head
        for (x in parts) { val next = "$line · $x"; if (TextFit.units(next) <= budget) line = next }
        return if (tailFits) line + tailPart else line
    }
}
