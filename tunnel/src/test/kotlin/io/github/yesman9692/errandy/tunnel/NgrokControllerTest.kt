package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.SecretNames
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** ngrok 드라이버와 컨트롤러가 만나는 규칙(NG-FR-30~33·검수 H-1·L-1). 드라이버는 가짜다. */
private class ScriptedNgrok(private val script: (Int) -> String?) : TunnelDriver {
    override val kind = ChannelKind.NGROK
    override val requiresSecret = true
    val runs = AtomicInteger(0)
    @Volatile var lingering = false
    private val hold = CompletableDeferred<Unit>()
    override fun available() = true
    override fun mayStillBeOpen() = lingering
    override suspend fun run(localPort: Int, secret: ByteArray?, onReady: (String) -> Unit): String {
        val n = runs.incrementAndGet()
        val reason = script(n)
        if (reason == "up_then_network") { onReady("https://fixed.ngrok-free.app"); return TunnelErrors.NETWORK }
        if (reason == "up_then_died") { onReady("https://fixed.ngrok-free.app"); return TunnelErrors.PROCESS_DIED }
        if (reason != null) return reason
        onReady("https://fixed.ngrok-free.app")
        hold.await()
        return TunnelErrors.PROCESS_DIED
    }
}

class NgrokControllerTest {
    private val cfg = ChannelConfig(ChannelKind.NGROK, 38_080, secretRef = SecretNames.NGROK_AUTHTOKEN)
    private fun controller(d: TunnelDriver): ErrandyTunnelController {
        val secrets = InMemorySecretStore().apply { put(SecretNames.NGROK_AUTHTOKEN, "TESTTOKEN_not_a_real_secret_0001".toByteArray()) }
        return ErrandyTunnelController(
            drivers = listOf(d), secrets = secrets, restart = RestartPolicy(firstDelayMs = 1, maxDelayMs = 2, maxRestarts = 2),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }

    @Test fun `address in use and agent limit keep retrying past the restart limit until freed (L-1)`() = runBlocking {
        for (code in listOf(TunnelErrors.ADDRESS_IN_USE, TunnelErrors.AGENT_LIMIT)) {
            val d = ScriptedNgrok { n -> if (n <= 8) code else null }  // maxRestarts(2)보다 훨씬 많이 실패한 뒤 풀린다
            val c = controller(d)
            val first = c.start(cfg)
            assertEquals(ChannelState.Failed(ChannelKind.NGROK, code), first, code)   // 첫 결과는 안내 글
            withTimeout(10_000) { while (c.state() !is ChannelState.Up) delay(5) }     // 남이 풀어 주면 저절로 이어진다
            assertTrue(d.runs.get() >= 9, "$code ${d.runs.get()}")
            c.stop()
        }
    }

    @Test fun `a different failure after a long run of address in use does not give up at once (L-6)`() = runBlocking {
        // 334가 maxRestarts(2)보다 훨씬 많이 이어진 뒤 켜졌다가 망 오류로 끊겨도 포기하지 않고 다시 연다(이유가 바뀌면 횟수를 다시 센다)
        val d = ScriptedNgrok { n -> when { n <= 6 -> TunnelErrors.ADDRESS_IN_USE; n == 7 -> "up_then_network"; else -> null } }
        val c = controller(d)
        c.start(cfg)
        try { withTimeout(10_000) { while (d.runs.get() < 8 || c.state() !is ChannelState.Up) delay(5) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError("runs=${d.runs.get()} state=${c.state()}") }
        assertTrue(d.runs.get() >= 8)
        c.stop()
    }

    @Test fun `alternating network and process_died do not reset the count so the restart limit still applies (L-8)`() = runBlocking {
        // 켜졌다 끊기기를 반복하되 이유만 번갈아 바뀌어도 상한(maxRestarts=2)에서 포기한다 — 2초 간격으로 끝없이 다시 열지 않는다
        val d = ScriptedNgrok { n -> if (n % 2 == 1) "up_then_network" else "up_then_died" }
        val c = controller(d)
        c.start(cfg)
        withTimeout(10_000) { while (c.state() is ChannelState.Up || c.state() is ChannelState.Starting) delay(5) }
        delay(300)
        assertIs<ChannelState.Failed>(c.state())
        assertTrue(d.runs.get() <= 5, "상한을 넘어 계속 다시 열었다: ${d.runs.get()}")
    }

    @Test fun `auth rejected and quota exceeded are not retried (NG-FR-30·33)`() = runBlocking {
        for (code in listOf(TunnelErrors.AUTH_REJECTED, TunnelErrors.QUOTA_EXCEEDED)) {
            val d = ScriptedNgrok { code }
            val c = controller(d)
            assertEquals(ChannelState.Failed(ChannelKind.NGROK, code), c.start(cfg))
            delay(100)
            assertEquals(1, d.runs.get(), code)
        }
    }

    @Test fun `stop reports off only when the tunnel is surely closed (H-1)`() = runBlocking {
        val d = ScriptedNgrok { null }
        val c = controller(d)
        assertIs<ChannelState.Up>(c.start(cfg))
        c.stop()
        assertEquals(ChannelState.Off, c.state())
        // 닫기 상한을 넘겨 아직 열려 있을 수 있으면 "꺼짐"이라고 하지 않는다
        val d2 = ScriptedNgrok { null }
        val c2 = controller(d2)
        assertIs<ChannelState.Up>(c2.start(cfg))
        d2.lingering = true
        c2.stop()
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.INTERNAL), c2.state())
    }
}
