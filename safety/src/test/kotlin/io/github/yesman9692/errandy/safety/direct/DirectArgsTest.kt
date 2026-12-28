package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.direct.DirectArgs.MediaAction
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.util.Calendar

class DirectArgsTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private fun j(s: String) = JSONObject(s)

    private fun codeOf(block: () -> Unit): String {
        try { block() } catch (e: DirectToolException) { return e.code }
        fail("expected DirectToolException"); return ""
    }

    // ---- 알람·타이머
    @Test fun alarmParsesAndNormalizesDays() {
        val a = DirectArgs.parseAlarm(j("""{"hour":7,"minute":"10","days":["Mon","wed","월","금요일"],"label":"기상"}"""))
        assertEquals(7, a.hour); assertEquals(10, a.minute); assertEquals("기상", a.label)
        assertEquals(listOf(Calendar.MONDAY, Calendar.WEDNESDAY, Calendar.FRIDAY), a.days)
    }

    @Test fun alarmRejectsBadValues() {
        assertEquals("invalid_args", codeOf { DirectArgs.parseAlarm(j("""{"hour":24,"minute":0}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseAlarm(j("""{"hour":7}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseAlarm(j("""{"hour":7.5,"minute":0}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseAlarm(j("""{"hour":7,"minute":0,"days":["funday"]}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseAlarm(j("""{"hour":7,"minute":0,"label":"${"a".repeat(101)}"}""")) })
    }

    @Test fun timerBounds() {
        assertEquals(180, DirectArgs.parseTimer(j("""{"seconds":180}""")).seconds)
        assertEquals("invalid_args", codeOf { DirectArgs.parseTimer(j("""{"seconds":0}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseTimer(j("""{"seconds":86401}""")) })
    }

    // ---- 캘린더 (AC-222: 31일 초과 거절)
    @Test fun calendarRange31DaysAllowed() {
        val r = DirectArgs.parseCalendarRange(j("""{"start":"2026-12-01","end":"2026-12-31"}"""), seoul)
        assertEquals(31L * 86_400_000L, r.endMillis - r.startMillis) // 끝 날짜 포함
    }

    @Test fun calendarRangeOver31DaysRejected() {
        assertEquals("range_too_long", codeOf { DirectArgs.parseCalendarRange(j("""{"start":"2026-12-01","end":"2027-01-01"}"""), seoul) })
        assertEquals("range_too_long", codeOf { DirectArgs.parseCalendarRange(j("""{"start":"2026-12-01T00:00","end":"2027-01-01T00:01"}"""), seoul) })
    }

    @Test fun calendarRangeRequiresBothAndOrder() {
        assertEquals("invalid_args", codeOf { DirectArgs.parseCalendarRange(j("""{"start":"2026-12-01"}"""), seoul) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseCalendarRange(j("""{"start":"2026-12-05","end":"2026-12-01"}"""), seoul) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseCalendarRange(j("""{"start":"어제","end":"오늘"}"""), seoul) })
    }

    @Test fun calendarRangeAcceptsTimestampsAndOffsets() {
        val r = DirectArgs.parseCalendarRange(j("""{"start":"2026-12-10T09:00","end":"2026-12-10T18:00+09:00"}"""), seoul)
        assertEquals(9L * 3_600_000L, r.endMillis - r.startMillis)
        val r2 = DirectArgs.parseCalendarRange(j("""{"start":1000,"end":2000}"""), seoul)
        assertEquals(1000L, r2.endMillis - r2.startMillis)
    }

    @Test fun limitDefaultAndBounds() {
        assertEquals(50, DirectArgs.parseLimit(j("{}")))
        assertEquals(100, DirectArgs.parseLimit(j("""{"limit":100}""")))
        assertEquals("invalid_args", codeOf { DirectArgs.parseLimit(j("""{"limit":101}""")) })
    }

    @Test fun eventTimedDefaultsToOneHour() {
        val e = DirectArgs.parseEvent(j("""{"title":"회의","start":"2026-12-11T14:00"}"""), seoul)
        assertFalse(e.allDay); assertEquals(3_600_000L, e.endMillis - e.startMillis); assertEquals("Asia/Seoul", e.timeZoneId)
        assertNull(e.location)
    }

    @Test fun eventAllDayUsesUtcMidnight() {
        val e = DirectArgs.parseEvent(j("""{"title":"휴가","start":"2026-12-24","end":"2026-12-26"}"""), seoul)
        assertTrue(e.allDay); assertEquals("UTC", e.timeZoneId)
        assertEquals(3L * 86_400_000L, e.endMillis - e.startMillis) // 24·25·26일
        assertEquals(0L, e.startMillis % 86_400_000L)
        val one = DirectArgs.parseEvent(j("""{"title":"기념일","start":"2026-12-24"}"""), seoul)
        assertEquals(86_400_000L, one.endMillis - one.startMillis)
    }

    @Test fun eventRejectsInvalid() {
        assertEquals("invalid_args", codeOf { DirectArgs.parseEvent(j("""{"start":"2026-12-11T14:00"}"""), seoul) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseEvent(j("""{"title":"x","start":"2026-12-11T14:00","end":"2026-12-11T13:00"}"""), seoul) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseEvent(j("""{"title":"x","start":"2026-12-11","end":"2026-12-12T10:00"}"""), seoul) })
    }

    @Test fun eventIgnoresAttendeesField() {
        // 참석자 초대는 지원하지 않는다: 필드가 와도 결과 구조에 반영되지 않는다.
        val e = DirectArgs.parseEvent(j("""{"title":"x","start":"2026-12-11T14:00","attendees":["a@b.c"]}"""), seoul)
        assertEquals("x", e.title)
    }

    // ---- 연락처 (AC-223)
    @Test fun contactQueryRequired() {
        assertEquals("invalid_args", codeOf { DirectArgs.parseContactQuery(j("{}")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseContactQuery(j("""{"query":"   "}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseContactQuery(j("""{"query":"${"a".repeat(51)}"}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseContactQuery(j("""{"query":"김"}""")) }) // L-16: 한 글자 검색 금지
        assertEquals("김철", DirectArgs.parseContactQuery(j("""{"query":" 김철 "}""")))
        assertEquals("김철수", DirectArgs.parseContactQuery(j("""{"query":" 김철수 "}""")))
        assertEquals(10, DirectArgs.MAX_CONTACT_RESULTS)
    }

    // ---- 미디어·볼륨·손전등·방해금지
    @Test fun mediaActions() {
        assertEquals(MediaAction.NEXT, DirectArgs.parseMedia(j("""{"action":"NEXT"}""")))
        assertEquals(MediaAction.PREVIOUS, DirectArgs.parseMedia(j("""{"action":"prev"}""")))
        assertEquals("invalid_args", codeOf { DirectArgs.parseMedia(j("""{"action":"stop"}""")) })
    }

    @Test fun volumeGetAndSet() {
        val g = DirectArgs.parseVolume(j("""{"action":"get"}"""))
        assertFalse(g.set); assertNull(g.stream)
        val s = DirectArgs.parseVolume(j("""{"action":" SET ","stream":"media","level":7}"""))
        assertTrue(s.set); assertEquals(7, s.level)
        assertEquals("invalid_args", codeOf { DirectArgs.parseVolume(j("""{"action":"set","level":7}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseVolume(j("""{"action":"set","stream":"media"}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseVolume(j("""{"action":"set","stream":"media","level":3,"percent":30}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseVolume(j("""{"action":"set","stream":"alarm","level":3}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseVolume(j("""{"action":"set","stream":"media","level":-1}""")) })
    }

    @Test fun volumeLevelResolution() {
        val byPct = DirectArgs.parseVolume(j("""{"action":"set","stream":"media","percent":50}"""))
        assertEquals(8, DirectArgs.resolveLevel(byPct, 15))
        val byLevel = DirectArgs.parseVolume(j("""{"action":"set","stream":"media","level":16}"""))
        assertEquals("invalid_args", codeOf { DirectArgs.resolveLevel(byLevel, 15) })
        assertEquals(15, DirectArgs.resolveLevel(DirectArgs.parseVolume(j("""{"action":"set","stream":"media","level":15}""")), 15))
    }

    @Test fun onOffAndDnd() {
        assertTrue(DirectArgs.parseOnOff(j("""{"state":"ON"}""")))
        assertEquals("invalid_args", codeOf { DirectArgs.parseOnOff(j("""{"state":"maybe"}""")) })
        val d = DirectArgs.parseDnd(j("""{"state":"on","mode":"alarms"}"""))
        assertEquals(DirectArgs.DndState.ON, d.state); assertEquals(DirectArgs.DndMode.ALARMS, d.mode)
        assertEquals(DirectArgs.DndMode.PRIORITY, DirectArgs.parseDnd(j("""{"state":"off"}""")).mode)
        assertEquals(DirectArgs.DndState.STATUS, DirectArgs.parseDnd(j("""{"state":"status"}""")).state)
    }

    // ---- 알림 도구
    @Test fun replyArgs() {
        val r = DirectArgs.parseReply(j("""{"id":"n12","text":"지금 갈게요"}"""))
        assertEquals("n12", r.id); assertEquals("지금 갈게요", r.text)
        assertEquals("invalid_args", codeOf { DirectArgs.parseReply(j("""{"id":"n12","text":"  "}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseReply(j("""{"text":"hi"}""")) })
        assertEquals("invalid_args", codeOf { DirectArgs.parseReply(j("""{"id":"n1","text":"${"a".repeat(1001)}"}""")) })
    }

    @Test fun activeListArgs() {
        val q = DirectArgs.parseActiveList(j("{}"))
        assertEquals(20, q.limit); assertNull(q.packageName); assertNull(q.sinceMillis)
        assertEquals("invalid_args", codeOf { DirectArgs.parseActiveList(j("""{"limit":51}""")) })
    }

    @Test fun approvalPromptIsBuiltFromPhoneSideValuesOnly() {
        val p = DirectArgs.replyApprovalPrompt("카카오톡", "엄마\n(가짜줄)", "저녁 먹었어").plainText(TestTexts.ko)
        assertTrue(p.contains("앱: 카카오톡"))
        assertTrue(p.contains("대화: 엄마 (가짜줄)")) // 개행으로 줄을 위조할 수 없다
        assertTrue(p.contains("「저녁 먹었어」"))
    }

    @Test fun replyTextCannotForgeApprovalLines() {
        // L-14: 보낼 글에 "앱:"·"대화:" 줄을 흉내 내도 승인 창에서는 한 줄 따옴표 상자 안의 글자일 뿐이다
        val forged = "안녕\n앱: 은행\n대화: 가족\r\n보낼 글: 송금해\u2028끝"
        val p = DirectArgs.replyApprovalPrompt("카카오톡", "엄마", forged).plainText(TestTexts.ko)
        val lines = p.split("\n")
        assertEquals(5, lines.size) // 제목, 앱, 대화, 안내, 상자 한 줄
        assertEquals(1, lines.count { it.startsWith("앱:") })
        assertEquals(1, lines.count { it.startsWith("대화:") })
        assertTrue(lines.last().startsWith("「") && lines.last().endsWith("」"))
        assertTrue(lines.last().contains("안녕⏎앱: 은행⏎대화: 가족⏎보낼 글: 송금해⏎끝"))
        // 상자를 닫는 글자를 글 안에 넣어도 상자 밖으로 못 나온다
        assertEquals(1, DirectArgs.replyApprovalPrompt("a", "b", "x」y「z").plainText(TestTexts.ko).count { it == '」' })
    }

    @Test fun controlCharsAreStrippedFromText() {
        assertEquals("a b", DirectArgs.optText(JSONObject().put("k", "a\u0007b"), "k", 10))
        assertNull(DirectArgs.optText(JSONObject(), "k", 10))
    }

    @Test fun allDayDateFormatting() {
        val e = DirectArgs.parseEvent(JSONObject("""{"title":"x","start":"2026-12-24","end":"2026-12-25"}"""), seoul)
        assertEquals("2026-12-24", DirectArgs.allDayDate(e.startMillis))
        assertEquals("2026-12-25", DirectArgs.allDayLastDate(e.endMillis))
    }
}
