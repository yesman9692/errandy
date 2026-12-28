package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.LevelPresets
import io.github.yesman9692.errandy.safety.policy.SettingChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 맡길 정도 한 화면의 저장 전 상태(기획서 6.1·6.2). 단계는 저장하지 않고 K30·K36에서 계산한다. */
class LevelDraftTest {
    private val k36ByLevel = mapOf(1 to "user", 2 to "user", 3 to "errandy")
    private fun stored(level: Int, vararg diff: Pair<Knob, String>): Map<Knob, String> =
        Knob.values().associateWith { it.default } + (Knob.K30 to (if (level == 1) "read_only" else "full")) + (Knob.K36 to k36ByLevel.getValue(level)) + diff
    private fun draft(level: Int, vararg diff: Pair<Knob, String>) = LevelDraft(LevelPresets.levelOf(stored(level, *diff).getValue(Knob.K30), stored(level, *diff).getValue(Knob.K36)), stored(level, *diff))

    @Test fun `an untouched screen has nothing to save at every level`() {
        for (lv in 1..3) assertFalse("$lv", draft(lv).dirty)
        assertFalse(draft(2, Knob.K7 to "all6", Knob.K1 to "everything").dirty)
        assertFalse("돈 안 함(2단계로 보임)도 그대로면 저장할 것이 없다", draft(2, Knob.K36 to "off").dirty)
    }

    @Test fun `changed counts only non default details and K30 K36 are not counted`() {
        val d = draft(3, Knob.K1 to "everything", Knob.K7 to "all6")
        assertEquals(2, d.changedCount); assertTrue(d.changed(Knob.K1)); assertFalse(d.changed(Knob.K36)); assertFalse(d.changed(Knob.K30))
        d.set(Knob.K1, "outbound"); assertEquals(1, d.changedCount)
    }

    @Test fun `picking a level changes only K30 and K36 and leaves details alone`() {
        val d = draft(2, Knob.K1 to "everything")
        d.pick(3)
        val lv = d.plan().changes.single() as SettingChange.Level
        assertEquals(listOf(Knob.K36 to "errandy"), lv.knobs.map { it.knob to it.to })
        assertEquals("everything", d.value(Knob.K1)); assertTrue(d.plan().needsBiometric)
        d.pick(1); assertEquals(listOf(Knob.K30 to "read_only"), (d.plan().changes.single() as SettingChange.Level).knobs.map { it.knob to it.to }); assertFalse(d.plan().needsBiometric)
    }

    @Test fun `going to view only keeps the final tap so the way back is known`() {
        val d = draft(3).apply { pick(1) }
        assertTrue(d.viewOnly)
        assertEquals("errandy", d.value(Knob.K36)); assertTrue(d.plan().changes.flatMap { (it as SettingChange.Level).knobs }.none { it.knob == Knob.K36 })
        val back = draft(1, Knob.K36 to "errandy").apply { pick(2) }
        assertEquals(listOf(Knob.K30 to "full", Knob.K36 to "user"), (back.plan().changes.single() as SettingChange.Level).knobs.map { it.knob to it.to })
    }

    @Test fun `choosing the same level again does nothing even when money is off`() {
        val d = draft(2, Knob.K36 to "off"); d.pick(2)
        assertFalse(d.dirty); assertEquals("off", d.value(Knob.K36))
    }

    @Test fun `setting the final tap moves the shown level and changing it back moves it back`() {
        val d = draft(2)
        d.set(Knob.K36, "errandy"); assertEquals(3, d.level)
        val lv = d.plan().changes.single() as SettingChange.Level
        assertEquals(2, lv.from); assertEquals(3, lv.to); assertTrue(d.plan().needsBiometric)
        d.set(Knob.K36, "user"); assertEquals(2, d.level); assertFalse(d.dirty)
        d.set(Knob.K36, "off"); assertEquals(2, d.level)
        assertEquals(listOf<SettingChange>(SettingChange.KnobSet(Knob.K36, "user", "off")), d.plan().changes); assertFalse("안 함은 조이기", d.plan().needsBiometric)
    }

    @Test fun `level 3 to money off is one narrowing level change that keeps the chosen off`() {
        val d = draft(3).apply { set(Knob.K36, "off") }
        assertEquals(2, d.level)
        val lv = d.plan().changes.single() as SettingChange.Level
        assertEquals(listOf(Knob.K36 to "off"), lv.knobs.map { it.knob to it.to }); assertFalse(lv.loosen)
    }

    @Test fun `every widening goes through fingerprint and narrowing does not`() {
        for (k in Knob.values().filter { it != Knob.K30 }) for ((from, _) in k.levels) for ((to, _) in k.levels) {
            val d = draft(2, k to from)
            if (k == Knob.K36 && d.level == 3) continue // 단계 3은 draft(3)에서 따로 본다
            d.set(k, to)
            assertEquals("$k $from->$to", k.rank(to) > k.rank(from), d.plan().needsBiometric)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `view only is not part of the draft`() { draft(2).set(Knob.K30, "read_only") }

    @Test fun `stale screen is detected and immediate saves are not stale`() {
        val d = draft(2)
        assertFalse(d.stale(2, stored(2)))
        assertTrue(d.stale(1, stored(2)))
        assertTrue(d.stale(2, stored(2, Knob.K1 to "everything")))
        d.set(Knob.K2, "all_bio"); d.savedNow(Knob.K30, "read_only")
        assertFalse(d.stale(2, stored(2, Knob.K30 to "read_only")))
        assertEquals("all_bio", d.value(Knob.K2))
    }

    @Test fun `the draft survives screen recreation and ignores broken text`() {
        val d = draft(2).apply { pick(3); set(Knob.K1, "everything"); set(Knob.K8, "off") }
        val back = draft(2).apply { restore(d.save()) }
        assertEquals(d.plan().changes, back.plan().changes)
        val junk = draft(2).apply { restore("9|K1=1;K30=full;nope=1") }
        assertFalse(junk.dirty)
        val partly = draft(2).apply { restore("2|K1=zzz;K30=full") }
        assertFalse(partly.dirty)
    }
}
