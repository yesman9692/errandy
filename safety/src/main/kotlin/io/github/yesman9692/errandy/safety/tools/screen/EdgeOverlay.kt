package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 화면 가장자리에 붙은 작은 시스템·런처 조각(엣지 패널 손잡이 등) 판별 (0.2.3, 실기 버그 2·3).
 *
 * 엣지 패널을 켜면 One UI 홈(런처)이 화면 옆에 아주 작은 창을 항상 띄워 둔다. 이 창이 창 목록에 끼면
 *  - "맨 앞 앱"이 비거나(foreground=null), 앱 이름을 못 읽는 창으로 보여 "모르는 창 = 막기"에 걸리고,
 *  - 런처 패키지에 남아 있는 옛 화면 전환 클래스(최근 앱)가 "최근 앱 화면"으로 읽혀 모든 화면이 보호 화면이 되며,
 *  - 읽기 대상 앱 창으로 잡혀 손잡이 노드 2개가 "지금 화면"으로 돌아간다.
 * 이런 조각은 읽을 내용이 없으므로 앞 앱 판정·보호 판정·모르는 창 판정에서 뺀다.
 *
 * 닫힌 쪽 원칙은 유지한다:
 *  - 패키지를 아는 일반 앱 창은 아무리 작아도 빼지 않는다(작은 팝업 창의 은행 앱은 계속 차단 판정을 받는다).
 *  - 빼는 대상은 "패키지를 모르는 창" 또는 "런처·엣지 서비스 패키지의 창" 중, 작고·가장자리에 붙고·노드가 거의 없는 것뿐이다.
 *  - 크기 한계를 넘는 큰 창은 패키지를 몰라도 계속 막는다.
 * 크기 기준은 어림값이다 [실기 확인: One UI 9 엣지 패널 손잡이 창 크기]. 모르는 창이 막히면 phone_status의 block_window로 실제 값을 볼 수 있다.
 */
object EdgeOverlay {
    /** 화면 면적의 이 퍼센트 이하만 조각으로 본다(엣지 손잡이는 1% 안팎). */
    const val MAX_AREA_PERCENT = 8
    /** 안쪽 요소(노드)가 이 개수 이하여야 한다. 손잡이는 0~2개. */
    const val MAX_NODES = 3

    /** 가장자리 조각을 띄울 수 있는 호스트 패키지: 런처(One UI 홈 등)와 삼성 엣지 서비스. 시스템 UI(알림창·상태줄)는 일부러 뺀다 - 알림 노출 판정이 그 창들을 본다. */
    val HOST_PACKAGES: Set<String> = setOf(
        "com.sec.android.app.launcher", "com.android.launcher3", "com.google.android.apps.nexuslauncher", "com.android.quickstep",
        "com.samsung.android.app.cocktailbarservice",
    )

    /** 런처나 엣지 서비스인가: [HOST_PACKAGES]와 이 폰의 런처([SystemProtection.deviceLaunchers]). */
    fun isHost(pkg: String?): Boolean = pkg != null && (pkg.trim().lowercase() in HOST_PACKAGES || SystemProtection.isLauncherPackage(pkg))

    /** 작고·가장자리에 붙고·노드가 거의 없는가(패키지는 보지 않는다). */
    fun isSliver(b: Box, displayW: Int, displayH: Int, nodeCount: Int): Boolean {
        if (displayW <= 0 || displayH <= 0) return false
        if (nodeCount > MAX_NODES) return false
        val area = b.width.toLong().coerceAtLeast(0) * b.height.toLong().coerceAtLeast(0)
        if (area * 100 > displayW.toLong() * displayH * MAX_AREA_PERCENT) return false
        val tx = displayW / 50
        val ty = displayH / 50
        return b.left <= tx || b.right >= displayW - tx || b.top <= ty || b.bottom >= displayH - ty
    }

    /**
     * 조각이면서 호스트 패키지여야 "무시해도 되는 조각"이다. 그 밖의 앱 창은 조각이어도 무시하지 않는다.
     * 패키지를 모르는 창은 [isApplicationWindow]가 아닐 때(시스템·오버레이 창)만 뺀다(M-14: 금융 앱 창이 접근성 민감 표시로 루트를 못 읽게 해 패키지가 null이 되면
     * 조각으로 빠져 스크린샷에 찍힐 수 있다). 패키지를 모르는 앱(TYPE_APPLICATION) 창은 작아도 계속 막는다.
     * @param isApplicationWindow 창 유형이 TYPE_APPLICATION인가. 모르면 true로 준다(닫힌 쪽).
     */
    fun ignorable(pkg: String?, b: Box, displayW: Int, displayH: Int, nodeCount: Int, isApplicationWindow: Boolean = true): Boolean {
        if (!isSliver(b, displayW, displayH, nodeCount)) return false
        if (pkg == null) return !isApplicationWindow
        return isHost(pkg)
    }

