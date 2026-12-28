@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.TunnelErrors
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudflaredOutputTest {
    @Test fun readsOnlyTheQuickTunnelAddress() {
        val found = quickTunnelOutput().mapNotNull { CloudflaredOutput.quickUrl(it) }
        assertEquals(listOf("https://alpha-beta-gamma-delta.trycloudflare.com"), found)
    }

    @Test fun ignoresTheProvisioningAddressAndLookalikes() {
        assertNull(CloudflaredOutput.quickUrl("ERR failed to request quick Tunnel: Post \"https://api.trycloudflare.com/tunnel\": EOF"))
        assertNull(CloudflaredOutput.quickUrl("https://a-b.trycloudflare.com.evil.example"))
        assertNull(CloudflaredOutput.quickUrl("http://a-b.trycloudflare.com"))
    }

    @Test fun classifiesProvisioningFailuresOnly() {
        assertEquals(
            TunnelErrors.NETWORK,
            CloudflaredOutput.failureHint(
                "failed to request quick Tunnel: Post \"https://api.trycloudflare.com/tunnel\": dial tcp: lookup api.trycloudflare.com: no such host",
            ),
        )
        // 빠른 터널 발급의 429·1015는 달 한도(QUOTA_EXCEEDED)가 아니라 요청 횟수 제한이다
        assertEquals(TunnelErrors.RATE_LIMITED, CloudflaredOutput.failureHint("quick tunnel provisioning failed with status 429"))
        assertEquals(TunnelErrors.RATE_LIMITED, CloudflaredOutput.failureHint("error code: 1015"))
        assertEquals(TunnelErrors.START_FAILED, CloudflaredOutput.failureHint("quick tunnel provisioning failed with status 500"))
        // 돌아가는 중에도 나오는 DNS 경고(M0 S4)는 이유로 삼지 않는다.
        assertNull(CloudflaredOutput.failureHint("WRN lookup protocol-v2.argotunnel.com on [::1]:53: connection refused"))
    }

    @Test fun inheritedTunnelSettingsAreRemoved() {
        val env = mutableMapOf("TUNNEL_TOKEN" to "x", "TUNNEL_URL" to "y", "PATH" to "/bin")
        prepareEnvironment(env, mapOf("HOME" to "/h"))
        assertEquals(mapOf("PATH" to "/bin", "HOME" to "/h"), env)
    }

    @Test fun parsesDohAnswers() {
        val q = "\"Question\":[{\"name\":\"a-b.trycloudflare.com\",\"type\":1}]"
        assertEquals(DnsAnswer.RESOLVED, DohDnsCheck.parse("{\"Status\":0,$q,\"Answer\":[{\"name\":\"x\",\"type\":1,\"data\":\"104.16.0.1\"}]}"))
        assertEquals(DnsAnswer.NOT_YET, DohDnsCheck.parse("{\"Status\":3,$q,\"Authority\":[{\"type\":6}]}"))
        assertEquals(DnsAnswer.NOT_YET, DohDnsCheck.parse("{\"Status\":0,$q}"))
        assertEquals(DnsAnswer.UNKNOWN, DohDnsCheck.parse("<html>"))
        for (code in listOf(2, 5)) assertEquals(DnsAnswer.UNKNOWN, DohDnsCheck.parse("{\"Status\":$code,$q}"))
    }
}

/** V-AC-071(드라이버 몫)·설계서 1.2 ⑤. */
class CloudflaredQuickDriverTest {
    private val binary = File.createTempFile("libcloudflared", ".so").apply { deleteOnExit() }
    private val launcher = FakeLauncher()
    private var dnsAnswers = ArrayDeque<DnsAnswer>()
    private var dnsDefault = DnsAnswer.RESOLVED
    private var reachableAfter = 0
    private var dnsCalls = 0
    private var reachCalls = 0

    private fun driver(file: File = binary) = CloudflaredQuickDriver(
        binary = file,
        homeDir = File(binary.parentFile, "no-such-home"),
        launcher = launcher,
        dns = { dnsCalls++; dnsAnswers.removeFirstOrNull() ?: dnsDefault },
        reach = { reachCalls++ > reachableAfter - 1 },
        certDirs = listOf(binary.parent, "/no/such/dir"),
    )

    private class Run(val ready: MutableList<String> = mutableListOf(), var result: String? = null)

    private fun TestScope.open(d: CloudflaredQuickDriver): Pair<Run, kotlinx.coroutines.Job> {
        val run = Run()
        val job = launch { run.result = d.run(8765, null) { run.ready += it } }
        runCurrent()
        return run to job
    }

    @Test fun launchesLoopbackQuickTunnel() = runTest {
        val (_, job) = open(driver())
        val spec = launcher.last.spec
        assertEquals(
            listOf(binary.path, "tunnel", "--no-autoupdate", "--metrics", "127.0.0.1:0", "--url", "http://127.0.0.1:8765"),
            spec.command,
        )
        assertEquals(binary.parent, spec.environment["SSL_CERT_DIR"])
        assertTrue(spec.environment.getValue("HOME").endsWith("no-such-home"))
        job.cancelAndJoin()
    }

