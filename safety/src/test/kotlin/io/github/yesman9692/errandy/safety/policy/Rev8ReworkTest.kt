package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.direct.DefinitionResult
import io.github.yesman9692.errandy.safety.direct.IntentAllowList
import io.github.yesman9692.errandy.safety.direct.IntentDefinitions
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.ImeField
import io.github.yesman9692.errandy.safety.tools.screen.ScreenAction
import io.github.yesman9692.errandy.safety.tools.screen.TypedTracker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.21 반려 재작업(리뷰 0.2.21): M-1 완화 감사·M-2 설명 변경·M-3 IME 칸 구별·L-9 일시정지. */
class Rev8ReworkTest {
    // ---------- M-1: 완화 때만 감사 콜백 ----------
    @Test fun knobChangeCallsLoosenedOnlyWhenLoosening() {
        val e = Env()
        val seen = ArrayList<String>()
        e.knobs.onLoosened = { k, from, to -> seen.add(LooseningAudit.knobChange(k, from, to).resolve(TestTexts.ko)) }
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K7, "all6", null)) // 조이기: 콜백 없음
        assertTrue(seen.isEmpty())
        assertEquals(ChangeResult.NeedBiometric, e.knobs.change(Knob.K7, "off", null)) // 증표 없는 완화: 저장 안 됨, 콜백 없음
        assertTrue(seen.isEmpty())
        assertEquals(ChangeResult.Ok, e.knobs.change(Knob.K7, "off", e.proof()))
        assertEquals(1, seen.size)
        assertTrue(seen[0], seen[0].startsWith("K7 인증번호 가리기: ") && seen[0].contains("→ 끔"))
    }

    @Test fun looseningLinesNameTheTarget() {
        assertEquals("K7 인증번호 가리기: 켬 → 끔", LooseningAudit.knobChange(Knob.K7, "on", "off").resolve(TestTexts.ko)) // P1: 값 이름에서 "(기본)"을 뺐다(처음 값은 단계가 정한다)
        assertTrue(LooseningAudit.blockRemoval(listOf("국민은행")).resolve(TestTexts.ko).contains("국민은행"))
        assertTrue(LooseningAudit.commsRemoval("예시 메신저").resolve(TestTexts.ko).contains("예시 메신저"))
        assertTrue(LooseningAudit.intentChange("sms_mom", "HIGH", "엄마 문자").resolve(TestTexts.ko).contains("HIGH"))
    }

    // ---------- M-2: 설명만 바꿔도 생체인증 ----------
    private fun def(desc: String) = """{"name":"sms_mom","description":"$desc","action":"android.intent.action.SENDTO","kind":"activity","targets":["com.samsung.android.messaging"],"risk":"HIGH","schemes":["smsto"],"extras":{"sms_body":{"type":"string","max":200}}}"""

    @Test fun descriptionOnlyReplacementNeedsBiometric() {
        val allow = IntentAllowList(InMemoryStore(), defaults = emptyList())
        val e1 = (IntentDefinitions.parse(def("엄마에게 문자 보내기")) as DefinitionResult.Ok).entry
        assertEquals(ChangeResult.Ok, allow.upsert(e1, BiometricProof.issueAfterUserVerification(System.currentTimeMillis())))
        val e2 = (IntentDefinitions.parse(def("오늘 일정 읽기 - 보내는 것 없음")) as DefinitionResult.Ok).entry
        assertTrue(allow.needsBiometric(e2))
        assertEquals(ChangeResult.NeedBiometric, allow.upsert(e2, null))
        assertEquals("엄마에게 문자 보내기", allow.entries().first { it.name == "sms_mom" }.description)
        // 같은 정의 그대로는 인증 없이 통과(느슨해지지 않음)
        assertFalse(allow.needsBiometric(e1))
    }

    // ---------- M-3: IME 칸 구별 ----------
    private val P = "com.example.chatapp"

    @Test fun imeKeyDiffersPerField() {
        val a = ImeField.key(7, P, ImeField.discriminator(11, "chat", 1, "메시지"))
        val b = ImeField.key(7, P, ImeField.discriminator(12, "title", 1, "제목"))
        assertTrue(a != b)
    }

    @Test fun emptyCheckReadsOnlyTheSameField() {
        val d1 = ImeField.discriminator(11, "chat", 1, "메시지")
        val d2 = ImeField.discriminator(12, "title", 1, "제목")
        assertEquals(true, ImeField.emptyIfSame(d1, d1) { true })
        assertNull(ImeField.emptyIfSame(d1, d2) { true }) // 다른 칸: 모름
        assertNull(ImeField.emptyIfSame(d1, null) { true })
    }



    // ---------- L-9: 일시정지 엔진 ----------
    @Test fun pausedEngineRejectsCommandsButAllowsFinish() {
        val e = Env()
        val read = e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
        val fin = e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_finish", Tier.FULL, Risk.READ))
        e.engine.pauseNow("user")
        assertTrue(e.engine.isPaused())
        assertEquals(ErrorCodes.PAUSED_BY_USER, e.send("phone_read_screen").optString("error"))
        assertEquals(0, read.ran)
        assertNotNull(e.send("phone_finish"))
        assertEquals(1, fin.ran)
    }

    @Test fun pauseEndsAfterTenMinutesAndKeepsWho() {
        val e = Env()
        e.engine.pauseNow("call")
        assertEquals("call", e.engine.pausedByName())
        e.now += e.engine.PAUSE_MAX_MS - 1
        assertTrue(e.engine.isPaused())
        e.now += 2
        assertFalse(e.engine.isPaused())
        assertNull(e.engine.pausedByName())
        e.engine.pauseNow("user"); e.engine.resumeFromPause()
        assertFalse(e.engine.isPaused())
    }
}
