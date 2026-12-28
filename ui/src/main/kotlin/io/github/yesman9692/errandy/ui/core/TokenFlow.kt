package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenConfirmResult
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.TokenTicket

/**
 * PC 토큰을 만들기 전의 순서(HR-FR-4): 자리가 있나 → (화면 잠금이 있나 → 지문 창은 확인기가) → 증표.
 * 자리가 없으면 확인기를 부르지 않는다 = 지문 창이 뜨지 않는다. 안드로이드에 기대지 않아 JVM 시험이 된다.
 */
object TokenFlow {
    /** @return 확인기의 결과. 자리가 없으면 null(지문을 묻지 않았다). */
    suspend fun ask(hasRoom: Boolean, confirmer: TokenConfirmer, name: String, scopes: Set<Scope>): TokenConfirmResult? =
        if (!hasRoom) null else confirmer.ask(name, scopes)

    enum class Reason { NO_SCREEN_LOCK, BUSY, NOT_CONFIRMED }

    /** [ticket]가 있으면 발급 후보, 없으면 [reason]으로 안내하고 버린다(이름·권한은 화면에 그대로 남는다, HR-FR-6). */
    class Decision(val ticket: TokenTicket?, val reason: Reason?)

    /**
     * 확인 결과가 왔을 때의 판단(HR-FR-6·7). 증표는 **결과가 왔을 때 토큰 화면이 보일 때만** 받는다 —
     * 보이지 않으면(지문 창이 뜬 사이 다른 전체 화면이 덮은 경우 등) 증표를 버리고, 나중에 돌아와도 발급하지 않는다.
     */
    fun onResult(result: TokenConfirmResult?, visible: Boolean): Decision = when (result) {
        is TokenConfirmResult.Approved ->
            if (visible) Decision(result.ticket, null) else Decision(null, Reason.NOT_CONFIRMED)
        TokenConfirmResult.NoScreenLock -> Decision(null, Reason.NO_SCREEN_LOCK)
        TokenConfirmResult.Busy -> Decision(null, Reason.BUSY)
        else -> Decision(null, Reason.NOT_CONFIRMED) // 거절·시간 초과·실패(자리가 없어 묻지 않은 null도)
    }

    /** 받아 둔 증표를 지금 써도 되는가: 증표가 있고, 화면이 앞에 있고(resumed), 닫히지 않았을 때만. */
    fun readyToIssue(hasTicket: Boolean, resumed: Boolean, destroyed: Boolean): Boolean = hasTicket && resumed && !destroyed
}
