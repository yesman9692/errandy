@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** ngrok처럼 프로세스가 아닌 드라이버: 시험이 여는 순간과 끊기는 순간을 정한다. */
private class FakeDriver(
    override val kind: ChannelKind = ChannelKind.CLOUDFLARE_QUICK,
    override val requiresSecret: Boolean = false,
) : TunnelDriver {
    var present = true
    var runs = 0
    var closed = 0
    var seenSecret: String? = null
    var secretArray: ByteArray? = null
    private var ready = CompletableDeferred<String>()
    private var end = CompletableDeferred<String>()
    private var onReadyRef: ((String) -> Unit)? = null

    override fun available() = present

    override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String {
        runs++
        seenSecret = secret?.decodeToString()
        secretArray = secret
        onReadyRef = onReady
        ready = CompletableDeferred()
        end = CompletableDeferred()
        try {
            val result = kotlinx.coroutines.selects.select<String?> {
                ready.onAwait { onReady(it); null }
                end.onAwait { it }
            }
            return result ?: end.await()
        } finally {
            closed++
        }
    }

    fun up(url: String) { ready.complete(url) }
    fun fail(reason: String = TunnelErrors.PROCESS_DIED) { end.complete(reason) }
    override fun usage() = TunnelUsage(0, 1, 2, null, null)
}

private const val ONE = "https://one-two.trycloudflare.com"
private const val TWO = "https://three-four.trycloudflare.com"

/** V-FR-002·V-AC-070·071, V-AC-072의 통로 몫(주소 바뀜 감지). */
class ErrandyTunnelControllerTest {
    private var interfaces = listOf(
        NetIf("wlan0", true, false, listOf(InetAddress.getByName("192.168.0.10"))),
        NetIf("tun0", true, false, listOf(InetAddress.getByName("100.101.0.2"))),
    )
    private val busyPorts = mutableSetOf<Int>()
    private val secrets = InMemorySecretStore()
    private val urls = InMemoryUrlMemory()
    private val driver = FakeDriver()
    private val states = mutableListOf<ChannelState>()
    private val changes = mutableListOf<Pair<String, String>>()

    private fun TestScope.controller(vararg drivers: TunnelDriver = arrayOf(driver)) = ErrandyTunnelController(
        drivers = drivers.toList(),
        interfaces = { interfaces },
        ports = { _, port -> port !in busyPorts },
        secrets = secrets,
        urls = urls,
        clock = { testScheduler.currentTime },
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
    ).also { c ->
        c.addListener { states += it }
        c.addUrlChangeListener { _, old, new -> changes += old to new }
    }

    private val quick = ChannelConfig(ChannelKind.CLOUDFLARE_QUICK, 8765)

    private fun up(url: String, port: Int = 8765) = ChannelState.Up(ChannelKind.CLOUDFLARE_QUICK, "127.0.0.1", port, url)
    private fun failed(reason: String) = ChannelState.Failed(ChannelKind.CLOUDFLARE_QUICK, reason)
    private val starting = ChannelState.Starting(ChannelKind.CLOUDFLARE_QUICK)

    private fun TestScope.startUp(c: ErrandyTunnelController, url: String = ONE) {
        launch { c.start(quick) }
        runCurrent()
        driver.up(url)
        runCurrent()
    }

    // ── 묶을 주소 ──

    @Test fun wifiAndVpnBindExactlyOneInterfaceAddress() = runTest {
        val c = controller()
        assertEquals(ChannelState.Up(ChannelKind.WIFI, "192.168.0.10", 8765, null), c.start(ChannelConfig(ChannelKind.WIFI, 8765)))
        assertEquals(
            ChannelState.Up(ChannelKind.VPN, "100.101.0.2", 9000, null),
            c.start(ChannelConfig(ChannelKind.VPN, 9000, bindAddress = "100.101.0.2")),
        )
        assertEquals(listOf("192.168.0.10", "100.101.0.2"), c.bindCandidates().map { it.address })
    }

