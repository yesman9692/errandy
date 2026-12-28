package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.tools.SendText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 시작 승인 개편 M0: 승인 유예(K3)·K2 minimum 삭제, 저장값 이전, 뒤 묶음이 함께 쓰는 자료형. */
class StartApprovalM0Test {
    /** SA-AC-40: 저장돼 있던 유예 값은 무엇이든(깨진 값 포함) 지워지고, 없으면 아무 일도 없다. */
    @Test fun migrationRemovesStoredGrace() {
        for (stored in listOf<Any?>("once", "5m", "1h", "garbage", 7, null)) {
            val s = InMemoryStore()
            if (stored != null) s.map["knob.k3"] = stored
            SafetyBootstrap.migrate(s)
            assertFalse("$stored", s.map.containsKey("knob.k3"))
        }
    }

    /** SA-AC-47: K2 minimum은 default가 되고, 그 단계의 기본값이라 '따로 고친 값'으로 안 보인다. */
    @Test fun migrationTurnsK2MinimumIntoDefault() {
        val s = InMemoryStore(); s.putString("safety.level", "5"); s.putString("knob.k2", "minimum")
        SafetyBootstrap.migrate(s)
        assertEquals("default", s.getString("knob.k2"))
        assertTrue(LevelStore(KnobSettings(s)).customized().isEmpty())
    }

    @Test fun migrationKeepsOtherValuesAndLeavesBrokenK2ToTheSafeFallback() {
        val s = InMemoryStore(); s.putString("knob.k2", "all_bio"); s.putString("knob.k19", "unlimited")
        SafetyBootstrap.migrate(s); SafetyBootstrap.migrate(s)
        assertEquals("all_bio", s.getString("knob.k2")); assertEquals("unlimited", s.getString("knob.k19"))
        s.map["knob.k2"] = 3
        SafetyBootstrap.migrate(s)
        assertEquals("깨진 값은 가장 안전한 값으로 읽는다", "all_bio", KnobSettings(s).get(Knob.K2))
    }

    private fun parse(key: String, value: Any): PlanParse {
        val arr = JSONArray().put(JSONObject().put("key", key).put("value", value))
        val now = LevelPresets.apply(3) + Knob.values().associateWith { it.default }
        return SettingsRules.parseRequest(JSONObject().put("changes", arr), 3, { now[it] ?: it.levels.first().first }, { null }, { false })
    }

    /** SA-AC-43 · SA-FR-103: 없어진 손잡이·값은 비서가 요청할 수 없다. */
    @Test fun removedKnobAndValueCannotBeRequested() {
        assertEquals("setting_not_requestable", (parse("K3", "1h") as PlanParse.Err).code)
        assertEquals("invalid_args", (parse("K2", "minimum") as PlanParse.Err).code)
        assertFalse(Knob.values().any { it.name == "K3" })
        assertEquals(listOf("all_bio", "default"), Knob.K2.levels.map { it.first })
    }

    /** SA-AC-11의 비교 기준: 줄바꿈·유니코드 조합·앞뒤 공백만 같게 보고, 나머지는 다른 글이다. */
    @Test fun sendTextComparison() {
        assertTrue(SendText.same("안녕\r\n반가워  ", "  안녕\n반가워"))
        assertTrue("자모 조합형과 완성형", SendText.same("한", "한"))
        assertFalse(SendText.same("Hello", "hello"))
        assertFalse(SendText.same("내일 봐", "내일  봐"))
        assertFalse(SendText.same("좋아", "좋아 👍"))
    }


}
