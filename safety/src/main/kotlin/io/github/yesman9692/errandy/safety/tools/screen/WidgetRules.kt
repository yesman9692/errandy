package io.github.yesman9692.errandy.safety.tools.screen

/** 한 창에서 훑은 위젯 정보. [hostCount]는 위젯 호스트 노드 수, [foreignPkgs]는 창 패키지와 다른 패키지의 하위 트리(정규화한 이름). */
data class WidgetScan(val hostCount: Int, val foreignPkgs: Set<String>) {
    companion object { val NONE = WidgetScan(0, emptySet()) }
}

/**
 * 홈 화면 위젯 규칙 (0.2.6 H-3). 금융 앱 위젯(잔액·거래 내역)은 런처 창 안에 들어 있어 창 패키지 단위 차단으로는 못 막는다.
 * 위젯의 화면 요소는 위젯을 띄운 쪽(런처) 프로세스에서 그려져 노드 패키지가 런처로 보일 수 있으므로, 패키지로 가리지 않고 보수적으로 처리한다.
 *  1) 읽기: 런처·시스템 창 안의 위젯 호스트 하위 트리와, 창 패키지와 다른 패키지의 하위 트리는 앱과 무관하게 전부 읽기에서 뺀다(위젯 내용은 조작에 필요 없다).
 *  2) 노드의 패키지가 차단 앱이면 그 패키지가 화면에 보이는 것으로 쳐서 화면 전체를 가린다(Scene.visiblePackages).
 *  3) 스크린샷: 위젯 호스트가 화면에 있고 설치된 위젯 제공 앱 중 차단 앱이 있거나 제공 앱을 확정 못 하면 가린다.
 *  4) 위젯 위 좌표 제스처는 거부한다.
 */
object WidgetRules {
    private const val COCKTAIL_PACKAGE = "com.samsung.android.app.cocktailbarservice"

    /** 위젯 호스트(및 삼성 엣지 패널 호스트) 뷰 클래스 낱말(소문자). */
    private val HOST_CLASS_WORDS = listOf("widgethostview", "appwidget", "cocktail")

    fun isHostClass(className: String?): Boolean {
        val c = className?.lowercase() ?: return false
        return HOST_CLASS_WORDS.any { c.contains(it) }
    }

    private fun norm(pkg: String?): String = pkg?.trim()?.lowercase().orEmpty()

    /** 위젯이 들어올 수 있는 창: 런처·엣지 서비스·시스템 UI(잠금 화면 위젯 등). 일반 앱 창은 해당하지 않는다. */
    fun guardedWindow(pkg: String?): Boolean {
        val p = norm(pkg)
        return p.isNotEmpty() && (EdgeOverlay.isHost(p) || p == SystemProtection.SYSTEM_UI_PACKAGE)
    }

    /**
     * 위젯을 훑어 화면 가림·스크린샷 판정에 쓰는 창: 런처·엣지 서비스만. 시스템 UI 창(상태줄·알림창)은 노드 패키지가 알림을 보낸 앱으로 보일 수 있어
     * 여기서 가리면 정상 화면이 늘 가려질 수 있고, 알림창은 NoticeExposure가 따로 본다. 잠금 화면 위젯은 잠금 판정(locked)이 먼저 막는다.
     */
    fun scanWindow(pkg: String?): Boolean = EdgeOverlay.isHost(pkg)

    /** 보호 창 안에서 창 패키지와 다른 패키지의 노드인가. */
    fun isForeign(windowPkg: String?, nodePkg: String?): Boolean =
        guardedWindow(windowPkg) && norm(nodePkg).isNotEmpty() && norm(nodePkg) != norm(windowPkg)

    /**
     * 런처·엣지 서비스 창이 화면에 보이나 (0.2.7 M-18 a). 위젯 감지와 무관하게 쓴다. [frontToBack]은 앞(위)에서 뒤 순서의 조각 아닌 앱·런처 창: (런처·엣지 창인가, 영역).
     * 런처 창이 앞쪽 앱 창 하나에 거의(90% 이상) 가려져 있으면 안 보이는 것으로 본다(앱 앞에서는 창 목록에 런처가 남아 있어도 스크린샷을 막지 않는다). 면적을 모르면 보이는 것으로 본다.
     */
    fun launcherShowing(frontToBack: List<Pair<Boolean, Box>>): Boolean {
        frontToBack.forEachIndexed { i, (isLauncher, b) ->
            if (!isLauncher) return@forEachIndexed
            val area = b.width.toLong().coerceAtLeast(0) * b.height.toLong().coerceAtLeast(0)
            if (area <= 0L) return true
            val covered = frontToBack.take(i).any { (l, f) -> !l && overlapArea(f, b) * 10 >= area * 9 }
            if (!covered) return true
        }
        return false
    }

