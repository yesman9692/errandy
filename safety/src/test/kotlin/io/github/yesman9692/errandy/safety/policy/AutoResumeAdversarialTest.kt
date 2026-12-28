package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Sample
import io.github.yesman9692.errandy.safety.policy.AutoResumeRules.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * 시험자(tester)가 더한 "저절로 이어 가기가 일찍 끝나는" 경우 시험(A6-FR-040~043, A6-AC-040~049). 가짜 창 목록·가짜 시계.
 * DEFECT_로 시작하는 시험은 spec 문장대로면 끝나면 안 되는데 현재 끝나는 입력이다(docs/test-report-alpha6.md 3절).
 */
class AutoResumeAdversarialTest {
    private val bank = "com.kbstar.kbbank"

    private class Probe(var next: (Long) -> Sample?) : AutoResumeProbe { override fun sample(now: Long): Sample? = next(now) }

    private class Rig(reason: String = "auth", startSnap: Snapshot? = null) {
        var now = 1_000_000L
        val hs = HandoffState { now }
        var cur: (Long) -> Sample? = { t -> Sample(t, Snapshot("com.kbstar.kbbank", 11, 1000L, false)) }
        val probe = Probe { cur(it) }
        val watch = AutoResumeWatch(hs, probe) { now }
        init {
            hs.start("A", "A", reason, null)
            watch.begin(hs.current()!!)
            if (startSnap != null) hs.current()!!.startSnapshot = startSnap
        }
        fun tick(seconds: Int, waiter: Boolean = true): Int? {
            if (waiter) hs.waiterEnter()
            for (i in 1..seconds) { now += 1000; if (watch.tick()) return i }
            return null
        }
    }
    private fun s(t: Long, win: Int?, key: Long?, pkg: String = bank, ui: Boolean = false, pw: Boolean = false) = Sample(t, Snapshot(pkg, win, key, ui), pw)

    @Test fun alternatingStructureKeysNeverSettle() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, if ((t / 1000) % 2 == 0L) 2000L else 2001L) }
        assertNull("움직이는 화면(구조가 1초마다 바뀜)은 2초 그대로가 아니다", g.tick(30))
    }

    @Test fun windowIdFlipFlopBetweenTwoNewWindowsNeverEnds() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12 + ((t / 1000) % 2).toInt(), 2000L) }
        assertNull(g.tick(30))
    }

    @Test fun throwingOrNullProbeNeverEndsAndNeverThrowsOutOfTick() {
        val g = Rig(); g.cur = { throw IllegalStateException("접근성 서비스 끊김") }
        assertNull(g.tick(10)); assertTrue(g.hs.isActive)
        val g2 = Rig(); g2.cur = { null }
        assertNull(g2.tick(10)); assertTrue(g2.hs.isActive)
    }

    @Test fun passwordFieldInTheLastSampleBlocksEvenIfTheEarlierOnesWereClean() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L, pw = t >= 1_006_000L) }
        assertNull(g.tick(3 + 5)) // 새 창 3표본째에 비밀번호 칸이 나타남 -> 끝나지 않음
    }

    @Test fun newScreenWithSystemWindowStillCoveringDoesNotEnd() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else Sample(t, Snapshot(bank, 12, 2000L, true), covering = true) }
        assertNull(g.tick(15))
    }

    @Test fun clockGoingBackwardsOrOutOfOrderSamplesNeverEnd() {
        val start = Snapshot(bank, 11, 1000L, false)
        val back = listOf(s(6000, 12, 2000L), s(5000, 12, 2000L), s(4000, 12, 2000L))
        assertFalse(AutoResumeRules.decide(start, 0L, back, 6000L, true, "auth"))
        assertFalse("now가 시작보다 앞", AutoResumeRules.decide(start, 10_000L, listOf(s(4000, 12, 2000L), s(5000, 12, 2000L), s(6000, 12, 2000L)), 6000L, true, "auth"))
    }

    @Test fun reasonNamesAreExactMatchOnly() {
        val start = Snapshot(bank, 11, 1000L, false)
        val ok = listOf(s(4000, 12, 2000L), s(5000, 12, 2000L), s(6000, 12, 2000L))
        assertTrue(AutoResumeRules.decide(start, 0L, ok, 6000L, true, "auth"))
        for (r in listOf("AUTH", "auth ", "Login", "", "confirm", "final_step", "other")) assertFalse(r, AutoResumeRules.decide(start, 0L, ok, 6000L, true, r))
    }

    /** 마지막 세 표본이 같다는 것만 보면, 중간에 못 읽은 긴 구간(표본이 쌓이지 않음) 뒤 새 표본 하나가 묵은 표본 둘과 합쳐져 바로 끝낼 수 있다. */
    @Test fun DEFECT_staleSamplesAcrossALongBlackoutDoNotCountAsTwoSecondsStable() {
        val g = Rig()
        g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else if (t < 1_006_000L) s(t, 12, 2000L) else if (t < 1_056_000L) null else s(t, 12, 2000L) }
        // 새 창 표본 2개(4s·5s) 뒤 50초 동안 못 읽다가 56초에 표본 하나가 돌아온다: 표본 3개가 모두 같은 열쇠지만 사이의 50초는 본 적이 없다
        val ended = g.tick(57)
        assertNull("새로 본 표본이 1개뿐인데 끝났다(끝난 초: $ended)", ended)
    }

    /** 시작 때 창 번호를 모르면(null) "창 번호가 바뀜"을 판정할 수 없다. 새 창이 나타났다는 이유로 끝내면 안 된다. */
    @Test fun DEFECT_unknownStartWindowIdIsNotAChange() {
        val g = Rig(startSnap = Snapshot(bank, null, 1000L, false))
        g.cur = { t -> s(t, 12, 2000L) }
        assertNull(g.tick(10))
    }

    /** 중간 표본 하나가 빠진 뒤의 표본 간격(1초 간격 3번, ⑤)이 1초를 크게 넘어도 끝낼 수 있다. */
    @Test fun DEFECT_threeSamplesMustBeCloseToOneSecondApart() {
        val start = Snapshot(bank, 11, 1000L, false)
        val sparse = listOf(s(4_000, 12, 2000L), s(30_000, 12, 2000L), s(60_000, 12, 2000L))
        assertFalse("60초에 걸친 표본 셋은 2초 안정이 아니다", AutoResumeRules.decide(start, 0L, sparse, 60_000L, true, "auth"))
    }

    // ---------- 보호 막이 ----------
    @Test fun guardProtectsOnlyExactStartWindowAndKeyForSixtySecondsInclusive() {
        val start = Snapshot(bank, 11, 1000L, false)
        assertTrue(AutoResumeRules.protectedAfterAuto(start, start, 0L, 60_000L))
        assertFalse(AutoResumeRules.protectedAfterAuto(start, start, 0L, 60_001L))
        assertFalse(AutoResumeRules.protectedAfterAuto(start, Snapshot(bank, null, 1000L, false), 0L, 1000L))
    }

    @Test fun afterAutoEndNoSecondAutoEndHappensForTheSameHandoffAndStatusSaysAuto() {
        val g = Rig(); g.cur = { t -> if (t < 1_004_000L) s(t, 11, 1000L) else s(t, 12, 2000L) }
        assertTrue(g.tick(12) != null)
        assertFalse("끝난 뒤에는 넘겨주기가 없다", g.hs.isActive)
        assertEquals(false, g.watch.tick())
    }
}