    /**
     * 런처·엣지 서비스 패키지가 화면 가장자리에 붙여 둔 가는 띠 창인가(0.2.5, 실기: 엣지 손잡이 80x457, 오른쪽 가장자리).
     * 손잡이는 안쪽 요소(노드)가 [MAX_NODES]보다 많이 잡혀 [isSliver]에 안 걸려 홈 화면 읽기 결과에 "Edge panels" 노드가 섞였다.
     * 그래서 이 판정은 노드 수를 보지 않고 모양만 본다: 호스트 패키지 + 면적 [MAX_AREA_PERCENT]% 이하 + 가는 띠(가로 8% 이하이고 좌우 가장자리, 또는 세로 4% 이하이고 위아래 가장자리).
     * 패키지를 모르거나 호스트가 아닌 창(은행 앱 등)은 어떤 모양이어도 해당하지 않는다.
     */
    fun isEdgeStrip(pkg: String?, b: Box, displayW: Int, displayH: Int): Boolean {
        if (!isHost(pkg)) return false
        if (displayW <= 0 || displayH <= 0) return false
        val w = b.width.toLong().coerceAtLeast(0)
        val h = b.height.toLong().coerceAtLeast(0)
        if (w * h * 100 > displayW.toLong() * displayH * MAX_AREA_PERCENT) return false
        val tx = displayW / 50
        val ty = displayH / 50
        val sideStrip = w * 100 <= displayW.toLong() * 8 && (b.left <= tx || b.right >= displayW - tx)
        val edgeStrip = h * 100 <= displayH.toLong() * 4 && (b.top <= ty || b.bottom >= displayH - ty)
        return sideStrip || edgeStrip
    }

    /** 읽기 결과에서 뺄 엣지 패널 노드 글자인가(호스트 패키지 창 안의 "Edge panels"·"엣지 패널" 요소). 창 하나에 섞여 들어온 경우의 2차 방어. */
    fun isEdgePanelLabel(pkg: String?, text: String?): Boolean {
        if (text == null || !isHost(pkg)) return false
        val t = text.trim().lowercase()
        return t == "edge panels" || t == "edge panel" || t == "엣지 패널" || t == "엣지 패널 핸들" || t == "edge panel handle"
    }

    /**
     * L-28: 스크린샷만 가리는 판정. 패키지를 모르는 "앱이 아닌" 창(오버레이 등)이 하나라도 있나. 창마다 (패키지, 앱 창 유형인가)를 준다.
     * 패키지를 아는 창(엣지 손잡이를 띄우는 런처 포함)과 앱 창 유형(unknown_window 규칙이 따로 막는다)은 해당하지 않는다.
     */
    fun hasUnknownOverlay(wins: List<Pair<String?, Boolean>>): Boolean = wins.any { (pkg, isApp) -> pkg == null && !isApp }

    /** 진단용: 화면 대비 면적 퍼센트(0~100). */
    fun areaPercent(b: Box, displayW: Int, displayH: Int): Int {
        if (displayW <= 0 || displayH <= 0) return 0
        return (b.width.toLong().coerceAtLeast(0) * b.height.toLong().coerceAtLeast(0) * 100 / (displayW.toLong() * displayH)).toInt().coerceIn(0, 100)
    }
}

/** 맨 앞 앱 고르기용 창 요약(순수 값). */
data class FgWin(val pkg: String?, val active: Boolean, val focused: Boolean, val sliver: Boolean, val systemUi: Boolean)

/**
 * 맨 앞 앱 패키지. 포커스·활성 표시가 엣지 패널 같은 조각 창으로 넘어가도(실기: 전체 화면 Claude 앱 + 엣지 손잡이, 설정에서 엣지 패널을 켠 직후) null이 되지 않게 한다.
 * 1) 조각이 아닌 활성·포커스 창 2) 없으면 앞에서부터 첫 일반 앱 창(조각·시스템 UI 제외). 창 목록은 앞(위)에서 뒤 순서다.
 */
object Foreground {
    fun pick(wins: List<FgWin>): String? =
        wins.firstOrNull { !it.sliver && (it.active || it.focused) && it.pkg != null }?.pkg
            ?: wins.firstOrNull { !it.sliver && !it.systemUi && it.pkg != null }?.pkg
}
