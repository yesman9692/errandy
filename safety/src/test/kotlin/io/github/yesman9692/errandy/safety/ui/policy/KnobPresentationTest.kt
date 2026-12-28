package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.LevelPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 보안 설정 화면의 묶음 표(시안 05): K30을 뺀 손잡이가 빠짐없이·한 번씩, 값마다 짧은 이름, K번호는 화면 글에서 빠진다. */
class KnobPresentationTest {
    @Test fun everyKnobIsInExactlyOneGroup() {
        val all = KnobPresentation.ORDER.flatMap { it.second }
        assertEquals(20, Knob.values().size) // K14(떠 있는 창)는 읽는 곳이 없어 없앴다
        assertEquals("K30은 단계가 정하므로 항목 목록에 없다", Knob.values().toSet() - Knob.K30, all.toSet())
        assertEquals("중복 없음", all.size, all.toSet().size)
    }

    @Test fun everyValueHasAShortNameAndNoKNumberLeaks() {
        for (k in Knob.values()) {
            assertFalse("${k.id} 제목에 K번호", Regex("""\bK\d+\b""").containsMatchIn(KnobPresentation.title(TestTexts.ko, k)))
            for ((v, _) in k.levels) {
                val s = KnobPresentation.shortValue(TestTexts.ko, k, v)
                assertTrue("${k.id}=$v 짧은 이름", s.isNotBlank() && !Regex("""\bK\d+\b""").containsMatchIn(s))
            }
        }
        // 표에 없는 값은 값 그대로(원래 설명이 있으면 그것) — 아무것도 숨기지 않는다
        assertEquals("nope", KnobPresentation.shortValue(TestTexts.ko, Knob.K1, "nope"))
    }

    @Test fun protectGroupHoldsTheAlwaysOnKnobs() {
        assertEquals(setOf(Knob.K7, Knob.K8, Knob.K34), KnobPresentation.ORDER.first { it.first == KnobPresentation.Group.PROTECT }.second.toSet())
        assertTrue(KnobPresentation.Group.PROTECT.protect)
    }

    @Test fun detailKeepsTheOriginalLongDescription() {
        assertEquals("계획에 없던 설치·전화, 탈퇴·해지는 생체인증, 나머지 중간 확인은 탭", KnobPresentation.detail(TestTexts.ko, Knob.K2, "default"))
    }
}
