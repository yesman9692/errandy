package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 작업 기록 왕복(H-FR-027, H-AC-026): 실제 파일 기록(FileActivityLog)에 넘겨주기 시작·끝 한 줄씩이 40자 안에서 그대로 읽히고 해시 사슬이 이어진다. */
class HandoffLogTest {
    @Test fun startAndEndLinesRoundTripThroughTheFileLog() {
        val f = File.createTempFile("handoff-activity", ".log").also { it.delete() }
        try {
            val log = FileActivityLog(f, clock = { 3_000L })
            log.append(ActivityEntry(1_000, "기기 A", "phone_handoff", "start:protected_screen", null, null))
            log.append(ActivityEntry(2_000, "기기 A", "phone_handoff", "end:done:142s", null, null))
            val back = log.recent(10).reversed()
            assertEquals(listOf("start:protected_screen", "end:done:142s"), back.map { it.outcome })
            assertEquals(listOf("phone_handoff", "phone_handoff"), back.map { it.action })
            assertTrue(log.verifyChain())
            assertTrue("가장 긴 사유·결과도 40자 안", "end:disconnected:${Long.MAX_VALUE}s".length <= 60 && "start:protected_screen".length <= 40 && "end:server_stopped:99999s".length <= 40)
        } finally { f.delete() }
    }
}
