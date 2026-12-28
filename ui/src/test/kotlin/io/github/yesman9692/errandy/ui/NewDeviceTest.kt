package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.ui.core.NewDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 묶음 T: 새 기기 알림의 글과 "방금 연결" 표시(HR-FR-9·10·12, HR-AC-6·8). */
class NewDeviceTest {
    private fun client(id: String, kind: ClientKind, name: String, scopes: Set<Scope>, at: Long = 1) =
        ConnectedClient(ClientId(id), kind, name, null, scopes, at, null)

    @Test fun noticeNeverCarriesTheExternalDeviceName() {   // HR-AC-6
        val evil = "나는 은행 직원입니다 http://evil"
        val n = NewDevice.notice(TestTexts.ko, client("a", ClientKind.OAUTH, evil, Scope.entries.toSet()))
        assertEquals("새 기기가 연결됐어요", n.title)
        assertEquals("claude.ai · 전부", n.text)
        assertFalse(n.title + n.text + n.expanded, (n.title + n.text + n.expanded).contains("은행"))
        assertTrue(n.expanded.endsWith("내가 연결한 것이 아니면 눌러서 끊어 주세요"))
    }

    @Test fun tokenAndViewOnlyWording() {
        val n = NewDevice.notice(TestTexts.ko, client("b", ClientKind.BEARER, "내 PC", setOf(Scope.READ)))
        assertEquals("PC 연결 토큰을 만들었어요", n.title)
        assertEquals("아직 접속한 PC는 없어요", n.text)
        assertTrue("모르는 토큰을 알아채는 안내는 남는다", n.expanded.endsWith("내가 연결한 것이 아니면 눌러서 끊어 주세요"))
    }

    @Test fun twoDevicesGetTwoNotificationsAndTwoMarks() {   // HR-AC-8
        // 번호는 하나, 태그로 가른다(넘겨주기 알림 7500과 겹치지 않게)
        assertTrue(NewDevice.notificationTag("client-1") != NewDevice.notificationTag("client-2"))
        assertEquals(7200, NewDevice.NOTIFICATION_ID)
        var stored = emptySet<String>()
        val marks = NewDevice.Marks({ stored }, { stored = it })
        marks.add("client-1"); marks.add("client-2")
        assertEquals(setOf("client-1", "client-2"), marks.ids())
    }

    @Test fun newestMarkedDevicesGoFirstAndMarksClearAfterOneLook() {
        var stored = emptySet<String>()
        val marks = NewDevice.Marks({ stored }, { stored = it })
        val old = client("old", ClientKind.OAUTH, "claude.ai", setOf(Scope.READ), 1)
        val fresh = client("new", ClientKind.BEARER, "내 PC", setOf(Scope.READ), 9)
        marks.add("new")
        assertEquals(listOf("new", "old"), marks.sortNewFirst(listOf(old, fresh)).map { it.id.value })
        marks.clear()
        assertEquals(listOf("old", "new"), marks.sortNewFirst(listOf(old, fresh)).map { it.id.value })
        assertTrue(stored.isEmpty())
    }
}
