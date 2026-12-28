package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Sample
import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Snapshot
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** alpha.6 M5 은행 인증 뒤 저절로 이어 가기(A6-FR-040~047, A6-AC-040~050). 가짜 창 목록·가짜 시계. 실제 은행 앱에서 되는지는 실기(V-10·V-11). */
class AutoResumeRulesTest {
    private val bank = "com.kbstar.kbbank"
    private val start = Snapshot(bank, 11, key = 1000L, systemUiUp = false)

    /** 가짜 탐침: 1초마다 [script]의 다음 값을 돌려준다. */
    private class FakeProbe(var next: () -> Sample?) : AutoResumeProbe { var calls = 0; override fun sample(now: Long): Sample? { calls++; return next() } }

    private class Rig(reason: String = "auth") {
        var now = 1_000_000L
        val hs = HandoffState { now }
        var cur: (Long) -> Sample? = { t -> Sample(t, Snapshot("com.kbstar.kbbank", 11, 1000L, false)) }
        val probe = FakeProbe { cur(now) }
        val watch = AutoResumeWatch(hs, probe) { now }
        var autoEnded: Pair<Snapshot, Long>? = null
        init {
            watch.onAutoEnding = { s, at, _ -> autoEnded = s to at }
            hs.start("A", "A", reason, null)
            watch.begin(hs.current()!!)
        }
        /** 1초씩 [seconds]번 진행하며 매번 tick. 끝난 시점의 초를 돌려준다(안 끝나면 null). */
        fun run(seconds: Int, waiter: Boolean = true): Int? {
            if (waiter) hs.waiterEnter()
            for (i in 1..seconds) { now += 1000; if (watch.tick()) return i }
            return null
        }
    }
    private fun s(t: Long, win: Int, key: Long?, pkg: String = "com.kbstar.kbbank", ui: Boolean = false, pw: Boolean = false, cover: Boolean = false, prot: Boolean = false, blocked: Boolean = false) =
        Sample(t, Snapshot(pkg, win, key, ui), pw, cover, prot, blocked)

    // ---------- AC-040 ----------
    @Test fun newScreenStableForTwoSecondsEndsByAutoWithoutAnyButton() {
        val g = Rig()
        g.cur = { t -> if (t < 1_000_000L + 4000) s(t, 11, 1000L) else s(t, 12, 2000L) } // 4초째부터 새 창
        val at = g.run(10)
        assertNotNull("끝났다", at)
        assertTrue("새 창 3표본(2초) 뒤: $at", at!! in 6..7)
        val f = g.hs.consume("A")!!
        assertEquals(HandoffClose.DONE, f.close); assertEquals("auto", f.by)
        assertNotNull("보호 막이용 시작 모습이 넘어간다", g.autoEnded)
    }

