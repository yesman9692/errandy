package io.github.yesman9692.errandy.safety.tools.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.github.yesman9692.errandy.safety.StepDiag
import io.github.yesman9692.errandy.safety.access.Win

/** 마지막으로 읽은 화면의 요소 하나 (번호로 누르기 위해 노드를 쥐고 있는다) */
class Handle(
    val node: AccessibilityNodeInfo,
    val pkg: String,
    val windowId: Int,
    /** 폰이 읽은 글자(단추 글자). 비어 있으면 "글자 없는 단추" */
    val label: String,
    val model: ScreenNode,
    /** 0.2.21: 읽을 때 본 뷰 id·클래스·힌트·화면 사각형 - 낡은 노드를 같은 요소로 다시 잡을 때만 쓴다(5.18.3). PC로 보내지 않는다. */
    val viewId: String = "",
    val className: String = "",
    val hint: String = "",
    val bounds: Rect = Rect(),
) {
    fun facts(): NodeFacts = NodeFacts(viewId, className, if (model.editable) hint else label, bounds.left, bounds.top, bounds.right, bounds.bottom, model.editable)
}

/** 노드 하나의 재확인용 사실(순수 값 - 시험이 된다). [text]: 입력칸은 힌트, 그 밖은 읽은 글자. */
data class NodeFacts(val viewId: String, val className: String, val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val editable: Boolean)

/**
 * 낡은 요소를 같은 요소로 다시 잡는 규칙(0.2.21, 5.18.3). 보수적이다:
 *  - 위치가 절반 이상 겹쳐야 한다(작은 쪽 면적 기준).
 *  - 뷰 id가 둘 다 있으면 id와 클래스가 같아야 한다. 입력칸은 그걸로 충분하다(입력하면 글자가 반드시 달라지므로 글자는 보지 않는다).
 *  - 입력칸이 id가 없으면 힌트가 같고 비어 있지 않아야 한다. 그 밖의 요소는 id가 있어도 글자가 같아야 하고, id가 없으면 글자(비어 있지 않음)·클래스가 같아야 한다.
 *  - **이름도 id도 없는 노드는 위치만으로 다시 잡지 않는다.**
 */
object Refind {
    fun overlap(a: NodeFacts, b: NodeFacts): Double {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return 0.0
        val inter = w.toLong() * h
        val small = minOf(maxOf(0L, (a.right - a.left).toLong() * (a.bottom - a.top)), maxOf(0L, (b.right - b.left).toLong() * (b.bottom - b.top)))
        return if (small <= 0) 0.0 else inter.toDouble() / small
    }

    fun same(before: NodeFacts, cand: NodeFacts): Boolean {
        if (before.className.isEmpty() || before.className != cand.className) return false
        if (overlap(before, cand) < 0.5) return false
        val idBoth = before.viewId.isNotEmpty() && cand.viewId.isNotEmpty()
        if (before.editable) {
            if (!cand.editable) return false
            return if (idBoth) before.viewId == cand.viewId else before.viewId.isEmpty() && cand.viewId.isEmpty() && before.text.isNotBlank() && before.text == cand.text
        }
        if (before.text.isBlank() || before.text != cand.text) return false
        return if (idBoth) before.viewId == cand.viewId else before.viewId.isEmpty() && cand.viewId.isEmpty()
    }

    /** 후보가 정확히 하나일 때만 그 인덱스. 여럿이거나 없으면 null(모호하면 다시 읽게 한다). */
    fun unique(before: NodeFacts, cands: List<NodeFacts>): Int? {
        val hits = cands.indices.filter { same(before, cands[it]) }
        return if (hits.size == 1) hits[0] else null
    }
}

object SnapshotStore {
    @Volatile
    private var handles: List<Handle> = emptyList()

    fun replace(list: List<Handle>) { handles = list }
    fun get(index: Int): Handle? = handles.firstOrNull { it.model.index == index }
    fun models(): List<ScreenNode> = handles.map { it.model }
    fun clear() { handles = emptyList() }
}

