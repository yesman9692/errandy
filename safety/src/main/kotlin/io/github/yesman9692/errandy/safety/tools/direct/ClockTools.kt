package io.github.yesman9692.errandy.safety.tools.direct

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.AlarmClock
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectFlow
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject

/**
 * 시계 앱에 "화면 생략" 요청을 보낸다. 시계 앱이 실제로 알람·타이머를 만들었는지는 앱에서 확인할 수 없다
 * (요청 전달 성공 = requested). 기존 알람의 조회·수정·삭제는 공개 통로가 없어 만들지 않는다.
 */
private fun DirectEnv.sendClockIntent(intent: Intent, note: String = "The request was sent to the clock app. The phone cannot confirm that it was created."): JSONObject {
    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
        try { io.github.yesman9692.errandy.safety.overlay.WorkSession.noteAgentLaunch(null) } catch (_: Throwable) {}
    } catch (e: ActivityNotFoundException) {
        throw DirectToolException("clock_app_missing")
    }
    scheduleAfterForeignUi()
    return JSONObject().put("requested", true).put("note", note)
}

class AlarmSetTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_alarm_set"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.LOW_WRITE }, { DirectArgs.parseAlarm(it) },
        summarize = { a -> alarmSummary(env.texts, a, java.time.LocalDateTime.now()) },
    ) { a ->
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, a.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, a.minute)
        a.label?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        if (a.days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(a.days))
        // 승인을 기다리는 사이 그 시각이 지났으면 시계는 다음 날로 맞춘다: 보내기 직전에 다시 본다
        val late = a.date?.let { d -> try { DirectArgs.requireNextOccurrence(d, a.hour, a.minute, java.time.LocalDateTime.now()); null } catch (e: DirectToolException) { e } }
        if (late != null) return@runGuarded DirectFlow.fail(late.toErrorString())
        ToolResult(true, env.sendClockIntent(intent, alarmNote(a)))
    }

    private fun alarmNote(a: DirectArgs.Alarm): String {
        val rings = a.date ?: DirectArgs.nextOccurrence(a.hour, a.minute, java.time.LocalDateTime.now())
        val kind = when {
            a.days.isNotEmpty() -> "A WEEKLY REPEATING alarm (every week on the given days) was requested from the clock app."
            a.date != null -> "A one-time alarm for ${a.date} was requested from the clock app."
            else -> "A one-time alarm was requested from the clock app; it should ring on $rings."
        }
        return "$kind The phone cannot confirm that it was created."
    }
}

/** 승인 창·기록의 알람 한 줄(L-48): 언제 울리는지(날짜 또는 매주 무슨 요일)를 늘 붙인다. */
internal fun alarmSummary(texts: SafetyTexts, a: DirectArgs.Alarm, now: java.time.LocalDateTime): String {
    val base = a.label?.let { texts.get(R.string.safety_sum_alarm_add_labeled, a.hour, a.minute, DirectArgs.display(it, 20)) }
        ?: texts.get(R.string.safety_sum_alarm_add, a.hour, a.minute)
    if (a.days.isEmpty()) return texts.get(R.string.safety_sum_alarm_on_date, base, (a.date ?: DirectArgs.nextOccurrence(a.hour, a.minute, now)).toString())
    // Calendar 요일 상수(일=1 … 토=7)
    val names = intArrayOf(R.string.safety_day_sun, R.string.safety_day_mon, R.string.safety_day_tue, R.string.safety_day_wed, R.string.safety_day_thu, R.string.safety_day_fri, R.string.safety_day_sat)
    return texts.get(R.string.safety_sum_alarm_weekly, base, a.days.joinToString(", ") { texts.get(names[it - 1]) })
}

class TimerSetTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_timer_set"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.LOW_WRITE }, DirectArgs::parseTimer,
        summarize = { t -> env.texts.get(R.string.safety_sum_timer, t.seconds) },
    ) { t ->
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, t.seconds)
        t.label?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        ToolResult(true, env.sendClockIntent(intent))
    }
}

/**
 * 알람 "끄기" 요청 - 폰에서 사용자 승인이 필수다(HIGH, K22를 어떻게 바꿔도 승인 없이 실행되지 않는다). 이름 또는 시각 하나만 받고 모든 알람 일괄 검색은 없다.
 * [실기 확인: 삼성 시계가 ACTION_DISMISS_ALARM을 어떻게 처리하는지 - 끄기만 하는지, 선택 화면을 띄우는지].
 * 삭제가 아니다: 울리는 중이거나 곧 울릴 그 알람을 끄는 요청이며, 알람 목록에서 지우거나 설정을 바꾸지 않는다.
 * 시계 앱이 실제로 껐는지는 확인할 수 없어 requested로만 답한다.
 */
class AlarmDismissTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_alarm_dismiss"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.HIGH }, DirectArgs::parseAlarmDismiss, // M-15: 항상 폰 승인(정책 관문이 알람 끄기를 강제 승인으로 올린다)
        summarize = { d ->
            if (d.label != null) env.texts.get(R.string.safety_sum_alarm_dismiss_named, DirectArgs.display(d.label, 20))
            else env.texts.get(R.string.safety_sum_alarm_dismiss_time, d.hour!!, d.minute!!)
        },
    ) { d ->
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM)
        if (d.label != null) {
            intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL).putExtra(AlarmClock.EXTRA_MESSAGE, d.label)
        } else {
            // 24시간제 시각(0~23)을 그대로 준다. EXTRA_IS_PM은 12시간제 값과 쓰는 것이라 넣지 않는다.
            intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                .putExtra(AlarmClock.EXTRA_HOUR, d.hour!!).putExtra(AlarmClock.EXTRA_MINUTES, d.minute!!)
        }
        ToolResult(true, env.sendClockIntent(intent, "A dismiss-alarm request was sent to the clock app. The phone cannot confirm that the alarm was dismissed (or that a picker appeared). This does not delete the alarm."))
    }
}
