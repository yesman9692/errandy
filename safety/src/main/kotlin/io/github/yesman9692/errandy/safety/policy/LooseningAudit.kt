package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef

/**
 * 0.2.21 M-1: 보안을 느슨하게 하는 변경(손잡이·차단 해제·소통 앱 빼기·인텐트 항목 완화)의 한 줄 문구와 기록 통로.
 * 인증 창 부제에 같은 문구를 보여 "무엇에 동의하는지"를 사람이 알게 하고, 바뀐 뒤에는 폰 알림 한 줄과 영구 감사 기록(plan_audit.log)을 남긴다.
 * 줄에는 대상 이름과 단계만 있고 PC로 나가지 않는다.
 *
 * 줄은 글이 아니라 글 참조값([Text])으로 흐른다 — 풀이는 기록·알림을 만드는 쪽([PolicyRuntime])이 쓰는 순간의 앱 언어로 한다(5.9).
 * "설정 변경 …" 요약 줄은 글자가 아니라 [report]의 `lead` 표시로 알림 맨 앞에 놓는다(T-3: 글로 순서를 정하지 않는다).
 */
object LooseningAudit {
    /**
     * 알림·기록 한 줄. [lead]는 알림에서 맨 앞에 놓을 요약 줄("설정 변경 — …")이라는 표시.
     * [applied]가 false면 거절·취소·시간 초과처럼 아무것도 바뀌지 않은 줄이다(알림 제목이 달라진다).
     */
    class Line(val text: Text, val lead: Boolean = false, val applied: Boolean = true)

    /** 영구 감사 기록: 줄마다. */
    @Volatile var sink: ((Text) -> Unit)? = null
    /** 폰 알림: [batch] 하나(= 적용 한 번)에 한 번. */
    @Volatile var notice: ((List<Line>) -> Unit)? = null
    private val collecting = ThreadLocal<MutableList<Line>>()

    fun report(text: Text, lead: Boolean = false, applied: Boolean = true) {
        try { sink?.invoke(text) } catch (_: Exception) {}
        val line = Line(text, lead, applied)
        collecting.get()?.add(line) ?: notify(listOf(line))
    }

    /** [block] 안에서 난 줄을 알림 하나로 묶는다. 겹쳐 부르면 바깥 것이 한 번만 알린다. 도중에 예외가 나도 적힌 만큼은 알린다. */
    fun <T> batch(block: () -> T): T {
        if (collecting.get() != null) return block()
        val lines = ArrayList<Line>()
        collecting.set(lines)
        try { return block() } finally {
            collecting.remove()
            if (lines.isNotEmpty()) notify(lines)
        }
    }

    private fun notify(lines: List<Line>) { try { notice?.invoke(lines) } catch (_: Exception) {} }

    /** 알림 제목: 바뀐 줄이 하나라도 있으면 "넓어졌어요", 하나도 없으면 "바뀌지 않았어요". */
    fun noticeTitle(lines: List<Line>): Int =
        if (lines.any { it.applied }) R.string.safety_notif_loosened_title else R.string.safety_notif_unchanged_title

    /** 알림의 (접힌 한 줄, 펼친 글). 요약([Line.lead]) 줄이 있으면 맨 앞에. */
    fun noticeText(t: SafetyTexts, lines: List<Line>): Pair<String, String> {
        val ordered = lines.sortedBy { if (it.lead) 0 else 1 }.map { it.text.resolve(t) }
        val short = if (ordered.size == 1) ordered[0] else t.plural(R.plurals.safety_audit_notice_many, ordered.size, ordered.size, ordered[0])
        return short to ordered.joinToString("\n")
    }

    /** "K7 인증번호 가리기: 켬(기본) → 끔" */
    fun knobChange(k: Knob, from: String, to: String): Text =
        TextRef(R.string.safety_settings_knob_line, k.id.uppercase(), TextRef(k.titleRes), levelText(k, from), levelText(k, to))

    private fun levelText(k: Knob, v: String): Text = k.valueText(v)

    fun blockRemoval(names: List<String>): Text = TextRef(R.string.safety_audit_block_removal, names.joinToString(", ").take(120))
    fun commsRemoval(name: String): Text = TextRef(R.string.safety_audit_comms_removal, name)
    fun intentChange(name: String, risk: String, description: String): Text = TextRef(R.string.safety_audit_intent_change, name, risk, description.take(60))
}
