package io.github.yesman9692.errandy.contracts

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContractsTest {
    private fun constStrings(o: Any): Set<String> = o.javaClass.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
        .map { it.isAccessible = true; it.get(null) as String }.toSet()

    @Test fun internalCommandsMatchSpec() {
        assertEquals(31, InternalCommands.ALL.size, "옛 명령 26 + notifications·settings_get·settings_request + handoff + capture(alpha.6)")
        assertEquals(constStrings(InternalCommands), InternalCommands.ALL, "ALL에 빠진 상수 없음")
        assertFalse("status" in InternalCommands.ALL, "status는 SafetyCore.status()로만")
        assertTrue(InternalCommands.ALL.none { it.startsWith("phone_") })
    }

    @Test fun errorCodesAllComplete() {
        assertEquals(constStrings(ErrorCodes), ErrorCodes.ALL)
        assertTrue(ErrorCodes.ALL.all { it.matches(Regex("[a-z][a-z0-9_]*")) })
        assertTrue(listOf("scope_denied", "read_only_mode", "bad_args").all { it in ErrorCodes.ALL })
    }

    @Test fun closedValueListsComplete() {
        assertEquals(constStrings(BlockReasons), BlockReasons.ALL)
        assertEquals(constStrings(TunnelErrors), TunnelErrors.ALL)
    }

    @Test fun requestableSettingsMatchSpec311() {
        assertEquals(constStrings(RequestableSettings), RequestableSettings.KEYS)
        assertEquals(16, RequestableSettings.KEYS.size)
        // 절대 바닥은 키가 없다
        listOf("emergency_stop", "pause", "plan", "K27_off").forEach { assertFalse(it in RequestableSettings.KEYS) }
        assertTrue(SafetyLevels.RECOMMENDED in SafetyLevels.MIN..SafetyLevels.MAX)
    }

    @Test fun clientIdValidated() {
        ClientId("abc_DEF-123")
        ClientId("a".repeat(64))
        assertFailsWith<IllegalArgumentException> { ClientId("") }
        assertFailsWith<IllegalArgumentException> { ClientId("a".repeat(65)) }
        assertFailsWith<IllegalArgumentException> { ClientId("has space") }
        assertFailsWith<IllegalArgumentException> { ClientId("한글") }
    }

    @Test fun ownUiCatalogMatchesHomeRedesign() {   // HR-AC-20(0.1절: 12개, 가능 6·사람만 6)
        assertEquals(17, OwnUiCatalog.HOME.size)
        assertEquals(11, OwnUiCatalog.SENSITIVE.size)
        assertEquals(
            setOf("home_open_claude", "home_level_open", "home_activity_open", "home_emergency_stop", "home_settings_open", "home_checklist_open"),
            OwnUiCatalog.AGENT_OK,
        )
        assertEquals(
            setOf("home_server_toggle", "home_channel_change", "home_resume_from_stop", "home_notice_open", "home_app_access_open", "home_intro_replay", "home_fingerprint_restore", "home_connect_guide", "home_licenses_open", "home_tutorial_open", "home_release_open"),
            OwnUiCatalog.SENSITIVE,
        )
        // 지운 9개(+안전 설정 줄)는 목록에 없다 = 거부된다
        for (gone in listOf("home_token_issue", "home_clients_open", "home_accept_new_connection", "home_resume_from_pause", "home_full_mode",
            "home_remote_toggle", "home_tunnel_token", "home_to_read_only", "home_refresh", "home_safety_settings_open")) {
            assertTrue(gone !in OwnUiCatalog.HOME, "$gone 이 아직 있음")
        }
        assertTrue(OwnUiCatalog.HOME.keys.all { it.matches(Regex("home_[a-z_]+")) })
    }

    @Test fun safetyComponentsUseNewPackage() {
        assertTrue(SafetyComponents.ACCESSIBILITY_SERVICE.startsWith("io.github.yesman9692.errandy.safety."))
        assertTrue(SafetyComponents.NOTIFICATION_LISTENER.startsWith("io.github.yesman9692.errandy.safety."))
    }

    @Test fun tunnelUsageWarnsAt80Percent() {
        assertFalse(TunnelUsage(0, 15_999, 0, 20_000, null).warn)
        assertTrue(TunnelUsage(0, 16_000, 0, 20_000, null).warn)
        assertTrue(TunnelUsage(0, 0, 800, null, 1000).warn)
        assertFalse(TunnelUsage(0, 10, 10, null, null).warn)
    }

    @Test fun secretsNeverPrinted() {
        val t = IssuedToken(ClientId("x"), "secret".toCharArray())
        assertFalse("secret" in t.toString())
    }
}
