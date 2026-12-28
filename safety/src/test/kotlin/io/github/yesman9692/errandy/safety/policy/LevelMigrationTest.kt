package io.github.yesman9692.errandy.safety.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 기획서 6.3: 옛 단계 키(`safety.level`)가 있는 폰의 저장값 옮기기. 단계는 저장하지 않고 K30·K36에서 계산하므로
 * 옮긴 뒤의 **단계**(옛 1 → 1, 옛 2·3 → 2, 옛 4·5 → 3)와 세부 값이 맞는지, 그리고 두 번 돌려도 같은지(`migrate` → `ensureLevel` 두 번)를 본다.
 */
class LevelMigrationTest {
    private fun store(vararg kv: Pair<String, Any>) = InMemoryStore().also { s -> kv.forEach { (k, v) -> s.map[k] = v } }
    private fun run(s: InMemoryStore): KnobSettings {
        repeat(2) { SafetyBootstrap.migrate(s); SafetyBootstrap.ensureLevel(s, KnobSettings(s)) }
        return KnobSettings(s)
    }
    private fun levelOf(k: KnobSettings) = LevelStore(k).current()

    /** 옛 단계 숫자만 있는 폰(옛 단계가 적은 손잡이 값이 함께 저장돼 있다고 보고 K30도 적어 둔다). */
    private fun old(level: Int, vararg more: Pair<String, Any>): InMemoryStore {
        val k30 = if (level == 1) "read_only" else "full"
        return store("safety.level" to level.toString(), "knob.k30" to k30, *more)
    }

    @Test fun oldLevelsMapToNewLevels() {
        assertEquals(1, levelOf(run(old(1))))
        assertEquals(2, levelOf(run(old(2))))
        assertEquals(2, levelOf(run(old(3))))
        assertEquals(3, levelOf(run(old(4))))
        assertEquals(3, levelOf(run(old(5))))
    }

    @Test fun oldLevel4WithoutAStoredK30IsNotMistakenForAFreshInstall() {
        // 옛 단계 키를 지운 뒤 K30이 없으면 새 설치로 오해해 보기만으로 떨어질 수 있다
        for (lv in 2..5) {
            val s = store("safety.level" to lv.toString())
            val k = run(s)
            assertEquals("full", k.get(Knob.K30)); assertEquals("옛 $lv", if (lv >= 4) 3 else 2, levelOf(k))
            assertNull(s.map["safety.level"])
        }
    }

    @Test fun finalTapStartsFromTheOldLevelAndKeepsAChosenValue() {
        assertEquals("user", run(old(3)).get(Knob.K36)); assertEquals("errandy", run(old(4)).get(Knob.K36)); assertEquals("errandy", run(old(5)).get(Knob.K36))
        assertEquals("옛 `randy`는 errandy로", "errandy", run(old(4, "knob.k36" to "randy")).get(Knob.K36))
        assertEquals("고른 값은 그대로", "user", run(old(5, "knob.k36" to "user")).get(Knob.K36))
        // 4·5인데 직접 누르기 → 2, 2·3인데 지문 뒤 Errandy → 3
        assertEquals(2, levelOf(run(old(5, "knob.k36" to "user")))); assertEquals(3, levelOf(run(old(3, "knob.k36" to "randy"))))
    }

    @Test fun oldLevel1BecomesViewOnlyWithPlainValues() {
        val k = run(old(1, "knob.k35" to "on", "knob.k36" to "randy"))
        assertEquals("read_only", k.get(Knob.K30)); assertEquals("off", k.get(Knob.K35)); assertEquals("user", k.get(Knob.K36))
        assertEquals(1, levelOf(k))
    }

    @Test fun oldLevel2OrMoreWithInstallCallBlockedKeepsItAndTurnsMoneyOff() {
        for (lv in 2..5) {
            val k = run(old(lv, "knob.k35" to "on"))
            assertEquals("on", k.get(Knob.K35)); assertEquals("off", k.get(Knob.K36)); assertEquals(2, levelOf(k))
        }
    }

    @Test fun briefViewOnlyOnAHigherLevelStaysViewOnly() {
        val k = run(store("safety.level" to "4", "knob.k30" to "read_only"))
        assertEquals(1, levelOf(k)); assertEquals("돌아올 단계는 K36이 안다", "errandy", k.get(Knob.K36))
    }

