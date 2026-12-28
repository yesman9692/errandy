package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.TunnelErrors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.URI

/** cloudflared 출력 읽기. */
object CloudflaredOutput {
    // 빠른 터널 이름은 낱말을 '-'로 이은 것 — `api.trycloudflare.com`(실패 문구에 나오는 발급 주소)은 걸리지 않는다.
    private val quick = Regex("https://[a-z0-9]+(?:-[a-z0-9]+)+\\.trycloudflare\\.com(?![A-Za-z0-9.-])")
    private val network = listOf(
        "no such host", "lookup ", "dial tcp", "dial udp", "network is unreachable", "i/o timeout",
        "connection refused", "connection reset", "context deadline exceeded", "tls handshake timeout",
    )

    fun quickUrl(line: String): String? = quick.find(line)?.value

    /** 주소를 못 받고 끝났을 때의 이유. 발급 실패 줄만 본다(돌아가는 중의 DNS 경고는 흔하다). */
    fun failureHint(line: String): String? {
        val l = line.lowercase()
        if ("failed to request quick tunnel" !in l && "quick tunnel provisioning failed" !in l && "error code: 1015" !in l) return null
        return when {
            "status 429" in l || "429 too many requests" in l || "error code: 1015" in l -> TunnelErrors.RATE_LIMITED // 달 한도가 아니라 요청 횟수 제한이다
            network.any { it in l } -> TunnelErrors.NETWORK
            else -> TunnelErrors.START_FAILED
        }
    }
}

data class QuickTunnelTiming(
    /** 주소를 받기까지(M0: 3.7초). */
    val urlTimeoutMs: Long = 30_000,
    /** 주소를 받은 뒤 첫 DNS 확인까지. */
    val firstCheckDelayMs: Long = 10_000,
    val pollMs: Long = 5_000,
    /**
     * 새 이름이 DNS에 잡힐 때까지의 상한. 넘으면 [TunnelErrors.TIMEOUT].
     * M0에서는 약 2분이었지만 2026-12-18 실측은 7분 이상, 한 번은 15분 32초였다. 터널을 끊고 다시 열면 새 이름이라
     * 처음부터 다시 기다리게 되므로 넉넉히 둔다(사람은 언제든 끌 수 있다).
     */
    val readyTimeoutMs: Long = 1_800_000,
    /** DoH가 이만큼 내리 "모름"이면 건너뛰고 주소를 직접 불러 본다. */
    val dnsUnknownLimit: Int = 3,
)

/**
 * Cloudflare 빠른 터널(S4). [binary]는 APK의 `lib/<abi>/libcloudflared.so` — 우리 빌드 스크립트
 * (`tunnel/native/build_cloudflared.py`)가 원본 태그에서 `GOOS=android`로 만든다.
 */
class CloudflaredQuickDriver(
    private val binary: File,
    private val homeDir: File,
    private val launcher: ProcessLauncher = SystemProcessLauncher,
    private val dns: DnsCheck = DohDnsCheck(),
    private val reach: ReachCheck = HttpReachCheck(),
    private val timing: QuickTunnelTiming = QuickTunnelTiming(),
    private val certDirs: List<String> = ANDROID_CERT_DIRS,
) : TunnelDriver {
    override val kind: ChannelKind = ChannelKind.CLOUDFLARE_QUICK

    override fun available(): Boolean = binary.isFile

    fun launchSpec(localPort: Int): LaunchSpec {
        val env = mutableMapOf(
            // 사용자 설정 파일(config.yml)을 줍지 않게 빈 전용 폴더를 집으로 준다.
            "HOME" to homeDir.path,
            "TMPDIR" to homeDir.path,
        )
        val certs = certDirs.filter { File(it).isDirectory }
        if (certs.isNotEmpty()) env["SSL_CERT_DIR"] = certs.joinToString(":")
        return LaunchSpec(
            command = listOf(
                binary.path, "tunnel", "--no-autoupdate",
                "--metrics", "127.0.0.1:0",                 // 기본 포트 대신 임의 포트
                "--url", "http://${BindAddresses.LOOPBACK}:$localPort",
            ),
            environment = env,
            directory = homeDir.takeIf { it.isDirectory },
        )
    }

    override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String {
        if (!available()) return TunnelErrors.BINARY_MISSING
        val process = try {
            launcher.launch(launchSpec(localPort))
        } catch (_: IOException) {
            return TunnelErrors.START_FAILED
        } catch (_: SecurityException) {
            return TunnelErrors.START_FAILED
        }
        try {
            return coroutineScope {
                val url = CompletableDeferred<String?>()
                var hint: String? = null
                val reader = launch {
                    for (line in process.output) {
                        if (url.isCompleted) continue        // 주소를 받은 뒤에도 끝까지 비운다
                        CloudflaredOutput.failureHint(line)?.let { hint = it }
                        CloudflaredOutput.quickUrl(line)?.let { url.complete(it) }
                    }
                    url.complete(null)
                }
                try {
                    val found = withTimeoutOrNull(timing.urlTimeoutMs) { url.await() }
                        ?: return@coroutineScope hint ?: if (url.isCompleted) TunnelErrors.START_FAILED else TunnelErrors.TIMEOUT

                    val probe = async { awaitReachable(found) }
                    val ready: Boolean? = select {
                        reader.onJoin { null }
                        probe.onAwait { it }
                    }
                    if (ready != true) {
                        probe.cancel()
                        return@coroutineScope if (ready == null) TunnelErrors.PROCESS_DIED else TunnelErrors.TIMEOUT
                    }
                    onReady(found)
                    reader.join()
                    TunnelErrors.PROCESS_DIED
                } finally {
                    reader.cancel()
                }
            }
        } finally {
            process.kill()
        }
    }

    private suspend fun awaitReachable(url: String): Boolean = withTimeoutOrNull(timing.readyTimeoutMs) {
        val host = URI(url).host
        var unknown = 0
        var named = false
        delay(timing.firstCheckDelayMs)
        while (true) {
            if (!named) {
                when (dns.lookup(host)) {
                    DnsAnswer.RESOLVED -> named = true
                    DnsAnswer.NOT_YET -> unknown = 0
                    DnsAnswer.UNKNOWN -> named = ++unknown >= timing.dnsUnknownLimit
                }
            }
            if (named && reach.reachable(url)) break
            delay(timing.pollMs)
        }
        true
    } ?: false

    companion object {
        val ANDROID_CERT_DIRS = listOf("/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts")
    }
}
