package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.policy.HelperScreens.Candidate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 보조 화면: 무엇이 들어가고, 켜고 끄는 값이 어떻게 저장되고, 알림은 왜 안 가는가. */
class HelperScreensTest {
    private val files = "com.google.android.documentsui"
    private val memo = "com.q.memo"
    @After fun clear() { HelperScreens.found = emptySet() }

    private fun proof() = BiometricProof.issueAfterUserVerification(System.currentTimeMillis())
    private fun ref(p: String) = AppRef(p, p, false, false)
    private fun sel(helpers: Boolean?, vararg add: String) = BlockListStore.AppSelection(add = add.map { ref(it) }, helpers = helpers)
    /** 보조 화면이 없던 판(1.0.0)의 저장값. */
    private fun old(vararg allowed: String) = InMemoryStore().apply { map["al.confirmed"] = "1"; map["al.allowed"] = HashSet(allowed.toList()) }

    @Test fun `B3 only a plain system screen without an icon is added`() {
        assertEquals(setOf("com.vendor.files"), HelperScreens.accept(listOf(
            Candidate("com.vendor.files", "파일", system = true, launcher = false),
            Candidate("com.q.cloud", "내 상자", system = false, launcher = false),
            Candidate("com.vendor.drive", "드라이브", system = true, launcher = true),
            Candidate("com.vendor.picker", "하나카드", system = true, launcher = false),
            Candidate("com.vendor.wallet", "고르기", system = true, launcher = false),
            Candidate("com.kbstar.picker", "고르기", system = true, launcher = false),
            Candidate("com.google.android.gms", "Google Play 서비스", system = true, launcher = false),
            Candidate("com.android.packageinstaller", "설치", system = true, launcher = false),
        )))
        assertEquals("로그인을 맡는 앱은 여쭤보지 않고 허용되지 않는다", 5, HelperScreens.SIGN_IN.size)
        assertEquals(emptySet<String>(), HelperScreens.accept(HelperScreens.SIGN_IN.map { Candidate(it, "화면", system = true, launcher = false) }))
    }

    @Test fun `the name has to match exactly`() {
        assertTrue(HelperScreens.isHelper(files)); assertFalse(HelperScreens.isHelper("$files.fake")); assertFalse(HelperScreens.isHelper(null))
    }

    @Test fun `B11 coming from 1_0_0 keeps every stored choice and turns helpers on`() {
        val s = old(memo, "com.android.printspooler"); val before = HashMap(s.map)
        val bl = BlockListStore(s)
        assertTrue(bl.helpersOn); assertTrue(bl.helperNoticeDue)
        assertFalse(bl.isBlocked(files)); assertFalse(bl.isBlocked(memo)); assertTrue(bl.isBlocked("com.q.other"))
        assertEquals("읽기만으로는 아무것도 쓰지 않는다", before, s.map)
        bl.helperNoticeShown()
        assertFalse(bl.helperNoticeDue); assertTrue(bl.helpersOn)
        assertEquals(before["al.allowed"], s.map["al.allowed"])
        // 끄면 묶음만 닫히고 직접 고른 항목은 남는다
        assertEquals(ChangeResult.Ok, bl.applySelection(sel(false), null))
        assertTrue(bl.isBlocked(files)); assertFalse(bl.isBlocked("com.android.printspooler")); assertEquals(before["al.allowed"], s.map["al.allowed"])
    }

    @Test fun `turning helpers back on needs a fingerprint`() {
        val bl = BlockListStore(old()); bl.applySelection(sel(false), null)
        assertEquals(ChangeResult.NeedBiometric, bl.applySelection(sel(true), null)); assertFalse(bl.helpersOn)
        assertEquals(ChangeResult.Ok, bl.applySelection(sel(true), proof())); assertTrue(bl.helpersOn)
    }

    @Test fun `B15 a first setup with helpers only needs a fingerprint, with nothing it does not`() {
        val s = InMemoryStore(); val bl = BlockListStore(s)
        assertTrue("정하기 전에는 모두 막힌다", bl.isBlocked(files)); assertFalse(bl.helpersOn)
        assertEquals(ChangeResult.NeedBiometric, bl.applySelection(sel(true), null))
        assertFalse(bl.isReady); assertTrue(s.map.isEmpty())
        assertEquals(ChangeResult.Ok, bl.applySelection(sel(true), proof())); assertTrue(bl.helpersOn); assertFalse(bl.helperNoticeDue)
        val none = BlockListStore(InMemoryStore())
        assertEquals(ChangeResult.Ok, none.applySelection(sel(false), null)); assertTrue(none.isReady); assertTrue(none.isBlocked(files))
    }

    @Test fun `broken values close everything`() {
        val s = old(memo); s.map["al.helpers"] = HashSet<String>()
        assertFalse(BlockListStore(s).helpersOn); assertTrue(BlockListStore(s).isBlocked(files))
        val t = old(memo); t.map["al.allowed"] = "broken"
        assertTrue(BlockListStore(t).isBlocked(files))
    }

    @Test fun `B12 helper notifications never go out, even when one was allowed on its own`() {
        for (helpers in listOf(true, false)) {
            val s = old(files, memo); val bl = BlockListStore(s); bl.applySelection(sel(helpers), null)
            val n = NotificationPolicy(s, KnobSettings(s), bl)
            assertFalse(bl.isBlocked(files)); assertFalse(n.shouldForward(files, false)); assertTrue(n.shouldForward(memo, false))
        }
    }
}
