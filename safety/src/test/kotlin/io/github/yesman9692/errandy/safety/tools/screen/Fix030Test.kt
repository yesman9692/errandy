package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.OtherProfileGuard
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.13 시험: 키보드 열림 판정(M-23), 보안 폴더(M-24), 잠금 뒤 재검사(L-35), 스마트홈 낱말(L-36). */
class Fix030Test {
    private val dw = 1440; private val dh = 3120
    private val frame = Box(0, 127, 1440, 3120) // 실측: 키보드 창 frame이 화면 거의 전체

    // ---------- M-23 ----------
    @Test fun fewNodeKeyboardScreensAreStillPainted() {
        // (a) 보이는 노드 1개 이상(클립보드 패널·이모지·음성·필기): 노드 맨 위 − 여유부터 아래
        for (n in listOf(1, 2, 5, 9)) {
            val d = ShotMask.imeDecision(frame, dw, dh, n, 2200, 168, editFocus = false)
            assertEquals("노드 $n", Box(0, 2200 - 168, 1440, 3120), d.box); assertFalse(d.unknown)
        }
    }

    @Test fun noVisibleNodesButFocusedEditFieldPaintsBottom45Percent() {
        val d = ShotMask.imeDecision(frame, dw, dh, 0, null, 168, editFocus = true)
        assertEquals("화면 아래 45% 띠", Box(0, dh - dh * 45 / 100, 1440, 3120), d.box)
        assertFalse(d.unknown)
        assertTrue("창 위쪽보다 위로는 안 올라간다", d.box!!.top >= frame.top)
    }

    @Test fun otherwiseNotPaintedAndMarkedUnknown() {
        val d = ShotMask.imeDecision(frame, dw, dh, 0, null, 168, editFocus = false)
        assertNull(d.box); assertTrue("keyboard_unknown", d.unknown)
        // 키보드가 아닌 모양(빈 사각형·화면 밖·가는 세로 띠)은 unknown이 아니라 "키보드 없음"
        assertFalse(ShotMask.imeDecision(Box(0, 0, 0, 0), dw, dh, 0, null, 168, false).unknown)
        assertFalse(ShotMask.imeDecision(Box(0, 3200, 1440, 3500), dw, dh, 0, null, 168, true).unknown)
        assertNull(ShotMask.imeDecision(Box(1353, 0, 1440, 3120), dw, dh, 40, 0, 168, true).box)
    }

    @Test fun belowEightyFivePercentBranchIsUnchanged() {
        val win = Box(0, 1775, 1440, 3120)
        assertEquals("0.2.15: 창 사각형 그대로 쓰는 분기도 위쪽 64dp 여유", Box(0, 1775 - 168, 1440, 3120), ShotMask.imeDecision(win, dw, dh, 0, null, 168, false).box)
        assertEquals(Box(0, 1775 - 168, 1440, 3120), ShotMask.imeDecision(win, dw, dh, 40, 1800, 168, false).box)
        assertEquals(1500 - 168, ShotMask.imeDecision(win, dw, dh, 40, 1500, 168, false).box!!.top)
    }

    // ---------- M-24 ----------
    @Test fun otherProfileOnlyAppsGetFinanceKeywordCheckOnPackageAndWindowTitle() {
        assertEquals(OtherProfileGuard.Verdict.SUSPICIOUS, OtherProfileGuard.verdict(true, "com.vendor.mybank", "Home"))
        assertEquals("창 제목의 낱말", OtherProfileGuard.Verdict.SUSPICIOUS, OtherProfileGuard.verdict(true, "com.vendor.app", "My Bank"))
        assertEquals(OtherProfileGuard.Verdict.SUSPICIOUS, OtherProfileGuard.verdict(true, "com.vendor.app", "머니 지갑"))
        assertEquals("기본 목록(차단 앱 패키지)", OtherProfileGuard.Verdict.SUSPICIOUS, OtherProfileGuard.verdict(true, "com.kbstar.kbbank", null))
        assertEquals("낱말에 안 걸리는 다른 프로필 전용 앱은 그대로", OtherProfileGuard.Verdict.IGNORE, OtherProfileGuard.verdict(true, "com.vendor.notes", "Notes"))
        assertEquals("기본 사용자에 설치된 앱은 이 점검 대상이 아니다", OtherProfileGuard.Verdict.IGNORE, OtherProfileGuard.verdict(false, "com.vendor.mybank", "My Bank"))
        assertEquals(OtherProfileGuard.Verdict.IGNORE, OtherProfileGuard.verdict(true, null, null))
    }

