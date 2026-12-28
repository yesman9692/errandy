package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.confirmForTest
import io.github.yesman9692.errandy.safety.policy.BiometricProof
import io.github.yesman9692.errandy.safety.policy.BlockListStore
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.InMemoryStore
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.14 시험: 확인함 집합(L-37), 보안 폴더 접두 일치(L-39), 키보드 (b) 이벤트 조건(L-40), 잎 노드 기준(L-41). */
class Fix031Test {
    private val now = 1_000_000L
    private fun store(): BlockListStore = BlockListStore(InMemoryStore()).also { it.confirmForTest() }

    // ---------- L-37 ----------
    @Test fun biometricResolveMarksReviewedAndPendingDoesNotComeBack() {
        val s = store()
        s.addPending("com.vendor.mybank")
        assertTrue(s.isBlocked("com.vendor.mybank"))
        assertEquals(ChangeResult.Ok, s.resolvePending("com.vendor.mybank", block = false, proof = BiometricProof.issueAfterUserVerification(now), nowMs = now))
        assertFalse(s.isBlocked("com.vendor.mybank")); assertTrue(s.isReviewed("com.vendor.mybank"))
        // P1(허용 목록): 다음 설치 감시·훑기에서 다시 확인 대기가 되지 않는다(이미 허용 = 확인함)
        assertFalse(s.onNewApp("com.vendor.mybank", "My Bank"))
        val fresh = s.reconcileInstalled(listOf("com.vendor.mybank" to "My Bank"))
        assertTrue(fresh.isEmpty()); assertFalse(s.isBlocked("com.vendor.mybank"))
    }

    @Test fun reviewedSetIsOnlyChangedByTheBiometricPathAndUserBlockClearsIt() {
        val s = store()
        s.addPending("com.vendor.mybank")
        // 증표 없이(PC 경로 포함) 풀려고 하면 집합에 들어가지 않는다
        assertEquals(ChangeResult.NeedBiometric, s.resolvePending("com.vendor.mybank", block = false, proof = null, nowMs = now))
        assertFalse(s.isReviewed("com.vendor.mybank")); assertTrue(s.isBlocked("com.vendor.mybank"))
        // 한 번 쓴 증표는 다시 못 쓴다
        val p = BiometricProof.issueAfterUserVerification(now)
        assertEquals(ChangeResult.Ok, s.resolvePending("com.vendor.mybank", false, p, now))
        s.addPending("com.vendor.other")
        assertEquals(ChangeResult.NeedBiometric, s.resolvePending("com.vendor.other", false, p, now))
        assertFalse(s.isReviewed("com.vendor.other"))
        // 사용자가 직접 차단하면 확인함에서 빠진다
        s.addUser("com.vendor.mybank")
        assertFalse(s.isReviewed("com.vendor.mybank")); assertTrue(s.isBlocked("com.vendor.mybank"))
    }

    @Test fun allowAndAllowManyAlsoMarkReviewed() {
        val s = store()
        s.addUser("com.a.bank"); s.addUser("com.b.bank")
        assertEquals(ChangeResult.Ok, s.allow(listOf("com.a.bank"), BiometricProof.issueAfterUserVerification(now), nowMs = now))
        assertTrue(s.isReviewed("com.a.bank"))
        assertEquals(ChangeResult.Ok, s.allow(listOf("com.b.bank", "com.c.bank"), BiometricProof.issueAfterUserVerification(now), nowMs = now))
        assertTrue(s.isReviewed("com.b.bank")); assertTrue(s.isReviewed("com.c.bank"))
    }

    // ---------- L-39 ----------
    @Test fun secureFolderProtectionIsExactOrPrefixNotContains() {
        for (p in listOf("com.samsung.knox.securefolder", "com.samsung.knox.securefolder.setup", "com.sec.knox.containeragent", "com.samsung.android.knox.containercore.x"))
            assertTrue(p, ProtectedScreens.isProtected(WindowInfo(p, null)))
        for (p in listOf("com.vendor.securefolder.notes", "com.example.mysecurefolderviewer", "com.samsung.knox.securefolderx", "com.kakao.talk"))
            assertFalse(p, ProtectedScreens.isProtected(WindowInfo(p, null)))
        assertFalse(ProtectedScreens.isSecureFolderPackage("com.vendor.securefolder"))
    }

