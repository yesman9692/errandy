package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.policy.ApprovalPrompt
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.TextRef

import org.json.JSONArray
import org.json.JSONObject
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar

/** 직행 도구 인자 검증 (시스템 경계에서 한 번). 안드로이드 클래스를 쓰지 않아 JVM 단위 테스트가 된다. */
object DirectArgs {
    const val MAX_CALENDAR_DAYS = 31L        // T15: 일정 조회는 한 번에 31일까지
    const val MAX_CALENDAR_RESULTS = 100
    const val DEFAULT_CALENDAR_RESULTS = 50
    const val MAX_CONTACT_RESULTS = 10       // T15: 연락처는 한 번에 10건까지
    const val MAX_TIMER_SECONDS = 86_400
    const val MAX_LABEL = 100
    const val MAX_TITLE = 200
    const val MAX_LOCATION = 200
    const val MAX_NOTES = 2_000
    const val MAX_QUERY = 50
    const val MIN_CONTACT_QUERY = 2          // L-16: 한 글자 검색으로 연락처를 훑지 못하게
    const val MAX_CONTACT_LOOKUPS_PER_DAY = 200
    const val MAX_REPLY = 1_000
    private const val DAY_MS = 86_400_000L

    // ---------- 알람·타이머 ----------
    /** [date]가 있으면 그 날짜의 한 번짜리(25절), [days]가 있으면 매주 반복. 둘은 함께 못 준다. */
    data class Alarm(val hour: Int, val minute: Int, val label: String?, val days: List<Int>, val date: LocalDate? = null)

    const val ALARM_PAST = "that date and time has already passed. Nothing was set"
    const val ALARM_TOO_FAR = "Nothing was set: only the next HH:MM (within 24 hours) can be set directly. Do not send it again without the date " +
        "or with days. Open the Clock app with phone_navigate and pick the date on its screen"

    /** 시계 앱은 날짜를 받지 않는다: [date]의 그 시각이 [now] 뒤에 처음 오는 그 시각일 때만 요일 없이 맞추면 그날 울린다. */
    fun requireNextOccurrence(date: LocalDate, hour: Int, minute: Int, now: LocalDateTime) {
        val target = date.atTime(hour, minute)
        if (!target.isAfter(now)) invalidArgs(ALARM_PAST)
        if (target.isAfter(now.plusDays(1))) invalidArgs(ALARM_TOO_FAR)
    }

    /** 요일 없는 알람이 울리는 날: [now] 뒤에 처음 오는 그 시각. */
    fun nextOccurrence(hour: Int, minute: Int, now: LocalDateTime): LocalDate =
        now.toLocalDate().let { if (it.atTime(hour, minute).isAfter(now)) it else it.plusDays(1) }

    fun parseAlarm(a: JSONObject, now: LocalDateTime = LocalDateTime.now()): Alarm {
        val hour = intArg(a, "hour", 0, 23)
        val minute = intArg(a, "minute", 0, 59)
        val label = optText(a, "label", MAX_LABEL)
        val days = parseDays(a.opt("days"))
        val date = optText(a, "date", 10)?.let {
            try { LocalDate.parse(it) } catch (e: java.time.format.DateTimeParseException) { invalidArgs("date must be YYYY-MM-DD") }
        }
        if (date != null) {
            if (days.isNotEmpty()) invalidArgs("give either date (once) or days (weekly), not both. Nothing was set")
            requireNextOccurrence(date, hour, minute, now)
        }
        return Alarm(hour, minute, label, days, date)
    }

    /** 알람 끄기 요청: 이름(label)으로 찾거나 시각(hour+minute)으로 찾는다. 둘 중 정확히 하나. */
    data class AlarmDismiss(val hour: Int?, val minute: Int?, val label: String?)

    fun parseAlarmDismiss(a: JSONObject): AlarmDismiss {
        val label = optText(a, "label", MAX_LABEL)
        val hasTime = (a.has("hour") && !a.isNull("hour")) || (a.has("minute") && !a.isNull("minute"))
        if (label != null && hasTime) invalidArgs("give either label or hour+minute, not both")
        if (label != null) return AlarmDismiss(null, null, label)
        if (!hasTime) invalidArgs("label or hour+minute is required")
        return AlarmDismiss(intArg(a, "hour", 0, 23), intArg(a, "minute", 0, 59), null)
    }

    /** java.util.Calendar 요일 상수(일=1 … 토=7)를 정렬·중복 제거해서 돌려준다. */
    fun parseDays(v: Any?): List<Int> {
        if (v == null || v == JSONObject.NULL) return emptyList()
        val raw: List<Any?> = when (v) {
            is JSONArray -> (0 until v.length()).map { v.opt(it) }
            is String -> v.split(',', ' ').filter { it.isNotBlank() }
            else -> invalidArgs("days must be an array of weekday names")
        }
        return raw.map { dayOf(it) }.distinct().sorted()
    }

