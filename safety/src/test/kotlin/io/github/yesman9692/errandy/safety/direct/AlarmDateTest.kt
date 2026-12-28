package io.github.yesman9692.errandy.safety.direct

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** 25절: 날짜를 준 알람은 다음에 오는 그 시각일 때만 맞춘다. */
class AlarmDateTest {
    private fun args(date: String, h: Int, m: Int) = JSONObject().put("hour", h).put("minute", m).put("date", date)
    private fun detail(a: JSONObject, now: LocalDateTime): String? =
        try { DirectArgs.parseAlarm(a, now); null } catch (e: DirectToolException) { e.toErrorString() }

    private val night = LocalDateTime.of(2026, 12, 31, 23, 50)

    @Test fun `자정 앞뒤 - 오늘 남은 시각과 내일 새벽은 맞춘다`() {
        assertEquals(LocalDate.of(2026, 12, 31), DirectArgs.parseAlarm(args("2026-12-31", 23, 55), night).date)
        assertEquals(LocalDate.of(2027, 1, 1), DirectArgs.parseAlarm(args("2027-01-01", 0, 5), night).date)
        assertEquals(null, detail(args("2027-01-01", 7, 0), LocalDateTime.of(2027, 1, 1, 0, 1)))
    }

    @Test fun `24시간 경계 - 내일 같은 분까지만`() {
        assertEquals(null, detail(args("2027-01-01", 23, 50), night))
        assertEquals(true, detail(args("2027-01-01", 23, 51), night)!!.contains(DirectArgs.ALARM_TOO_FAR))
        assertEquals(true, detail(args("2027-01-02", 0, 5), night)!!.contains(DirectArgs.ALARM_TOO_FAR))
    }

    @Test fun `지난 시각과 지금은 거절`() {
        for (a in listOf(args("2026-12-31", 23, 50), args("2026-12-31", 7, 0), args("2026-12-30", 23, 55)))
            assertEquals(true, detail(a, night)!!.contains(DirectArgs.ALARM_PAST))
        // 같은 분의 몇 초 뒤도 지난 것이다(시계는 다음 날로 맞춘다)
        assertEquals(true, detail(args("2026-12-31", 23, 50), night.plusSeconds(30))!!.contains(DirectArgs.ALARM_PAST))
    }

    @Test fun `날짜와 요일을 함께 주거나 날짜 모양이 틀리면 거절`() {
        assertEquals(true, detail(args("2027-01-01", 7, 0).put("days", JSONArray(listOf("mon"))), night)!!.startsWith("invalid_args"))
        for (bad in listOf("tomorrow", "2027/01/01", "2027-13-01")) assertEquals(bad, true, detail(args(bad, 7, 0), night)!!.startsWith("invalid_args"))
    }

    @Test fun `L-48 요약에는 날짜나 매주 요일이 있다`() {
        val ko = io.github.yesman9692.errandy.safety.text.TestTexts.ko
        fun sum(a: JSONObject) = io.github.yesman9692.errandy.safety.tools.direct.alarmSummary(ko, DirectArgs.parseAlarm(a, night), night)
        assertEquals("알람 07:00 추가 · 2027-01-01 하루", sum(JSONObject().put("hour", 7).put("minute", 0)))
        assertEquals("알람 23:55 추가 · 2026-12-31 하루", sum(args("2026-12-31", 23, 55)))
        assertEquals("알람 07:00 추가 · 매주 월, 수요일", sum(JSONObject().put("hour", 7).put("minute", 0).put("days", JSONArray(listOf("wed", "mon")))))
    }

    @Test fun `날짜가 없으면 지금처럼`() {
        val a = DirectArgs.parseAlarm(JSONObject().put("hour", 7).put("minute", 0).put("days", JSONArray(listOf("mon"))), night)
        assertEquals(null, a.date); assertEquals(1, a.days.size)
    }
}
