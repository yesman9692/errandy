package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.ClipKeeper
import io.github.yesman9692.errandy.ui.core.ClipMark
import io.github.yesman9692.errandy.ui.core.ClipPort
import io.github.yesman9692.errandy.ui.core.ClipRule
import io.github.yesman9692.errandy.ui.core.ClipStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** M-1: 앱 프로세스가 죽어도 남은 토큰을 지운다. "죽음" = 같은 저장소로 [ClipKeeper]를 새로 만듦. */
class ClipKeeperTest {
    private class Store : ClipStore {
        var mark: ClipMark? = null
        override fun load() = mark
        override fun save(mark: ClipMark) { this.mark = mark }
        override fun forget() { mark = null }
    }

    private class Clipboard : ClipPort {
        var label: String? = null
        var readable = true
        var cleared = 0
        override fun label() = if (readable) label else null
        override fun clear() { cleared++; label = null }
    }

    private val store = Store()
    private val clip = Clipboard()
    private var now = 1_000_000L
    private var boot = 1
    private fun keeper() = ClipKeeper(store, clip, { now }, { boot })

    private fun copy() {
        keeper().remember(OURS)
        clip.label = OURS
    }

    @Test fun aRestartedProcessClearsAnOverdueToken() {
        copy()
        now += 61_000
        assertNull(keeper().clearIfDue(focused = false))
        assertEquals(1, clip.cleared)
        assertNull(store.mark)
    }

    @Test fun beforeTheDeadlineItOnlyReportsTheRemainingTime() {
        copy()
        now += 25_000
        assertEquals(35_000L, keeper().clearIfDue(focused = false))
        assertEquals(0, clip.cleared)
        assertEquals(OURS, store.mark?.label)
    }

    @Test fun someoneElsesClipIsLeftAlone() {
        copy()
        clip.label = "메모"
        now += 61_000
        keeper().clearIfDue(focused = false)
        assertEquals(0, clip.cleared)
        assertNull("우리 것이 아니면 흔적도 지운다", store.mark)
    }

    @Test fun whenTheClipCannotBeReadItTriesAgainOnTheNextFocus() {
        copy()
        now += 61_000
        clip.readable = false   // 화면 없이 뜬 프로세스
        keeper().clearIfDue(focused = false)
        assertEquals(0, clip.cleared)
        clip.readable = true    // 첫 화면이 초점을 얻음
        keeper().clearIfDue(focused = true)
        assertEquals(1, clip.cleared)
    }

    @Test fun afterARebootTheOldDeadlineCountsAsPassed() {
        copy()
        boot = 2
        now = 5_000             // 부팅 뒤 시계가 처음부터
        assertNull(keeper().clearIfDue(focused = false))
        assertEquals(1, clip.cleared)
    }

    /** 재부팅 뒤 가동 시간이 옛 마감 직전에 들어와도 남의 클립을 지우지 않는다. */
    @Test fun aMarkFromAnEarlierBootNeverWipesSomeoneElsesClip() {
        copy()
        boot = 2
        clip.readable = false
        now = 5_000
        assertNull(keeper().clearIfDue(focused = false))
        clip.label = "메모"
        now = 1_030_000
        assertNull("타이머를 다시 걸지 않는다", keeper().clearIfDue(focused = false))
        keeper().expire()
        assertEquals(0, clip.cleared)
    }

    @Test fun anEmptyClipboardSeenWithFocusDropsTheMark() {
        copy()
        clip.label = null
        now += 61_000
        keeper().clearIfDue(focused = false)
        assertEquals(OURS, store.mark?.label)
        keeper().clearIfDue(focused = true)
        assertNull(store.mark)
        assertEquals(0, clip.cleared)
    }

    @Test fun theTimerClearsEvenWhenTheClipCannotBeRead() {
        copy()
        clip.readable = false
        now += ClipRule.CLEAR_AFTER_MS
        keeper().expire()
        assertEquals(1, clip.cleared)
        assertNull(store.mark)
    }

    @Test fun nothingCopiedMeansNothingCleared() {
        clip.label = "메모"
        keeper().expire()
        assertNull(keeper().clearIfDue(focused = false))
        assertEquals(0, clip.cleared)
    }

    /** 저장하는 것은 마감 시각·이름표·부팅 번호뿐이다. */
    @Test fun theStoredMarkHoldsNoSecret() {
        keeper().remember(OURS)
        assertEquals(ClipMark(now + 60_000, OURS, boot), store.mark)
    }

    private companion object { const val OURS = "Errandy 비밀" }
}