    private fun dayOf(x: Any?): Int {
        val s = (x as? String)?.trim()?.lowercase() ?: invalidArgs("days entries must be strings like mon, tue, wed, thu, fri, sat, sun")
        return when {
            s.startsWith("mon") || s.startsWith("월") -> Calendar.MONDAY // i18n:detect
            s.startsWith("tue") || s.startsWith("화") -> Calendar.TUESDAY // i18n:detect
            s.startsWith("wed") || s.startsWith("수") -> Calendar.WEDNESDAY // i18n:detect
            s.startsWith("thu") || s.startsWith("목") -> Calendar.THURSDAY // i18n:detect
            s.startsWith("fri") || s.startsWith("금") -> Calendar.FRIDAY // i18n:detect
            s.startsWith("sat") || s.startsWith("토") -> Calendar.SATURDAY // i18n:detect
            s.startsWith("sun") || s.startsWith("일") -> Calendar.SUNDAY // i18n:detect
            else -> invalidArgs("unknown weekday '$s'")
        }
    }

    data class Timer(val seconds: Int, val label: String?)

    fun parseTimer(a: JSONObject): Timer =
        Timer(intArg(a, "seconds", 1, MAX_TIMER_SECONDS), optText(a, "label", MAX_LABEL))

    // ---------- 캘린더 ----------
    private class ParsedTime(val millis: Long, val date: LocalDate?) // date != null: 날짜만 준 경우

    private fun parseTime(v: Any?, zone: ZoneId, field: String): ParsedTime {
        when (v) {
            null, JSONObject.NULL -> invalidArgs("$field is required")
            is Number -> {
                val ms = v.toLong()
                if (ms <= 0) invalidArgs("$field must be a positive epoch millis")
                return ParsedTime(ms, null)
            }
            is String -> {
                val s = v.trim()
                try {
                    if (Regex("""\d{4}-\d{2}-\d{2}""").matches(s)) {
                        val d = LocalDate.parse(s)
                        return ParsedTime(d.atStartOfDay(zone).toInstant().toEpochMilli(), d)
                    }
                    val iso = s.replace(' ', 'T')
                    val ms = try {
                        OffsetDateTime.parse(iso).toInstant().toEpochMilli()
                    } catch (_: DateTimeException) {
                        LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
                    }
                    return ParsedTime(ms, null)
                } catch (_: DateTimeException) {
                    invalidArgs("$field '$s' is not YYYY-MM-DD or YYYY-MM-DDTHH:MM")
                }
            }
            else -> invalidArgs("$field must be a string or epoch millis")
        }
    }

    data class TimeRange(val startMillis: Long, val endMillis: Long)

    /** end가 날짜만이면 그 날을 포함한다(다음 날 0시 직전까지). 31일을 넘으면 range_too_long. */
    fun parseCalendarRange(a: JSONObject, zone: ZoneId): TimeRange {
        val s = parseTime(a.opt("start"), zone, "start")
        val e = parseTime(a.opt("end"), zone, "end")
        val start = s.millis
        val end = if (e.date != null) e.date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() else e.millis
        if (end <= start) invalidArgs("end must be after start")
        if (end - start > MAX_CALENDAR_DAYS * DAY_MS) {
            throw DirectToolException("range_too_long", "max $MAX_CALENDAR_DAYS days per query")
        }
        return TimeRange(start, end)
    }

    fun parseLimit(a: JSONObject): Int =
        if (a.isNull("limit")) DEFAULT_CALENDAR_RESULTS else intArg(a, "limit", 1, MAX_CALENDAR_RESULTS)

    data class EventSpec(
        val title: String,
        val startMillis: Long,
        val endMillis: Long,
        val allDay: Boolean,
        val timeZoneId: String,
        val location: String?,
        val notes: String?,
    )

