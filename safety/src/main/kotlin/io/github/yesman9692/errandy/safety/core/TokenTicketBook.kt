package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenTicket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PC 토큰 확인 증표 장부(HR-FR-2). **증표를 만드는 곳은 앱 전체에서 여기 하나**다(`TokenTicket(`을 부르는 곳, HR-AC-2 글자 검사 시험).
 * 증표는 한 번만 쓰이고, 만들고 60초 뒤엔 못 쓰며, 물어본 기기 이름과 권한에 묶인다. 장부에는 증표 자체가 아니라 SHA-256만 둔다.
 * 안드로이드에 기대지 않아 JVM 시험이 된다.
 */
internal class TokenTicketBook(private val nowMs: () -> Long, private val random: SecureRandom = SecureRandom()) {
    private class Rec(val name: String, val scopes: Set<Scope>, val expiresAtMs: Long)
    private val live = HashMap<String, Rec>()

    /** 사람이 확인한 직후에만 부른다(확인 창의 성공 길). */
    @Synchronized fun mint(name: String, scopes: Set<Scope>): TokenTicket {
        prune()
        val raw = ByteArray(16).also { random.nextBytes(it) }
        val id = raw.joinToString("") { "%02x".format(it) }
        live[digest(id)] = Rec(name, scopes.toSet(), nowMs() + TTL_MS)
        return TokenTicket(id)
    }

    /** 맞을 때만 참이고, 참이든 아니든 그 증표는 쓴 것으로 친다(맞지 않는 이름·권한으로 한 번 시도해도 다시 못 쓴다). */
    @Synchronized fun consume(ticket: TokenTicket, name: String, scopes: Set<Scope>): Boolean {
        prune()
        val rec = live.remove(digest(ticket.id)) ?: return false
        return nowMs() < rec.expiresAtMs && rec.name == name && rec.scopes == scopes
    }

    private fun prune() { val now = nowMs(); live.values.removeAll { now >= it.expiresAtMs } }

    private fun digest(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object { const val TTL_MS = 60_000L }
}
