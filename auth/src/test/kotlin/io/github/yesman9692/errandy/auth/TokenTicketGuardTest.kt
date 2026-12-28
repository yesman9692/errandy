package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenNotConfirmedException
import io.github.yesman9692.errandy.contracts.TokenTicket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 묶음 T: 발급 함수는 맞는 증표 없이 토큰을 만들지 않는다(HR-FR-3, HR-AC-1 — 여섯 경우 모두 토큰 0개·기기 목록 변화 없음). */
class TokenTicketGuardTest {
    private val read = setOf(Scope.READ)
    private val all = Scope.entries.toSet()

    private fun Rig.assertRefused(block: () -> Unit) {
        val before = auth.list().map { it.id }
        assertFailsWith<TokenNotConfirmedException> { block() }
        assertEquals(before, auth.list().map { it.id })
    }

    @Test fun validTicketMakesOneToken() {
        val rig = Rig()
        val t = rig.confirmer.mint("내 PC", read)
        val issued = rig.auth.issue("내 PC", read, t)
        assertEquals(1, rig.auth.list().size)
        assertTrue(issued.plaintext.isNotEmpty())
    }

    @Test fun fakeTicketMakesNone() {
        val rig = Rig(); rig.assertRefused { rig.auth.issue("PC", read, TokenTicket("fake")) }
    }

    @Test fun usedTicketMakesNone() {
        val rig = Rig()
        val t = rig.confirmer.mint("PC", read)
        rig.auth.issue("PC", read, t)
        rig.assertRefused { rig.auth.issue("PC", read, t) }
    }

    @Test fun expiredTicketMakesNone() {
        val rig = Rig()
        val t = rig.confirmer.mint("PC", read)
        rig.clock.advance(60_001)
        rig.assertRefused { rig.auth.issue("PC", read, t) }
    }

    @Test fun ticketForAnotherNameOrScopeMakesNone() {
        val rig = Rig()
        rig.assertRefused { rig.auth.issue("다른 이름", read, rig.confirmer.mint("PC", read)) }
        rig.assertRefused { rig.auth.issue("PC", all, rig.confirmer.mint("PC", read)) }
    }

    @Test fun roomIsReportedBeforeAskingForAFingerprint() {
        val rig = Rig()
        repeat(5) { rig.issue("기기 $it") }
        assertTrue(!rig.auth.hasRoom())
    }
}