class ElementHit(
    val node: AccessibilityNodeInfo,
    val clickTarget: AccessibilityNodeInfo?,
    val label: String,
    val resolved: Boolean,
    /** 창 루트가 아닌 실제 요소를 찾았는가 */
    val hasElement: Boolean,
    /** 홈 화면 위젯 호스트 안의 요소(H-3). 좌표 제스처는 이 위를 거부한다. */
    val inWidget: Boolean = false,
    /** 누르는 요소(없으면 맨 안쪽 요소)의 이름 조각들(5.4.1). 좌표 제스처는 경로 지점마다 이 값으로 이름을 판정한다. */
    val pieces: List<String> = emptyList(),
    /** 0.2.17 H-2: 누른 요소 자신·누를 수 있는 조상의 이름 묶음들(자기 글자 묶음과 안쪽 글자 묶음을 따로) - 하나라도 승인이면 승인. */
    val groups: List<List<String>> = emptyList(),
    /** 누르는 가지보다 위에 그려진 글 요소(눈에 보이는 이름). 이름 대조에도 쓴다. */
    val above: List<AccessibilityNodeInfo> = emptyList(),
    /** 그 점을 품은 다른 요소 전부(덮인 것 포함). 위험해 보이는 이름은 판정에 넣고, 자기 앱 검사는 이것까지 본다. */
    val rest: List<AccessibilityNodeInfo> = emptyList(),
    /** 18절: 어느 것이 위인지 가를 수 없다 - 자리를 누르지 않는다. */
    val unsure: Boolean = false,
    /** 18절: 한도 때문에 그 점을 다 못 봤다. */
    val cut: Boolean = false,
)

/** 이름 없는 단추의 위치·크기·id 힌트(순수 함수, 0.2.21 B4). id는 마지막 조각만(패키지 접두 제외). */
object PositionHint {
    fun of(l: Int, t: Int, r: Int, b: Int, viewId: String?): String {
        val id = viewId?.substringAfter(":id/", "")?.take(40).orEmpty()
        val sb = StringBuilder("pos(${(l + r) / 2},${(t + b) / 2}) ${r - l}x${b - t}")
        if (id.isNotEmpty()) sb.append(" id=").append(id)
        return sb.toString()
    }
}

object NodeReader {
    const val MAX_NODES = 400
    private const val MAX_DEPTH = 40
    const val CUT_NOTE = "(The screen is deeper or longer than what is listed here; some elements are missing. Scroll or take a screenshot.)"

    private fun depthLimit(inWeb: Boolean) = if (inWeb) WebReach.MAX_DEPTH else MAX_DEPTH

    private fun isWebView(n: AccessibilityNodeInfo) = n.className?.toString() == WebTap.WEBVIEW

    /** 크기가 있고 창 안에 걸치나. */
    private fun onScreen(n: AccessibilityNodeInfo, window: Rect): Boolean {
        val b = Rect().also { n.getBoundsInScreen(it) }
        return !b.isEmpty && Rect.intersects(b, window)
    }

    fun nodeText(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return ""
        val t = n.text?.toString()
        if (!t.isNullOrBlank()) return t
        val d = n.contentDescription?.toString()
        return if (!d.isNullOrBlank()) d else ""
    }

    private fun ownPieces(n: AccessibilityNodeInfo): List<String> {
        if (n.isPassword) return emptyList()
        return listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /**
     * 단추 이름 판정용 조각(5.4.1): 요소 자신의 글자(text)와 접근성 설명(contentDescription) - 둘이 같으면 하나. 자신에게 글자가 없으면 안쪽 자식 요소의 글자를 조각으로 모은다.
     * 조각을 이어 붙이지 않는다 - 판정은 조각마다 따로 한다. [nodeText]는 text가 있으면 설명을 버리므로 이름 판정에는 쓰지 않는다.
     */
    fun namePieces(n: AccessibilityNodeInfo): List<String> {
        val own = ownPieces(n)
        if (own.isNotEmpty()) return own
        val out = ArrayList<String>(8)
        collectPieces(n, 0, out)
        return out.distinct()
    }

    /** 0.2.17 H-2: 요소 자신의 글자 묶음과 안쪽 자식 글자 묶음을 따로 돌려준다(자기 글자가 있어도 안쪽 글자를 버리지 않는다). */
    fun nameGroups(n: AccessibilityNodeInfo): List<List<String>> {
        val kids = ArrayList<String>(8)
        collectPieces(n, 0, kids)
        return NameGroups.of(ownPieces(n), kids.distinct())
    }

    /** 짧게 누를 요소 [n]의 첫 이름과, 스위치·체크 칸이 들어 있는지. */
    fun openingPress(n: AccessibilityNodeInfo): OpeningPress {
        fun checkable(c: AccessibilityNodeInfo, depth: Int): Boolean = c.isCheckable || (depth < 6 && (0 until c.childCount).any { i -> c.getChild(i)?.let { checkable(it, depth + 1) } == true })
        return OpeningPress(nameGroups(n).flatten().firstOrNull(), checkable(n, 0))
    }

    private fun collectPieces(n: AccessibilityNodeInfo, depth: Int, out: MutableList<String>) {
        if (depth > 4 || out.size >= 12) return
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            if (WidgetRules.skipSubtree(n.packageName?.toString(), c.className?.toString(), c.packageName?.toString())) continue
            out += ownPieces(c)
            collectPieces(c, depth + 1, out)
            if (out.size >= 12) return
        }
    }

