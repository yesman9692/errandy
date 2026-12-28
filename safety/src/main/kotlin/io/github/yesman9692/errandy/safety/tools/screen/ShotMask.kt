package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 스크린샷에서 검게 칠할 영역 (0.2.7 C-1·M-2). 사진에는 읽기 도구가 못 보는 창이 찍힌다. 합친 사각형으로 자르는 것만으로는 부족하다
 * (Claude 앱 팝업·분할 경계를 넘는 떠 있는 창이 자를 영역을 덮을 수 있다). 그래서 Claude 앱·우리 앱 창 전부와 키보드 창(최근 복사 칩에 계좌번호·인증번호가 보일 수 있다)을 칠한다.
 */
object ShotMask {
    /** [wins]는 (패키지, 영역). Claude 앱·우리 앱의 창과 키보드 영역을 돌려준다(조각 창 포함 - 작아도 칠한다). */
    fun maskBoxes(wins: List<Pair<String?, Box>>, ime: List<Box>): List<Box> =
        (wins.filter { (pkg, _) -> ClaudeApp.isClaude(pkg) || pkg == SystemProtection.OWN_PACKAGE }.map { it.second } + ime).distinct()

    const val IME_MIN_NODES = 10

    /**
     * 키보드 칠할 영역 (0.2.12). 접근성 창 사각형(getBoundsInScreen, 0.2.7 방식)이 하한이다. getRegionInScreen은 쓰지 않는다 -
     * 0.2.9~0.2.11에서 그 영역과의 합집합이 화면 전체를 칠했다(키보드가 닫힌 뒤에도). 키보드가 실제로 안 보이는 경우는 칠하지 않는다(null):
     *  - 사각형이 비었거나 화면 밖(창이 남아 있을 뿐 보이지 않음)
     *  - 가는 세로 띠(너비 40% 미만이면서 높이 50% 초과): 키보드가 아니다
     *  - 화면 높이의 85% 넘는 큰 사각형(frame이 화면 거의 전체로 잡히는 경우): 보이는 노드가 [IME_MIN_NODES]개 미만이면 보일 키가 없으니 칠하지 않고,
     *    충분하면 사각형 전체가 아니라 "보이는 노드 맨 위 − [marginPx]"부터 아래까지만 칠한다.
     * 그 밖에 하단 일부 영역(보통의 키보드)은 사각형 전체를 칠한다 - 판단이 애매하면 칠하는 쪽이다. 보이는 노드가 창 위쪽보다 위에 있으면(후보 줄 등) 그 맨 위에서 [marginPx]만큼 위까지 넓힌다.
     */
    /**
     * 키보드 창 노드들의 (보이는 노드 수, 맨 위 y)를 센다(0.2.13 실측 반영). 키보드 창 높이의 50% 이상을 덮는 노드(창 루트·컨테이너)는 뺀다 -
     * 그런 노드가 맨 위를 정하면 창 위쪽(예: y=127)이 맨 위가 되어 "맨 위 − 64dp"가 0이 되고 화면 전체를 칠했다(0.2.12 실측).
     * 키·후보 줄·칩처럼 작은 노드만 세고, 화면 안에 보이는(높이 > 0) 것만 센다. 작은 노드가 없으면 (0, null) - 호출 쪽이 M-23 (b)·(c)를 따른다.
     */
    fun smallNodeStats(nodes: List<Box>, windowHeight: Int, displayW: Int, displayH: Int): Pair<Int, Int?> {
        var count = 0; var top: Int? = null
        for (n in nodes) {
            val h = n.bottom - n.top; val w = n.right - n.left
            if (h <= 0 || w <= 0) continue
            if (displayW > 0 && displayH > 0 && (n.bottom <= 0 || n.right <= 0 || n.top >= displayH || n.left >= displayW)) continue
            if (windowHeight > 0 && h * 2 >= windowHeight) continue // 창 높이의 50% 이상: 루트·컨테이너
            count++; top = if (top == null) n.top else minOf(top, n.top)
        }
        return count to top
    }

    /** 키보드 창 노드 하나의 영역과 잎(자식 없음) 여부. */
    data class NodeBox(val box: Box, val leaf: Boolean)

