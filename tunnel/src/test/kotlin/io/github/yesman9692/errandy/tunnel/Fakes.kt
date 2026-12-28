package io.github.yesman9692.errandy.tunnel

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.IOException

/** 가짜 프로세스: 시험이 줄을 흘리고 죽인다. */
class FakeProcess(val spec: LaunchSpec) : RunningProcess {
    private val lines = Channel<String>(Channel.UNLIMITED)
    override val output: ReceiveChannel<String> = lines
    var killed = false
        private set

    fun emit(vararg text: String) = text.forEach { lines.trySend(it) }

    /** 프로세스가 저절로 끝남. */
    fun die() { lines.close() }

    override fun kill() {
        killed = true
        lines.close()
    }
}

class FakeLauncher : ProcessLauncher {
    val processes = mutableListOf<FakeProcess>()
    var failWith: IOException? = null

    /** 띄우자마자 흘릴 것(몇 번째 실행인지 0부터). */
    var script: (FakeProcess, Int) -> Unit = { _, _ -> }

    override fun launch(spec: LaunchSpec): RunningProcess {
        failWith?.let { throw it }
        val p = FakeProcess(spec)
        processes += p
        script(p, processes.size - 1)
        return p
    }

    val last get() = processes.last()
}

/** cloudflared 2026.12.1 `quick_tunnel.go`의 실제 문구를 본뜬 출력. */
fun quickTunnelOutput(name: String = "alpha-beta-gamma-delta") = arrayOf(
    "2026-12-18T01:00:00Z INF Thank you for trying Cloudflare Tunnel. Doing so, without a Cloudflare account, is a quick way " +
        "to experiment and try it out. (https://www.cloudflare.com/website-terms/) … use a pre-created named tunnel by " +
        "following: https://developers.cloudflare.com/cloudflare-one/connections/connect-apps",
    "2026-12-18T01:00:00Z INF Requesting new quick Tunnel on trycloudflare.com...",
    "2026-12-18T01:00:03Z INF +--------------------------------------------------------------------------------------------+",
    "2026-12-18T01:00:03Z INF |  Your quick Tunnel has been created! Visit it at (it may take some time to be reachable):  |",
    "2026-12-18T01:00:03Z INF |  https://$name.trycloudflare.com                                                 |",
    "2026-12-18T01:00:03Z INF +--------------------------------------------------------------------------------------------+",
)
