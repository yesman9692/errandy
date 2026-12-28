package io.github.yesman9692.errandy.contracts

import io.github.yesman9692.errandy.contracts.testing.FakeBearerIssuer
import io.github.yesman9692.errandy.contracts.testing.FakeClientRegistry
import io.github.yesman9692.errandy.contracts.testing.FakeConnectWindow
import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import io.github.yesman9692.errandy.contracts.testing.FakeAuthenticator
import io.github.yesman9692.errandy.contracts.testing.FakeSafetyCore
import io.github.yesman9692.errandy.contracts.testing.FakeServerSetup
import io.github.yesman9692.errandy.contracts.testing.FakeUiServices
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.Golden
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore
import io.github.yesman9692.errandy.contracts.testing.TestPrincipals
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 표준 라이브러리만으로 suspend 함수를 끝까지 돌린다(가짜들은 실제로 멈추지 않는다). */
private fun <T> runSync(block: suspend () -> T): T {
    var out: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { out = it })
    return out!!.getOrThrow()
}

class FakesTest {
    @Test fun fakeCoreUsesGoldenAndScripts() {
        val core = FakeSafetyCore()
        val r = runSync { core.call(CoreCall(TestPrincipals.FULL, InternalCommands.TAP, """{"index":1}""")) }
        assertEquals(Golden.firstOk("tap")!!.result, r)
        core.reply(InternalCommands.TAP, CoreResult.Err(ErrorCodes.DENIED_BY_POLICY))
        assertEquals(CoreResult.Err(ErrorCodes.DENIED_BY_POLICY), runSync { core.call(CoreCall(TestPrincipals.FULL, "tap", "{}")) })
        assertEquals(CoreResult.Err(ErrorCodes.UNKNOWN_COMMAND), runSync { core.call(CoreCall(TestPrincipals.FULL, "nope", "{}")) })
        assertEquals(3, core.calls.size)
        core.onClientRevoked(TestPrincipals.FULL.clientId)
        assertEquals(listOf(TestPrincipals.FULL.clientId), core.revokedClients)
        assertTrue(core.status(TestPrincipals.FULL).startsWith("{"))
    }

    @Test fun registryEmitsRevokedForEveryPath() {
        val reg = FakeClientRegistry()
        val seen = mutableListOf<ClientEvent>()
        reg.addListener { seen += it }
        reg.add(TestPrincipals.FULL); reg.add(TestPrincipals.READ_ONLY); reg.add(TestPrincipals.OAUTH)
        reg.revoke(TestPrincipals.FULL.clientId)
        reg.revokeAll()
        assertEquals(
            setOf(TestPrincipals.FULL.clientId, TestPrincipals.READ_ONLY.clientId, TestPrincipals.OAUTH.clientId),
            seen.filterIsInstance<ClientEvent.Revoked>().map { it.id }.toSet(),
        )
        assertEquals(3, seen.filterIsInstance<ClientEvent.Revoked>().size)
        assertTrue(reg.list().isEmpty())
    }

    @Test fun bearerIssuerCapsAtFive() {
        val reg = FakeClientRegistry()
        val issuer = FakeBearerIssuer(reg)
        repeat(5) { issuer.issueConfirmed("pc$it", setOf(Scope.READ)) }
        assertFalse(issuer.hasRoom())
        assertFailsWith<TooManyClientsException> { issuer.issueConfirmed("six", setOf(Scope.READ)) }
        assertEquals(5, reg.list().size)
    }

    @Test fun authenticatorChecksBearer() {
        val a = FakeAuthenticator()
        assertIs<AuthResult.Ok>(a.authenticate("Bearer test-token", "127.0.0.1"))
        val d = a.authenticate(null, "127.0.0.1")
        assertIs<AuthResult.Denied>(d)
        assertEquals(401, d.httpStatus)
    }

    @Test fun consentCodeVerification() {
        val p = FakeConsentPresenter.approveAll().apply { typedCode = "1234" }
        fun req(code: String) = ConsentRequest("r", "claude.ai", "x", Scope.entries.toSet()) { it == code }
        assertIs<ConsentResult.Approved>(runSync { p.ask(req("1234")) })
        assertEquals(ConsentResult.CodeFailed, runSync { p.ask(req("9999")) })
    }

    @Test fun connectWindowExpires() {
        val clock = FixedClock()
        val w = FakeConnectWindow(clock)
        assertEquals(0, w.remainingMs())
        w.open()
        assertEquals(300_000, w.remainingMs())
        clock.advance(300_001)
        assertEquals(0, w.remainingMs())
    }

    @Test fun serverSetupBringsTunnelThenServer() {
        val s = FakeServerSetup()
        val st = runSync { s.apply(ChannelConfig(ChannelKind.CLOUDFLARE_QUICK, 8765)) }
        assertIs<ChannelState.Up>(st)
        assertIs<ServerState.Running>(s.serverState())
        s.tunnel.failNext = TunnelErrors.NETWORK
        assertEquals(ChannelState.Failed(ChannelKind.NGROK, TunnelErrors.NETWORK), runSync { s.apply(ChannelConfig(ChannelKind.NGROK, 8765)) })
    }

    @Test fun secretStoreCopies() {
        val s = InMemorySecretStore()
        val v = byteArrayOf(1, 2, 3)
        s.put("k", v); v[0] = 9
        assertContentEquals(byteArrayOf(1, 2, 3), s.get("k"))
        s.delete("k"); assertNull(s.get("k"))
    }

    @Test fun uiServicesAreWired() {
        val ui = FakeUiServices()
        ui.bearerIssuer.issueConfirmed("PC", setOf(Scope.READ, Scope.ACT))
        assertEquals(1, ui.clients.list().size)
        ui.safetyStatus.emergencyStop()
        assertTrue(ui.safetyStatus.snapshot().stopped)
    }
}