    /**
     * 0.2.14 L-41(보수적): 맨 위 계산에서 "자식이 있는 노드 중 창 위쪽 10% 안에 붙은 것"만 뺀다. 그런 컨테이너·그룹이 창 위쪽(예: y=127 근처)에 걸쳐 맨 위를 끌어올린다.
     * 후보 줄·툴바·클립보드 칩 줄은 가려야 하는 영역이므로 잎 노드인지와 상관없이 그대로 센다 - 윗경계가 내려가 툴바가 드러나는 일이 없게 한다(0.2.13 실측: 약 198px 더 칠해 첫 줄이 안 보임, 줄이면 안 된다).
     * 빼고 나면 작은 노드가 하나도 안 남으면 모든 작은 노드로 계산한다.
     */
    fun smallNodeStatsConservative(nodes: List<NodeBox>, windowTop: Int, windowHeight: Int, displayW: Int, displayH: Int): Pair<Int, Int?> {
        val topBand = windowTop + windowHeight / 10
        val kept = nodes.filter { n -> n.leaf || n.box.top >= topBand }.map { it.box }
        val r = smallNodeStats(kept, windowHeight, displayW, displayH)
        return if (r.first > 0) r else smallNodeStats(nodes.map { it.box }, windowHeight, displayW, displayH)
    }

    /** 키보드 창이 새로 나타났거나 크기가 바뀐 이벤트의 유효 시간(0.2.14 L-40). */
    const val IME_EVENT_WINDOW_MS = 5_000L

    /** (b) 아래 띠 칠하기를 해도 되나: 편집 칸이 입력 포커스를 가졌고 직전 [IME_EVENT_WINDOW_MS] 안에 키보드 창 나타남·크기 변경 이벤트가 있었을 때만. 이벤트가 없으면 (c)로 간다. */
    fun fallbackBandAllowed(editFocus: Boolean, lastImeEventAt: Long, now: Long): Boolean =
        editFocus && lastImeEventAt > 0L && now - lastImeEventAt in 0..IME_EVENT_WINDOW_MS

    /** 키보드 칠하기 판정 결과: [box]는 칠할 영역(없으면 null), [unknown]은 키보드가 열려 있는지 알 수 없어 칠하지 않은 경우(masked에 keyboard_unknown으로 알린다). */
    data class ImePaint(val box: Box?, val unknown: Boolean = false)

    /** 키보드 화면 아래쪽 띠 비율(%) - 보이는 노드가 없는데 입력 포커스 편집 칸이 있을 때(0.2.13 M-23 b). */
    const val IME_FALLBACK_BAND_PERCENT = 45

    fun imeBoxOrNull(window: Box, displayW: Int, displayH: Int, nodeCount: Int, nodesTop: Int?, marginPx: Int): Box? =
        imeDecision(window, displayW, displayH, nodeCount, nodesTop, marginPx, editFocus = false).box

    /**
     * 0.2.13 M-23: 85% 초과(frame이 화면 거의 전체) 분기의 열림 판정을 바꿨다. 클립보드 패널·이모지·음성·필기처럼 노드가 적은 키보드 화면이 덜 칠해지지 않게:
     *  (a) 보이는(화면 안, 높이 > 0) 노드가 1개 이상이면 "노드 맨 위 − [marginPx]"부터 아래를 칠한다.
     *  (b) 보이는 노드가 0개여도 대상 창에 입력 포커스를 가진 편집 칸이 있으면([editFocus]) 화면 아래 [IME_FALLBACK_BAND_PERCENT]% 띠를 칠한다.
     *  (c) 그 밖에만 칠하지 않고 [ImePaint.unknown]으로 알린다.
     * 85% 이하(창 사각형 그대로) 분기와 빈 사각형·화면 밖·가는 세로 띠(키보드 아님)는 0.2.12와 같다.
     */
    fun imeDecision(window: Box, displayW: Int, displayH: Int, nodeCount: Int, nodesTop: Int?, marginPx: Int, editFocus: Boolean): ImePaint {
        val w = window.right - window.left; val h = window.bottom - window.top
        if (w <= 0 || h <= 0) return ImePaint(null)
        if (displayW > 0 && displayH > 0) {
            if (window.right <= 0 || window.bottom <= 0 || window.left >= displayW || window.top >= displayH) return ImePaint(null)
            if (w.toLong() * 100 < displayW.toLong() * 40 && h.toLong() * 100 > displayH.toLong() * 50) return ImePaint(null)
            if (h.toLong() * 100 > displayH.toLong() * 85) {
                if (nodeCount >= 1 && nodesTop != null) return ImePaint(Box(window.left, (nodesTop - marginPx).coerceIn(window.top, window.bottom), window.right, window.bottom))
                if (editFocus) return ImePaint(Box(window.left, maxOf(window.top, displayH - displayH * IME_FALLBACK_BAND_PERCENT / 100), window.right, window.bottom))
                return ImePaint(null, unknown = true)
            }
        }
        // 0.2.15: 창 사각형 그대로 쓰는 분기도 위쪽에 [marginPx](64dp) 여유를 둔다 - 실측에서 화면 재배치 뒤 키보드 위 여유가 19px까지 줄었다(24px 고정 여유로는 모자랐다).
        val base = (window.top - marginPx).coerceAtLeast(0)
        val t = if (nodesTop != null && nodeCount >= IME_MIN_NODES && nodesTop < window.top) minOf(base, (nodesTop - marginPx).coerceAtLeast(0)) else base
        return ImePaint(Box(window.left, t, window.right, window.bottom))
    }