    /** 날짜만 주면 종일 일정(UTC 자정 기준, 캘린더 저장소 규약). 참석자 초대 인자는 받지 않는다. */
    fun parseEvent(a: JSONObject, zone: ZoneId): EventSpec {
        val title = optText(a, "title", MAX_TITLE) ?: invalidArgs("title is required")
        val s = parseTime(a.opt("start"), zone, "start")
        val location = optText(a, "location", MAX_LOCATION)
        val notes = optText(a, "notes", MAX_NOTES)
        val hasEnd = !a.isNull("end")
        val e = if (hasEnd) parseTime(a.opt("end"), zone, "end") else null

        if (s.date != null) {
            if (e != null && e.date == null) invalidArgs("start is a date but end has a time")
            val lastDay = e?.date ?: s.date
            if (lastDay.isBefore(s.date)) invalidArgs("end must not be before start")
            return EventSpec(
                title, utcMidnight(s.date), utcMidnight(lastDay.plusDays(1)), true, "UTC", location, notes,
            )
        }
        if (e != null && e.date != null) invalidArgs("end is a date but start has a time")
        val end = e?.millis ?: (s.millis + 3_600_000L)
        if (end <= s.millis) invalidArgs("end must be after start")
        return EventSpec(title, s.millis, end, false, zone.id, location, notes)
    }

    private fun utcMidnight(d: LocalDate): Long = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    // ---------- 연락처 ----------
    fun parseContactQuery(a: JSONObject): String {
        val q = optText(a, "query", MAX_QUERY) ?: invalidArgs("query is required (full export is not supported)")
        if (q.length < MIN_CONTACT_QUERY) invalidArgs("query must be at least $MIN_CONTACT_QUERY chars")
        return q
    }

    // ---------- 미디어·볼륨·손전등·방해금지 ----------
    enum class MediaAction { PLAY, PAUSE, NEXT, PREVIOUS, NOW_PLAYING }

    fun parseMedia(a: JSONObject): MediaAction = when (reqText(a, "action").lowercase()) {
        "play" -> MediaAction.PLAY
        "pause" -> MediaAction.PAUSE
        "next" -> MediaAction.NEXT
        "previous", "prev" -> MediaAction.PREVIOUS
        "now_playing", "status" -> MediaAction.NOW_PLAYING
        else -> invalidArgs("action must be play|pause|next|previous|now_playing")
    }

    enum class VolumeStream { MEDIA, RING, NOTIFICATION }

    /** stream == null 은 get 에서 세 종류 모두를 뜻한다. level/percent 는 set 에서 정확히 하나. */
    data class Volume(val set: Boolean, val stream: VolumeStream?, val level: Int?, val percent: Int?)

    fun parseVolume(a: JSONObject): Volume {
        val action = reqText(a, "action").lowercase()
        val stream = if (a.isNull("stream")) null else when (reqText(a, "stream").lowercase()) {
            "media", "music" -> VolumeStream.MEDIA
            "ring", "ringtone" -> VolumeStream.RING
            "notification" -> VolumeStream.NOTIFICATION
            else -> invalidArgs("stream must be media|ring|notification")
        }
        return when (action) {
            "get" -> Volume(false, stream, null, null)
            "set" -> {
                if (stream == null) invalidArgs("stream is required for set")
                val hasLevel = !a.isNull("level")
                val hasPercent = !a.isNull("percent")
                if (hasLevel == hasPercent) invalidArgs("give exactly one of level or percent")
                Volume(
                    true, stream,
                    if (hasLevel) intArg(a, "level", 0, 1000) else null,
                    if (hasPercent) intArg(a, "percent", 0, 100) else null,
                )
            }
            else -> invalidArgs("action must be get|set")
        }
    }

    /** 사용자가 바꾸려는 목표 단계. 최대치를 넘는 level 은 거절(조용히 깎지 않는다). */
    fun resolveLevel(v: Volume, max: Int): Int {
        val lv = v.level
        if (lv != null) {
            if (lv > max) invalidArgs("level $lv exceeds max $max")
            return lv
        }
        return Math.round((v.percent ?: 0) * max / 100f)
    }

    fun parseOnOff(a: JSONObject): Boolean = when (reqText(a, "state").lowercase()) {
        "on" -> true
        "off" -> false
        else -> invalidArgs("state must be on|off")
    }

    enum class DndState { ON, OFF, STATUS }
    enum class DndMode { PRIORITY, ALARMS, NONE }
    data class Dnd(val state: DndState, val mode: DndMode)

    fun parseDnd(a: JSONObject): Dnd {
        val state = when (reqText(a, "state").lowercase()) {
            "on" -> DndState.ON
            "off" -> DndState.OFF
            "status" -> DndState.STATUS
            else -> invalidArgs("state must be on|off|status")
        }
        val mode = if (a.isNull("mode")) DndMode.PRIORITY else when (reqText(a, "mode").lowercase()) {
            "priority" -> DndMode.PRIORITY
            "alarms" -> DndMode.ALARMS
            "none" -> DndMode.NONE
            else -> invalidArgs("mode must be priority|alarms|none")
        }
        return Dnd(state, mode)
    }

    // ---------- 알림 도구 ----------
    data class Reply(val id: String, val text: String)

