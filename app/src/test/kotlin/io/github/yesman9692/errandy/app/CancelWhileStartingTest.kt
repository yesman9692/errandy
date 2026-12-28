package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.testing.FakeServerControl
import io.github.yesman9692.errandy.tunnel.ErrandyTunnelController
import io.github.yesman9692.errandy.tunnel.InterfaceSource
import io.github.yesman9692.errandy.tunnel.NetIf
import io.github.yesman9692.errandy.tunnel.PortProbe
import io.github.yesman9692.errandy.tunnel.TunnelDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * 조립 시험(P5 M-2): 진짜 `:tunnel` 컨트롤러 + 끝나지 않는 터널(빠른 터널이 15~30분 여는 중인 상황).
 * 여는 중에 온 "연결 취소"(stopAll)와 다른 통로의 apply는 기다리지 않고 바로 된다.
 */
class CancelWhileStartingTest {
    private class NeverReadyTunnel : TunnelDriver {
        override val kind = ChannelKind.CLOUDFLARE_QUICK
        val running = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        override fun available() = true
        override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String = try {
            running.complete(Unit)
            awaitCancellation()
        } finally {
            closed.complete(Unit)
        }
    }

    private class MemoryStore : ConfigStore {
        @Volatile override var config: ChannelConfig? = null
        @Volatile override var desiredOn: Boolean = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val driver = NeverReadyTunnel()
    private val server = FakeServerControl()
    private val store = MemoryStore()
    private val wlan = NetIf("wlan0", true, false, listOf(InetAddress.getByName("192.168.0.10")))
    private val tunnel = ErrandyTunnelController(
        drivers = listOf(driver), interfaces = InterfaceSource { listOf(wlan) }, ports = PortProbe { _, _ -> true },
    )
    private val coordinator = ServerCoordinator(tunnel, server, store, emptySet(), scope)
    private val quick = ChannelConfig(ChannelKind.CLOUDFLARE_QUICK, 8765)

    @After fun tearDown() = scope.cancel()

    @Test fun stopAllReturnsAtOnceWhileTheTunnelIsStillStarting() = runBlocking {
        val applying = scope.async { coordinator.apply(quick) }
        withTimeout(5_000) { driver.running.await() }
        assertTrue(coordinator.channelState() is ChannelState.Starting)

        withTimeout(2_000) { coordinator.stopAll() }

        assertEquals(ChannelState.Off, withTimeout(2_000) { applying.await() })
        withTimeout(2_000) { driver.closed.await() }
        assertEquals(ChannelState.Off, coordinator.channelState())
        assertEquals(ServerState.Stopped, coordinator.serverState())
        assertTrue(server.starts.isEmpty())
        assertTrue(!store.desiredOn)
    }

    @Test fun anotherChannelReplacesTheOneStillStarting() = runBlocking {
        val first = scope.async { coordinator.apply(quick) }
        withTimeout(5_000) { driver.running.await() }

        val state = withTimeout(2_000) { coordinator.apply(ChannelConfig(ChannelKind.WIFI, 8765)) }

        assertTrue(state is ChannelState.Up)
        withTimeout(2_000) { first.await() }
        withTimeout(2_000) { driver.closed.await() }
        assertEquals("192.168.0.10", server.starts.single().bindAddress)
    }
}
