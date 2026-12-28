package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.core.AccUpdate
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.core.HomeInput
import io.github.yesman9692.errandy.ui.core.PermKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 업데이트 뒤 접근성이 꺼졌을 때(spec-first-use 10.4 0-나). */
class AccUpdateTest {
    @Test fun afterUpdateOnlyWhenOffAfterOnboardingAndReinstalled() {
        assertTrue("켜진 것을 본 뒤 다시 설치", AccUpdate.after(false, true, recorded = 10, firstInstall = 1, lastUpdate = 20))
        assertTrue("기록이 없던 판에서 올라옴", AccUpdate.after(false, true, recorded = 0, firstInstall = 1, lastUpdate = 20))
        assertFalse("새로 설치", AccUpdate.after(false, true, recorded = 0, firstInstall = 1, lastUpdate = 1))
        assertFalse("다시 켠 뒤 사람이 끔", AccUpdate.after(false, true, recorded = 20, firstInstall = 1, lastUpdate = 20))
        assertFalse("켜져 있음", AccUpdate.after(true, true, recorded = 10, firstInstall = 1, lastUpdate = 20))
        assertFalse("처음 안내 전", AccUpdate.after(false, false, recorded = 10, firstInstall = 1, lastUpdate = 20))
    }

    private val t = TestTexts.ko
    private val items = Checklist.items(t, 36)
    private fun view(off: Set<PermKey>, running: Boolean, afterUpdate: Boolean) = Home.view(
        t,
        HomeInput(
            SafetySnapshot(false, false, true, OperatingMode.FULL, false, true, true, true, 2, emptySet()),
            if (running) ServerState.Running("127.0.0.1", 1) else ServerState.Stopped, ChannelState.Off, 1, 0, null,
            Checklist.summarize(items, PermKey.values().associateWith { it !in off }), false, afterUpdate,
        ),
    )

    @Test fun homeSaysTurnItBackOnOnlyWhenAccessibilityIsTheOneLeft() {
        val only = view(setOf(PermKey.ACCESSIBILITY), running = true, afterUpdate = true)
        assertEquals("접근성을 다시 켜 주세요", only.headline)
        assertEquals("업데이트한 뒤에는 꺼질 수 있어요. 켜야 Claude가 화면을 볼 수 있어요", only.subline)
        assertEquals("home_checklist_open", only.big.id)
        val more = view(setOf(PermKey.ACCESSIBILITY, PermKey.APP_ACCESS), running = false, afterUpdate = true)
        assertEquals("설정이 조금 남았어요", more.headline)
        assertEquals("마치면 연결할 수 있어요", more.subline)
        assertEquals("서버가 켜져 있으면", "마치면 Claude가 제대로 일할 수 있어요", view(setOf(PermKey.APP_ACCESS), running = true, afterUpdate = false).subline)
    }
}