    fun parseReply(a: JSONObject): Reply {
        val id = reqText(a, "id")
        if (id.length > 64) invalidArgs("id too long")
        val text = optText(a, "text", MAX_REPLY) ?: invalidArgs("text is required")
        return Reply(id, text)
    }

    data class ActiveList(val limit: Int, val packageName: String?, val sinceMillis: Long?)

    fun parseActiveList(a: JSONObject): ActiveList {
        val limit = if (a.isNull("limit")) 20 else intArg(a, "limit", 1, 50)
        val pkg = optText(a, "package", 200)
        val since = if (a.isNull("since")) null else when (val v = a.opt("since")) {
            is Number -> v.toLong()
            else -> invalidArgs("since must be epoch millis")
        }
        return ActiveList(limit, pkg, since)
    }

    // ---------- 공통 ----------
    fun intArg(a: JSONObject, key: String, min: Int, max: Int): Int {
        val v = a.opt(key)
        val n: Long = when (v) {
            null, JSONObject.NULL -> invalidArgs("$key is required")
            is Int -> v.toLong()
            is Long -> v
            is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong() else invalidArgs("$key must be an integer")
            is String -> v.trim().toLongOrNull() ?: invalidArgs("$key must be an integer")
            else -> invalidArgs("$key must be an integer")
        }
        if (n < min || n > max) invalidArgs("$key must be in $min..$max")
        return n.toInt()
    }

    private fun reqText(a: JSONObject, key: String): String =
        optText(a, key, 200) ?: invalidArgs("$key is required")

    /** 없거나 비면 null. 제어문자는 공백으로 바꾸고, 길이 초과는 거절한다. */
    fun optText(a: JSONObject, key: String, maxLen: Int): String? {
        val v = a.opt(key)
        if (v == null || v == JSONObject.NULL) return null
        val s = (v as? String ?: invalidArgs("$key must be a string"))
            .replace(Regex("[\\p{Cntrl}&&[^\\n]]"), " ").trim()
        if (s.isEmpty()) return null
        if (s.length > maxLen) invalidArgs("$key longer than $maxLen chars")
        return s
    }

    // ---------- 출력 ----------
    fun isoLocal(millis: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().withNano(0).toString()

    /** 종일 일정의 begin 은 UTC 자정이라 날짜로 읽는다. endExclusive 는 다음 날 자정이라 하루를 뺀다. */
    fun allDayDate(utcMillis: Long): String =
        Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().toString()

    fun allDayLastDate(endExclusiveUtcMillis: Long): String =
        Instant.ofEpochMilli(endExclusiveUtcMillis).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1).toString()

    /** 승인 창·로그에 넣을 글: 제어·서식·줄 구분·채움 문자를 공백으로 바꾸고 길이를 제한한다. 줄 구분(U+2028·2029)·양방향 서식·한글 채움·점자 빈칸이 줄이나 방향을 흉내 내지 못하게(TESTER-I18N-L1). */
    private val INVISIBLE_OR_BREAKING = Regex("[\\p{Cc}\\p{Cf}\\p{Z}\\u3164\\uFFA0\\u115F\\u1160\\u2800]")

    fun display(s: String?, max: Int): String {
        val t = (s ?: "").replace(INVISIBLE_OR_BREAKING, " ").trim()
        return if (t.length <= max) t else t.take(max - 1) + "…"
    }

    /**
     * 답장 승인 창 문구. 보낼 글은 따옴표 상자 안에 넣고 줄바꿈은 ⏎ 기호로 바꿔 보인다 -
     * PC가 보낸 글 안에 "앱:"·"대화:" 줄을 흉내 내 승인 창을 속이지 못하게 한다(L-14).
     */
    fun replyApprovalPrompt(app: String?, conversation: String?, text: String): ApprovalPrompt {
        fun shown(s: String?, max: Int): Any = display(s, max).ifEmpty { null } ?: TextRef(R.string.safety_unknown_paren)
        return ApprovalPrompt.ofLines(listOf(
            TextRef(R.string.safety_reply_title),
            TextRef(R.string.safety_prompt_app_line, shown(app, 40)),
            TextRef(R.string.safety_reply_conv_line, shown(conversation, 60)),
            TextRef(R.string.safety_reply_body_head),
            Raw("「${quoteBody(text)}」"),
        ))
    }

    private fun quoteBody(text: String): String =
        text.take(MAX_REPLY)
            .replace(Regex("\r\n|\r|\n|\u2028|\u2029|\u0085"), "⏎")
            .replace(Regex("\\p{Cntrl}"), " ")
            .replace('「', '\'').replace('」', '\'')
}
