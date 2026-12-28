package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.auth.DeviceRegistry
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.FakeTokenConfirmer
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.InMemoryActivityLog
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** HR-AC-6: 새 기기마다 알림 1번. 끊어도·목록이 바뀌어도 더 울리지 않는다. */
class NewDeviceWiringTest {
    @Test fun oneNoticePerNewDevice() {
        val clock = FixedClock(1_800_000_000_000)
        val confirmer = FakeTokenConfirmer(clock)
        val registry = DeviceRegistry(InMemorySecretStore(), clock, InMemoryActivityLog(), TestAuthTexts.ko, confirmer)
        val seen = ArrayList<ConnectedClient>()
        wireNewDeviceNotice(registry) { seen += it }
        val read = setOf(Scope.READ)
        val a = registry.issue("PC1", read, confirmer.mint("PC1", read))
        registry.issue("PC2", read, confirmer.mint("PC2", read))
        assertEquals(listOf("PC1", "PC2"), seen.map { it.displayName })
        registry.revoke(a.clientId)
        assertEquals(2, seen.size)
    }
}
