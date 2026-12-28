package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.text.TestTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 검수 재심사 1 H-2: 값 고르기 시트가 연 순간의 "전" 값을 들고 있어도, 저장 순간 살아 있는 값으로 다시 짜면 넓히기는 늘 지문 길로 간다. */
class SettingsRebaseTest {
    private fun live(vararg v: Pair<Knob, String>): (Knob) -> String { val m = v.toMap(); return { k -> m[k] ?: k.default } }

    @Test fun `낡은 전 값으로는 조이기로 보이던 변경이 지금 값으로 다시 짜면 넓히기 - 지문이 필요하다`() {
        // 시트를 unlimited에서 열었다가 그사이 20으로 조여졌고, 사람이 60을 고른다. 낡은 계획은 unlimited → 60(조이기)이라 지문이 빠진다.
        val stale = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60")))
        assertFalse("낡은 계획은 조이기로 보인다(이게 결함의 뿌리)", stale.needsBiometric)
        val now = stale.rebased(3, live(Knob.K19 to "20"))
        assertEquals(listOf<SettingChange>(SettingChange.KnobSet(Knob.K19, "20", "60")), now.changes)
        assertTrue("지금 값 기준으로는 넓히기", now.needsBiometric)
        assertTrue(now.lines().single().resolve(TestTexts.ko).contains("→"))
    }

    @Test fun `다른 기기가 비서 요청으로 조인 경우도 같다 - K19 unlimited에서 열고 20으로 조여진 뒤 60 저장`() {
        val stale = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60")))
        assertTrue(stale.rebased(5, live(Knob.K19 to "20")).needsBiometric)
    }

    @Test fun `반대로 그사이 더 느슨해졌으면 조이기로 바로 - 그래도 전은 지금 값`() {
        val stale = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "20", "60"))) // 열 때는 30000 → 50000(넓히기)
        val now = stale.rebased(3, live(Knob.K19 to "unlimited"))
        assertEquals(listOf<SettingChange>(SettingChange.KnobSet(Knob.K19, "unlimited", "60")), now.changes)
        assertFalse(now.needsBiometric)
    }

    @Test fun `지금 값이 이미 고른 값이면 계획에서 빠진다`() {
        val stale = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60")))
        assertTrue(stale.rebased(3, live(Knob.K19 to "60")).changes.isEmpty())
    }

    @Test fun `K8 금융 앱 차단 - 끈 채로 열었다가 사람이 켠 뒤 다시 끄려면 지문 길로 간다`() {
        // 비서가 off에서 시트를 열어 둔다 → 사람이 단계 화면에서 on으로 켠다 → 비서가 시트에서 "on 쪽 값"을 골라도, 거기서 다시 off를 고르면 넓히기다.
        val stale = ChangePlan(listOf(SettingChange.KnobSet(Knob.K8, "off", "off")))
        assertTrue("지금 값이 이미 고른 값이면 뺀다", stale.rebased(3, live(Knob.K8 to "off")).changes.isEmpty())
        val now = ChangePlan(listOf(SettingChange.KnobSet(Knob.K8, "off", "off"))).rebased(3, live(Knob.K8 to "on"))
        assertEquals(listOf<SettingChange>(SettingChange.KnobSet(Knob.K8, "on", "off")), now.changes)
        assertTrue(now.needsBiometric); assertTrue("가장 큰 경고도 함께", now.bigWarnings.isNotEmpty())
    }

    @Test fun `단계 바꾸기는 고른 값은 두고 전만 지금 값으로 다시 맞춘다`() {
        // 낡은 화면: 3단계 → 2단계(돈 설정만 조임). 그사이 보기만(1단계)이 되었고 사람은 3단계(맡기기)를 고른다.
        val chosen = SettingChange.Level(1, 3, listOf(SettingChange.KnobSet(Knob.K30, "read_only", "full"), SettingChange.KnobSet(Knob.K36, "user", "errandy")))
        val stale = ChangePlan(listOf(chosen))
        assertTrue(stale.needsBiometric)
        val liveAtView: (Knob) -> String = { k -> mapOf(Knob.K30 to "read_only", Knob.K36 to "user")[k] ?: k.default }
        val lv = stale.rebased(1, liveAtView).changes.single() as SettingChange.Level
        assertEquals(1, lv.from); assertEquals(3, lv.to)
        assertEquals(chosen.knobs, lv.knobs); assertTrue(ChangePlan(listOf(lv)).needsBiometric)
    }

    @Test fun `넓히려던 단계가 그사이 낡은 전 값 때문에 조이기로 보이던 것을 바로잡는다`() {
        // 낡은 계획은 K36 errandy → user(조이기)인데, 지금은 user라서 사실은 user → errandy인 고른 값이 아니다 - 지금 값 기준으로 "전"만 바뀐다
        val stale = ChangePlan(listOf(SettingChange.Level(3, 2, listOf(SettingChange.KnobSet(Knob.K36, "errandy", "off")))))
        assertFalse(stale.needsBiometric)
        val now = stale.rebased(2) { k -> mapOf(Knob.K36 to "user")[k] ?: k.default }
        val lv = now.changes.single() as SettingChange.Level
        assertEquals(listOf(SettingChange.KnobSet(Knob.K36, "user", "off")), lv.knobs); assertFalse("안 함은 조이기", now.needsBiometric)
    }

    @Test fun `단계가 이미 같고 손잡이도 같으면 빈 계획`() {
        val atLevel3: (Knob) -> String = { k -> mapOf(Knob.K30 to "full", Knob.K36 to "errandy")[k] ?: k.default }
        assertTrue(ChangePlan(listOf(SettingChange.Level(2, 3, listOf(SettingChange.KnobSet(Knob.K36, "user", "errandy"))))).rebased(3, atLevel3).changes.isEmpty())
        assertTrue(ChangePlan(listOf(SettingChange.Level(2, 3, emptyList()))).rebased(3, atLevel3).changes.isEmpty())
    }

    @Test fun `앱 허용 빼기는 값에 기대지 않아 그대로`() {
        val a = AppRef("com.x", "엑스", financial = false, suspicious = false)
        val plan = ChangePlan(listOf(SettingChange.AllowApps(listOf(a)), SettingChange.DenyApps(listOf(a))))
        assertEquals(plan.changes, plan.rebased(3, live()).changes)
    }

    @Test fun `보여 준 계획과 적용 직전에 다시 짠 계획이 다르면 sameAs가 아니다 - 지문 뒤에 값이 또 바뀐 경우`() {
        val shown = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60"))).rebased(3, live(Knob.K19 to "20"))
        val afterBio = ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60"))).rebased(3, live(Knob.K19 to "unlimited"))
        assertFalse(shown.sameAs(afterBio))
        assertTrue(shown.sameAs(ChangePlan(listOf(SettingChange.KnobSet(Knob.K19, "unlimited", "60"))).rebased(3, live(Knob.K19 to "20"))))
    }
}
