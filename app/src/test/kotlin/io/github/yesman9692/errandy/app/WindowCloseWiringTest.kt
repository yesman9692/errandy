package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.testing.FakeConnectWindow
import io.github.yesman9692.errandy.contracts.testing.FakeServerControl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** HR-FR-49: 서버가 꺼지면(화면이 없어도) 새 기기 받기가 닫히고, 다시 켜져도 저절로 열리지 않는다. */
class WindowCloseWiringTest {
    private fun setup(): Pair<FakeConnectWindow, FakeServerControl> {
        val window = FakeConnectWindow()
        val server = FakeServerControl()
        wireWindowCloseOnServerStop(window, server)
        return window to server
    }

    @Test fun stoppingTheServerClosesTheWindow() = runBlocking {
        val (window, server) = setup()
        server.start(ServerConfig("127.0.0.1", 8765, null, emptySet()))
        window.open()
        assertTrue(window.remainingMs() > 0)
        server.stop()
        assertTrue(window.remainingMs() == 0L)
        // 5분 안에 서버가 다시 켜져도 창은 닫힌 채
        server.start(ServerConfig("127.0.0.1", 8765, null, emptySet()))
        assertTrue(window.remainingMs() == 0L)
    }

    @Test fun aFailedServerClosesTheWindowToo() {
        val (window, server) = setup()
        window.open()
        server.set(ServerState.Failed("boom"))
        assertTrue(window.remainingMs() == 0L)
    }

    @Test fun aRunningServerLeavesTheWindowAlone() {
        val (window, server) = setup()
        window.open()
        server.set(ServerState.Running("127.0.0.1", 8765))
        assertTrue(window.remainingMs() > 0)
    }
}