    // ---------- L-40 ----------
    @Test fun bandFallbackNeedsAFreshKeyboardEvent() {
        val t = 100_000L
        assertTrue("직전 5초 안의 이벤트 + 편집 칸 포커스", ShotMask.fallbackBandAllowed(true, t - 1_000, t))
        assertTrue(ShotMask.fallbackBandAllowed(true, t - ShotMask.IME_EVENT_WINDOW_MS, t))
        assertFalse("5초가 지났다", ShotMask.fallbackBandAllowed(true, t - ShotMask.IME_EVENT_WINDOW_MS - 1, t))
        assertFalse("이벤트가 없었다", ShotMask.fallbackBandAllowed(true, 0L, t))
        assertFalse("편집 칸 포커스가 없다", ShotMask.fallbackBandAllowed(false, t - 100, t))
        assertFalse("시계가 거꾸로", ShotMask.fallbackBandAllowed(true, t + 10, t))
        // 조건이 안 맞으면 (c): 칠하지 않고 unknown만
        val frame = Box(0, 127, 1440, 3120)
        val d = ShotMask.imeDecision(frame, 1440, 3120, 0, null, 168, ShotMask.fallbackBandAllowed(true, 0L, t))
        assertTrue(d.box == null && d.unknown)
        // 작은 노드가 보이면 (a)로 칠한다(이벤트와 무관)
        assertEquals(Box(0, 1775 - 168, 1440, 3120), ShotMask.imeDecision(frame, 1440, 3120, 4, 1775, 168, ShotMask.fallbackBandAllowed(false, 0L, t)).box)
    }

    // ---------- L-41(보수적) ----------
    private fun nb(l: Int, t: Int, r: Int, b: Int, leaf: Boolean) = ShotMask.NodeBox(Box(l, t, r, b), leaf)

    @Test fun onlyNonLeafNodesAttachedToTheTopTenPercentAreExcluded() {
        val winTop = 127; val winH = 2993 // 위쪽 10% = 127 + 299 = 426 미만
        val keys = listOf(nb(0, 1775, 360, 1990, true), nb(360, 1775, 720, 1990, true))
        // 창 위쪽에 걸친 작은 컨테이너(자식 있음)는 맨 위를 끌어올리지 못한다
        val topContainer = nb(0, 140, 1440, 400, false)
        assertEquals(1775, ShotMask.smallNodeStatsConservative(keys + topContainer, winTop, winH, 1440, 3120).second)
        // 툴바·후보 줄·칩은 가려야 하는 영역: 자식이 있어도(10% 밖) 그대로 센다 - 윗경계가 내려가지 않는다(0.2.13 실측)
        val toolbarGroup = nb(0, 1500, 1440, 1700, false)
        val toolbarLeaf = nb(40, 1520, 200, 1680, true)
        assertEquals(1500, ShotMask.smallNodeStatsConservative(keys + toolbarGroup, winTop, winH, 1440, 3120).second)
        assertEquals(1520, ShotMask.smallNodeStatsConservative(keys + toolbarLeaf, winTop, winH, 1440, 3120).second)
        // 위쪽 10% 안의 잎 노드(자식 없음)는 그대로 센다
        assertEquals(300, ShotMask.smallNodeStatsConservative(keys + nb(10, 300, 100, 380, true), winTop, winH, 1440, 3120).second)
        // 빼고 나면 아무것도 안 남으면 모든 작은 노드로
        assertEquals(140, ShotMask.smallNodeStatsConservative(listOf(topContainer), winTop, winH, 1440, 3120).second)
        // 어떤 경우에도 "노드 전체 기준" 맨 위보다 위로 올라가지는 않고, 보수적 계산이 잎 기준보다 낮아지는 일이 없다
        val all = keys + toolbarGroup + topContainer
        val cons = ShotMask.smallNodeStatsConservative(all, winTop, winH, 1440, 3120).second!!
        val leafOnly = ShotMask.smallNodeStats(all.filter { it.leaf }.map { it.box }, winH, 1440, 3120).second!!
        assertTrue(cons <= leafOnly)
    }

    @Test fun conservativeTopKeepsTheBandStartAtOrAboveTheKeyRow() {
        val frame = Box(0, 127, 1440, 3120)
        val nodes = listOf(nb(0, 127, 1440, 3120, false), nb(0, 140, 1440, 400, false), nb(0, 1500, 1440, 1700, false), nb(0, 1775, 360, 1990, true))
        val st = ShotMask.smallNodeStatsConservative(nodes, 127, 2993, 1440, 3120)
        val d = ShotMask.imeDecision(frame, 1440, 3120, st.first, st.second, 168, false)
        assertTrue("툴바(1500) 위 − 여유까지 칠한다", d.box!!.top <= 1500 - 168 && d.box!!.top > 1000)
    }
}
