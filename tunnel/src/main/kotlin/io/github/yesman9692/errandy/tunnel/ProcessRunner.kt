package io.github.yesman9692.errandy.tunnel

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class LaunchSpec(
    val command: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val directory: File? = null,
)

interface RunningProcess {
    /** 표준 출력·오류를 합친 줄. 프로세스가 끝나면 닫힌다. */
    val output: ReceiveChannel<String>

    /** 끝낸다(이미 끝났으면 아무 일 없음). 끝날 때까지 잠깐 기다린다. */
    fun kill()
}

fun interface ProcessLauncher {
    @Throws(IOException::class)
    fun launch(spec: LaunchSpec): RunningProcess
}

/** 물려받은 `TUNNEL_*`(cloudflared가 설정으로 읽는다)를 지우고 [extra]를 넣는다(검수 L-2). */
internal fun prepareEnvironment(environment: MutableMap<String, String>, extra: Map<String, String>) {
    environment.keys.removeAll { it.startsWith("TUNNEL_") }
    environment.putAll(extra)
}

object SystemProcessLauncher : ProcessLauncher {
    override fun launch(spec: LaunchSpec): RunningProcess {
        val builder = ProcessBuilder(spec.command).redirectErrorStream(true)
        spec.directory?.let { builder.directory(it) }
        prepareEnvironment(builder.environment(), spec.environment)
        val process = builder.start()
        runCatching { process.outputStream.close() }
        val lines = Channel<String>(capacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        // 파이프를 계속 비워야 프로그램이 멈추지 않는다.
        thread(isDaemon = true, name = "errandy-tunnel-output") {
            try {
                process.inputStream.bufferedReader().forEachLine { lines.trySend(it) }
            } catch (_: IOException) {
                // kill()이 흐름을 닫으면 여기로 온다.
            } finally {
                lines.close()
            }
        }
        return object : RunningProcess {
            override val output: ReceiveChannel<String> = lines
            override fun kill() {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
    }
}
