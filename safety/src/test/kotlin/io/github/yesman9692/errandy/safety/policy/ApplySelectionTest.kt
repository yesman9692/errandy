package io.github.yesman9692.errandy.safety.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** 14.2 앱 허용 저장 한 번 = 증표 한 번 = 쓰기 한 번(AC A1~A5). */
class ApplySelectionTest {
    private val bank = "com.kbstar.kbbank"; private val bank2 = "com.shinhan.sbanking"
    private val zone = ZoneId.of("Asia/Seoul")
    private class Rig(val ready: Boolean) {
        var wall = 1_800_000_000_000L; var elapsed = 50_000_000L
        val store = InMemoryStore()
        val ledger = TaskLedger({ elapsed }, "p")
        val temp = TempAllowStore(store, ledger, { wall }, { elapsed }, { 7 }, { ZoneId.of("Asia/Seoul") })
        val bl = BlockListStore(store, temp)
        var changed = 0
        init { if (ready) { bl.confirmForTest(); bl.disallow(listOf("com.kbstar.kbbank", "com.shinhan.sbanking")) }; bl.onChanged = { changed++ }; ledger.taskStarted() }
        fun proof() = BiometricProof.issueAfterUserVerification(System.currentTimeMillis())
        fun snapshot() = HashMap(store.map).mapValues { (_, v) -> if (v is Set<*>) v.toSortedSet(compareBy { it.toString() }).toString() else v.toString() }
    }
    private fun ref(p: String, fin: Boolean = false, susp: Boolean = false) = AppRef(p, p, fin, susp)

    @Test fun `A1 mixed selection applies with one proof, one write, one change notice`() {
        val r = Rig(true); r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("a.old")), shown = listOf("a.old")), r.proof()) // 빼기 대상 준비
        r.changed = 0; val writes0 = r.store.putAllCount
        val sel = BlockListStore.AppSelection(
            add = listOf(ref("com.n.one"), ref("com.n.two"), ref(bank, fin = true), ref(bank2, fin = true)),
            scope = AllowScope.TASK, makePermanent = listOf("com.t.perm"), remove = listOf("a.old"))
        r.temp.grant(listOf("com.t.perm"), AllowScope.TASK)
        assertEquals(ChangeResult.Ok, r.bl.applySelection(sel, r.proof()))
        assertEquals(1, r.store.putAllCount - writes0); assertEquals(1, r.changed)
        assertTrue("일반 앱은 계속", "com.n.one" in r.bl.allowed() && "com.n.two" in r.bl.allowed())
        assertTrue("금융 앱은 이번 작업만: 영구 목록 밖, 열려 있음", bank !in r.bl.allowed() && bank !in r.bl.financialAllowed() && !r.bl.isBlocked(bank) && !r.bl.isBlocked(bank2))
        assertTrue("계속으로 바꾼 앱", "com.t.perm" in r.bl.allowed() && r.temp.valid()["com.t.perm"] == null)
        assertFalse("뺀 앱", "a.old" in r.bl.allowed())
    }

    @Test fun `A2 no proof, used proof or stale proof changes not a single character`() {
        for (kind in listOf("none", "used", "stale")) {
            val r = Rig(true); r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("a.keep"))), r.proof())
            val before = r.snapshot()
            val sel = BlockListStore.AppSelection(add = listOf(ref("com.n.one")), remove = listOf("a.keep"))
            val p = r.proof()
            val res = when (kind) {
                "none" -> r.bl.applySelection(sel, null)
                "used" -> { r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("x.y"))), p); val b = r.snapshot(); val x = r.bl.applySelection(sel, p); assertEquals(b, r.snapshot()); x }
                else -> r.bl.applySelection(sel, p, nowMs = System.currentTimeMillis() + BiometricProof.VALID_MS + 5_000)
            }
            assertEquals(kind, ChangeResult.NeedBiometric, res)
            if (kind != "used") assertEquals(kind, before, r.snapshot())
            assertTrue(kind, "a.keep" in r.bl.allowed())
        }
    }

    @Test fun `A3 a failed write is reported as failure and leaves the stored values untouched`() {
        val r = Rig(true); r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("a.keep"))), r.proof())
        val before = r.snapshot(); r.store.failWrites = true; r.changed = 0
        val res = r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("com.n.one")), remove = listOf("a.keep")), r.proof())
        assertTrue(res is ChangeResult.Rejected); assertEquals(before, r.snapshot()); assertEquals(0, r.changed)
    }

    @Test fun `A4 first setup with a financial app kept for good really opens it, unchosen apps stay blocked and are not new again`() {
        val r = Rig(false)
        assertEquals(ChangeResult.Ok, r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref(bank, fin = true), ref("com.n.one")), scope = AllowScope.ALWAYS, shown = listOf(bank, "com.n.one", "com.n.skip")), r.proof()))
        assertTrue(r.bl.isReady); assertFalse(r.bl.isBlocked(bank)); assertTrue(bank in r.bl.financialAllowed())
        assertTrue(r.bl.isBlocked("com.n.skip")); assertTrue("com.n.skip" in r.bl.seen())
        assertTrue("고르지 않은 앱은 다음 시작에 새 앱으로 다시 뜨지 않는다", r.bl.reconcileInstalled(listOf("com.n.skip" to "skip")).isEmpty())
    }

    @Test fun `A4 first setup with nothing chosen needs no proof and blocks everything`() {
        val r = Rig(false)
        assertEquals(ChangeResult.Ok, r.bl.applySelection(BlockListStore.AppSelection(shown = listOf("com.n.skip")), null))
        assertTrue(r.bl.isReady); assertTrue(r.bl.isBlocked("com.n.skip"))
    }

    @Test fun `A5 removing alone needs no proof, and a financial app made permanent stays permanent whatever the period`() {
        val r = Rig(true); r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("a.keep"))), r.proof())
        assertEquals(ChangeResult.Ok, r.bl.applySelection(BlockListStore.AppSelection(remove = listOf("a.keep")), null)); assertTrue(r.bl.isBlocked("a.keep"))
        r.temp.grant(listOf(bank), AllowScope.TODAY)
        assertEquals(ChangeResult.Ok, r.bl.applySelection(BlockListStore.AppSelection(makePermanent = listOf(bank), scope = AllowScope.TASK), r.proof()))
        assertTrue(bank in r.bl.financialAllowed() && bank in r.bl.allowed()); assertTrue(r.temp.valid()[bank] == null); assertFalse(r.bl.isBlocked(bank))
    }

    @Test fun `removal wins over an add of the same app`() {
        val r = Rig(true)
        r.bl.applySelection(BlockListStore.AppSelection(add = listOf(ref("com.n.one")), remove = listOf("com.n.one")), r.proof())
        assertTrue(r.bl.isBlocked("com.n.one"))
    }
}