    /** 누르는 요소의 글자: 자기 글자, 없으면 안쪽 글자 몇 개를 이어 붙인다(목록 줄·단추 안의 글). */
    fun labelOf(n: AccessibilityNodeInfo): String {
        val own = nodeText(n)
        if (own.isNotEmpty()) return own
        val parts = ArrayList<String>(4)
        collectInner(n, 0, parts, null)
        return ScreenTextFormatter.clip(parts.joinToString(" / "), 80)
    }

    /** 19절: 이름 없는 누를 칸의 목록용 이름(따로 누를 수 있는 자식의 글은 뺀다). 남는 것이 없으면 빈 글. */
    fun listLabel(n: AccessibilityNodeInfo): String =
        ScreenTextFormatter.clip(InnerLabel.listParts(innerTree, n) { it.isClickable }.joinToString(" / "), 80)

    private val innerTree = object : InnerLabel.Tree<AccessibilityNodeInfo> {
        override fun count(n: AccessibilityNodeInfo) = n.childCount
        override fun child(n: AccessibilityNodeInfo, i: Int): AccessibilityNodeInfo? = n.getChild(i)
        override fun visible(n: AccessibilityNodeInfo) = n.isVisibleToUser
        // 위젯 호스트·창과 다른 패키지의 하위 트리는 글자도 모으지 않는다(H-3: 누를 칸 이름에 위젯 내용이 섞이지 않게)
        override fun skip(parent: AccessibilityNodeInfo, child: AccessibilityNodeInfo) =
            WidgetRules.skipSubtree(parent.packageName?.toString(), child.className?.toString(), child.packageName?.toString())
        override fun text(n: AccessibilityNodeInfo) = nodeText(n)
        override fun masked(n: AccessibilityNodeInfo) = OwnRules.isMaskedId(n.viewIdResourceName)
    }

    private fun collectInner(n: AccessibilityNodeInfo, depth: Int, out: MutableList<String>, consumed: MutableSet<AccessibilityNodeInfo>?) =
        InnerLabel.collect(innerTree, n, depth, out, consumed)

