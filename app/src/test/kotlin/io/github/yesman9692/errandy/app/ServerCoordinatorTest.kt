package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.testing.FakeServerControl
import io.github.yesman9692.errandy.contracts.testing.FakeTunnelController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerCoordinatorTest {
    private class MemoryStore : ConfigStore {
        @Volatile override var config: ChannelConfig? = null
        @Volatile override var desiredOn: Boolean = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tunnel = FakeTunnelController()
    private val server = FakeServerControl()
    private val store = MemoryStore()

    private fun coordinator(retry: List<Long> = emptyList(), rate: List<Long> = emptyList()) =
        ServerCoordinator(tunnel, server, store, setOf("https://claude.ai"), scope, retry, rate)

    @After fun tearDown() = scope.cancel()

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(5) }

    private val quick = ChannelConfig(ChannelKind.CLOUDFLARE_QUICK, 8765)

    @Test fun applyStartsServerWithTheTunnelAddress() = runBlocking {
        val c = coordinator()
        assertNull(c.address())
        val state = c.apply(quick)
        assertTrue(state is ChannelState.Up)
        val cfg = server.starts.single()
        assertEquals("127.0.0.1", cfg.bindAddress)
        assertEquals("https://fake-words.trycloudflare.test", cfg.publicBaseUrl)
        assertEquals(setOf("https://claude.ai"), cfg.allowedOrigins)
        assertEquals("https://fake-words.trycloudflare.test", c.address())
        assertTrue(store.desiredOn)
    }

    @Test fun serverThatCannotBindClosesTheTunnel() = runBlocking {
        val c = coordinator()
        server.failNext = TunnelErrors.PORT_IN_USE
        val state = c.apply(quick)
        assertEquals(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.PORT_IN_USE), state)
        assertEquals(ChannelState.Off, tunnel.state())
        assertNull(c.address())
        assertNull(c.publicBaseUrl())
    }

    @Test fun newPublicAddressRestartsTheServer() = runBlocking {
        val c = coordinator()
        c.apply(quick)
        tunnel.set(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.PROCESS_DIED))
        assertNull(c.address())
        tunnel.set(ChannelState.Up(ChannelKind.CLOUDFLARE_QUICK, "127.0.0.1", 8766, "https://other-words.trycloudflare.test"))
        until { server.starts.size == 2 && c.address() != null }
        assertEquals("https://other-words.trycloudflare.test", server.starts.last().publicBaseUrl)
        assertEquals(8766, server.starts.last().port)
        assertEquals("https://other-words.trycloudflare.test", c.address())
    }

    @Test fun vanishedWifiStopsTheServerAndReopensWhenTheNetworkReturns() = runBlocking {
        val c = coordinator()
        c.apply(ChannelConfig(ChannelKind.WIFI, 8765))
        assertEquals("http://192.168.0.10:8765", c.address())
        tunnel.set(ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.NO_INTERFACE))
        until { server.state() == ServerState.Stopped }
        c.onNetworkChanged()
        until { c.address() != null }
        assertEquals(2, server.starts.size)
    }

    @Test fun wifiComingBackMovesTheServerToTheBetterAddress() = runBlocking {
        val c = coordinator()
        val wifi = BindCandidate(ChannelKind.WIFI, "192.168.0.10", "wlan0")
        val wired = BindCandidate(ChannelKind.WIFI, "10.0.0.5", "eth0")
        tunnel.candidates = listOf(wired)
        c.apply(ChannelConfig(ChannelKind.WIFI, 8765))
        c.onNetworkChanged()            // 그대로면 아무것도 안 함
        delay(50)
        assertEquals(1, tunnel.started.size)
        tunnel.candidates = listOf(wifi, wired)
        c.onNetworkChanged()
        until { c.address() == "http://192.168.0.10:8765" }
        assertEquals(2, server.starts.size)
    }

    @Test fun askingForTheRunningQuickTunnelAgainKeepsItsAddress() = runBlocking {
        val c = coordinator()
        c.apply(quick)
        assertTrue(c.apply(quick) is ChannelState.Up)
        assertEquals(1, tunnel.started.size)
        assertEquals(1, server.starts.size)
        c.apply(quick.copy(port = 9000))
        assertEquals(2, tunnel.started.size)
    }

    @Test fun bindFailureAfterTheTunnelMovedIsRetried() = runBlocking {
        val c = coordinator(retry = listOf(20))
        c.apply(quick)
        server.failNext = TunnelErrors.PORT_IN_USE     // 주소가 바뀌어 다시 띄우는데 포트를 못 잡음
        tunnel.set(ChannelState.Up(ChannelKind.CLOUDFLARE_QUICK, "127.0.0.1", 8765, "https://moved-words.trycloudflare.test"))
        until { tunnel.started.size == 2 && c.address() != null }
        assertEquals(ServerState.Running("127.0.0.1", 8765), c.serverState())
    }

    @Test fun aTunnelThatFailsAndRecoversByItselfIsNotRestarted() = runBlocking {
        val c = coordinator(retry = listOf(100))
        c.apply(quick)
        tunnel.set(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.PROCESS_DIED))
        delay(20)
        tunnel.set(ChannelState.Starting(ChannelKind.CLOUDFLARE_QUICK))     // 통로가 스스로 다시 여는 중
        delay(200)
        assertEquals(1, tunnel.started.size)
        tunnel.set(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.PROCESS_DIED))   // 이번엔 그대로 닫힘
        until { tunnel.started.size == 2 }
    }

    @Test fun aRateLimitedTunnelIsRetriedOnTheLongSchedule() = runBlocking {
        // 일반 재시도 목록은 비어 있어도(=다시 안 함) 요청 횟수 제한은 자기 목록으로 다시 연다
        val c = coordinator(retry = emptyList(), rate = listOf(20))
        tunnel.failNext = TunnelErrors.RATE_LIMITED
        c.apply(quick)
        until { tunnel.started.size == 2 && c.address() != null }
    }

    @Test fun aRateLimitedTunnelGivesUpAfterThreeRetries() = runBlocking {
        val c = coordinator(retry = listOf(10), rate = listOf(20, 20, 20))
        val keepFailing = scope.launch { while (true) { tunnel.failNext = TunnelErrors.RATE_LIMITED; delay(1) } }
        c.apply(quick)
        until { tunnel.started.size == 4 }                // 처음 1번 + 다시 3번
        delay(300)
        assertEquals(4, tunnel.started.size)
        assertEquals(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.RATE_LIMITED), c.channelState())
        keepFailing.cancel()
    }

    @Test fun aNetworkChangeDoesNotReopenARateLimitedTunnel() = runBlocking {
        val c = coordinator(rate = emptyList())
        tunnel.failNext = TunnelErrors.RATE_LIMITED
        c.apply(quick)
        c.onNetworkChanged()
        delay(100)
        assertEquals(1, tunnel.started.size)
    }

    @Test fun stopAllTurnsEverythingOffAndResumeStaysOff() = runBlocking {
        val c = coordinator()
        c.apply(quick)
        c.stopAll()
        assertEquals(ChannelState.Off, c.channelState())
        assertEquals(ServerState.Stopped, c.serverState())
        assertTrue(!store.desiredOn)
        c.resume()
        c.onNetworkChanged()
        delay(50)
        assertEquals(1, tunnel.started.size)
    }

    @Test fun resumeReopensTheSavedChannelOnce() = runBlocking {
        store.config = quick
        store.desiredOn = true
        val c = coordinator()
        c.resume()
        c.resume()
        until { c.address() != null }
        c.resume()
        delay(50)
        assertEquals(1, tunnel.started.size)
    }

    @Test fun transientFailureIsRetriedButPermanentIsNot() = runBlocking {
        val c = coordinator(retry = listOf(10))
        tunnel.failNext = TunnelErrors.NETWORK
        c.apply(quick)
        until { c.address() != null }
        assertEquals(2, tunnel.started.size)

        c.stopAll()                     // 켜진 빠른 터널은 같은 설정으로 다시 열지 않으므로 끈 뒤에
        tunnel.failNext = TunnelErrors.BINARY_MISSING
        c.apply(quick)
        delay(100)
        assertEquals(3, tunnel.started.size)
        assertEquals(ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, TunnelErrors.BINARY_MISSING), c.channelState())
    }
}
