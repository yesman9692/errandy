package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.ClientKind
import io.github.yesman9692.errandy.contracts.ConnectedClient
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.ui.R

/**
 * 새 기기 연결 알림의 글과 "방금 연결" 표시(HR-FR-9·10). 안드로이드에 기대지 않아 JVM 시험이 된다.
 * 글에는 **외부에서 온 기기 이름을 넣지 않는다**(토큰 이름도 사용자가 정한 글이지만 claude.ai 쪽 이름은 바깥 글이다) — 종류와 권한만.
 */
object NewDevice {
    class Notice(val title: String, val text: String, val expanded: String)

    fun notice(t: UiTexts, c: ConnectedClient): Notice {
        // PC 토큰은 만든 것일 뿐 아직 아무 PC도 접속하지 않았다. 모르는 토큰을 알아채게 끊기 안내는 남긴다(8.4)
        if (c.kind == ClientKind.BEARER) {
            val none = t.get(R.string.ui_fs_token_none)
            return Notice(t.get(R.string.ui_fs_token_made), none, none + "\n" + t.get(R.string.ui_newdev_hint))
        }
        val kind = t.get(R.string.ui_newdev_kind_login)
        val scope = t.get(if (c.scopes == setOf(Scope.READ)) R.string.ui_newdev_scope_read else R.string.ui_newdev_scope_all)
        val text = "$kind · $scope"
        return Notice(t.get(R.string.ui_newdev_title), text, text + "\n" + t.get(R.string.ui_newdev_hint))
    }

    /** PC 토큰인데 아직 한 번도 접속하지 않았다("방금 연결" 대신 "아직 접속 없음"). */
    fun unused(c: ConnectedClient): Boolean = c.kind == ClientKind.BEARER && c.lastUsedAtMs == null

    /** 새 기기 알림의 번호(모두 같다). 기기마다 하나는 **태그**로 가른다 — 번호를 해시로 나누면 다른 알림(넘겨주기 7500 등)과 겹칠 수 있다. */
    const val NOTIFICATION_ID = 7200

    /** 알림 한 개의 태그. 기기마다 다르고 다른 알림과 겹치지 않는다. */
    fun notificationTag(clientId: String): String = "newdevice:$clientId"

    /**
     * "방금 연결" 표시: 새 기기 번호 모음. 연결된 기기 화면을 한 번 보고 나가면 비운다(HR-FR-10).
     * 알림 권한이 꺼져 있어도 표시는 남는다(HR-FR-12).
     */
    class Marks(private val read: () -> Set<String>, private val write: (Set<String>) -> Unit) {
        @Synchronized fun add(id: String) { write(read() + id) }
        @Synchronized fun ids(): Set<String> = read()
        @Synchronized fun clear() { if (read().isNotEmpty()) write(emptySet()) }
        @Synchronized fun remove(id: String) { val s = read(); if (id in s) write(s - id) }

        /** 표시된 기기를 맨 위로(나머지 순서는 그대로). */
        fun sortNewFirst(list: List<ConnectedClient>): List<ConnectedClient> {
            val marked = ids()
            return list.filter { it.id.value in marked }.sortedByDescending { it.createdAtMs } + list.filter { it.id.value !in marked }
        }
    }
}
