package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenTicket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 묶음 T: 토큰 확인 증표 장부(HR-FR-2, HR-AC-1). */
class TokenTicketBookTest {
    private var now = 1_000_000L
    private val book = TokenTicketBook({ now })
    private val read = setOf(Scope.READ)
    private val all = Scope.entries.toSet()

    @Test fun validTicketWorksExactlyOnce() {
        val t = book.mint("내 PC", read)
        assertTrue(book.consume(t, "내 PC", read))
        assertFalse("이미 쓴 증표", book.consume(t, "내 PC", read))
    }

    @Test fun expiresAfterSixtySeconds() {
        val t = book.mint("내 PC", read)
        now += 59_999
        assertTrue(book.consume(t, "내 PC", read))
        val u = book.mint("내 PC", read)
        now += 60_000
        assertFalse("61초 지남", book.consume(u, "내 PC", read))
    }

    @Test fun boundToTheAskedNameAndScopes() {
        assertFalse("다른 이름", book.consume(book.mint("내 PC", read), "남의 PC", read))
        assertFalse("보기만으로 받은 증표로 전부 토큰은 안 된다", book.consume(book.mint("내 PC", read), "내 PC", all))
        assertFalse(book.consume(book.mint("내 PC", all), "내 PC", read))
    }

    @Test fun aWrongAttemptBurnsTheTicket() {
        val t = book.mint("내 PC", read)
        assertFalse(book.consume(t, "다른 이름", read))
        assertFalse("맞는 값으로 다시 해도 이미 쓴 것", book.consume(t, "내 PC", read))
    }

    @Test fun forgedAndGuessedTicketsFail() {
        book.mint("내 PC", read)
        assertFalse(book.consume(TokenTicket("00000000000000000000000000000000"), "내 PC", read))
        assertFalse(book.consume(TokenTicket(""), "내 PC", read))
    }

    @Test fun ticketsAreRandomAndNeverPrinted() {
        val ids = (1..50).map { book.mint("a", read).id }.toSet()
        assertEquals(50, ids.size)
        assertTrue(ids.all { it.length == 32 })
        assertEquals("TokenTicket(***)", book.mint("a", read).toString())
    }
}
