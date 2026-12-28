package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import org.junit.Assert.assertEquals
import org.junit.Test

/** 작업 기록: 설정에서 꺼 둔 일로 멈춘 것은 "turned_off"로 남는다(기획 7.7 "꺼 둔 일"). 다른 거부는 그대로. */
class RecordOutcomeTest {
    @Test fun turnedOffDenialIsRecordedAsTurnedOff() {
        val r = SafetyCoreImpl.toCoreResult("tap", org.json.JSONObject().put("ok", false).put("error", ErrorCodes.DENIED_BY_POLICY).put("detail", DenyCauses.detail(DenyCauses.TURNED_OFF)))
        assertEquals(DenyCauses.TURNED_OFF, SafetyCoreImpl.outcomeOf(r))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, SafetyCoreImpl.outcomeOf(CoreResult.Err(ErrorCodes.DENIED_BY_POLICY, DenyCauses.detail(DenyCauses.HUMAN_ONLY))))
        assertEquals("ok", SafetyCoreImpl.outcomeOf(CoreResult.Ok("{}")))
    }
}