    /** 대상 창들의 요소를 훑어 번호를 매긴다. 번호는 다음 읽기 전까지 유효. */
    fun build(targets: List<Win>, appLabel: (String?) -> String, launcherAllow: LauncherAllow? = null, redact: ((String) -> String)? = null): Pair<List<Handle>, String> {
        val handles = ArrayList<Handle>()
        var cut = false // 깊이·개수 한도 때문에 다 못 읽었다
        val sb = StringBuilder()
        sb.append(ScreenTextFormatter.LEGEND).append('\n')
        var counter = 0
        for (w in targets) {
            val root = w.root ?: continue
            val pkg = w.pkg ?: continue
            val nodes = ArrayList<ScreenNode>()
            val consumed = HashSet<AccessibilityNodeInfo>()
            // 0.2.7 M-18 b: 런처·엣지 창은 허용 목록(앱 아이콘 줄·폴더·페이지 표시·검색창)만 읽는다
            val allow: LauncherAllow? = if (WidgetRules.scanWindow(pkg)) (launcherAllow ?: LauncherAllow.EMPTY) else null
            val passing = WebReach.Passing()
            val diag = IntArray(3) // 18절 확인용(debug 로그): 웹 칸 수, 그중 안 보임, 그중 크기 없음
            fun walk(n: AccessibilityNodeInfo, depth: Int, inWeb: Boolean) {
                if (depth > depthLimit(inWeb) || counter >= MAX_NODES) { cut = true; return }
                val visible = n.isVisibleToUser
                val hasArea = !inWeb || n.isCheckable || onScreen(n, w.bounds) // 모양을 따로 그리는 웹 체크 칸은 크기 0일 수 있다
                if (inWeb) { diag[0]++; if (!visible) diag[1]++; if (!hasArea) diag[2]++ }
                if (!passing.enter(visible, inWeb)) { if (inWeb) cut = true; return } // 웹에서 못 들어가는 것은 한도뿐: 빠졌다고 알린다
                val webBelow = inWeb || isWebView(n)
                if (!WebReach.shown(visible, inWeb, hasArea)) {
                    if (WidgetRules.skipSubtree(pkg, n.className?.toString(), n.packageName?.toString())) return
                    for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1, webBelow) }
                    return
                }
                if (EdgeOverlay.isEdgePanelLabel(pkg, nodeText(n))) return // 엣지 패널 손잡이는 읽을 내용이 아니다(0.2.5)
                if (WidgetRules.skipSubtree(pkg, n.className?.toString(), n.packageName?.toString())) return // 위젯·타 패키지 하위 트리는 읽지 않는다(0.2.6 H-3)
                val clickable = n.isClickable
                val own = nodeText(n)
                val interesting = own.isNotEmpty() || clickable || n.isLongClickable || n.isEditable || n.isScrollable || n.isCheckable
                if (interesting && !(n in consumed && !clickable && !n.isEditable)) {
                    var text = own
                    if (text.isEmpty() && (clickable || n.isCheckable)) {
                        val parts = ArrayList<String>(4)
                        collectInner(n, 0, parts, consumed)
                        text = ScreenTextFormatter.clip(parts.joinToString(" / "), 80)
                    }
                    if (text.isEmpty() && n.isEditable && !n.isPassword) text = n.hintText?.toString()?.let { "(hint) $it" }.orEmpty()
                    // 0.2.21 D19: 차단 앱 목록 화면의 줄은 글자·체크 상태를 가린다(앱 이름이 PC로 새지 않게)
                    // 19절: 목록에 보이는 이름만 다르게 짓는다. [rawText](재확인·승인 쪽)는 그대로. 설정·런처·자기 앱 화면은 바꾸지 않는다
                    val listName = if (own.isEmpty() && clickable && allow == null && pkg != SystemProtection.OWN_PACKAGE && !LaunchSurfaces.isSettingsLike(pkg)) listLabel(n) else ""
                    val ownMasked = NodeMasking.shouldMask(pkg == SystemProtection.OWN_PACKAGE, pkg == SystemProtection.OWN_PACKAGE && OwnGuard.isMasked(n))
                    val rawText = text // 누르기 때 화면 변화 확인·위험 낱말 판정용(PC로 보내지 않는 값). 가리기 전 값이어야 낡음 확인이 같은 요소로 본다
                    if (ownMasked) text = OwnUi.MASKED_TEXT else if (listName.isNotEmpty()) text = listName
                    // 19절: 줄 이름에서 뺀 글이 목록에서 아예 사라지지 않게, 따로 누를 수 있는 자식 아래의 글은 먹은 것으로 치지 않는다
                    if (!ownMasked && listName.isNotEmpty()) InnerLabel.belowSeparate(innerTree, n, { it.isClickable }, consumed::remove)
                    var keep = true
                    if (allow != null) { // 허용 목록에 없는 노드는 번호를 주지 않고 버린다(자식은 계속 훑는다)
                        val ok = allow.allowedText(pkg, text, n.viewIdResourceName, n.isEditable && !n.isPassword, own)
                        if (ok == null) keep = false else text = ok
                    }
                    if (keep) {
                        val model = ScreenNode(
                            index = counter,
                            kind = ScreenTextFormatter.kindOf(n.className?.toString(), n.isEditable, clickable, n.isCheckable, n.isScrollable),
                            text = if (redact != null && !n.isPassword && !ownMasked) redact(text) else text,
                            clickable = clickable,
                            longClickable = n.isLongClickable,
                            scrollable = n.isScrollable,
                            editable = n.isEditable,
                            password = n.isPassword,
                            checked = if (n.isCheckable && !ownMasked) n.isChecked else null,
                            enabled = n.isEnabled,
                            hint = if (text.isEmpty() && !n.isPassword && (clickable || n.isCheckable)) {
                                val b = Rect().also { n.getBoundsInScreen(it) }
                                PositionHint.of(b.left, b.top, b.right, b.bottom, n.viewIdResourceName)
                            } else "",
                        )
                        nodes += model
                        handles += Handle(n, pkg, w.id, if (n.isPassword) "" else rawText, model,
                            n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), if (n.isPassword) "" else n.hintText?.toString().orEmpty(),
                            Rect().also { n.getBoundsInScreen(it) })
                        counter++
                    }
                }
                for (i in 0 until n.childCount) {
                    val c = n.getChild(i) ?: continue
                    walk(c, depth + 1, webBelow)
                }
            }
            walk(root, 0, false)
            io.github.yesman9692.errandy.safety.ReadDiag.web(diag[0], diag[1], diag[2], nodes.size)
            if (nodes.isEmpty() && EdgeOverlay.isHost(pkg)) continue // 엣지 노드만 걸러져 빈 런처 창이면 머리글도 내지 않는다
            sb.append(ScreenTextFormatter.window("App: ${appLabel(pkg)}", nodes))
        }
        if (cut) sb.append(CUT_NOTE).append('\n')
        return handles to sb.toString()
    }

    /** 창 안의 보이는 노드와 그 사실(재탐색용, 최대 [MAX_NODES]개). 비밀번호 칸은 글자·힌트를 비운다. */
    fun candidates(win: Win): Pair<List<AccessibilityNodeInfo>, List<NodeFacts>> = StepDiag.time("refind") { candidatesWalk(win) }

    private fun candidatesWalk(win: Win): Pair<List<AccessibilityNodeInfo>, List<NodeFacts>> {
        val root = win.root ?: return emptyList<AccessibilityNodeInfo>() to emptyList()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val facts = ArrayList<NodeFacts>()
        val r = Rect()
        val passing = WebReach.Passing()
        fun walk(n: AccessibilityNodeInfo, depth: Int, inWeb: Boolean) {
            if (depth > depthLimit(inWeb) || nodes.size >= MAX_NODES) return
            val visible = n.isVisibleToUser
            if (!passing.enter(visible, inWeb)) return
            if (WidgetRules.skipSubtree(win.pkg, n.className?.toString(), n.packageName?.toString())) return
            if (WebReach.shown(visible, inWeb, !inWeb || n.isCheckable || onScreen(n, win.bounds))) {
                n.getBoundsInScreen(r)
                val pw = n.isPassword
                val text = if (n.isEditable) (if (pw) "" else n.hintText?.toString().orEmpty()) else if (pw) "" else nodeText(n).ifEmpty { labelOf(n) }
                nodes += n
                facts += NodeFacts(n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), text, r.left, r.top, r.right, r.bottom, n.isEditable)
            }
            val webBelow = inWeb || isWebView(n)
            for (i in 0 until n.childCount) { n.getChild(i)?.let { walk(it, depth + 1, webBelow) } }
        }
        walk(root, 0, false)
        return nodes to facts
    }

    /** 19절: 고른 요소의 칸([target])에 걸친 남의 칸([WebReach.others]). [around]는 [activated]의 칸. */
    internal fun othersOver(win: Win, activated: AccessibilityNodeInfo, target: Box, around: Box, kids: MutableMap<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>): WebReach.Others =
        StepDiag.time("others") {
            val root = win.root ?: return@time WebReach.Others(emptyList(), true)
            val r = Rect()
            WebReach.others(
                root, activated, generateSequence(activated.parent) { it.parent }.take(64).toHashSet(), target, around,
                children = { n -> kids.getOrPut(n) { (0 until n.childCount).mapNotNull { n.getChild(it) } } },
                isWeb = ::isWebView,
                visible = { it.isVisibleToUser },
                box = { it.getBoundsInScreen(r); Box(r.left, r.top, r.right, r.bottom) },
                skip = { WidgetRules.skipSubtree(win.pkg, it.className?.toString(), it.packageName?.toString()) },
                clickable = { it.isClickable },
                named = { ownPieces(it).isNotEmpty() },
                maxDepth = MAX_DEPTH,
            )
        }

    /** 좌표에서 눌림을 받을 요소와 그 위쪽의 누를 수 있는 요소. 겹친 형제를 모두 살핀다([PointPick]). */
    fun elementAt(
        win: Win, x: Int, y: Int, strict: Boolean = false, coordinate: Boolean = false,
        /** 한 번의 판정(같은 순간) 안에서만 나눠 쓰는 자식 목록. 누르기 직전·돈 확인처럼 새로 봐야 하는 판정은 새로 만든다. */
        kids: MutableMap<AccessibilityNodeInfo, List<AccessibilityNodeInfo>> = HashMap(),
        maxPassed: Int = WebReach.MAX_PASSED,
        cutAnywhere: Boolean = false,
    ): ElementHit? = StepDiag.time("point") { hitAt(win, x, y, strict, coordinate, kids, maxPassed, cutAnywhere) }

    /** 27절 B: 그 점을 스스로 품고 보이는 웹 요소 전부([nodes])와 한도에 걸렸는지([cut]). */
    class WebAt(val nodes: List<AccessibilityNodeInfo>, val cut: Boolean)

    /** 그 점이 웹 화면 위가 아니면 null. 지나가며 끝까지 훑는다(바깥 칸이 점을 품지 않아도). */
    fun webAt(win: Win, x: Int, y: Int, kids: MutableMap<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>): WebAt? = StepDiag.time("web-point") {
        val root = win.root ?: return@time null
        val tree = pointTree(win, root, x, y, true, kids, WebReach.MAX_PASSED, false)
        PointPick.underWeb(tree.root, ::isWebView)?.let { WebAt(it, tree.cut) }
    }

    private fun pointTree(
        win: Win, root: AccessibilityNodeInfo, x: Int, y: Int, passThrough: Boolean,
        kids: MutableMap<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>, maxPassed: Int, cutAnywhere: Boolean,
    ): WebReach.At<AccessibilityNodeInfo> {
        val r = Rect()
        return WebReach.at(
            root,
            children = { n -> kids.getOrPut(n) { (0 until n.childCount).mapNotNull { n.getChild(it) } } },
            isWeb = ::isWebView,
            visible = { it.isVisibleToUser },
            contains = { it.getBoundsInScreen(r); r.contains(x, y) },
            skip = { WidgetRules.skipSubtree(win.pkg, it.className?.toString(), it.packageName?.toString()) },
            drawingOrder = { it.drawingOrder },
            actionable = { it.isClickable || it.isLongClickable || it.isEditable || it.isCheckable },
            hasText = { ownPieces(it).isNotEmpty() },
            maxDepth = MAX_DEPTH, maxNodes = MAX_NODES, passThrough = passThrough, maxPassed = maxPassed, cutAnywhere = cutAnywhere,
        ).also { if (passThrough) StepDiag.mark("walk ${it.tally}") }
    }

    private fun hitAt(
        win: Win, x: Int, y: Int, strict: Boolean, coordinate: Boolean,
        kids: MutableMap<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        maxPassed: Int,
        cutAnywhere: Boolean,
    ): ElementHit? {
        val root = win.root ?: return null
        fun scan(passThrough: Boolean) = pointTree(win, root, x, y, passThrough, kids, maxPassed, cutAnywhere)
        val found = WebReach.choose(strict, { scan(false) }, { scan(true) }, { it.isClickable }, coordinate) { a -> WebReach.unsure(a, { it.isClickable }, { it.parent }) }
        val inWidget = found.inWidget
        val pick = PointPick.pick(found.root)
        val best = pick.path.last()
        val bestClick = pick.path.lastOrNull { it.isClickable }
        val aboveText = if (inWidget) emptyList() else pick.above.flatMap { ownPieces(it) }.distinct()
        val label = if (inWidget) "" else labelOf(bestClick ?: best).ifEmpty { labelOf(best) }.ifEmpty { ScreenTextFormatter.clip(aboveText.joinToString(" / "), 80) }
        val hasEl = best !== root
        val resolved = hasEl && (bestClick != null || label.isNotEmpty() || best.isEditable)
        val pieces = if (inWidget || !hasEl) emptyList() else namePieces(bestClick ?: best).ifEmpty { namePieces(best) }.ifEmpty { aboveText }
        val own = if (inWidget || !hasEl) emptyList() else NameGroups.merge(nameGroups(best), nameGroups(bestClick ?: best))
        val groups = if (aboveText.isEmpty()) own else NameGroups.merge(own, listOf(aboveText))
        // 18절: 어느 것이 위인지 모르면 자리를 누르지 않는다
        val unsure = WebReach.unsure(found, { it.isClickable }, { it.parent }, strict)
        return ElementHit(best, bestClick, label, resolved, hasEl, inWidget, pieces, groups, pick.above, pick.rest, unsure, found.cut)
    }

    /**
     * 창 화면 지문: 보이는 글자 노드의 (글자, 위치) 목록(최대 [MAX_NODES]개). 스크롤이 실제로 화면을 바꿨는지 비교한다(0.2.7).
     * 비밀번호 칸은 글자가 비어 빠진다. 런처·엣지 창은 읽기와 같은 위젯·타 패키지 하위 트리 건너뛰기를 따른다. 루트를 못 읽으면 null(모름).
     */
    fun signature(
        win: Win,
        /** 누른 뒤 "바뀌었나"만 볼 때의 앞 지문. 처음 다른 글에서 멈춘다(돌려주는 목록은 그것만으로 [before]와 다르다). */
        before: List<NodeSig>? = null,
    ): List<NodeSig>? = StepDiag.time("sig") { signatureWalk(win, before) }

    private fun signatureWalk(win: Win, before: List<NodeSig>?): List<NodeSig>? {
        val root = win.root ?: return null
        val out = ArrayList<NodeSig>()
        val r = Rect()
        val passing = WebReach.Passing()
        var seen = 0
        var differs = false
        fun walk(n: AccessibilityNodeInfo, depth: Int, inWeb: Boolean) {
            if (differs || depth > depthLimit(inWeb) || out.size >= MAX_NODES) return
            seen++
            val visible = n.isVisibleToUser
            if (!passing.enter(visible, inWeb)) return
            if (WidgetRules.skipSubtree(win.pkg, n.className?.toString(), n.packageName?.toString())) return
            val t = nodeText(n)
            if (t.isNotEmpty() && WebReach.shown(visible, inWeb, !inWeb || onScreen(n, win.bounds))) { n.getBoundsInScreen(r); out += NodeSig(t, r.left, r.top, r.right, r.bottom); differs = ScrollMotion.differsAt(before, out) }
            val webBelow = inWeb || isWebView(n)
            for (i in 0 until n.childCount) { if (differs) return; n.getChild(i)?.let { walk(it, depth + 1, webBelow) } }
        }
        walk(root, 0, false)
        StepDiag.mark("sig nodes=$seen out=${out.size} early=$differs")
        return out
    }

    /** 런처 창의 노드 모양(최근 앱 판정·진단용). 보이는 노드만, 위젯·타 패키지 하위 트리는 건너뛰고, 최대 [cap]개. 글자는 담지 않는다. */
    fun shapeNodes(win: Win, cap: Int = 200): List<ShapeNode> {
        val root = win.root ?: return emptyList()
        val out = ArrayList<ShapeNode>()
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH || out.size >= cap || !n.isVisibleToUser) return
            if (WidgetRules.skipSubtree(win.pkg, n.className?.toString(), n.packageName?.toString())) return
            n.getBoundsInScreen(r)
            if (!r.isEmpty) out += ShapeNode(n.className?.toString().orEmpty(), n.viewIdResourceName.orEmpty(), r.width(), r.height(), r.left, n.isClickable, nodeText(n).isNotEmpty())
            for (i in 0 until n.childCount) { n.getChild(i)?.let { walk(it, depth + 1) } }
        }
        walk(root, 0)
        return out
    }

    /**
     * 설정 계열 화면의 글자 없는 요소(스위치 등)의 같은 줄 글자(0.2.9 L-17, 0.2.10 L-24). 줄은 [LaunchSurfaces.rowTexts]가 고른다 - 다른 줄의 글자까지 섞지 않는다.
     * 줄의 자기 글자와 형제들의 글자를 모은다. 비밀번호 칸은 뺀다.
     */
    fun rowLabel(n: AccessibilityNodeInfo): String = ScreenTextFormatter.clip(LaunchSurfaces.rowTexts(n, rowTree).distinct().joinToString(" / "), 120)

    /** 설정 계열 화면에서 [n]을 누를 때 함께 볼 같은 줄의 글. 볼 것이 없으면 빈 목록. */
    fun rowNames(n: AccessibilityNodeInfo?, label: String, win: Win?): List<String> {
        if (n == null || win == null || !LaunchSurfaces.isSettingsLike(win.pkg)) return emptyList()
        val r = Rect().also { n.getBoundsInScreen(it) }
        val checkable = n.isCheckable || (0 until n.childCount).any { n.getChild(it)?.isCheckable == true }
        return if (LaunchSurfaces.needsRow(label, checkable, r.width(), win.bounds.width())) listOf(rowLabel(n)).filter { it.isNotEmpty() } else emptyList()
    }

    private val rowTree = object : LaunchSurfaces.RowTree<AccessibilityNodeInfo> {
        override fun parent(n: AccessibilityNodeInfo): AccessibilityNodeInfo? = n.parent
        override fun children(n: AccessibilityNodeInfo) = (0 until n.childCount).mapNotNull { n.getChild(it) }
        override fun clickable(n: AccessibilityNodeInfo) = n.isClickable
        override fun checkable(n: AccessibilityNodeInfo) = n.isCheckable
        override fun scrolls(n: AccessibilityNodeInfo) = n.isScrollable
        override fun span(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }.let { it.top to it.bottom }
        override fun own(n: AccessibilityNodeInfo) = nodeText(n)
        override fun texts(n: AccessibilityNodeInfo): List<String> {
            if (!n.isVisibleToUser) return emptyList()
            if (OwnRules.isMaskedId(n.viewIdResourceName)) return listOf(OwnUi.MASKED_TEXT) // 가린 줄의 글은 같은 줄 이름에도 섞지 않는다(검수 M-3)
            return nodeText(n).takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: ArrayList<String>().also { collectInner(n, 0, it, null) }
        }
    }

    /** 가로로 스크롤하는 동작(왼쪽·오른쪽)을 가진 요소인가(0.2.8 M-12). */
    fun scrollsHorizontally(n: AccessibilityNodeInfo): Boolean {
        if (!n.isScrollable) return false
        val ids = n.actionList.map { it.id }.toSet()
        val horizontal = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id in ids || AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id in ids
        if (!horizontal) return false
        val vertical = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id in ids || AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id in ids
        if (!vertical) return true
        // 0.2.12: 세로 목록도 네 방향 동작을 다 내놓는 경우가 있다(삼성 목록) -> 보이는 자식들이 가로로 늘어서 있을 때만 가로 스크롤로 본다
        val r = Rect()
        val boxes = ArrayList<Box>()
        for (i in 0 until minOf(n.childCount, 12)) {
            val c = n.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            c.getBoundsInScreen(r)
            if (!r.isEmpty) boxes += Box(r.left, r.top, r.right, r.bottom)
        }
        return ScrollLayout.horizontal(boxes)
    }

    /** 가장 큰 스크롤 가능한 요소. [horizontal]이면 가로로 스크롤하는 요소만. */
    fun findScrollable(root: AccessibilityNodeInfo, horizontal: Boolean = false): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH) return
            if (n.isScrollable && n.isVisibleToUser && (!horizontal || scrollsHorizontally(n))) {
                n.getBoundsInScreen(r)
                val a = r.width().toLong() * r.height()
                if (a > bestArea) { best = n; bestArea = a }
            }
            for (i in 0 until n.childCount) { n.getChild(i)?.let { walk(it, depth + 1) } }
        }
        walk(root, 0)
        return best
    }
}

