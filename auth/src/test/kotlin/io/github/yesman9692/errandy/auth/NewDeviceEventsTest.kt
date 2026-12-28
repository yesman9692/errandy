package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.Scope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** HR-AC-6: 새 기기 알림의 근거인 `Added` 사건 — claude.ai(OAuth) 등록은 1번, 갱신 토큰으로 다시 붙을 때는 0번. */
class NewDeviceEventsTest {
    private fun Rig.added() = events.filterIsInstance<ClientEvent.Added>().size

    @Test fun oauthRegistrationRaisesAddedOnceAndRefreshRaisesNone() {
        val rig = Rig()
        val signer = rig.deps.shared.signer
        val first = rig.registry.addOAuth("claude.ai", "claude.ai", setOf(Scope.READ), "client-1", signer)
        assertEquals(1, rig.added())
        val rotated = rig.registry.rotate(first.refreshToken, "client-1", signer)
        assertNotNull(rotated)
        assertEquals(1, rig.added(), "갱신은 새 기기가 아니다")
        rig.registry.rotate(rotated.refreshToken, "client-1", signer)
        assertEquals(1, rig.added())
    }

    @Test fun bearerIssueRaisesAddedOnce() {
        val rig = Rig()
        rig.issue("PC")
        assertEquals(1, rig.added())
    }
}