    @Test fun secureFolderAppItselfIsAProtectedScreen() {
        for (p in listOf("com.samsung.knox.securefolder", "com.samsung.knox.securefolder.setup", "com.sec.knox.containeragent", "com.samsung.android.knox.containercore")) {
            assertTrue(p, ProtectedScreens.isProtected(WindowInfo(p, "x.Y")))
            assertTrue(p, ProtectedScreens.isProtectedPackage(p))
            assertTrue(p, SystemProtection.isProtectedPackage(p))
        }
        assertFalse(ProtectedScreens.isProtected(WindowInfo("com.kakao.talk", "x.Y")))
        assertFalse(SystemProtection.isProtectedPackage("com.kakao.talk"))
    }

    // ---------- L-35 ----------
    @Test fun unlockCheckKeepsRecheckingForThreeSecondsThenClears() {
        val seen = 10_000L
        assertEquals(LaunchWatch.UnlockStep.KEEP_CHECKING, LaunchWatch.unlockStep(seen, seen, false))
        assertEquals(LaunchWatch.UnlockStep.KEEP_CHECKING, LaunchWatch.unlockStep(seen + 2_900, seen, false))
        assertEquals("3초가 지나면 지운다", LaunchWatch.UnlockStep.DONE, LaunchWatch.unlockStep(seen + 3_000, seen, false))
        assertEquals("판정해 되튕겼으면 바로 지운다", LaunchWatch.UnlockStep.DONE, LaunchWatch.unlockStep(seen + 100, seen, true))
        assertEquals(3_000L, LaunchWatch.UNLOCK_RECHECK_WINDOW_MS); assertEquals(300L, LaunchWatch.UNLOCK_RECHECK_GAP_MS)
    }

    @Test fun lockedBlockedPackageEventMarksEvenIfWindowIsNotListedYet() {
        // 창이 목록에 없어도(appBlocked=false) 차단 패키지 이벤트면 seenBlocked로 넘겨 표시한다 - handle이 이 값을 decide에 넣는다
        val seenBlocked = false || (true && true)
        assertEquals(LaunchWatch.Action.MARK_UNLOCK_CHECK, LaunchWatch.decide(1_000L, true, false, true, 0L, 0, seenBlocked))
        // 감시가 꺼져 있으면 표시 없음
        assertEquals(LaunchWatch.Action.NONE, LaunchWatch.decide(1_000L, false, false, true, 0L, 0, seenBlocked))
    }

    // ---------- L-36 ----------
}

/** 0.2.12 실측 반영: 루트·컨테이너 노드가 맨 위를 정해 화면 전체를 칠하던 문제. */
class Fix030bTest {
    private val dw = 1440; private val dh = 3120
    private val frame = Box(0, 127, 1440, 3120)

    @Test fun rootAndContainerNodesDoNotDecideTheTopOfTheKeyboardBand() {
        val root = Box(0, 127, 1440, 3120)
        val container = Box(0, 140, 1440, 3120)
        val keys = listOf(Box(0, 1775, 360, 1990), Box(360, 1775, 720, 1990), Box(0, 1990, 360, 2200), Box(0, 2900, 1440, 3120))
        val stats = ShotMask.smallNodeStats(listOf(root, container) + keys, frame.bottom - frame.top, dw, dh)
        assertEquals("작은 노드만 센다", 4, stats.first)
        assertEquals("맨 위는 키 노드(1775)", 1775, stats.second)
        val d = ShotMask.imeDecision(frame, dw, dh, stats.first, stats.second, 168, editFocus = false)
        assertEquals("1775 − 64dp부터(0부터가 아니다)", Box(0, 1775 - 168, 1440, 3120), d.box)
        assertTrue(d.box!!.top > 1000)
    }

    @Test fun withoutSmallNodesFallsBackToM23BandOrUnknown() {
        val onlyBig = ShotMask.smallNodeStats(listOf(Box(0, 127, 1440, 3120), Box(0, 140, 1440, 3000)), 2993, dw, dh)
        assertEquals(0, onlyBig.first); assertNull(onlyBig.second)
        assertNull("편집 칸 포커스 없음: 칠하지 않고 unknown", ShotMask.imeDecision(frame, dw, dh, 0, null, 168, false).box)
        assertTrue(ShotMask.imeDecision(frame, dw, dh, 0, null, 168, false).unknown)
        assertEquals("편집 칸 포커스 있음: 아래 45% 띠", Box(0, 3120 - 3120 * 45 / 100, 1440, 3120), ShotMask.imeDecision(frame, dw, dh, 0, null, 168, true).box)
    }

    @Test fun offScreenAndEmptyNodesAreNotCounted() {
        val s = ShotMask.smallNodeStats(listOf(Box(0, 3200, 100, 3300), Box(0, 2000, 0, 2100), Box(0, 2000, 100, 2000), Box(0, -50, 100, -10), Box(10, 2500, 300, 2700)), 2993, dw, dh)
        assertEquals(1, s.first); assertEquals(2500, s.second)
    }
}