    @Test fun anyAddressOnlyWhenTheCallerWritesIt() = runTest {
        val c = controller()
        assertEquals(
            ChannelState.Up(ChannelKind.WIFI, "0.0.0.0", 8765, null),
            c.start(ChannelConfig(ChannelKind.WIFI, 8765, bindAddress = "0.0.0.0")),
        )
        interfaces = emptyList()
        assertEquals(ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.NO_INTERFACE), c.start(ChannelConfig(ChannelKind.WIFI, 8765)))
    }

    /** 검수 M-4: 공인 주소 VPN은 후보에 안 나오고, 사람이 직접 적을 때만 묶는다. 와이파이는 적어도 안 받는다. */
    @Test fun aPublicVpnAddressOnlyWhenTheCallerWritesIt() = runTest {
        interfaces = listOf(
            NetIf("tun0", true, false, listOf(InetAddress.getByName("8.8.4.4"))),
            NetIf("wlan0", true, false, listOf(InetAddress.getByName("8.8.8.8"))),
        )
        val c = controller()
        assertTrue(c.bindCandidates().isEmpty())
        assertEquals(ChannelState.Failed(ChannelKind.VPN, TunnelErrors.NO_INTERFACE), c.start(ChannelConfig(ChannelKind.VPN, 8765)))
        val up = ChannelState.Up(ChannelKind.VPN, "8.8.4.4", 8765, null)
        assertEquals(up, c.start(ChannelConfig(ChannelKind.VPN, 8765, bindAddress = "8.8.4.4")))
        c.onNetworkChanged()
        assertEquals(up, c.state())
        assertEquals(
            ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.NO_INTERFACE),
            c.start(ChannelConfig(ChannelKind.WIFI, 8765, bindAddress = "8.8.8.8")),
        )
    }

    @Test fun staleOrWrongKindAddressIsNoInterface() = runTest {
        val c = controller()
        for (cfg in listOf(
            ChannelConfig(ChannelKind.WIFI, 8765, bindAddress = "192.168.0.99"),
            ChannelConfig(ChannelKind.WIFI, 8765, bindAddress = "100.101.0.2"),   // VPN 주소를 와이파이로
        )) {
            assertEquals(ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.NO_INTERFACE), c.start(cfg))
        }
    }

    @Test fun networkChangeFailsAVanishedAddress() = runTest {
        val c = controller()
        c.start(ChannelConfig(ChannelKind.WIFI, 8765))
        c.onNetworkChanged()
        assertIs<ChannelState.Up>(c.state())
        interfaces = emptyList()
        c.onNetworkChanged()
        assertEquals(ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.NO_INTERFACE), c.state())
    }

    @Test fun userTunnelBindsLoopbackAndChecksTheAddress() = runTest {
        val c = controller()
        fun cfg(url: String?) = ChannelConfig(ChannelKind.USER_TUNNEL, 8765, userPublicUrl = url)
        assertEquals(
            ChannelState.Up(ChannelKind.USER_TUNNEL, "127.0.0.1", 8765, "https://phone.example.com"),
            c.start(cfg("https://Phone.example.com/")),
        )
        for (bad in listOf(null, "http://phone.example.com", "https://192.168.0.2")) {
            assertEquals(ChannelState.Failed(ChannelKind.USER_TUNNEL, TunnelErrors.BAD_PUBLIC_URL), c.start(cfg(bad)))
        }
        busyPorts += 8765                       // 사람의 통로가 가리키는 포트는 옮기지 않는다
        assertEquals(ChannelState.Failed(ChannelKind.USER_TUNNEL, TunnelErrors.PORT_IN_USE), c.start(cfg("https://phone.example.com")))
    }

    @Test fun takesTheNextFreePort() = runTest {
        val c = controller()
        busyPorts += listOf(8765, 8766)
        assertEquals(8767, assertIs<ChannelState.Up>(c.start(ChannelConfig(ChannelKind.WIFI, 8765))).port)
        busyPorts += 8765 until 8785
        assertEquals(ChannelState.Failed(ChannelKind.WIFI, TunnelErrors.PORT_IN_USE), c.start(ChannelConfig(ChannelKind.WIFI, 8765)))
    }

    // ── 내장 통로 ──

    @Test fun unsupportedAndMissing() = runTest {
        val c = controller()
        for (kind in listOf(ChannelKind.NGROK, ChannelKind.CLOUDFLARE_NAMED)) {
            assertEquals(ChannelState.Failed(kind, TunnelErrors.UNSUPPORTED), c.start(ChannelConfig(kind, 8765)))
        }
        assertEquals(
            setOf(ChannelKind.WIFI, ChannelKind.VPN, ChannelKind.USER_TUNNEL, ChannelKind.CLOUDFLARE_QUICK),
            c.supported(),
        )
        driver.present = false
        assertEquals(setOf(ChannelKind.WIFI, ChannelKind.VPN, ChannelKind.USER_TUNNEL), c.supported())
        assertEquals(failed(TunnelErrors.BINARY_MISSING), c.start(quick))
        assertEquals(0, driver.runs)
    }

    /** ngrok을 끼울 자리: 비밀이 필요한 드라이버. */
    @Test fun aDriverWithASecretPlugsIn() = runTest {
        val ngrok = FakeDriver(ChannelKind.NGROK, requiresSecret = true)
        val c = controller(ngrok)
        val cfg = ChannelConfig(ChannelKind.NGROK, 8765, secretRef = "tunnel.ngrok.authtoken")
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.SECRET_MISSING), c.start(cfg))
        secrets.put("tunnel.ngrok.authtoken", "tok".encodeToByteArray())
        val started = async { c.start(cfg) }
        runCurrent()
        assertEquals("tok", ngrok.seenSecret)
        ngrok.up("https://fixed.ngrok-free.dev")
        assertEquals(ChannelState.Up(ChannelKind.NGROK, "127.0.0.1", 8765, "https://fixed.ngrok-free.dev"), started.await())
        assertEquals(2L, c.usage()?.bytesOut)
        ngrok.fail(TunnelErrors.QUOTA_EXCEEDED)          // 업체 한도 = 다시 두드리지 않는다
        advanceTimeBy(600_000)
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.QUOTA_EXCEEDED), c.state())
        assertEquals(1, ngrok.runs)
        assertTrue(ngrok.secretArray!!.all { it == 0.toByte() })   // 끝나면 지운다
    }

    @Test fun startingUntilTheAddressIsReady() = runTest {
        val c = controller()
        val started = async { c.start(quick) }
        runCurrent()
        assertEquals(starting, c.state())
        driver.up(ONE)
        assertEquals(up(ONE), started.await())
        assertEquals(listOf(starting, up(ONE)), states)
        c.stop()
        assertEquals(ChannelState.Off, c.state())
        assertEquals(1, driver.closed)
    }

    @Test fun aDriverReportingABadAddressFailsInsteadOfHanging() = runTest {
        val c = controller()
        val started = async { c.start(quick) }
        runCurrent()
        driver.up("http://not-https.example.com")
        assertEquals(failed(TunnelErrors.INTERNAL), started.await())
        assertEquals(1, driver.closed)
    }

    @Test fun deathFailsThenRestartsWithTheNewAddress() = runTest {
        val c = controller()
        startUp(c)
        driver.fail()
        runCurrent()
        assertEquals(failed(TunnelErrors.PROCESS_DIED), c.state())
        advanceTimeBy(1_999)
        assertEquals(1, driver.runs)
        advanceTimeBy(2)
        assertEquals(starting, c.state())
        assertEquals(2, driver.runs)
        driver.up(TWO)
        runCurrent()
        assertEquals(up(TWO), c.state())
        assertEquals(listOf(starting, up(ONE), failed(TunnelErrors.PROCESS_DIED), starting, up(TWO)), states)
        assertEquals(listOf(ONE to TWO), changes)
        c.stop()
    }

    @Test fun addressChangeIsSeenAcrossAppRestarts() = runTest {
        urls.save(ChannelKind.CLOUDFLARE_QUICK, ONE)          // 지난 실행
        val c = controller()
        startUp(c, ONE)
        assertTrue(changes.isEmpty())
        startUp(c, TWO)
        assertEquals(listOf(ONE to TWO), changes)
        c.stop()
    }

    @Test fun firstFailureIsNotRetried() = runTest {
        val c = controller()
        val started = async { c.start(quick) }
        runCurrent()
        driver.fail(TunnelErrors.NETWORK)
        assertEquals(failed(TunnelErrors.NETWORK), started.await())
        advanceTimeBy(600_000)
        assertEquals(1, driver.runs)
    }

    @Test fun backsOffAndGivesUp() = runTest {
        val c = controller()
        startUp(c)
        val waits = mutableListOf<Long>()
        repeat(8) {
            val before = driver.runs
            driver.fail(TunnelErrors.NETWORK)
            runCurrent()
            val from = testScheduler.currentTime
            while (driver.runs == before) { advanceTimeBy(1_000); runCurrent() }
            waits += testScheduler.currentTime - from
        }
        assertEquals(listOf(2L, 4, 8, 16, 32, 60, 60, 60), waits.map { it / 1_000 })
        driver.fail(TunnelErrors.NETWORK)
        advanceTimeBy(600_000)
        assertEquals(failed(TunnelErrors.NETWORK), c.state())
        assertEquals(9, driver.runs)
    }

    @Test fun aStableRunResetsTheBackoff() = runTest {
        val c = controller()
        startUp(c)
        driver.fail(); runCurrent(); advanceTimeBy(2_001)
        driver.fail(); runCurrent(); advanceTimeBy(4_001)
        assertEquals(3, driver.runs)
        driver.up(TWO); runCurrent()
        advanceTimeBy(60_000)
        driver.fail(); runCurrent(); advanceTimeBy(2_001)
        assertEquals(4, driver.runs)
        c.stop()
    }

    @Test fun stopWhileStartingClosesAndStartReturnsOff() = runTest {
        val c = controller()
        val started = async { c.start(quick) }
        runCurrent()
        c.stop()
        assertEquals(ChannelState.Off, started.await())
        assertEquals(ChannelState.Off, c.state())
        assertEquals(1, driver.closed)
    }

    @Test fun stopDuringBackoffStaysOff() = runTest {
        val c = controller()
        startUp(c)
        driver.fail(); runCurrent()
        c.stop()
        advanceTimeBy(600_000)
        assertEquals(1, driver.runs)
        assertEquals(ChannelState.Off, c.state())
    }

    @Test fun startingAgainClosesThePreviousTunnel() = runTest {
        val c = controller()
        startUp(c)
        c.start(ChannelConfig(ChannelKind.WIFI, 8765))
        assertEquals(1, driver.closed)
        advanceTimeBy(600_000)
        assertEquals(ChannelKind.WIFI, assertIs<ChannelState.Up>(c.state()).kind)
        assertEquals(1, driver.runs)
    }

    @Test fun cancellingTheCallerClosesTheTunnel() = runTest {
        val c = controller()
        val caller: Job = launch { c.start(quick); awaitCancellation() }
        runCurrent()
        caller.cancelAndJoin()
        assertEquals(ChannelState.Off, c.state())
        assertEquals(1, driver.closed)
    }

    /** 검수 M-1: 정리(프로세스 죽이기) 도중 부른 쪽이 취소돼도 상태는 낡은 `Up`으로 남지 않는다. */
    @Test fun stopCancelledWhileCleaningUpStillEndsOff() = runTest {
        for (viaStart in listOf(false, true)) {
            val closing = CompletableDeferred<Unit>()
            val slow = object : TunnelDriver {
                override val kind = ChannelKind.CLOUDFLARE_QUICK
                override fun available() = true
                override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String {
                    onReady(ONE)
                    try { awaitCancellation() } finally { withContext(NonCancellable) { closing.await() } }
                }
            }
            val c = controller(slow)
            c.start(quick)
            val caller = launch { if (viaStart) c.start(ChannelConfig(ChannelKind.WIFI, 8765)) else c.stop() }
            runCurrent()
            caller.cancel()
            runCurrent()
            assertEquals(false, caller.isCompleted, "정리가 끝나기 전에는 돌아오지 않는다")
            closing.complete(Unit)
            runCurrent()
            assertTrue(caller.isCompleted)
            if (viaStart) assertEquals(ChannelKind.WIFI, assertIs<ChannelState.Up>(c.state()).kind)
            else assertEquals(ChannelState.Off, c.state())
        }
    }

    /** 검수 M-3: 저장소가 던져도 앱이 죽거나 Starting에 머물지 않는다. */
    @Test fun aThrowingSecretStoreFailsCleanly() = runTest {
        val ngrok = FakeDriver(ChannelKind.NGROK, requiresSecret = true)
        var reads = 0
        val flaky = object : SecretStore {
            override fun put(name: String, value: ByteArray) = Unit
            override fun delete(name: String) = Unit
            override fun get(name: String): ByteArray? = if (++reads == 1) "tok".encodeToByteArray() else error("keystore")
        }
        val c = ErrandyTunnelController(
            drivers = listOf(ngrok), interfaces = { interfaces }, ports = { _, _ -> true }, secrets = flaky,
            scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        )
        val cfg = ChannelConfig(ChannelKind.NGROK, 8765, secretRef = "t")
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.INTERNAL), c.start(cfg))   // 감독에서 읽을 때
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.INTERNAL), c.start(cfg))   // 계획에서 읽을 때
        assertEquals(0, ngrok.runs)
    }

    /** 검수 M-5: 포기한 내장 터널은 네트워크가 바뀌면 다시 연다. */
    @Test fun aNetworkChangeReopensAnAbandonedTunnel() = runTest {
        val c = controller()
        startUp(c)
        repeat(9) {
            driver.fail(TunnelErrors.NETWORK)
            advanceTimeBy(61_000)
            runCurrent()
        }
        assertEquals(failed(TunnelErrors.NETWORK), c.state())
        assertEquals(9, driver.runs)
        c.onNetworkChanged()
        runCurrent()
        assertEquals(10, driver.runs)
        assertEquals(starting, c.state())
        c.onNetworkChanged()                      // 여는 중에는 아무 일 없음
        runCurrent()
        assertEquals(10, driver.runs)
        driver.fail(TunnelErrors.NETWORK)         // 다시 처음부터 센다
        advanceTimeBy(2_001)
        assertEquals(11, driver.runs)
        driver.up(TWO)
        runCurrent()
        assertEquals(up(TWO), c.state())
        c.stop()
        c.onNetworkChanged()
        runCurrent()
        assertEquals(ChannelState.Off, c.state())
    }

    @Test fun aNetworkChangeDoesNotReopenWhatNeverWorkedOrWasStopped() = runTest {
        val c = controller()
        val started = async { c.start(quick) }
        runCurrent()
        driver.fail(TunnelErrors.NETWORK)
        started.await()
        c.onNetworkChanged()
        runCurrent()
        assertEquals(1, driver.runs)
        startUp(c)
        driver.fail(TunnelErrors.QUOTA_EXCEEDED)
        runCurrent()
        c.onNetworkChanged()
        runCurrent()
        assertEquals(2, driver.runs)
    }

    @Test fun aRateLimitedTunnelIsNotRestartedOnShortDelays() = runTest {
        val c = controller()
        startUp(c)
        driver.fail(TunnelErrors.RATE_LIMITED)           // 한 번 떴던 터널이 요청 제한으로 닫힘 = 짧은 간격으로 다시 두드리지 않는다
        advanceTimeBy(600_000)
        assertEquals(ChannelState.Failed(driver.kind, TunnelErrors.RATE_LIMITED), c.state())
        assertEquals(1, driver.runs)
    }

    @Test fun aThrowingListenerDoesNotKillTheSupervisor() = runTest {
        val c = controller()
        c.addListener { error("boom") }
        startUp(c)
        assertEquals(up(ONE), c.state())
        c.stop()
    }

    /** 진짜 cloudflared 드라이버 + 가짜 프로세스로 끝에서 끝까지(V-AC-071). */
    @Test fun quickTunnelEndToEndWithFakeProcess() = runTest {
        val launcher = FakeLauncher().apply { script = { p, n -> p.emit(*quickTunnelOutput(if (n == 0) "one-two" else "three-four")) } }
        val binary = File.createTempFile("libcloudflared", ".so").apply { deleteOnExit() }
        val c = controller(
            CloudflaredQuickDriver(binary, binary.parentFile!!, launcher, { DnsAnswer.RESOLVED }, { true }, certDirs = emptyList()),
        )
        assertEquals(up(ONE), c.start(quick))
        launcher.last.die()
        runCurrent()
        assertEquals(failed(TunnelErrors.PROCESS_DIED), c.state())
        advanceTimeBy(30_000)
        assertEquals(up(TWO), c.state())
        assertEquals(listOf(ONE to TWO), changes)
        c.stop()
        assertTrue(launcher.processes.all { it.killed })
    }
}