    @Test fun readyOnlyAfterNameResolvesAndAddressAnswers() = runTest {
        dnsAnswers = ArrayDeque(listOf(DnsAnswer.NOT_YET, DnsAnswer.NOT_YET))
        reachableAfter = 1
        val (run, job) = open(driver())
        launcher.last.emit(*quickTunnelOutput())
        advanceTimeBy(9_999)
        assertEquals(0, dnsCalls)                   // 첫 확인 전에는 아무것도 묻지 않는다
        advanceTimeBy(5_002)
        assertEquals(0, reachCalls)                 // 이름이 없으면 폰 해석기로 부르지 않는다
        advanceTimeBy(20_000)
        assertEquals(listOf("https://alpha-beta-gamma-delta.trycloudflare.com"), run.ready)
        assertEquals(3, dnsCalls)
        assertEquals(2, reachCalls)
        assertFalse(launcher.last.killed)

        launcher.last.die()
        runCurrent()
        assertEquals(TunnelErrors.PROCESS_DIED, run.result)
        assertTrue(launcher.last.killed)
        job.cancelAndJoin()
    }

    /** 2026-12-18 실측: 이름이 15분 넘게 안 잡혀도 터널을 버리지 않는다. */
    @Test fun aSlowNameStillComesUp() = runTest {
        dnsDefault = DnsAnswer.NOT_YET
        val (run, job) = open(driver())
        launcher.last.emit(*quickTunnelOutput())
        advanceTimeBy(1_000_000)
        assertNull(run.result)
        assertFalse(launcher.last.killed)
        dnsDefault = DnsAnswer.RESOLVED
        advanceTimeBy(6_000)
        assertEquals(1, run.ready.size)
        job.cancelAndJoin()
    }

    @Test fun skipsDnsCheckWhenDohIsUnreachable() = runTest {
        dnsDefault = DnsAnswer.UNKNOWN
        val (run, job) = open(driver())
        launcher.last.emit(*quickTunnelOutput())
        advanceTimeBy(21_000)
        assertEquals(1, run.ready.size)
        assertEquals(3, dnsCalls)
        job.cancelAndJoin()
    }

    @Test fun givesUpWhenTheNameNeverShows() = runTest {
        dnsDefault = DnsAnswer.NOT_YET
        val (run, _) = open(driver())
        launcher.last.emit(*quickTunnelOutput())
        advanceTimeBy(1_801_000)
        assertEquals(TunnelErrors.TIMEOUT, run.result)
        assertTrue(run.ready.isEmpty())
        assertTrue(launcher.last.killed)
    }

    @Test fun timesOutWithoutAnAddress() = runTest {
        val (run, _) = open(driver())
        launcher.last.emit("INF Requesting new quick Tunnel on trycloudflare.com...")
        advanceTimeBy(30_001)
        assertEquals(TunnelErrors.TIMEOUT, run.result)
        assertTrue(launcher.last.killed)
    }

    @Test fun diesBeforeAnAddress() = runTest {
        launcher.script = { p, _ -> p.emit("failed to request quick Tunnel: Post …: dial tcp: i/o timeout"); p.die() }
        val (run, _) = open(driver())
        assertEquals(TunnelErrors.NETWORK, run.result)

        launcher.script = { p, _ -> p.die() }
        val (silent, _) = open(driver())
        assertEquals(TunnelErrors.START_FAILED, silent.result)
    }

    @Test fun diesWhileTheNameIsSpreading() = runTest {
        dnsDefault = DnsAnswer.NOT_YET
        val (run, _) = open(driver())
        launcher.last.emit(*quickTunnelOutput())
        advanceTimeBy(30_000)
        launcher.last.die()
        runCurrent()
        assertEquals(TunnelErrors.PROCESS_DIED, run.result)
        assertTrue(run.ready.isEmpty())
    }

    @Test fun cancelKillsTheProcess() = runTest {
        for (beforeUrl in listOf(true, false)) {
            dnsDefault = DnsAnswer.NOT_YET
            val (run, job) = open(driver())
            if (!beforeUrl) { launcher.last.emit(*quickTunnelOutput()); advanceTimeBy(30_000) }
            job.cancelAndJoin()
            assertTrue(launcher.last.killed)
            assertNull(run.result)
        }
    }

    @Test fun missingBinaryAndLaunchFailure() = runTest {
        assertEquals(TunnelErrors.BINARY_MISSING, driver(File("/no/such/libcloudflared.so")).run(1, null) {})
        assertFalse(driver(File("/no/such/libcloudflared.so")).available())
        launcher.failWith = IOException("Permission denied")
        assertEquals(TunnelErrors.START_FAILED, driver().run(1, null) {})
    }

    /** 진짜 실행기: 줄을 읽고 끝나면 닫힌다(시험 JVM의 java를 부른다). */
    @Test fun systemLauncherStreamsLinesAndCloses() = runTest {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val lines = async {
            withContext(Dispatchers.IO) {
                val p = SystemProcessLauncher.launch(LaunchSpec(listOf(java, "-version")))
                try {
                    val got = mutableListOf<String>()
                    withTimeout(60_000) { for (line in p.output) got += line }
                    got
                } finally {
                    p.kill()
                }
            }
        }
        assertTrue(lines.await().any { "version" in it })
    }
}
