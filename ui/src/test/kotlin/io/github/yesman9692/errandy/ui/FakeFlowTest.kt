package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TooManyClientsException
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.contracts.testing.FakeUiServices
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.core.HomeInput
import io.github.yesman9692.errandy.ui.core.Mood
import io.github.yesman9692.errandy.ui.core.PermKey
import kotlinx.coroutines.runBlocking
import io.github.yesman9692.errandy.ui.core.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 한국어 문구를 단언하는 시험은 언어를 명시한 제공자만 쓴다(JVM 기본 로캘에 기대지 않음, docs/spec-i18n.md T-11). */
private val T: UiTexts get() = TestTexts.ko

/** 화면이 부르는 순서 그대로를 가짜 구현(:contracts 시험 고정물)으로 따라간다. */
class FakeFlowTest {
    private val ready = Checklist.summarize(Checklist.items(T, 36), PermKey.values().associateWith { true })

    private fun view(u: UiServices) = Home.view(T, 
        HomeInput(
            u.safetyStatus.snapshot(), u.serverSetup.serverState(), u.serverSetup.channelState(), u.clients.list().size,
            u.connectWindow.remainingMs(), u.tunnel.usage(), ready, false,
        ),
    )

    @Test fun connectIssueRevokeAndStop() = runBlocking {
        val u = FakeUiServices()
        assertEquals("아직 Claude와 연결되지 않았어요", view(u).headline)

        val st = u.serverSetup.apply(ChannelConfig(ChannelKind.WIFI, 8765))
        assertTrue(st is ChannelState.Up)
        assertEquals(Mood.IDLE, view(u).mood)
        assertEquals("http://192.168.0.10:8765/mcp", Channels.mcpUrl(st))

        u.connectWindow.open()
        assertEquals("새 기기 기다리는 중", view(u).rows.first { it.action.id == "home_channel_change" }.value)

        val token = u.bearerIssuer.issueConfirmed("내 PC", Scope.values().toSet())
        assertTrue(token.plaintext.isNotEmpty())
        assertEquals(1, u.clients.list().size)
        u.clients.revoke(token.clientId)
        assertEquals(0, u.clients.list().size)

        u.safetyStatus.emergencyStop()
        assertEquals(Mood.STOP, view(u).mood)

        u.serverSetup.stopAll()
        assertEquals(ChannelState.Off, u.serverSetup.channelState())
    }

    @Test(expected = TooManyClientsException::class)
    fun sixthClientIsRefused() {
        val u = FakeUiServices()
        repeat(6) { u.bearerIssuer.issueConfirmed("pc$it", setOf(Scope.READ)) }
    }
}
