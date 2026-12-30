package io.github.yesman9692.errandy.safety.tools.screen

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.SystemClock
import io.github.yesman9692.errandy.safety.text.appString
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.notify.NotifyHub
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.tools.ShadeEnv
import io.github.yesman9692.errandy.safety.tools.ShadeSceneKey
import io.github.yesman9692.errandy.safety.tools.ShadeWin
import io.github.yesman9692.errandy.safety.tools.ShadeRules
import io.github.yesman9692.errandy.safety.tools.ShadeWait
import io.github.yesman9692.errandy.safety.tools.ShadeWaiter

/** 알림창만 닫는다. 안드로이드 12 이상은 알림창 닫기 동작, 11은 뒤로 가기(알림창이 열려 있으면 알림창이 받는다). */
internal fun closeShade(svc: AgentAccessibilityService): Boolean =
    svc.global(if (Build.VERSION.SDK_INT >= 31) AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE else AccessibilityService.GLOBAL_ACTION_BACK)

/**
 * 알림창 기다림의 안드로이드 쪽 바깥 세계(alpha.5 10번). 기다리는 동안은 **창 목록(모양·패키지)만** 본다 - 화면 글·노드 글·사진은 읽지 않는다(Scene의 보호 화면 판정을 쓰지 않는다).
 * 걷힌 뒤의 판정은 Dispatcher가 같은 명령을 preflight부터 다시 실행하면서 새 장면으로 한다.
 */
class AndroidShadeEnv(private val engine: PolicyEngine) : ShadeEnv {
    override fun now(): Long = SystemClock.elapsedRealtime()
    override fun sleep(ms: Long) { Thread.sleep(ms) }

    /** 못 읽으면 그대로로 본다(기다림이 끝나면 다시 실행한 명령의 관문이 판정한다). 접근성 서비스가 사라졌으면 걷힌 것으로 본다(다시 실행이 accessibility_off를 낸다). */
    override fun stillBlocked(): Boolean {
        val svc = AgentAccessibilityService.instance ?: return false
        return try {
            val wins = svc.readWindowsOrNull() ?: return true
            val (w, h) = svc.displaySize()
            val sys = wins.filter { it.isSystemUi }
            val panel = NoticeExposure.panelLike(sys.map { Box(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }, w, h)
            val covering = sys.any { (it.active || it.focused) && it.bounds.width().toLong() * it.bounds.height() >= w.toLong() * h / 2 }
            val activeBlocked = NotifyHub.activePackages()?.any { engine.isBlockedPackage(it) }
            ShadeRules.stillShade(panel, activeBlocked, covering)
        } catch (_: Exception) { true }
    }

    /** 창 목록의 모양(패키지·창 번호·맨 앞 앱 창)만으로 만든 장면 열쇠 - 글·노드는 읽지 않는다. 못 읽으면 null(= 같은 화면인지 모른다). */
    override fun sceneKey(): ShadeSceneKey? {
        val svc = AgentAccessibilityService.instance ?: return null
        return try {
            val wins = svc.readWindowsOrNull() ?: return null
            ShadeSceneKey.of(wins.map { ShadeWin(it.id, it.pkg, it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION, it.sliver, it.isSystemUi) })
        } catch (_: Exception) { null }
    }

    override fun interrupted(): ShadeWaiter.Interrupt? = when {
        engine.isStopped() -> ShadeWaiter.Interrupt.STOPPED
        engine.isPaused() -> ShadeWaiter.Interrupt.PAUSED
        else -> null
    }

    override fun showWait() { AgentAccessibilityService.instance?.let { WorkSession.shadeWaitBegin(it.appString(R.string.safety_overlay_shade_wait)) } }
    override fun showClosing() { AgentAccessibilityService.instance?.let { WorkSession.shadeWaitText(it.appString(R.string.safety_overlay_shade_closing)) } }
    override fun showStill() { AgentAccessibilityService.instance?.let { WorkSession.shadeWaitText(it.appString(R.string.safety_overlay_shade_still)) } }
    override fun finished() { WorkSession.shadeWaitEnd() }

    /** API 31 이상 ∧ 잠금 아님 ∧ 지금 앞에 차단·모르는 앱 창이 없음 ∧ 폰 전체 60초에 1회. 앞의 조건을 먼저 보고 마지막에만 한도를 센다. */
    override fun takeDismiss(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val svc = AgentAccessibilityService.instance ?: return false
        return try {
            if (svc.isLockedOrOff()) return false
            val pkgs = svc.quickWindowPackages() ?: return false
            if (pkgs.any { (p, isApp) -> (p == null && isApp) || (p != null && engine.isBlockedPackage(p)) }) return false
            ShadeWait.tryTakeDismiss(SystemClock.elapsedRealtime())
        } catch (_: Exception) { false }
    }

    override fun dismiss(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        return AgentAccessibilityService.instance?.global(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) ?: false
    }
}