    /**
     * (옛) 키보드 칠할 영역 (0.2.10). 0.2.8은 "보이는 노드 맨 위 − 48px"로 줄여 첫 줄 키 윗부분이 약 26px 덜 칠해졌다.
     * 그래서 하한을 고정한다: 결과는 언제나 창 사각형([window], 0.2.7 방식) 전체를 덮는다 - 위쪽 경계가 창 사각형 위쪽보다 아래로 내려가지 않는다.
     * 실제 영역([region], API 33+ getRegionInScreen)과 보이는 노드의 맨 위에서 [marginPx] 위까지는 창 사각형 밖이어도 더 넓힌다(candidates·툴바가 창 위에 붙는 경우).
     * 즉 합집합이다 - 어떤 입력으로도 0.2.7보다 덜 칠하지 않는다.
     */
    fun imeBox(window: Box, region: Box?, nodesTop: Int?, marginPx: Int): Box {
        var l = window.left; var t = window.top; var r = window.right; var b = window.bottom
        if (region != null && region.right > region.left && region.bottom > region.top) {
            l = minOf(l, region.left); t = minOf(t, region.top); r = maxOf(r, region.right); b = maxOf(b, region.bottom)
        }
        if (nodesTop != null) t = minOf(t, nodesTop - marginPx)
        return Box(l, t, r, b)
    }

    /** 칠할 사각형에 두는 여유(화면 픽셀, 0.2.8 M-10). 창 그림자·애니메이션·반올림으로 가장자리가 비치는 것을 막는다. */
    const val PAD_PX = 24

    /** 화면 좌표 -> 사진 픽셀 좌표(사진과 화면의 크기 비율대로). [displayW]·[displayH]는 실제 화면 크기여야 한다. [padPx]만큼 넓힌 뒤 사진 밖으로 나가지 않게 자른다. 빈 영역은 뺀다. */
    fun scale(boxes: List<Box>, displayW: Int, displayH: Int, bmpW: Int, bmpH: Int, padPx: Int = 0): List<Box> {
        if (displayW <= 0 || displayH <= 0) return emptyList()
        val sx = bmpW.toFloat() / displayW
        val sy = bmpH.toFloat() / displayH
        return boxes.filter { it.right > it.left && it.bottom > it.top }.map { Box(it.left - padPx, it.top - padPx, it.right + padPx, it.bottom + padPx) }.mapNotNull { b ->
            val l = Math.floor(b.left * sx.toDouble()).toInt().coerceIn(0, bmpW)
            val t = Math.floor(b.top * sy.toDouble()).toInt().coerceIn(0, bmpH)
            val r = Math.ceil(b.right * sx.toDouble()).toInt().coerceIn(0, bmpW)
            val bt = Math.ceil(b.bottom * sy.toDouble()).toInt().coerceIn(0, bmpH)
            if (r > l && bt > t) Box(l, t, r, bt) else null
        }
    }
}
