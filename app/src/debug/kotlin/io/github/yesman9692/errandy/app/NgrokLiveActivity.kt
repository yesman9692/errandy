package io.github.yesman9692.errandy.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.SecretNames
import io.github.yesman9692.errandy.tunnel.ErrandyTunnelController
import io.github.yesman9692.errandy.tunnel.ErrandyTunnels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicLong

/**
 * 개발판 전용 harness(기획서 6.2): **진짜 ngrok 통로**(앱의 ErrandyTunnels·NgrokDriver·라이브러리 그대로)를 열고 작은 시험 서버(127.0.0.1:8765)에 잇는다.
 * 서버는 `Authorization` 머리말이 없으면 401, 있으면 200으로 답하고 요청 수만 센다 — 요청 내용은 읽지도 남기지도 않는다.
 *
 * 쓰는 법(adb는 항상 `-s emulator-5554`): `am start -n <앱>/.NgrokLiveActivity --es cmd start|stop|status|clear`.
 * 토큰은 시험 스크립트가 **표준 입력으로** 앱 전용 폴더의 `files/live_in`에 쓴다(명령줄·환경 변수·로그에 없음). start가 그 파일을 읽어 키스토어에 넣고 **바로 지운다**.
 * 결과는 logcat 태그 ErrandyNgrokLive(상태·사용량·요청 수만, 주소·토큰 없음)와 앱 전용 파일 `files/live_state`·`files/live_url`(PC가 `run-as`로 읽음)에 남는다.
 * clear = 터널 끄기 + 토큰 지우기 + 파일 지우기.
 */
class NgrokLiveActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        ticker.run()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun secrets() = KeystoreSecretStore(File(filesDir, "live-secrets"), alias = "errandy.live.test")

    private fun handle(i: Intent?) {
        when (i?.getStringExtra("cmd")) {
            "start" -> start()
            "stop" -> scope.launch { controller?.stop() }
            "clear" -> clear()
            "status" -> report()
            "probe" -> probe()
        }
    }

    private fun start() {
        val store = secrets()
        val input = File(filesDir, "live_in")
        if (input.isFile) {
            val bytes = input.readBytes().let { raw -> raw.copyOfRange(0, raw.indexOfFirst { it == '\n'.code.toByte() || it == '\r'.code.toByte() }.let { if (it < 0) raw.size else it }).also { raw.fill(0) } }
            if (bytes.isNotEmpty()) store.put(SecretNames.NGROK_AUTHTOKEN, bytes)
            bytes.fill(0)
            input.delete()
        }
        val c = controller ?: ErrandyTunnels.create(applicationContext, store).also { c ->
            controller = c
            c.addListener { s -> onState(s) }
        }
        scope.launch { c.start(ChannelConfig(ChannelKind.NGROK, PORT, secretRef = SecretNames.NGROK_AUTHTOKEN)) }
    }

    /** 컨트롤러 없이 라이브러리를 직접 한 번 열어 끝난 이유(번호)와 실패 종류 이름만 logcat에 남긴다(진단용). */
    private fun probe() {
        Thread {
            val token = secrets().get(SecretNames.NGROK_AUTHTOKEN)
            if (token == null) { Log.i(TAG, "probe token_missing"); return@Thread }
            val engine = io.github.yesman9692.errandy.tunnel.GomobileNgrokEngine()
            val t0 = System.nanoTime()
            val raw = engine.run(PORT + 1, token, object : io.github.yesman9692.errandy.tunnel.NgrokEvents {
                override fun onReady(url: String) { Log.i(TAG, "probe ready"); engine.close() }
                override fun onState(state: String) {}
                override fun onTraffic(requests: Long, bytesIn: Long, bytesOut: Long) {}
            })
            token.fill(0)
            Log.i(TAG, "probe result=$raw failure=${engine.lastFailure} ms=${(System.nanoTime() - t0) / 1_000_000}")
        }.start()
    }

    private fun onState(s: ChannelState) {
        val line = when (s) {
            ChannelState.Off -> "Off"
            is ChannelState.Starting -> "Starting"
            is ChannelState.Up -> "Up"
            is ChannelState.Failed -> "Failed reason=${s.reason} detail=${s.detail}"
        }
        Log.i(TAG, "state=$line")
        File(filesDir, "live_state").writeText(line + "\n")
        // 컨트롤러가 고른 포트(8765가 쓰이고 있으면 다음 빈 포트)에 시험 서버를 연다 — 터널이 가리키는 곳과 같아야 한다
        (s as? ChannelState.Up)?.let { startServer(it.port) }
        (s as? ChannelState.Up)?.publicBaseUrl?.let { File(filesDir, "live_url").writeText(it) } // 앱 전용 파일 — logcat에는 안 남긴다
    }

    private fun report() {
        val u = controller?.usage()
        Log.i(TAG, "status state=${controller?.state()?.javaClass?.simpleName} requests_served=${served.get()} usage_requests=${u?.requests} usage_bytes_out=${u?.bytesOut}")
    }

    private fun clear() {
        scope.launch {
            controller?.stop()
            secrets().delete(SecretNames.NGROK_AUTHTOKEN)
            File(filesDir, "live_in").delete(); File(filesDir, "live_url").delete(); File(filesDir, "live_state").delete()
            Log.i(TAG, "cleared (token deleted)")
        }
    }

    private val ticker = object : Runnable {
        override fun run() { if (controller != null) report(); main.postDelayed(this, 10_000) }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun startServer(port: Int) {
        if (server?.localPort == port && server?.isClosed == false) return
        server?.close() // 다시 열 때 컨트롤러가 다른 포트를 고를 수 있다 — 터널이 가리키는 포트로 서버를 옮긴다
        val s = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
        server = s
        Thread {
            while (!s.isClosed) {
                try {
                    val c = s.accept()
                    Thread {
                        try {
                            c.use {
                                val r = it.getInputStream().bufferedReader()
                                r.readLine() ?: return@use
                                var authorized = false
                                while (true) { val h = r.readLine() ?: break; if (h.isEmpty()) break; if (h.startsWith("Authorization:", ignoreCase = true)) authorized = true }
                                served.incrementAndGet()
                                val body = if (authorized) "ok" else "unauthorized"
                                val status = if (authorized) "200 OK" else "401 Unauthorized"
                                it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                            }
                        } catch (_: java.io.IOException) { }
                    }.start()
                } catch (_: java.io.IOException) { }
            }
        }.apply { isDaemon = true; start() }
    }

    companion object {
        private const val TAG = "ErrandyNgrokLive"
        private const val PORT = 8765
        private var controller: ErrandyTunnelController? = null
        private var server: ServerSocket? = null
        private val served = AtomicLong(0)
    }
}