    @Test fun removedValuesAndKeysAreCleanedUp() {
        val s = old(3, "knob.k1" to "risky", "knob.k4" to "pass", "knob.k28" to "300000", "k29.user" to setOf("a"), "knob.k2" to "minimum")
        val k = run(s)
        assertEquals("outbound", k.get(Knob.K1)); assertEquals("default", k.get(Knob.K2))
        for (key in listOf("knob.k4", "knob.k28", "k29.user", "safety.level")) assertFalse(key, s.map.containsKey(key))
    }

    @Test fun brokenOrOutOfRangeOldLevelFallsBackToViewOnlyOnly() {
        for (bad in listOf<Any>("0", "6", "x", "", "3.0", 7)) {
            val s = store("safety.level" to bad, "knob.k1" to "everything")
            val k = run(s)
            assertEquals("$bad", "read_only", k.get(Knob.K30)); assertEquals(1, levelOf(k))
            assertEquals("나머지는 건드리지 않는다", "everything", k.get(Knob.K1)); assertFalse(s.map.containsKey("safety.level"))
        }
    }

    @Test fun freshInstallStartsViewOnlyWithFinalTapByUser() {
        val s = store(); val k = run(s)
        assertEquals("read_only", k.get(Knob.K30)); assertEquals("user", k.get(Knob.K36)); assertEquals(1, levelOf(k))
    }

    /** 쓰는 도중 앱이 죽어도(저장 N번째에서 끊김) 다시 돌리면 끝까지 돌린 것과 같다. */
    private class Crashing(val inner: InMemoryStore, var left: Int) : KeyValueStore {
        private fun tick() { if (left-- <= 0) throw IllegalStateException("crash") }
        override fun getString(key: String) = inner.getString(key)
        override fun putString(key: String, value: String) { tick(); inner.putString(key, value) }
        override fun getStringSet(key: String) = inner.getStringSet(key)
        override fun putStringSet(key: String, value: Set<String>) { tick(); inner.putStringSet(key, value) }
        override fun remove(key: String) { tick(); inner.remove(key) }
    }

    @Test fun interruptedMigrationGivesTheSameResultWhenRunAgain() {
        for (lv in 1..5) for (k35 in listOf(null, "on", "off")) for (k36 in listOf(null, "randy", "user")) {
            fun fresh(): InMemoryStore {
                val kv = mutableListOf<Pair<String, Any>>("knob.k1" to "risky", "knob.k4" to "approve", "knob.k28" to "100000")
                if (k35 != null) kv += "knob.k35" to k35
                if (k36 != null) kv += "knob.k36" to k36
                return old(lv, *kv.toTypedArray())
            }
            val whole = fresh(); run(whole)
            for (cut in 0..14) {
                val s = fresh()
                try { SafetyBootstrap.migrate(Crashing(s, cut)) } catch (e: IllegalStateException) { }
                run(s)
                assertEquals("옛 $lv K35=$k35 K36=$k36 끊김 $cut", whole.map, s.map)
            }
        }
    }

    /** 옛 5단계 폰에 저장이 없던 손잡이는 옮긴 뒤에도 기본값 그대로 - 저절로 넓어지지 않는다(6.3). */
    @Test fun oldLevel5PhoneIsNotWidenedBeyondItsStoredValues() {
        val k = run(old(5))
        for (knob in Knob.values().filter { it != Knob.K30 && it != Knob.K36 }) assertEquals(knob.name, knob.default, k.get(knob))
        assertTrue(LevelStore(k).customized().isEmpty())
        assertTrue("같은 단계를 다시 저장해도 바뀌는 것이 없다", SettingsRules.levelChange(3, 3, { k.get(it) }).knobs.isEmpty())
    }

    @Test fun runningTwiceNeverChangesAnything() {
        for (lv in 1..5) for (extra in listOf(emptyList(), listOf("knob.k35" to "on"), listOf("knob.k36" to "randy"))) {
            val s = old(lv, *extra.toTypedArray())
            run(s); val first = HashMap(s.map)
            run(s); assertEquals("$lv $extra", first, HashMap(s.map))
        }
    }

    @Test fun newerPhoneIsLeftAlone() {
        val s = store("knob.k30" to "full", "knob.k36" to "errandy")
        val before = HashMap(s.map); run(s); assertEquals(before, HashMap(s.map)); assertEquals(3, levelOf(KnobSettings(s)))
    }
}