    @Test fun theGuardIsSetBeforeTheHandoffEndsSoAWaitingCallCannotReadTheStartScreenFirst() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
        var activeWhenGuardSet: Boolean? = null
        g.watch.onAutoEnding = { _, _, _ -> activeWhenGuardSet = g.hs.isActive }
        assertNotNull(g.run(10))
        assertEquals("막이를 걸 때는 아직 넘겨주기가 끝나기 전이다", true, activeWhenGuardSet)
        // 끝내기가 안 되면(그 사이 사람이 끝냄) 막이를 거둔다
        val g2 = Rig(); g2.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
        var aborted = false
        g2.watch.onAutoEnding = { _, _, _ -> g2.hs.cancel() }
        g2.watch.onAutoAborted = { aborted = true }
        g2.run(10)
        assertTrue(aborted)
    }

    @Test fun guardReceivesTheKeysOfPinScreensSeenDuringTheHandoff() {
        val g = Rig()
        g.cur = { t -> if (t < 1_003_000L) Sample(t, Snapshot("com.kbstar.kbbank", 11, 1000L, false, pinLike = true), keypad = true) else s(t, 12, 2000L) }
        var keys: Set<Long>? = null
        g.watch.onAutoEnding = { _, _, k -> keys = k }
        assertNotNull(g.run(12))
        assertTrue("숫자판을 본 화면의 열쇠가 넘어간다: $keys", keys == setOf(1000L))
    }

    // ---------- AC-041 ----------
    @Test fun windowFlickerBackToStartWithinOneSecondDoesNotEnd() {
        val g = Rig()
        g.cur = { t -> when ((t - 1_000_000L) / 1000) { 4L -> s(t, 12, 2000L); else -> s(t, 11, 1000L) } }
        assertNull(g.run(12))
        assertTrue(g.hs.isActive)
    }

    // ---------- AC-042 ----------
    @Test fun passwordFieldOnNewScreenDoesNotEnd() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L, pw = true) }
        assertNull(g.run(12))
        val g2 = Rig(); g2.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L, cover = true) }
        assertNull("시스템 창이 덮고 있으면 끝나지 않는다", g2.run(12))
        val g3 = Rig(); g3.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L, prot = true) }
        assertNull("보호 화면·Errandy 화면이면 끝나지 않는다", g3.run(12))
    }

    // ---------- AC-043 ----------
    @Test fun noWaitingClaudeMeansNoAutoEndAndTheHumanButtonStillWorks() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
        assertNull(g.run(70, waiter = false)) // 마지막 기다림이 60초보다 오래됐다
        assertTrue(g.hs.isActive)
        assertTrue("사람이 [다 했어요]를 누르면 지금처럼", g.hs.done("user"))
        assertEquals("user", g.hs.consume("A")!!.by)
    }

    // ---------- AC-044 ----------
    @Test fun afterAutoEndTheStartScreenIsProtectedFor60sOnlyWhenWindowAndKeyMatch() {
        val end = 5_000_000L
        assertTrue(AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, 11, 1000L, false), end, end + 59_000))
        assertFalse("60초가 지나면 푼다", AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, 11, 1000L, false), end, end + 61_000))
        assertFalse("구조가 바뀐 같은 창은 막지 않는다(④ 둘째 갈래)", AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, 11, 2000L, false), end, end + 5_000))
        assertFalse("다른 창", AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, 12, 1000L, false), end, end + 5_000))
        assertFalse("다른 앱", AutoResumeRules.protectedAfterAuto(start, Snapshot("com.kakao.talk", 11, 1000L, false), end, end + 5_000))
        assertFalse("열쇠를 못 읽으면 막지 않는다", AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, 11, null, false), end, end + 5_000))
    }

    @Test fun engineTurnsGuardIntoProtectedScreenForReadsAndTaps() {
        val e = Env()
        e.add(FakeTool("phone_read_screen", Tier.SIDE, Risk.READ)); val tap = e.add(FakeTool("phone_tap", Tier.SIDE, Risk.LOW_WRITE))
        e.engine.autoGuard = AutoResumeGuard(start, e.now) { Snapshot(bank, 11, 1000L, false) }
        for (n in listOf("phone_read_screen", "phone_tap")) {
            val r = e.send(n, ch = "A")
            assertEquals(n, ErrorCodes.DENIED_BY_POLICY, r.optString("error")); assertTrue(r.toString(), r.toString().contains("protected_screen"))
        }
        assertEquals(0, tap.ran)
        // 구조가 바뀐 화면은 막지 않는다
        e.engine.autoGuard = AutoResumeGuard(start, e.now) { Snapshot(bank, 11, 7777L, false) }
        assertEquals("ok", if (e.send("phone_read_screen", ch = "A").optBoolean("ok")) "ok" else "no")
        // 60초 뒤 막이가 스스로 사라진다
        e.engine.autoGuard = AutoResumeGuard(start, e.now) { Snapshot(bank, 11, 1000L, false) }
        e.now += 61_000
        assertTrue(e.send("phone_tap", ch = "A").optBoolean("ok")); assertNull(e.engine.autoGuard)
    }

    // ---------- AC-045 ----------
    @Test fun probeHasNoTextReadingFunctionAndTheAndroidProbeNeverReadsText() {
        assertEquals(listOf("sample"), AutoResumeProbe::class.java.methods.map { it.name }.filter { it != "toString" && it != "hashCode" && it != "equals" })
        val code = io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(File("src/main/kotlin/io/github/yesman9692/errandy/safety/access/AccessibilityAutoResumeProbe.kt").readText())
        for (bad in listOf("text", "contentDescription", "takeScreenshot", "takeBitmap", "windowTexts", "labelOf", "nodeText", "hintText", "tooltipText", "paneTitle", "stateDescription",
            // 화면 글을 읽는 판정(설정 머리글·차단 앱 이름 등)을 부르는 길도 쓰지 않는다 - 사용자가 PIN을 치는 동안 1초마다 도는 탐침이라서다
            "Scene", "assessScreen", "settingsHeaders", "protectedBranch", "protectedHit", "protectedHitExceptSystemUi", "visiblePackages", "headerProtected"))
            assertFalse("탐침 소스에 '$bad' 가 없어야 한다", Regex("""[.\s(]$bad""").containsMatchIn(code))
        // 열쇠 계산 입력에는 글자를 받는 칸이 없다
        assertEquals(setOf("depth", "className", "viewId", "childCount", "editable", "password"), StructureKey.Node::class.java.declaredFields.map { it.name }.toSet())
    }

    @Test fun structureKeyIgnoresPositionOrderOfWindowsButSeesShapeChanges() {
        val n1 = StructureKey.Node(0, "android.widget.FrameLayout", "id/root", 2, false, false)
        val n2 = StructureKey.Node(1, "android.widget.EditText", "id/pin", 0, true, true)
        val w = StructureKey.Win(1, 0, 0, 1080, 2340, listOf(n1, n2))
        val k = StructureKey.of(listOf(w))
        assertEquals(k, StructureKey.of(listOf(w)))
        assertTrue(k != StructureKey.of(listOf(w.copy(nodes = listOf(n1)))))
        assertTrue(k != StructureKey.of(listOf(w.copy(nodes = listOf(n1, n2.copy(password = false))))))
        assertTrue(k != StructureKey.of(listOf(w.copy(right = 900))))
    }

    // ---------- AC-046 ----------
    @Test fun otherFinalStepAndConfirmNeverAutoEnd() {
        for (r in listOf("other", "final_step", "blocked_app", "protected_screen", "locked", "confirm")) {
            val g = Rig(r); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
            assertNull(r, g.run(15)); assertTrue(r, g.hs.isActive)
        }
        val g = Rig("login"); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
        assertNotNull("login도 대상", g.run(15))
    }

    // ---------- AC-047 ----------
    @Test fun otherAppDoesNotEndButReturningToTheStartAppWithNewScreenDoes() {
        val g = Rig()
        g.cur = { t -> when {
            t < 1_004_000L -> s(t, 11, 1000L)
            t < 1_012_000L -> s(t, 50, 5000L, pkg = "com.android.mms") // 문자 앱으로 잠깐
            else -> s(t, 13, 3000L)
        } }
        assertNull("문자 앱에서 8초 그대로여도 끝나지 않는다", g.run(11))
        assertNotNull("시작 앱으로 돌아와 새 창이 2초 그대로이면 끝난다", g.run(6))
    }

    // ---------- AC-048 ----------
    @Test fun sameWindowEndsWhenSystemFingerprintSheetGoneAndStructureChanged() {
        val g = Rig(); // 시작 때 이미 시스템 생체 창이 떠 있던 경우
        g.hs.current()!!.startSnapshot = Snapshot(bank, 11, 1000L, systemUiUp = true)
        g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L, ui = true) else s(t, 11, 1500L, ui = false) }
        assertNotNull(g.run(10)); assertEquals("auto", g.hs.consume("A")!!.by)
        // 구조가 그대로면(틀린 PIN 화면으로 돌아옴) 끝나지 않는다
        val g2 = Rig(); g2.hs.current()!!.startSnapshot = Snapshot(bank, 11, 1000L, systemUiUp = true)
        g2.cur = { t -> s(t, 11, 1000L, ui = t < 1_004_000L) }
        assertNull(g2.run(12))
        // 생체 창을 본 적이 없으면 같은 창 갈래로는 끝나지 않는다
        val g3 = Rig(); g3.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 11, 1500L) }
        assertNull(g3.run(12))
    }

    // ---------- AC-049 ----------
    @Test fun blockedAppInFrontNeverEnds() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, null, blocked = true) }
        assertNull(g.run(12))
        // 막힌 앱이면 열쇠를 못 읽는다: 탐침이 요소 꼴을 읽지 않은 표본(key=null)은 끝내지 않는다
        val g2 = Rig(); g2.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, null) }
        assertNull(g2.run(12))
    }

    // ---------- 규칙 값 ----------
    @Test fun rulesNeedAtLeastThreeSecondsAndThreeSamples() {
        val st = 0L
        val samples = (4..6).map { Sample(it * 1000L, Snapshot(bank, 12, 2000L, false)) }
        assertTrue(AutoResumeRules.decide(start, st, samples, 6_000L, true, "auth"))
        assertFalse("시작하고 3초가 안 지남", AutoResumeRules.decide(start, 4_000L, samples, 6_000L, true, "auth"))
        assertFalse("표본 둘", AutoResumeRules.decide(start, st, samples.takeLast(2), 6_000L, true, "auth"))
        assertFalse("기다리는 Claude 없음", AutoResumeRules.decide(start, st, samples, 6_000L, false, "auth"))
    }
}
