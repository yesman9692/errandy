package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.ui.core.ConnectScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 연결 화면의 글·규칙(시안 14·17·18·19, HR-FR-49~58). */
class ConnectScreenTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en
    private val running = ServerState.Running("127.0.0.1", 8765)
    private val up = ChannelState.Up(ChannelKind.CLOUDFLARE_QUICK, "127.0.0.1", 8765, "https://a.example/")

    @Test fun serverLineFollowsState() {
        assertEquals("켜짐 · Cloudflare", ConnectScreen.serverLine(ko, running, up))
        assertEquals("On · Cloudflare", ConnectScreen.serverLine(en, running, up))
        assertEquals("여는 중 · ngrok", ConnectScreen.serverLine(ko, ServerState.Stopped, ChannelState.Starting(ChannelKind.NGROK)))
        assertEquals("꺼짐", ConnectScreen.serverLine(ko, ServerState.Stopped, ChannelState.Off))
        // 실패는 까닭 문장
        assertTrue(ConnectScreen.serverLine(ko, ServerState.Stopped, ChannelState.Failed(ChannelKind.NGROK, "auth_rejected")).contains("열쇠"))
    }

    @Test fun switchIsOnWhileOpeningAndWhenUpAndRunning() {
        assertTrue(ConnectScreen.switchOn(ServerState.Stopped, ChannelState.Starting(ChannelKind.NGROK)))
        assertTrue(ConnectScreen.switchOn(running, up))
        assertFalse(ConnectScreen.switchOn(ServerState.Stopped, up))
        assertFalse(ConnectScreen.switchOn(running, ChannelState.Off))
    }

    @Test fun methodValueFallsBackToSavedThenChoose() {
        assertEquals("Cloudflare", ConnectScreen.methodValue(ko, up, null))
        assertEquals("같은 와이파이", ConnectScreen.methodValue(ko, ChannelState.Off, ChannelKind.WIFI))
        assertEquals("고르기", ConnectScreen.methodValue(ko, ChannelState.Off, null))
    }

    @Test fun inUseOnlyWhileOpenOrOpening() {
        assertEquals(ChannelKind.CLOUDFLARE_QUICK, ConnectScreen.inUse(up))
        assertEquals(ChannelKind.NGROK, ConnectScreen.inUse(ChannelState.Starting(ChannelKind.NGROK)))
        assertNull(ConnectScreen.inUse(ChannelState.Off))
        assertNull(ConnectScreen.inUse(ChannelState.Failed(ChannelKind.NGROK, "network")))
    }

    @Test fun waitingLeftRoundsUpToWholeMinutes() {
        assertEquals("약 5분 남음", ConnectScreen.waitingLeft(ko, 300_000))
        assertEquals("약 5분 남음", ConnectScreen.waitingLeft(ko, 241_000))
        assertEquals("약 1분 남음", ConnectScreen.waitingLeft(ko, 500))
        assertEquals("About 1 min left", ConnectScreen.waitingLeft(en, 30_000))
    }

    @Test fun windowClosesWhenServerStops() {
        assertTrue(ConnectScreen.mustCloseWindow(ServerState.Stopped, 1_000))
        assertTrue(ConnectScreen.mustCloseWindow(ServerState.Failed("x"), 1_000))
        assertFalse(ConnectScreen.mustCloseWindow(ServerState.Stopped, 0))
        assertFalse(ConnectScreen.mustCloseWindow(running, 1_000))
    }

    @Test fun addressChangedNeedsAnOpenPublicAddress() {
        fun shown(channel: ChannelState, reconnect: Boolean = false, seen: String? = null, registered: String? = null, claudeAi: Boolean = true) =
            ConnectScreen.showAddressChanged(channel, reconnect, seen, registered, claudeAi)
        assertTrue(shown(up, reconnect = true))
        assertTrue(shown(up, seen = "https://old.example/"))
        assertFalse(shown(up, seen = "https://a.example/"))
        assertTrue("등록한 주소와 다르면", shown(up, registered = "https://old.example"))
        assertFalse("끝의 /는 무시", shown(up, registered = "https://a.example"))
        assertFalse("claude.ai 기기가 없으면", shown(up, reconnect = true, claudeAi = false))
        assertFalse(shown(ChannelState.Off, reconnect = true))
        assertFalse(shown(ChannelState.Up(ChannelKind.WIFI, "192.168.0.2", 8765, null), reconnect = true))
    }

    @Test fun applyRules() {
        fun can(kind: ChannelKind, ready: Boolean = true, free: Boolean = true, has: Boolean = false, typed: Boolean = false, url: String = "", addr: Boolean = true) =
            ConnectScreen.canApply(kind, ready, free, has, typed, url, addr)
        // 필수 설정이 남았거나 앞 요청 중이면 어느 방식이든 못 누른다
        assertFalse(can(ChannelKind.CLOUDFLARE_QUICK, ready = false))
        assertFalse(can(ChannelKind.CLOUDFLARE_QUICK, free = false))
        assertTrue(can(ChannelKind.CLOUDFLARE_QUICK))
        assertFalse(can(ChannelKind.CLOUDFLARE_NAMED, has = true, typed = true, url = "https://x.example"))
        // ngrok: 토큰이 있거나 새로 넣어야
        assertFalse(can(ChannelKind.NGROK))
        assertTrue(can(ChannelKind.NGROK, has = true))
        assertTrue(can(ChannelKind.NGROK, typed = true))
        // 직접 띄운 통로: https 주소
        assertFalse(can(ChannelKind.USER_TUNNEL, url = ""))
        assertFalse(can(ChannelKind.USER_TUNNEL, url = "http://x.example"))
        assertFalse(can(ChannelKind.USER_TUNNEL, url = "https://"))
        assertTrue(can(ChannelKind.USER_TUNNEL, url = " https://x.example "))
        // 와이파이·VPN: 주소 후보
        assertFalse(can(ChannelKind.WIFI, addr = false))
        assertTrue(can(ChannelKind.VPN))
    }

    @Test fun portMustBeUnprivileged() {
        assertEquals(8765, ConnectScreen.parsePort(" 8765 "))
        assertNull(ConnectScreen.parsePort("80"))
        assertNull(ConnectScreen.parsePort("70000"))
        assertNull(ConnectScreen.parsePort(""))
    }
}
