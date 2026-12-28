package io.github.yesman9692.errandy.safety.access

import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.yesman9692.errandy.safety.policy.AutoResumeProbe
import io.github.yesman9692.errandy.safety.policy.AutoResumeRules
import io.github.yesman9692.errandy.safety.policy.KeypadNode
import io.github.yesman9692.errandy.safety.policy.KeypadShape
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.StructureKey
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection

/**
 * 저절로 이어 가기 감시용 화면 탐침(alpha.6 5.3, A6-FR-041): **창 목록(패키지·창 번호·종류·영역·화면 클래스 이름)과 요소 꼴**만 읽는다 - 클래스 이름·뷰 id·자식 수·입력 칸·비밀번호 칸 여부.
 * 요소의 글자·설명, 설정 머리글, 차단 앱 이름 같은 화면 글을 읽는 판정(`Scene.protectedBranch` 등)은 쓰지 않는다 - 사용자가 PIN을 치는 동안 1초마다 도는 길이라서다.
 * 차단 앱·보호 화면·Errandy 화면은 요소 꼴도 읽지 않는다(A6-FR-042). 엔진의 `assessScreen()`도 부르지 않는다(60초 막이가 이 탐침을 `assessScreen` 안에서 부른다).
 */
object AccessibilityAutoResumeProbe : AutoResumeProbe {
    private const val MAX_NODES = 800
    private const val MAX_DEPTH = 40

    override fun sample(now: Long): AutoResumeRules.Sample? {
        val svc = AgentAccessibilityService.instance ?: return null
        val engine = PolicyRuntime.engineOrNull ?: return null
        val wins = svc.readWindowsOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val apps = wins.filter { !it.isSystemUi && it.pkg != null && !it.sliver && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val top = apps.firstOrNull { it.active || it.focused } ?: apps.firstOrNull() ?: return null
        val pkg = PackageNames.normalize(top.pkg)
        val own = pkg == ProtectedScreens.OWN_PACKAGE
        // 차단 앱(앱 창 어느 것이든)과 알 수 없는 창: 패키지 이름만으로 판정한다
        val blocked = pkg == null || apps.any { engine.isBlockedPackage(PackageNames.normalize(it.pkg)) } ||
            wins.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.pkg == null && !it.sliver }
        // 보호 화면: 패키지와 화면 클래스 이름만(창 목록 정보). 설정 머리글·차단 앱 이름을 읽는 판정은 쓰지 않는다
        val protectedOrOwn = own || apps.any { w ->
            val cls = AgentAccessibilityService.lastClassOf(w.pkg)
            ProtectedScreens.isProtected(WindowInfo(w.pkg, cls)) || SystemProtection.isRecentsScreen(w.pkg, cls)
        }
        // 시스템 생체 창(그 밖 알림창·대화상자도 같다): 화면 절반 이상을 덮는 활성 시스템 UI 창. 켜졌다 꺼지는 것으로만 안다(spec 5.3)
        val (dw, dh) = svc.displaySize()
        val covering = wins.any { it.isSystemUi && (it.active || it.focused) && it.bounds.width().toLong() * it.bounds.height() >= dw.toLong() * dh / 2 }
        var key: Long? = null
        var password = false
        var keypad = false
        if (!blocked && !protectedOrOwn) {
            val sw = ArrayList<StructureKey.Win>()
            val shapes = ArrayList<KeypadNode>()
            val r = android.graphics.Rect()
            for (w in apps.filter { it.pkg == top.pkg }) {
                val root = w.root ?: continue
                val nodes = ArrayList<StructureKey.Node>()
                fun walk(n: AccessibilityNodeInfo, depth: Int) {
                    if (depth > MAX_DEPTH || nodes.size >= MAX_NODES) return
                    if (n.isPassword) password = true
                    n.getBoundsInScreen(r)
                    shapes += KeypadNode(n.className?.toString().orEmpty(), n.isClickable, n.childCount, r.left, r.top, r.right, r.bottom)
                    nodes += StructureKey.Node(depth, n.className?.toString().orEmpty(), n.viewIdResourceName.orEmpty(), n.childCount, n.isEditable, n.isPassword)
                    for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; walk(c, depth + 1) }
                }
                try { walk(root, 0) } catch (_: Exception) { return null }
                sw += StructureKey.Win(w.type, w.bounds.left, w.bounds.top, w.bounds.right, w.bounds.bottom, nodes)
            }
            if (sw.isNotEmpty()) key = StructureKey.of(sw)
            keypad = KeypadShape.looks(shapes) // 구조만(글자 없음): 0~9 단추 격자 꼴
        }
        return AutoResumeRules.Sample(
            now, AutoResumeRules.Snapshot(pkg, top.id, key, systemUiUp = covering, pinLike = password || keypad),
            passwordField = password, keypad = keypad, covering = covering, protectedOrOwn = protectedOrOwn, blockedApp = blocked,
        )
    }
}
