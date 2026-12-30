package io.github.yesman9692.errandy.safety.access

import io.github.yesman9692.errandy.contracts.BlockReasons
import android.view.accessibility.AccessibilityWindowInfo
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.ScreenUnavailable
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.screen.Box
import io.github.yesman9692.errandy.safety.tools.screen.EdgeOverlay
import io.github.yesman9692.errandy.safety.tools.screen.FgWin
import io.github.yesman9692.errandy.safety.tools.screen.Foreground

/**
 * 정책 관문(PolicyEngine)에 꽂는 화면 상태 제공자. 접근성 서비스가 보는 창을 그대로 알려 준다.
 *
 * 닫힌 쪽 원칙: 정책 쪽은 "빈 목록"을 "안전한 화면"으로 읽는다. 그래서 아래 경우는 전부 빈 목록이 아니라 [ScreenUnavailable]을 던진다.
 *  - 접근성 서비스가 꺼져 있음
 *  - 창 목록을 못 가져왔거나(예외) 목록이 비었음
 *  - 앱 창인데 어느 앱인지 모름(내용을 못 읽는 창 — 차단 앱일 수 있다). 작은 가장자리 조각(엣지 패널 손잡이)은 예외 - EdgeOverlay
 */
object AccessibilityScreenProbe : ScreenProbe {
    /** 엣지 패널 손잡이 같은 가장자리 조각은 뺀다(EdgeOverlay). 패키지를 아는 일반 앱 창은 작아도 남는다. */
    private fun visibleWindows(svc: AgentAccessibilityService): List<Win> {
        val wins = svc.readWindowsOrNull()
        if (wins.isNullOrEmpty()) throw ScreenUnavailable(BlockReasons.NO_WINDOWS)
        return wins.filter { !it.sliver }
    }

    override fun windows(): List<WindowInfo> {
        val svc = AgentAccessibilityService.instance ?: throw ScreenUnavailable(BlockReasons.ACCESSIBILITY_OFF)
        val wins = visibleWindows(svc)
        if (wins.isEmpty()) throw ScreenUnavailable(BlockReasons.NO_WINDOWS, "slivers_only")
        val (dw, dh) = svc.displaySize()
        // H-3: 런처·시스템 창 안에 창 패키지와 다른 패키지의 하위 트리(위젯 등)가 있으면 그 패키지도 보이는 창으로 친다 -> 차단 앱이면 화면 전체가 가려진다
        val widgetPkgs = wins.flatMap { it.widgets.foreignPkgs }.distinct().map { WindowInfo(it, null, widget = true) }
        val ownAllowed = io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.allowedIds(wins)
        // 깃발(생체인증 진행·등록 교체 확인)이 서 있으면 화면 전체가 보호 화면이다
        val flagged = if (io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.flagActive()) listOf(WindowInfo(io.github.yesman9692.errandy.safety.policy.ProtectedScreens.OWN_PACKAGE, "own_flag")) else emptyList()
        return wins.map { w ->
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w.pkg == null) {
                val pct = EdgeOverlay.areaPercent(Box(w.bounds.left, w.bounds.top, w.bounds.right, w.bounds.bottom), dw, dh)
                throw ScreenUnavailable(BlockReasons.UNKNOWN_WINDOW, "type=${w.type} area=$pct% nodes=${w.nodeCount}")
            }
            WindowInfo(w.pkg, AgentAccessibilityService.lastClassOf(w.pkg), ownAllowed = w.id in ownAllowed)
        } + widgetPkgs + flagged + trackedRecents(svc, wins)
    }

    /** phone_global("recents") 뒤 홈·다른 앱으로 바뀔 때까지는 창 목록에 최근 앱 보호 창을 끼워 정책 쪽이 보호 화면으로 읽게 한다(0.2.7 H-4). 앱이 앞에 있는 것이 확인되면 표시를 풀고 끼우지 않는다. */
    private fun trackedRecents(svc: AgentAccessibilityService, wins: List<Win>): List<WindowInfo> =
        if (io.github.yesman9692.errandy.safety.tools.screen.Recents.showing(svc, wins)) listOf(WindowInfo("com.sec.android.app.launcher", io.github.yesman9692.errandy.safety.tools.screen.RecentsState.TRACKED_CLASS)) else emptyList()

    /** 서비스가 없으면 잠긴 것으로 본다(조작은 어차피 접근성이 있어야 한다). */
    override fun isLockedOrOff(): Boolean = AgentAccessibilityService.instance?.isLockedOrOff() ?: true

    /** 서비스가 잠깐 끊겨도 시스템에 잠금을 물을 수 있게 앱이 켜질 때 꽂는다. */
    @Volatile var deviceLocked: (() -> Boolean)? = null

    override fun unreadableButUnlocked(): Boolean =
        AgentAccessibilityService.instance == null && deviceLocked?.let { ask -> try { !ask() } catch (e: Exception) { false } } == true

    override fun foregroundPackage(): String? =
        AgentAccessibilityService.instance?.readWindowsOrNull()?.let { ws ->
            Foreground.pick(ws.map { FgWin(it.pkg, it.active, it.focused, it.sliver, it.isSystemUi) })
        }

    /**
     * 0.2.7 실기: HOME·phone_finish·설정 열기 직후 몇 초 동안 foreground가 이전 앱으로 나왔다. 창 목록·창 루트가 전환을 늦게 따라올 때가 원인으로 추정(확정 못 함).
     * 매번 창 목록을 새로 읽고, 루트가 이미 사라진 창(refresh 실패)은 맨 앞 후보에서 빼며, 연속 두 번 같은 값이 나올 때까지(최대 3번, 150ms 간격) 다시 읽는다.
     * 메인 스레드에서는 기다리지 않는다. 어디서든 실패하면 [foregroundPackage] 값.
     */
    override fun foregroundFresh(): String? {
        val svc = AgentAccessibilityService.instance ?: return null
        return try {
            val mayWait = android.os.Looper.myLooper() != android.os.Looper.getMainLooper()
            var last: String? = null
            for (i in 0 until 3) {
                val ws = svc.readWindowsOrNull() ?: return foregroundPackage()
                val live = ws.filter { w -> w.root.let { r -> r == null || r.refresh() } }
                val p = Foreground.pick(live.map { FgWin(it.pkg, it.active, it.focused, it.sliver, it.isSystemUi) })
                if (i > 0 && p == last) return p
                last = p
                if (!mayWait) return p
                Thread.sleep(150)
            }
            last
        } catch (e: Exception) { foregroundPackage() }
    }
}
