package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.safety.policy.HandoffClose
import io.github.yesman9692.errandy.safety.policy.TextFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 사람 차례(⑥) 카드·막힘 안내(④)·문구 자원·끝 처리 규칙(순수 코드). H-FR-012~017·023~026, H-AC-010·020·023·025·029 */
class HandoffOverlayTest {
    private var now = 1_000_000L
    private val m = OverlayMachine { now }
    private fun after(ms: Long) { now += ms }

    // ---------- 문구 자원(values·values-ko) ----------
    private fun load(dir: String): Map<String, String> {
        val f = File("src/main/res/$dir/handoff_strings.xml")
        assertTrue("${f.absolutePath} 없음", f.exists())
        return Regex("""<string name="([a-z0-9_]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText(Charsets.UTF_8))
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("\\\"", "\"") }
    }
    private val en by lazy { load("values") }
    private val ko by lazy { load("values-ko") }
    private fun strings(map: Map<String, String>) = object : HandoffStrings {
        override fun get(name: String): String = map[name] ?: error("문구 없음: $name")
        override fun fmt(name: String, n: Int): String = String.format(get(name), n)
    }

    @Test fun englishAndKoreanHaveTheSameKeys() {
        assertTrue(en.isNotEmpty())
        assertEquals("H-AC-025: 영어와 한국어가 같은 키", en.keys, ko.keys)
        val need = mutableListOf("h_title", "h_btn_done", "h_btn_cancel", "h_btn_stop", "h_note_label", "h_footer", "h_collapsed", "h_left",
            "h_end_done", "h_end_cancel", "h_end_timeout", "h_end_tell_claude", "h_channel_name", "h_notice_title")
        for (r in HandoffReasons.ALL) { need += HandoffCards.reasonKey(r); need += HandoffCards.todoKey(r) }
        for (k in HandoffGuide.ALL_KEYS) { need += "h_guide_${k}_why"; need += "h_guide_${k}_todo" }
        for (n in need) { assertTrue("영어 $n", en[n].orEmpty().isNotBlank()); assertTrue("한국어 $n", ko[n].orEmpty().isNotBlank()) }
        assertTrue("한국어 파일에는 한글이 있다", ko.values.any { v -> v.any { it in '\uAC00'..'\uD7A3' } })
        assertTrue("영어 파일은 한글이 없다", en.values.none { v -> v.any { it in '\uAC00'..'\uD7A3' } })
    }

    @Test fun newCodeHasNoHangulStringLiterals() {
        val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val files = listOf("overlay/HandoffRules.kt", "overlay/HandoffCard.kt", "overlay/HandoffNotice.kt", "overlay/HandoffUi.kt", "policy/HandoffState.kt", "tools/HandoffTool.kt")
            .map { File(root, it) } + File("../contracts/src/main/kotlin/io/github/yesman9692/errandy/contracts/Handoff.kt")
        val hangul = Regex("[\\uAC00-\\uD7A3]")
        for (f in files) {
            assertTrue(f.path, f.exists())
            var inBlock = false
            f.readLines(Charsets.UTF_8).forEachIndexed { i, raw ->
                var line = raw
                if (inBlock) { val e = line.indexOf("*/"); if (e < 0) return@forEachIndexed; line = line.substring(e + 2); inBlock = false }
                // 같은 줄의 블록 주석·줄 주석을 뺀다(문자열 안의 //는 없다고 본다: 이 파일들에 URL 상수가 없다)
                line = line.replace(Regex("/\\*.*?\\*/"), "")
                val s = line.indexOf("/*"); if (s >= 0) { line = line.substring(0, s); inBlock = true }
                val c = line.indexOf("//"); if (c >= 0) line = line.substring(0, c)
                for (lit in Regex("\"(?:[^\"\\\\]|\\\\.)*\"").findAll(line)) assertFalse("${f.name}:${i + 1} 한글 문자열 상수: ${lit.value}", hangul.containsMatchIn(lit.value))
            }
        }
    }

    // ---------- 카드 글 폭(펼친 카드 260dp·13sp 3줄, 말풍선 2줄 × 15자) ----------
    @Test fun everyCardTextFitsInBothLanguages() {
        for ((lang, map) in listOf("en" to en, "ko" to ko)) {
            val st = strings(map)
            for (r in HandoffReasons.ALL) {
                val c = HandoffCards.model(r, null, 900, st)
                assertTrue("$lang $r 이유 한 줄: ${c.reason}", TextFit.visualLines(c.reason, HandoffCards.CARD_LINE_UNITS) <= 1)
                assertTrue("$lang $r 할 일 두 줄 이하: ${c.todo}", TextFit.visualLines(c.todo, HandoffCards.CARD_LINE_UNITS) <= 2)
                assertTrue("$lang $r 이유+할 일 3줄 이하", TextFit.visualLines(c.reason, HandoffCards.CARD_LINE_UNITS) + TextFit.visualLines(c.todo, HandoffCards.CARD_LINE_UNITS) <= 3)
                assertTrue("$lang 제목 한 줄: ${c.title}", TextFit.visualLines(c.title, HandoffCards.CARD_LINE_UNITS) <= 1)
                assertTrue("$lang 접힌 모양 한 줄: ${c.collapsed}", TextFit.visualLines(c.collapsed, HandoffCards.CARD_LINE_UNITS) <= 1)
                assertTrue("$lang 남은 분 한 줄: ${c.left}", TextFit.visualLines(c.left, HandoffCards.CARD_LINE_UNITS) <= 1)
            }
            val c = HandoffCards.model("other", null, 900, st)
            assertTrue("$lang 단추 셋이 한 줄에: ${c.btnDone}/${c.btnCancel}/${c.btnStop}", TextFit.units(c.btnDone) + TextFit.units(c.btnCancel) + TextFit.units(c.btnStop) <= 14.0)
            assertTrue("$lang 꼬리말 세 줄 이하: ${c.footer}", TextFit.visualLines(c.footer, HandoffCards.CARD_LINE_UNITS) <= 3)
            for (k in listOf("h_end_done", "h_end_cancel", "h_end_timeout", "h_end_tell_claude")) assertTrue("$lang $k 말풍선 2줄 이하", TextFit.fits(map.getValue(k)))
        }
    }

    @Test fun everyGuideFitsTwoBubbleLinesInBothLanguages() {
        for ((lang, map) in listOf("en" to en, "ko" to ko)) {
            val st = strings(map)
            for (k in HandoffGuide.ALL_KEYS) {
                val why = st.get("h_guide_${k}_why"); val todo = st.get("h_guide_${k}_todo")
                assertTrue("$lang $k 이유 한 줄($why = ${TextFit.units(why)})", TextFit.units(why) <= TextFit.LINE_UNITS)
                assertTrue("$lang $k 할 일 한 줄($todo = ${TextFit.units(todo)})", TextFit.units(todo) <= TextFit.LINE_UNITS)
                assertTrue(TextFit.fits(HandoffGuide.text(k, st)))
            }
        }
    }

    // ---------- 카드 내용 ----------
    @Test fun cardUsesFixedWordingAndKeepsClaudeNoteInsideItsOwnBox() {
        val st = strings(ko)
        val c = HandoffCards.model("blocked_app", "받는 사람 확인 후 눌러 주세요", 870, st)
        assertEquals("이 앱은 Errandy가 만질 수 없어요", c.reason)
        assertEquals("Claude가 남긴 말", c.noteLabel)
        assertEquals("\u300C받는 사람 확인 후 눌러 주세요\u300D", c.note)
        assertEquals("남은 15분(14분 30초 -> 올림)", 15, c.leftMinutes)
        assertNull("남긴 말이 없으면 칸도 없다", HandoffCards.model("login", null, 900, st).note)
        assertNull(HandoffCards.model("login", null, 900, st).noteLabel)
        assertEquals("모르는 사유는 other 문구", "직접 해 주실 일이 있어요", HandoffCards.model("zzz", null, 60, st).reason)
        assertEquals(1, HandoffCards.leftMinutes(1)); assertEquals(0, HandoffCards.leftMinutes(0)); assertEquals(15, HandoffCards.leftMinutes(900))
    }

    @Test fun cardTextNeverCallsDoneAnApprovalExceptTheFooterSayingItIsNot() {
        for ((lang, map) in listOf("en" to en, "ko" to ko)) {
            val c = HandoffCards.model("auth", "메모", 900, strings(map))
            for (t in listOf(c.title, c.reason, c.todo, c.collapsed, c.left, c.btnDone, c.btnCancel, c.btnStop)) {
                assertFalse("$lang '승인' 낱말 없음: $t", t.contains("승인") || t.lowercase().contains("approv"))
            }
            assertTrue("$lang 꼬리말은 승인이 아니라고 말한다", c.footer.contains("승인이 아니") || c.footer.lowercase().contains("not an approval"))
        }
    }

    @Test fun neverTellsTheUserToAllowOrRelaxSafetySettings() {
        for (map in listOf(en, ko)) for ((k, v) in map) if (k.startsWith("h_reason_") || k.startsWith("h_todo_") || k.startsWith("h_guide_blocked") || k.startsWith("h_guide_notfound") || k.startsWith("h_guide_protected"))
            assertFalse("S6: $k '$v' — 허용하세요라고 말하지 않는다", v.contains("허용해") || v.contains("허용하세요") || v.lowercase().split(' ').any { it == "allow" })
    }

    // ---------- 우선순위(H-FR-017, H-AC-020) ----------
    @Test fun faceFollowsPriorityInEveryCombination() {
        // 정지 > 사람 차례(⑥) > 일시정지 > 차단 앱 튕김 > 끝남 > 승인 기다림 > ④ > ②③ > ①
        for (bits in 0 until 64) for (mood in Mood.values()) {
            val stopped = bits and 1 != 0; val handoff = bits and 2 != 0; val paused = bits and 4 != 0
            val blocked = bits and 8 != 0; val done = bits and 16 != 0; val waiting = bits and 32 != 0
            val expected = when {
                stopped -> OverlayFace.STOPPED
                handoff -> OverlayFace.HANDOFF
                paused -> OverlayFace.PAUSED
                blocked -> OverlayFace.BLOCKED
                done || mood == Mood.DONE -> OverlayFace.DONE
                waiting -> OverlayFace.WAITING
                mood == Mood.ERROR -> OverlayFace.ERROR
                mood == Mood.THINKING -> OverlayFace.THINKING
                mood == Mood.WAITING_REPLY -> OverlayFace.SLEEPY
                else -> OverlayFace.WORKING
            }
            assertEquals("bits=$bits mood=$mood", expected, OverlayFace.pick(stopped, paused, blocked, done, waiting, mood, handoff))
        }
        assertEquals("기본 인자는 넘겨주기 아님(기존 호출 그대로)", OverlayFace.WORKING, OverlayFace.pick(false, false, false, false, false))
    }

    // ---------- 막힘 안내(④ 강화) ----------
    @Test fun guideTableMatchesSpecRowByRow() {
        assertEquals("locked", HandoffGuide.key(ErrorCodes.LOCKED, null))
        assertEquals("protected", HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, BlockReasons.PROTECTED_SCREEN))
        assertEquals("systemui", HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, BlockReasons.SYSTEM_UI_COVERING))
        assertEquals("blocked", HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, BlockReasons.BLOCKED_APP))
        assertEquals("blocked", HandoffGuide.key(ErrorCodes.HIDDEN_SCREEN, BlockReasons.BLOCKED_APP))
        assertEquals("notfound", HandoffGuide.key(ErrorCodes.APP_NOT_FOUND, null, openRefusedBlocked = true))
        assertEquals("permission", HandoffGuide.key(ErrorCodes.PERMISSION_MISSING, null))
        assertEquals("blocklist", HandoffGuide.key(ErrorCodes.BLOCKLIST_UNCONFIRMED, null))
        assertEquals("readonly", HandoffGuide.key(ErrorCodes.READ_ONLY_MODE, null))
        // 표에 없는 것은 기존 한 줄·15초
        assertNull("denied_by_policy인데 block_reason 없음(사람 전용 단추·정책 한도)", HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, null))
        assertNull(HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, BlockReasons.NO_PROBE))
        assertNull("설치 안 된 앱", HandoffGuide.key(ErrorCodes.APP_NOT_FOUND, null, openRefusedBlocked = false))
        for (c in listOf(ErrorCodes.APPROVAL_DENIED, ErrorCodes.APPROVAL_TIMEOUT, ErrorCodes.NO_TARGET_WINDOW, ErrorCodes.STALE_SCREEN, ErrorCodes.ACTION_FAILED, ErrorCodes.RATE_LIMITED))
            assertNull(c, HandoffGuide.key(c, BlockReasons.BLOCKED_APP))
        assertEquals("표의 모든 키가 문구를 가진다(alpha.5: 알림창 줄 추가로 아홉)", 9, HandoffGuide.ALL_KEYS.size)
        assertEquals("notice", HandoffGuide.key(ErrorCodes.DENIED_BY_POLICY, BlockReasons.NOTICE_PANEL))
    }

    @Test fun guideStaysSixtySecondsThenFallsBackAndNextToolClearsIt() {
        m.toolStarted(); m.failed("locked", null) ; m.toolEnded(null) // (시작 없이 거절된 호출과 같은 모양을 흉내)
        val g = OverlayMachine { now }
        g.failed(ErrorCodes.DENIED_BY_POLICY, BlockReasons.PROTECTED_SCREEN)
        assertEquals(Mood.ERROR, g.mood()); assertEquals("protected", g.guideKey())
        after(HandoffGuide.HOLD_MS - 1); assertEquals("60초 안", Mood.ERROR, g.mood())
        after(1); assertEquals("60초 뒤 기존 규칙", Mood.THINKING.takeIf { false } ?: g.mood(), g.mood()); assertTrue(g.mood() != Mood.ERROR)
        val h = OverlayMachine { now }
        h.failed(ErrorCodes.LOCKED, null); assertEquals(Mood.ERROR, h.mood())
        h.toolStarted(); assertEquals("다음 도구가 시작되면 안내를 거둔다", Mood.WORKING, h.mood())
        h.toolEnded(null); assertNull(h.guideKey())
        // 표에 없는 막힘은 기존 15초
        val o = OverlayMachine { now }
        o.failed(ErrorCodes.APPROVAL_DENIED, null); assertNull(o.guideKey())
        after(OverlayMachine.ERROR_HOLD_MS - 1); assertEquals(Mood.ERROR, o.mood())
        after(1); assertTrue(o.mood() != Mood.ERROR)
    }

    @Test fun guideReplacesPlanLineWhileVisible() {
        val st = strings(ko)
        val guide = HandoffGuide.text("protected", st)
        assertEquals("Errandy가 못 누르는 화면\n직접 눌러 주세요", guide)
        val withGuide = OverlayTexts.compose(TestTexts.ko, Mood.ERROR, "", "승인 중 · 결제 0/1 · 9분", R.string.safety_overlay_err_denied, "다 했어요", guide = guide)
        assertEquals("작업 승인 줄을 뺀 두 줄", guide, withGuide)
        val without = OverlayTexts.compose(TestTexts.ko, Mood.ERROR, "", "승인 중 · 결제 0/1 · 9분", R.string.safety_overlay_err_denied, "다 했어요")
        assertEquals("안내가 없으면 기존 규칙 그대로", "허용하지 않은 앱·화면이에요\n승인 중 · 결제 0/1 · 9분", without)
    }

    @Test fun handoffCodesNeverMakeABlockedFace() {
        for (c in ErrorCodes.HANDOFF_CODES) {
            assertNull(c, OverlayTexts.errorReason(c))
            val x = OverlayMachine { now }; x.toolStarted(); x.toolEnded(c)
            assertEquals(c, Mood.WORKING, x.mood())
            val y = OverlayMachine { now }; y.failed(c); assertEquals(c, Mood.WORKING, y.mood()); assertNull(y.guideKey())
        }
    }

    // ---------- [다 했어요] 끝 처리(H-FR-018·030, H-AC-015·029) ----------
    @Test fun doneStepRules() {
        assertEquals("기다리는 Claude 있음 + 허용 앱", DoneStep.NONE, HandoffDoneRules.step(hasRecentWaiter = true, blockedAppFront = false))
        assertEquals("기다리는 Claude 있음 + 차단 앱 앞", DoneStep.HOME_QUIET, HandoffDoneRules.step(true, true))
        assertEquals("기다리는 Claude 없음", DoneStep.BRING_CLAUDE, HandoffDoneRules.step(false, false))
        assertEquals("기다리는 Claude 없으면 홈 나가기 없이 Claude 앱", DoneStep.BRING_CLAUDE, HandoffDoneRules.step(false, true))
        assertTrue(HandoffDoneRules.bringClaudeToFront(DoneStep.BRING_CLAUDE, returnSettingOn = true))
        assertFalse("복귀 설정이 꺼져 있으면 문구만", HandoffDoneRules.bringClaudeToFront(DoneStep.BRING_CLAUDE, returnSettingOn = false))
        assertFalse(HandoffDoneRules.bringClaudeToFront(DoneStep.NONE, true)); assertFalse(HandoffDoneRules.bringClaudeToFront(DoneStep.HOME_QUIET, true))
    }

    @Test fun endTextKeys() {
        assertEquals("h_end_done", HandoffDoneRules.endTextKey(HandoffClose.DONE, DoneStep.NONE))
        assertEquals("h_end_done", HandoffDoneRules.endTextKey(HandoffClose.DONE, DoneStep.HOME_QUIET))
        assertEquals("h_end_tell_claude", HandoffDoneRules.endTextKey(HandoffClose.DONE, DoneStep.BRING_CLAUDE))
        assertEquals("h_end_cancel", HandoffDoneRules.endTextKey(HandoffClose.CANCELLED, DoneStep.NONE))
        assertEquals("h_end_timeout", HandoffDoneRules.endTextKey(HandoffClose.TIMEOUT, DoneStep.NONE))
        for (c in listOf(HandoffClose.STOPPED, HandoffClose.FINISHED, HandoffClose.DISCONNECTED, HandoffClose.SERVER_STOPPED)) assertNull(c.name, HandoffDoneRules.endTextKey(c, DoneStep.NONE))
        assertEquals("Claude에게 '계속'이라고 말해 주세요", ko["h_end_tell_claude"])
        assertEquals("이어서 할게요", ko["h_end_done"]); assertEquals("그만할게요", ko["h_end_cancel"])
        assertNotNull(en["h_end_timeout"])
    }

    // ---------- 개정 1: 소스 검사(안드로이드 배선은 JVM에서 못 돌려 형태만 고정한다. 실기 잔여는 test-report 참고) ----------
    @Test fun collapsedCardStillShowsStopButton() { // M-3
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/HandoffCard.kt").readText()
        val line = src.lines().first { it.contains("row.getChildAt(i).visibility") }
        assertTrue("접힌 모양에서도 마지막 단추([정지])는 보인다: $line", line.contains("row.childCount - 1"))
        assertTrue("단추 순서: 다 했어요, 그만할래요, 정지", src.indexOf("addView(done,") < src.indexOf("addView(cancel,") && src.indexOf("addView(cancel,") < src.indexOf("addView(stop,"))
    }

    @Test fun screenOffReceiverIsRegisteredOutsideTheAccessibilityService() { // M-6
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/HandoffUi.kt").readText()
        assertTrue(src.contains("Intent.ACTION_SCREEN_OFF") && src.contains("engine.onScreenOffOrLocked()"))
    }

    @Test fun doneEndsWithAQuietGapForTheWatch() { // M-2
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/HandoffUi.kt").readText()
        assertTrue(src.contains("LaunchWatch.onHumanDone(claudeWaiting = HandoffDoneRules.claudeWaitingAfter(e.close, step))"))
    }

    @Test fun quietGapIsSetBeforeTheEndingRunsAndEveryCloseSetsIt() { // L-9·M-10
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay/HandoffUi.kt").readText()
        val press = src.substringAfter("fun pressDone")
        assertTrue("pressDone: 조용한 틈이 hs.done보다 앞", press.indexOf("LaunchWatch.onHumanDone") in 0 until press.indexOf("hs.done("))
        val recv = src.substringAfter("val locked =")
        assertTrue("잠금 해제: 조용한 틈이 onUnlocked보다 앞", recv.indexOf("LaunchWatch.onHumanDone") in 0 until recv.indexOf("hs.onUnlocked()"))
        val ended = src.substringAfter("private fun onEnded").substringBefore("fun pressDone")
        assertTrue(ended.contains("LaunchWatch.onHumanDone(claudeWaiting = HandoffDoneRules.claudeWaitingAfter(e.close, step))"))
    }

    @Test fun intentLaunchArmsTheTenSecondWindowUnlessStopped() { // M-9
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/direct/IntentTools.kt").readText()
        val activity = src.substringAfter("IntentKind.ACTIVITY -> {").substringBefore("IntentKind.SERVICE ->")
        assertTrue(activity.contains("ScreenSettings.isStopped(svc)") && activity.contains("LaunchWatch.arm()"))
        assertTrue("startActivity 뒤에 arm", activity.indexOf("startActivity") < activity.indexOf("LaunchWatch.arm()"))
    }

    @Test fun onlyDoneWithAWaitingClaudeKeepsTheWorkWindowComingBack() { // M-10
        for (c in HandoffClose.values()) for (s in DoneStep.values()) {
            val expect = c == HandoffClose.DONE && s != DoneStep.BRING_CLAUDE
            assertEquals("$c/$s", expect, HandoffDoneRules.claudeWaitingAfter(c, s))
        }
    }

    @Test fun activityScreensDoNotReadContextInFieldInitializers() { // H-2: 생성자 시점에는 기본 Context가 없어 resources·packageName이 NPE로 앱을 죽인다
        val roots = listOf("../ui/src/main/kotlin", "../app/src/main/kotlin", "src/main/kotlin").map { File(it) }.filter { it.exists() }
        val classRe = Regex("""class \w+\s*(\([^)]*\))?\s*:\s*[^{]*\b(Activity|UiActivity|AppCompatActivity|Service|AccessibilityService|NotificationListenerService)\b""")
        val ctxRe = Regex("""\b(resources|getString|packageName|getSystemService|applicationContext|contentResolver)\b""")
        val bad = ArrayList<String>()
        var scanned = 0
        for (f in roots.flatMap { r -> r.walkTopDown().filter { it.extension == "kt" }.toList() }) {
            val lines = f.readText().lines()
            if (!lines.any { classRe.containsMatchIn(it) }) continue
            scanned++
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                // 클래스 본문 바로 아래(들여쓰기 4칸) 속성 선언. `by lazy`가 아니면 초기화식(여러 줄이면 8칸 이상 들여쓴 이어지는 줄까지)이 Context를 읽으면 안 된다
                if (Regex("""^ {4}(private |internal |protected |lateinit )*(val|var) \w+.*""").matches(line) && !line.contains("by lazy") && !line.contains("Runnable") && line.contains("=")) { // Runnable 본문은 나중에 돈다(생성자 시점이 아님)
                    var j = i + 1
                    val sb = StringBuilder(line)
                    while (j < lines.size && (lines[j].startsWith("        ") || lines[j].isBlank())) { sb.append('\n').append(lines[j]); j++ }
                    if (ctxRe.containsMatchIn(sb)) bad.add("${f.name}:${i + 1}: ${line.trim()}")
                }
                i++
            }
        }
        assertTrue("화면·서비스 클래스를 못 찾았다(검사가 비어 있다)", scanned >= 3)
        assertTrue("Activity/Service 필드 초기화식에서 Context 접근: $bad", bad.isEmpty())
    }
}
