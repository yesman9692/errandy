package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import io.github.yesman9692.errandy.contracts.testing.FakeClientRegistry
import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceRegistryTest {
    private val FALLBACK = TestTexts.ko.get(AuthText.DEFAULT_DEVICE_NAME)


    // ── V-AC-030: 256비트 무작위, 저장은 해시뿐, 평문은 발급 응답 한 번 ──

    @Test fun tokenIs256BitRandomAndOnlyItsHashIsStored() {
        val rig = Rig()
        val issued = rig.issue("우리 PC")
        val token = String(issued.plaintext)
        assertEquals(43, token.length)
        assertEquals(32, Base64.getUrlDecoder().decode(token).size)

        val stored = rig.store.text()
        assertFalse(token in stored, "저장소에 평문이 있으면 안 됨")
        val hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
        assertTrue(hash in stored)
        rig.auth.authenticate("Bearer $token", "127.0.0.1")
        assertFalse(token in rig.activity.all().toString())
        assertFalse(token in rig.auth.list().toString())
        assertFalse(token in issued.toString())
    }

    @Test fun tokensAndIdsDiffer() {
        val rig = Rig()
        val a = rig.issue("a")
        val b = rig.issue("b")
        assertNotEquals(String(a.plaintext), String(b.plaintext))
        assertNotEquals(a.clientId, b.clientId)
    }

    @Test fun wipingThePlaintextDoesNotBreakTheToken() {
        val rig = Rig()
        val issued = rig.issue()
        val header = "Bearer " + String(issued.plaintext)
        issued.plaintext.fill('\u0000')
        assertEquals(200, rig.status(header))
    }

    @Test fun principalComesFromTheStoredDevice() {
        val rig = Rig()
        val issued = rig.issue("보기 전용 PC", setOf(Scope.READ))
        val ok = rig.auth.authenticate("Bearer " + String(issued.plaintext), "127.0.0.1") as AuthResult.Ok
        assertEquals(issued.clientId, ok.principal.clientId)
        assertEquals("보기 전용 PC", ok.principal.displayName)
        assertEquals(ClientKind.BEARER, ok.principal.kind)
        assertEquals(setOf(Scope.READ), ok.principal.scopes)
    }

    @Test fun headerParsing() {
        val rig = Rig()
        val token = String(rig.issue().plaintext)
        assertEquals(200, rig.status("bearer $token"))
        assertEquals(200, rig.status("Bearer   $token  "))
        for (bad in listOf(null, "", "Bearer", "Bearer ", token, "Basic $token", "Bearer $token x", "Bearer ${token}x",
            "Bearer ${token.dropLast(1)}", "Bearer " + "a".repeat(100_000))) {
            assertEquals(401, rig.status(bad), "거부해야 함: ${bad?.take(60)}")
        }
    }

    @Test fun tokensSurviveARestart() {
        val first = Rig()
        val header = first.header("PC")
        val again = Rig(store = first.store, clock = first.clock)
        assertEquals(200, again.status(header))
        assertEquals(listOf("PC"), again.auth.list().map { it.displayName })
    }

    @Test fun brokenStoreFailsClosed() {
        val rig = Rig()
        rig.store.put(DeviceRegistry.STORE_NAME, "{깨짐".toByteArray())
        assertTrue(rig.auth.list().isEmpty())
        assertEquals(401, rig.status("Bearer anything"))
        assertEquals(200, rig.status(rig.header()))   // 새로 발급하면 다시 된다
    }

    @Test fun unreadableStoreFailsThatCallOnlyAndRetries() {
        val first = Rig()
        val header = first.header()
        val again = Rig(store = first.store, clock = first.clock)
        first.store.failGet = true
        repeat(100) { assertEquals(401, again.status(header)) }   // 실패 제한(429)에 넣지 않는다
        again.auth.flushFailureLog()
        assertTrue(again.activity.all().none { it.action.startsWith(AuthEvents.AUTH_FAILED_PREFIX) })
        first.store.failGet = false
        assertEquals(200, again.status(header))
    }

    @Test fun refreshAndExpiredCredentialsDoNotOpenMcp() {
        val rig = Rig()
        fun add(type: CredentialType, token: String, expires: Long?) = rig.registry.add(
            ClientKind.OAUTH, "claude.ai", "claude.ai", setOf(Scope.READ),
            listOf(Credential(type, Tokens.encodeHash(Tokens.sha256(token.toByteArray())), expires)),
        )
        add(CredentialType.ACCESS, "access-token", rig.clock.now + 3_600_000)
        add(CredentialType.REFRESH, "refresh-token", rig.clock.now + 3_600_000)
        assertEquals(200, rig.status("Bearer access-token"))
        assertEquals(401, rig.status("Bearer refresh-token"))
        rig.clock.advance(3_600_000)
        assertEquals(401, rig.status("Bearer access-token"))
    }

    // ── V-AC-037: 최대 5개 ──

    @Test fun sixthDeviceIsRefused() {
        val rig = Rig()
        val issued = (1..5).map { rig.issue("기기 $it") }
        val e = assertFailsWith<TooManyClientsException> { rig.issue("여섯째") }
        assertEquals(5, e.max)
        assertEquals(5, rig.auth.list().size)
        // ② OAuth도 같은 길(add)이라 함께 센다
        assertFailsWith<TooManyClientsException> {
            rig.registry.add(ClientKind.OAUTH, "x", "h", setOf(Scope.READ), emptyList())
        }
        rig.auth.revoke(issued[0].clientId)
        rig.issue("다시")
        assertEquals(5, rig.auth.list().size)
    }

    @Test fun parallelIssueNeverExceedsFive() {
        val rig = Rig()
        val pool = Executors.newFixedThreadPool(8)
        val refused = AtomicInteger()
        repeat(40) {
            pool.execute {
                try { rig.registry.issue("p", setOf(Scope.READ), rig.confirmer.mint("p", setOf(Scope.READ))) } catch (e: TooManyClientsException) { refused.incrementAndGet() }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS))
        assertEquals(5, rig.registry.list().size)
        assertEquals(35, refused.get())
    }

    @Test fun issueNeedsAScopeAndAStoreThatWorks() {
        val rig = Rig()
        assertFailsWith<IllegalArgumentException> { rig.issue("x", emptySet()) }
        rig.store.failPut = true
        assertFailsWith<IllegalStateException> { rig.issue("x") }
        assertTrue(rig.auth.list().isEmpty())
        assertTrue(rig.events.isEmpty())
    }

    @Test fun nameIsCleanedForTheScreen() {
        assertEquals("내 PC", DeviceRegistry.cleanName("  내‮ \n\tPC\u0007 ", FALLBACK))
        assertEquals("이름 없는 기기", DeviceRegistry.cleanName(" ​ ", FALLBACK))
        assertEquals(40, DeviceRegistry.cleanName("가".repeat(100), FALLBACK).length)
        assertEquals("a".repeat(39), DeviceRegistry.cleanName("a".repeat(39) + "😀", FALLBACK))   // 반쪽 글자를 남기지 않음
    }

    // ── V-AC-036·V-AC-065: 끊기 즉시 무효 + 모든 끊기 길에서 Revoked ──

    @Test fun revokeInvalidatesImmediatelyAndEmitsOnce() {
        val rig = Rig()
        val a = rig.issue("a")
        val b = rig.issue("b")
        val headerA = "Bearer " + String(a.plaintext)
        val headerB = "Bearer " + String(b.plaintext)
        assertEquals(200, rig.status(headerA))
        rig.events.clear()

        rig.auth.revoke(a.clientId)
        assertEquals(401, rig.status(headerA))
        assertEquals(200, rig.status(headerB))
        assertEquals(listOf<ClientEvent>(ClientEvent.Revoked(a.clientId)), rig.events.filterIsInstance<ClientEvent.Revoked>())
        rig.auth.revoke(a.clientId)
        rig.auth.revoke(ClientId("unknown"))
        assertEquals(1, rig.events.filterIsInstance<ClientEvent.Revoked>().size)
        // 다시 켜도 살아나지 않는다
        assertEquals(401, Rig(store = rig.store, clock = rig.clock).status(headerA))
    }

    @Test fun revokeAllEmitsOnePerId() {
        val rig = Rig()
        val ids = (1..3).map { rig.issue("$it").clientId }
        rig.events.clear()
        rig.auth.revokeAll()
        assertEquals(ids, rig.events.map { (it as ClientEvent.Revoked).id })
        assertTrue(rig.auth.list().isEmpty())
    }

    @Test fun brokenListenerDoesNotHideRevoked() {
        val rig = Rig()
        val id = rig.issue().clientId
        val seen = ArrayList<ClientEvent>()
        rig.registry.addListener { throw IllegalStateException("고장") }
        val later: (ClientEvent) -> Unit = { seen += it }
        rig.registry.addListener(later)
        rig.auth.revoke(id)
        assertEquals(listOf<ClientEvent>(ClientEvent.Revoked(id)), seen)
        rig.registry.removeListener(later)
        rig.issue()
        assertEquals(1, seen.size)
    }

    @Test fun addEmitsAddedAndActivity() {
        val rig = Rig()
        val id = rig.issue("내 PC").clientId
        assertEquals(listOf<ClientEvent>(ClientEvent.Added(id)), rig.events)
        rig.auth.revoke(id)
        assertEquals(listOf(AuthEvents.CLIENT_ADDED, AuthEvents.CLIENT_REVOKED), rig.activity.all().map { it.action })
        assertTrue(rig.activity.all().all { it.clientName == "내 PC" && it.outcome == "ok" && it.outKind == null })
    }

    @Test fun revokeStillWorksWhenSavingFails() {
        val rig = Rig()
        val issued = rig.issue()
        val header = "Bearer " + String(issued.plaintext)
        rig.events.clear()
        rig.store.failPut = true
        rig.auth.revoke(issued.clientId)   // 저장 대신 통째로 지움
        assertEquals(401, rig.status(header))
        assertEquals(1, rig.events.size)
        assertEquals("", rig.store.text())
    }

    @Test fun revokeReportsWhenNeitherSaveNorDeleteWorks() {
        val rig = Rig()
        val issued = rig.issue()
        val header = "Bearer " + String(issued.plaintext)
        rig.events.clear()
        rig.store.failPut = true
        rig.store.failDelete = true
        assertFailsWith<IllegalStateException> { rig.auth.revoke(issued.clientId) }
        assertEquals(401, rig.status(header))
        assertEquals(listOf<ClientEvent>(ClientEvent.Revoked(issued.clientId)), rig.events)
    }

    @Test fun revokingAgainAfterStorageRecoversSurvivesARestart() {
        val rig = Rig()
        val issued = rig.issue()
        val header = "Bearer " + String(issued.plaintext)
        rig.store.failPut = true
        rig.store.failDelete = true
        assertFailsWith<IllegalStateException> { rig.auth.revoke(issued.clientId) }
        assertEquals(200, Rig(store = rig.store, clock = rig.clock).status(header))   // 저장소에는 아직 남아 있다
        assertFailsWith<IllegalStateException> { rig.auth.revoke(issued.clientId) }   // 아직 고장이면 또 알린다
        rig.store.failPut = false
        rig.store.failDelete = false
        rig.auth.revoke(issued.clientId)
        assertEquals(401, Rig(store = rig.store, clock = rig.clock).status(header))
    }

    @Test fun anyLaterOperationRetriesTheFailedSave() {
        val rig = Rig()
        val gone = rig.issue("a")
        val header = "Bearer " + String(gone.plaintext)
        val other = rig.header("b")
        rig.store.failPut = true
        rig.store.failDelete = true
        assertFailsWith<IllegalStateException> { rig.auth.revoke(gone.clientId) }
        rig.store.failPut = false
        rig.store.failDelete = false
        rig.status(other)
        val again = Rig(store = rig.store, clock = rig.clock)
        assertEquals(401, again.status(header))
        assertEquals(200, again.status(other))
    }

    @Test fun lastUsedIsSavedAndAnnouncedAtMostOncePerMinute() {
        val rig = Rig()
        val header = rig.header()
        assertNull(rig.auth.list().single().lastUsedAtMs)
        rig.events.clear()
        val puts = rig.store.puts
        repeat(50) { rig.clock.advance(1_000); rig.status(header) }
        assertEquals(puts + 1, rig.store.puts)
        assertEquals(listOf<ClientEvent>(ClientEvent.Changed), rig.events)
        assertEquals(rig.clock.now, rig.auth.list().single().lastUsedAtMs)   // 목록은 늘 최신
        rig.clock.advance(11_000)
        rig.status(header)
        assertEquals(puts + 2, rig.store.puts)
        assertEquals(rig.clock.now, Rig(store = rig.store, clock = rig.clock).auth.list().single().lastUsedAtMs)
    }

    @Test fun registryMustBeOurStore() {
        val rig = Rig()
        val deps = OAuthDeps(
            FakeClientRegistry(), FakeConsentPresenter.approveAll(), rig.window, rig.store, { null }, rig.clock, rig.activity, rig.texts,
        )
        assertFailsWith<IllegalArgumentException> { AuthService(deps) }
    }
}
