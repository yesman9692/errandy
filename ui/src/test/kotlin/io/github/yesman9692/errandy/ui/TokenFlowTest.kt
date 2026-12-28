package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenConfirmMethod
import io.github.yesman9692.errandy.contracts.TokenConfirmResult
import io.github.yesman9692.errandy.contracts.TokenTicket
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import io.github.yesman9692.errandy.contracts.testing.FakeUiServices
import io.github.yesman9692.errandy.ui.core.TokenFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 묶음 T: 확인 순서와 결과(HR-FR-4·6, HR-AC-3·4·5). */
class TokenFlowTest {
    private val read = setOf(Scope.READ)

    @Test fun fullRegistryNeverAsksForAFingerprint() {   // HR-AC-4
        val u = FakeUiServices()
        repeat(5) { u.bearerIssuer.issueConfirmed("pc$it", read) }
        assertTrue(!u.bearerIssuer.hasRoom())
        val r = runBlocking { TokenFlow.ask(u.bearerIssuer.hasRoom(), u.tokenConfirmer, "여섯째", read) }
        assertNull(r)
        assertEquals(0, u.bearerIssuer.confirmer.asks.get())
    }

    @Test fun noScreenLockMakesNoToken() {   // HR-AC-5
        val u = FakeUiServices()
        u.bearerIssuer.confirmer.next = TokenConfirmResult.NoScreenLock
        u.bearerIssuer.confirmer.method = TokenConfirmMethod.NONE
        val r = runBlocking { TokenFlow.ask(true, u.tokenConfirmer, "PC", read) }
        assertEquals(TokenConfirmResult.NoScreenLock, r)
        assertEquals(0, u.clients.list().size)
    }

    @Test fun cancelAndTimeoutNeverReachTheIssuer() {   // HR-AC-3
        for (res in listOf(TokenConfirmResult.Denied, TokenConfirmResult.Timeout, TokenConfirmResult.Busy)) {
            val u = FakeUiServices()
            u.bearerIssuer.confirmer.next = res
            val r = runBlocking { TokenFlow.ask(true, u.tokenConfirmer, "PC", read) }
            assertEquals(res, r)
            assertEquals(0, u.bearerIssuer.issued.size)
            assertEquals(0, u.clients.list().size)
        }
    }

    @Test fun approvedTicketIssuesExactlyOnceForThatNameAndScope() {
        val u = FakeUiServices()
        val r = runBlocking { TokenFlow.ask(true, u.tokenConfirmer, "내 PC", read) } as TokenConfirmResult.Approved
        u.bearerIssuer.issue("내 PC", read, r.ticket)
        assertEquals(1, u.clients.list().size)
        try { u.bearerIssuer.issue("내 PC", read, r.ticket); error("두 번째는 거부돼야 한다") } catch (e: io.github.yesman9692.errandy.contracts.TokenNotConfirmedException) {}
        assertEquals(1, u.clients.list().size)
    }

    @Test fun approvedResultWhileTheScreenIsNotVisibleIsDroppedNotKept() {   // HR-FR-7, M-1
        val ticket = TokenTicket("t")
        val seen = TokenFlow.onResult(TokenConfirmResult.Approved(ticket), visible = true)
        assertTrue(seen.ticket === ticket)
        val unseen = TokenFlow.onResult(TokenConfirmResult.Approved(ticket), visible = false)
        assertNull("보이지 않을 때 온 증표는 버린다", unseen.ticket)
        assertEquals(TokenFlow.Reason.NOT_CONFIRMED, unseen.reason)
    }

    @Test fun failuresNeverCarryATicketAndExplainWhy() {
        assertEquals(TokenFlow.Reason.NO_SCREEN_LOCK, TokenFlow.onResult(TokenConfirmResult.NoScreenLock, true).reason)
        assertEquals(TokenFlow.Reason.BUSY, TokenFlow.onResult(TokenConfirmResult.Busy, true).reason)
        for (r in listOf(TokenConfirmResult.Denied, TokenConfirmResult.Timeout, null)) {
            val d = TokenFlow.onResult(r, true)
            assertNull(d.ticket); assertEquals(TokenFlow.Reason.NOT_CONFIRMED, d.reason)
        }
    }

    @Test fun aKeptTicketIsUsedOnlyWhileTheScreenIsInFront() {   // M-2: "화면이 앞에 있을 때만"을 빼면 실패
        assertTrue(TokenFlow.readyToIssue(hasTicket = true, resumed = true, destroyed = false))
        assertTrue(!TokenFlow.readyToIssue(hasTicket = true, resumed = false, destroyed = false))
        assertTrue(!TokenFlow.readyToIssue(hasTicket = true, resumed = true, destroyed = true))
        assertTrue(!TokenFlow.readyToIssue(hasTicket = false, resumed = true, destroyed = false))
    }
}
