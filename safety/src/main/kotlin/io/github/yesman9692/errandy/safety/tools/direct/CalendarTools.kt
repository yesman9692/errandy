package io.github.yesman9692.errandy.safety.tools.direct

import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** 일정 조회: 기간 지정 필수, 한 번에 31일까지(T15). 수정·삭제 도구는 만들지 않는다. */
class CalendarListTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_calendar_list"
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private class Parsed(val range: DirectArgs.TimeRange, val limit: Int)

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.READ },
        parse = { Parsed(DirectArgs.parseCalendarRange(it, zone), DirectArgs.parseLimit(it)) },
        summarize = { p -> env.texts.get(R.string.safety_sum_calendar_list, DirectArgs.isoLocal(p.range.startMillis, zone).take(10), DirectArgs.isoLocal(p.range.endMillis, zone).take(10)) },
    ) { p ->
        env.requirePermission(android.Manifest.permission.READ_CALENDAR)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, p.range.startMillis)
            ContentUris.appendId(it, p.range.endMillis)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY,
        )
        val events = JSONArray()
        var truncated = false
        env.context.contentResolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (events.length() >= p.limit) { truncated = true; break }
                val begin = c.getLong(1)
                val end = c.getLong(2)
                val allDay = c.getInt(4) == 1
                events.put(JSONObject().apply {
                    put("title", DirectArgs.display(c.getString(0), 200))
                    if (allDay) {
                        put("all_day", true)
                        put("start_date", DirectArgs.allDayDate(begin))
                        put("end_date", DirectArgs.allDayLastDate(end))
                    } else {
                        put("all_day", false)
                        put("start", DirectArgs.isoLocal(begin, zone))
                        put("end", DirectArgs.isoLocal(end, zone))
                    }
                    c.getString(3)?.takeIf { it.isNotBlank() }?.let { put("location", DirectArgs.display(it, 200)) }
                })
            }
        } ?: throw DirectToolException("tool_failed", "calendar provider unavailable")
        ok {
            put("notice", EXTERNAL_NOTICE)
            put("events", events)
            put("truncated", truncated)
        }
    }
}

/** 일정 추가: 제목·시각·장소·메모만. 참석자 초대·수정·삭제 없음. */
class CalendarAddTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_calendar_add"
    private val zone: ZoneId get() = ZoneId.systemDefault()

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.LOW_WRITE },
        parse = { DirectArgs.parseEvent(it, zone) },
        summarize = { e -> env.texts.get(R.string.safety_sum_calendar_add, DirectArgs.display(e.title, 20)) },
    ) { e ->
        env.requirePermission(android.Manifest.permission.WRITE_CALENDAR)
        env.requirePermission(android.Manifest.permission.READ_CALENDAR) // 캘린더 목록 조회에 필요
        val calId = env.settings.calendarId() ?: pickWritableCalendar()
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, e.title)
            put(CalendarContract.Events.DTSTART, e.startMillis)
            put(CalendarContract.Events.DTEND, e.endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, e.timeZoneId)
            put(CalendarContract.Events.ALL_DAY, if (e.allDay) 1 else 0)
            e.location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            e.notes?.let { put(CalendarContract.Events.DESCRIPTION, it) }
        }
        val created = env.context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw DirectToolException("tool_failed", "calendar insert returned null")
        ok {
            put("event_id", ContentUris.parseId(created))
            put("calendar_id", calId)
        }
    }

    /** 쓰기 가능 + 표시 중인 캘린더. 기본(IS_PRIMARY) 우선. */
    private fun pickWritableCalendar(): Long {
        val projection = arrayOf(
            CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.VISIBLE,
        )
        var first: Long? = null
        env.context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val writable = c.getInt(2) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR && c.getInt(3) == 1
                if (!writable) continue
                if (c.getInt(1) == 1) return c.getLong(0)
                if (first == null) first = c.getLong(0)
            }
        }
        return first ?: throw DirectToolException("no_writable_calendar")
    }
}