/** 이름 묶음 조립(순수 함수 - 시험이 된다). */
object NameGroups {
    fun of(own: List<String>, kids: List<String>): List<List<String>> = listOf(own, kids).filter { it.isNotEmpty() }
    fun merge(vararg gs: List<List<String>>): List<List<String>> = gs.flatMap { it }.distinct()
}

/** 대체 좌표 누르기 판정(순수 함수): 그 점의 맨 위 요소의 조상 사슬에 고른 요소가 있을 때만 허용한다. */
object FallbackTap {
    fun <T> allowed(hitChain: List<T>, selected: T): Boolean = hitChain.any { it == selected }

    /** 0.2.21 H-1: Errandy 자기 창에서는 그 점의 요소가 고른 노드 자신일 때만 대체 누르기를 허용한다(하위의 가린 줄·사람 전용 단추를 끌어 누르지 않게). */
    fun <T> allowedFor(own: Boolean, hitChain: List<T>, hitNode: T, selected: T): Boolean =
        if (own) hitNode == selected else allowed(hitChain, selected)

    /** 그 점의 요소가 고른 노드 자신이면 합친 묶음, 그 하위의 다른 요소면 그 요소 자신의 묶음만(고른 노드의 글자를 빌리지 않는다). */
    fun groupsFor(sameNode: Boolean, merged: List<List<String>>, hitGroups: List<List<String>>): List<List<String>> = if (sameNode) merged else hitGroups
}