    private fun overlapArea(a: Box, b: Box): Long {
        val w = (minOf(a.right, b.right) - maxOf(a.left, b.left)).toLong()
        val h = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).toLong()
        return if (w <= 0 || h <= 0) 0L else w * h
    }

    /**
     * 런처·엣지 창 안 위젯 패키지 중 화면 **전체**를 가릴 것만 고른다(실기 보완 7): [hides]가 true인 패키지(금융 기본 목록·K8로 막힌 앱)뿐이다.
     * 그 밖의 위젯(허용 목록에 없을 뿐인 앱)은 하위 트리가 읽기에서 빠지는([skipSubtree]) 것으로 충분하다 - 홈 화면 전체를 막지 않는다.
     */
    fun hidingPackages(foreign: Collection<String>, hides: (String) -> Boolean): List<String> = foreign.filter(hides)

    /** 읽기에서 이 노드의 하위 트리를 통째로 빼야 하나. */
    fun skipSubtree(windowPkg: String?, nodeClass: String?, nodePkg: String?): Boolean =
        guardedWindow(windowPkg) && (isHostClass(nodeClass) || isForeign(windowPkg, nodePkg))

    /** 이 창에 위젯(또는 엣지 패널) 내용이 있나. 엣지 서비스 창이 조각이 아니라 열려 있으면 그 자체가 패널 내용이다. */
    fun hostPresent(windowPkg: String?, scan: WidgetScan): Boolean = scan.hostCount > 0 || norm(windowPkg) == COCKTAIL_PACKAGE

    /**
     * 스크린샷을 가릴까. 0.2.7 M-18 a: [launcherOrWidgetVisible]은 위젯 감지와 무관하게 "런처·엣지 서비스 창이 보이거나 위젯 호스트가 잡혔다"는 뜻이다
     * (위젯 노드가 FrameLayout·런처 패키지로 보여 감지가 빗나가도 새지 않게). [providers]는 설치된 위젯 제공 앱 패키지들, 못 읽었으면 null(= 확정 못 함 -> 가린다).
     */
    fun screenshotHidden(launcherOrWidgetVisible: Boolean, providers: List<String>?, isBlocked: (String) -> Boolean): Boolean =
        launcherOrWidgetVisible && (providers == null || providers.any(isBlocked))
}

/**
 * 런처·엣지 창 읽기 허용 목록 (0.2.7 M-18 b). 위젯 내용은 호스트 클래스·패키지로 알아보기 어려워(FrameLayout, 런처 패키지로 보일 수 있다) 거르는 방식이 새기 쉽다.
 * 그래서 런처·엣지 창에서는 아래만 읽는다. 그 밖의 글자·요소는 모두 버린다.
 *  1) 앱 아이콘 줄: 글자(또는 첫 조각)가 설치된 앱의 이름과 같다. 읽기에는 이름만 내보내(알림 개수 같은 꼬리는 버린다) 위젯 글이 섞이지 않는다.
 *     [labels]에는 막힌 앱의 이름도 넣는다: 이름은 보이고 내용과 조작만 막는다.
 *  2) 폴더 이름·검색창·페이지 표시: 뷰 아이디가 창 패키지 자신의 것이고 낱말(folder/search/finder/pageindicator)을 담은 노드, 검색창은 입력 칸도 해당. 페이지 표시는 글자 모양으로도 알아본다.
 *     위젯 화면은 위젯 제공 앱의 리소스 아이디를 달고 오므로 아이디가 창 패키지의 것인지 함께 본다. [실기 확인: One UI 홈의 실제 뷰 아이디]
 * [namesOnly]면(최근 앱 화면) 1)만 내보낸다.
 */
class LauncherAllow(labels: Collection<String>, private val namesOnly: Boolean = false) {
    private val labels: Set<String> = labels.map(::normLabel).filter { it.isNotEmpty() }.toSet()

    /** 읽기에 내보낼 글자. 허용하지 않는 노드면 null. [text]는 읽기가 만든 줄 글자(자기 글자, 없으면 안쪽 글자). */
    fun allowedText(windowPkg: String?, text: String, viewId: String?, editable: Boolean, ownText: String = text): String? {
        val t = text.trim()
        val pkg = windowPkg?.trim()?.lowercase().orEmpty()
        val id = viewId?.lowercase()
        val ownId = id != null && pkg.isNotEmpty() && id.startsWith("$pkg:id/")
        if (t.isNotEmpty()) {
            if (normLabel(t) in labels) return t
            val first = t.split(" / ", ",", "\n").first().trim()
            if (first.isNotEmpty() && normLabel(first) in labels) return first
            if (!namesOnly && PAGE_TEXT.containsMatchIn(t)) return ScreenTextFormatter.clip(t, 30)
        }
        if (namesOnly) return null
        // 0.2.8: 폴더·검색·페이지 표시 분기는 안쪽 글자를 모으지 않고 노드 자기 글자(text·contentDescription)만 내보낸다
        if (ownId && STRUCT_WORDS.any { id!!.contains(it) }) return ownText.trim().takeIf { it.isNotEmpty() }?.let { ScreenTextFormatter.clip(it, 40) }
        if (editable && ownId && id!!.contains("search")) return ScreenTextFormatter.clip(ownText.trim(), 40)
        return null
    }

    companion object {
        val EMPTY = LauncherAllow(emptyList())
        private val STRUCT_WORDS = listOf("folder", "search", "finder", "pageindicator", "page_indicator")
        private val PAGE_TEXT = Regex("""^(?:page\s*\d+\s*(?:of|/)\s*\d+|페이지\s*\d+\s*/\s*\d+)\s*$""", RegexOption.IGNORE_CASE)
        private val SPACES = Regex("""\s+""")
        fun normLabel(s: String): String = s.trim().lowercase().replace(SPACES, " ")
    }
}
