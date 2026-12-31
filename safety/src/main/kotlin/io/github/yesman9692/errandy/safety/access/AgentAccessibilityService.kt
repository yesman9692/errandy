package io.github.yesman9692.errandy.safety.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.yesman9692.errandy.safety.SafetyHooks
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import io.github.yesman9692.errandy.safety.tools.screen.Box
import io.github.yesman9692.errandy.safety.tools.screen.EdgeOverlay
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection
import io.github.yesman9692.errandy.safety.tools.screen.WidgetRules
import io.github.yesman9692.errandy.safety.tools.screen.WidgetScan
import io.github.yesman9692.errandy.safety.tools.screen.WindowPackages
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 접근성이 돌려주는 창 하나. root는 읽을 때마다 새로 받는다. */
class Win(
    val id: Int,
    val pkg: String?,
    val type: Int,
    val bounds: Rect,
    val active: Boolean,
    val focused: Boolean,
    val root: AccessibilityNodeInfo?,
    /** 엣지 패널 손잡이 같은 가장자리 조각(0.2.3). 읽을 내용이 없어 앞 앱·보호·모르는 창 판정에서 빠진다. 좌표 제스처는 이 창 위를 여전히 거절한다. */
    val sliver: Boolean = false,
    val nodeCount: Int = 0,
    /** 접근성 창의 부모 창 번호(없으면 -1). 자기 앱 하위 창(스피너 팝업 등)이 허용 화면의 하위인지 볼 때만 쓴다(0.2.21). */
    val parentId: Int = -1,
    /** 위젯 훑기(H-3). 처음 쓸 때 한 번만 훑는다(런처·엣지·시스템 UI 창만 의미가 있다). */
    widgetScan: () -> io.github.yesman9692.errandy.safety.tools.screen.WidgetScan = { io.github.yesman9692.errandy.safety.tools.screen.WidgetScan.NONE },
) {
    val widgets: io.github.yesman9692.errandy.safety.tools.screen.WidgetScan by lazy(widgetScan)

    val isSystemUi: Boolean get() = pkg == SystemProtection.SYSTEM_UI_PACKAGE
}

/**
 * 진짜 접근성 서비스 (M2 본기능). 화면 읽기·클릭·입력·스크롤·제스처·전역 동작·스크린샷의 낮은 층 기능만 둔다.
 * 어떤 조작을 해도 되는지는 여기서 판단하지 않는다 — tools/screen 쪽이 PolicyGate를 거친 뒤 이 기능을 부른다.
 * 서비스 안에서 외부로 보내거나 저장하는 일은 하지 않는다.
 */
class AgentAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        /** 앱 패키지별로 마지막에 본 화면 전환 클래스 이름(설정 앱의 어느 화면인지 추정용) */
        private val lastClass = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun lastClassOf(pkg: String?): String? = pkg?.let { lastClass[it] }

        /** 연결 서비스 지킴이 점검 간격 */
        private const val KEEPER_INTERVAL_MS = 30_000L
        private const val WIDGET_SCAN_CAP = 600
        private const val IME_TOP_MARGIN_DP = 64
        
    }

    private var userPresent: android.content.BroadcastReceiver? = null
    /** 화면 꺼짐·잠금 방송: 작업 승인은 사람이 자리를 뜨면 없어지고 다시 풀어도 살아나지 않는다(5.17 수명, D13). */
    private var screenOff: android.content.BroadcastReceiver? = null

    /** 창 번호 -> 패키지 기억(루트 노드를 잠깐 못 줘도 같은 창의 패키지를 안다, 0.2.5 실기 C) */
    private val windowPkgs = WindowPackages()
    private val keeperHandler = Handler(Looper.getMainLooper())
    private val keeper = object : Runnable {
        override fun run() {
            if (instance == null) return
            SafetyHooks.keepServerAlive(applicationContext, "accessibility-keeper")
            keeperHandler.postDelayed(this, KEEPER_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        io.github.yesman9692.errandy.safety.SafetyWiring.init(applicationContext) // 이 서비스가 프로세스를 먼저 깨워도 정책 엔진·도구가 갖춰지게
        WorkSession.attach(this)
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.sessionActive = { WorkSession.guardWindowOpen() } // 0.2.10 M-20 → 감시 창은 작은 창 수명과 따로: 도구 실행 중 또는 마지막 명령 뒤 90초
        // 0.2.12 L-32: 잠금 해제 직후 한 번 검사(감시가 켜진 동안 잠금 화면에서 차단 앱이 보였을 때만 표시가 있다)
        try {
            userPresent?.let { unregisterReceiver(it) }
            userPresent = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, intent: android.content.Intent) { io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.onUserPresent(this@AgentAccessibilityService) }
            }
            val f = android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT)
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(userPresent, f, Context.RECEIVER_EXPORTED) else registerReceiver(userPresent, f)
        } catch (_: Exception) {}
        try {
            screenOff?.let { unregisterReceiver(it) }
            screenOff = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, intent: android.content.Intent) { io.github.yesman9692.errandy.safety.overlay.TutorialTip.drop(); io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.onScreenOffOrLocked() }
            }
            val f2 = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF)
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, f2, Context.RECEIVER_EXPORTED) else registerReceiver(screenOff, f2)
        } catch (_: Exception) {}
        registerCallPause()
        io.github.yesman9692.errandy.safety.SceneDump.install(this) // 개발판 전용 화면 구조 저장(A6-FR-070). 공개판은 빈 함수
        // 0.2.9 L-20: 차단 목록 확인 전에는 모으지 않는다(확인 전에는 모든 패키지가 차단이라 이름이 전부 섞인다). 확인 뒤 목록이 바뀌면 [BlockedLabels.invalidate]가 다시 모으게 한다.
        io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.takeIf { it.blockList.isReady }?.let { io.github.yesman9692.errandy.safety.tools.screen.BlockedLabels.prewarm(this, it) }
        // 0.2.5 A: 앱 업데이트 직후 BootReceiver가 못 켰어도 접근성 서비스는 시스템이 다시 붙인다. 등록돼 있는데 연결 서비스가 안 떠 있으면 켠다.
        SafetyHooks.keepServerAlive(applicationContext, "accessibility-connected")
        keeperHandler.removeCallbacks(keeper)
        keeperHandler.postDelayed(keeper, KEEPER_INTERVAL_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            noteImeEvent(event)
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) { // 0.2.8 H-5: 창이 생기거나 바뀔 때(패키지를 모르는 시작 창이 확정되는 때 포함)
            io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.onWindowEvent(this, null)
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        windowPkgs.learn(event.windowId, pkg)
        val cls = event.className?.toString()
        if (cls != null && cls.contains('.') && !cls.startsWith("android.")) lastClass[pkg] = cls
        io.github.yesman9692.errandy.safety.tools.screen.Recents.onWindowEvent(this, pkg, cls) // 최근 앱 화면 추적(0.2.7 H-4)
        WorkSession.onWindowStateChanged(pkg)
        io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.onWindowEvent(this, pkg) // WorkSession이 사용자 전환을 먼저 판정한 뒤에 본다
    }

    private var modeListener: android.media.AudioManager.OnModeChangedListener? = null

    /**
     * 0.2.21 C#6(5.18.6): 통화 중(수신 울림·통화·인터넷 통화)에는 자동 일시정지, 끝나면 이 사유로 건 일시정지만 푼다. Android 12+(sdk 31)에서만.
     * 사람이 단추로 건 일시정지(by=user)는 통화가 끝나도 풀지 않는다. 못 쓰면 조용히 건너뛴다(일시정지 단추는 그대로 쓸 수 있다).
     */
    private fun registerCallPause() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            modeListener?.let { am.removeOnModeChangedListener(it) }
            val l = android.media.AudioManager.OnModeChangedListener { mode ->
                val e = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return@OnModeChangedListener
                val inCall = mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_RINGTONE
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (inCall && !e.isPaused()) WorkSession.setPaused(true, e, "call")
                    else if (!inCall && e.pausedByName() == "call") WorkSession.setPaused(false, e)
                }
            }
            am.addOnModeChangedListener(mainExecutor, l)
            modeListener = l
        } catch (_: Exception) {}
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        try { userPresent?.let { unregisterReceiver(it) }; userPresent = null } catch (_: Exception) {}
        try { screenOff?.let { unregisterReceiver(it) }; screenOff = null } catch (_: Exception) {}
        keeperHandler.removeCallbacks(keeper)
        WorkSession.detach()
        return super.onUnbind(intent)
    }

    // ------------------------------------------------------------------ 창·화면

    /** 키보드 창이 새로 나타났거나 크기가 바뀐 이벤트의 시각(0.2.14 L-40). (b) 아래 띠 칠하기는 이 시각이 직전 5초 안일 때만 한다. */
    @Volatile private var lastImeEventAt = 0L

    private fun noteImeEvent(event: AccessibilityEvent) {
        try {
            val ch = event.windowChanges
            if (ch and (AccessibilityEvent.WINDOWS_CHANGE_ADDED or AccessibilityEvent.WINDOWS_CHANGE_BOUNDS) == 0) return
            val w = windows.firstOrNull { it.id == event.windowId } ?: return
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) lastImeEventAt = android.os.SystemClock.elapsedRealtime()
        } catch (_: Exception) {}
    }

    private fun observeOtherProfile(pkg: String?, w: AccessibilityWindowInfo) {
        if (pkg == null) return
        val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return
        try { io.github.yesman9692.errandy.safety.policy.OtherProfileGuard.observe(this, engine, pkg, w.title?.toString()) } catch (_: Exception) {}
    }

    /** 위에서 아래(앞에서 뒤) 순서. 우리 떠 있는 창·키보드·분할 구분선은 뺀다. */
    fun readWindows(): List<Win> = readWindowsOrNull() ?: emptyList()

    /** 창 목록을 못 가져오면 null. 정책 쪽(ScreenProbe)은 빈 목록과 "못 가져옴"을 반드시 구분해야 한다(빈 목록은 안전으로 읽힌다). */
    fun readWindowsOrNull(): List<Win>? {
        val out = ArrayList<Win>()
        val ws = try { windows } catch (e: Exception) { null } ?: return null
        val (dw, dh) = displaySize()
        windowPkgs.retain(ws.map { it.id }.toSet())
        for (w in ws) {
            val t = w.type
            if (t == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                t == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                t == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
            ) continue
            val r = Rect()
            w.getBoundsInScreen(r)
            val root = w.root
            val pkg = windowPkgs.resolve(w.id, root?.packageName?.toString())
            observeOtherProfile(pkg, w) // 0.2.13 M-24 a: 다른 프로필 전용 앱이면 금융 낱말 판정(창을 쓰기 전에)
            val nodes = if (root == null) 0 else countNodesUpTo(root, EdgeOverlay.MAX_NODES + 1)
            val box = Box(r.left, r.top, r.right, r.bottom)
            val sliver = EdgeOverlay.ignorable(pkg, box, dw, dh, nodes, isApplicationWindow = t == AccessibilityWindowInfo.TYPE_APPLICATION) ||
                EdgeOverlay.isEdgeStrip(pkg, box, dw, dh) // 0.2.5 D: 노드가 많이 잡히는 엣지 손잡이도 조각으로
            val scan: () -> WidgetScan = {
                if (root != null && WidgetRules.scanWindow(pkg)) scanWidgets(root, pkg) else WidgetScan.NONE
            }
            val parentId = try { w.parent?.id ?: -1 } catch (e: Exception) { -1 }
            out += Win(w.id, pkg, t, r, w.isActive, w.isFocused, root, sliver, nodes, parentId, scan)
        }
        return out
    }

    /**
     * 런처·엣지·시스템 UI 창 안의 위젯 호스트 노드 수와 창 패키지와 다른 패키지의 하위 트리를 훑는다(최대 [WIDGET_SCAN_CAP]개). 호스트·타 패키지 하위 트리는 더 내려가지 않는다.
     * 한도를 넘게 큰 창이면 끝까지 못 봤으므로 호스트가 있는 것으로 친다(닫힌 쪽).
     */
    private fun scanWidgets(root: AccessibilityNodeInfo, windowPkg: String?): WidgetScan {
        var hosts = 0
        val foreign = HashSet<String>()
        var visited = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            if (visited++ > WIDGET_SCAN_CAP) return WidgetScan(hosts + 1, foreign)
            val n = queue.removeFirst()
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                if (WidgetRules.isHostClass(c.className?.toString())) { hosts++; continue }
                if (WidgetRules.isForeign(windowPkg, c.packageName?.toString())) {
                    foreign.add(io.github.yesman9692.errandy.safety.policy.PackageNames.normalize(c.packageName?.toString()) ?: continue)
                    continue
                }
                queue.add(c)
            }
        }
        return WidgetScan(hosts, foreign)
    }

    /** 설치된 위젯 제공 앱 패키지들. 못 읽으면 null(스크린샷은 확정 못 하면 가린다). */
    fun widgetProviderPackages(): List<String>? = try {
        android.appwidget.AppWidgetManager.getInstance(this).installedProviders.map { it.provider.packageName }
    } catch (e: Exception) { null }

    /** 노드 수를 cap까지만 센다(조각 판정용 - 큰 화면을 끝까지 훑지 않는다). */
    private fun countNodesUpTo(root: AccessibilityNodeInfo, cap: Int): Int {
        var count = 1
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && count <= cap) {
            val n = queue.removeFirst()
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                count++
                if (count > cap) return count
                queue.add(c)
            }
        }
        return count
    }

    /**
     * 가벼운 창 점검: (패키지, 앱 창 유형인가) 목록. 노드 수 세기·조각 판정·위젯 훑기를 하지 않아 [readWindowsOrNull]보다 훨씬 싸다(동작 직후 사후 검사용, 0.2.8).
     * 못 읽으면 null.
     */
    fun quickWindowPackages(): List<Pair<String?, Boolean>>? {
        val ws = try { windows } catch (e: Exception) { null } ?: return null
        return ws.filter {
            val t = it.type
            t != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && t != AccessibilityWindowInfo.TYPE_INPUT_METHOD && t != AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
        }.map { w ->
            val p = windowPkgs.resolve(w.id, w.root?.packageName?.toString())
            observeOtherProfile(p, w)
            p to (w.type == AccessibilityWindowInfo.TYPE_APPLICATION)
        }
    }

    /**
     * 떠 있는 키보드(IME) 창의 영역들(L-17: 좌표 제스처가 키보드 위인지 가리고, 스크린샷에서 칠할 영역으로 쓴다).
     * 0.2.12: 영역은 접근성 창 사각형(getBoundsInScreen)을 하한으로 하고 getRegionInScreen은 쓰지 않는다. 키보드가 실제로 안 보이는 창은 목록에서 뺀다([ShotMask.imeBoxOrNull]).
     * 좌표계는 모두 화면 좌표(phone_status의 screen_width×screen_height).
     */
    fun imeBoxes(): List<io.github.yesman9692.errandy.safety.tools.screen.Box> = imePaint().first

    /** 칠할 키보드 영역들과, 열림을 알 수 없어 칠하지 않은 키보드 창이 있었는지(0.2.13 M-23 c). */
    fun imePaint(): Pair<List<io.github.yesman9692.errandy.safety.tools.screen.Box>, Boolean> {
        val ws = try { windows } catch (e: Exception) { null } ?: return emptyList<io.github.yesman9692.errandy.safety.tools.screen.Box>() to false
        val (dw, dh) = displaySize()
        val margin = (IME_TOP_MARGIN_DP * resources.displayMetrics.density).toInt()
        val boxes = ArrayList<io.github.yesman9692.errandy.safety.tools.screen.Box>()
        var unknown = false
        for (w in ws.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
            val r = Rect()
            w.getBoundsInScreen(r)
            val nodeBoxes = try { visibleNodeBoxes(w.root) } catch (e: Exception) { null }
            // 0.2.13: 창 높이의 50% 이상을 덮는 노드(루트·컨테이너)는 맨 위 계산에서 뺀다 - 그 노드가 위쪽(y=127)을 정해 화면 전체를 칠했다
            val stats = nodeBoxes?.let { io.github.yesman9692.errandy.safety.tools.screen.ShotMask.smallNodeStatsConservative(it, r.top, r.height(), dw, dh) }
            val count = stats?.first ?: 0
            // (b)는 노드가 없을 때만 필요하다: 대상 창에 입력 포커스를 가진 편집 칸이 있나
            val edit = count == 0 && io.github.yesman9692.errandy.safety.tools.screen.ShotMask.fallbackBandAllowed(
                try { inputFocusedEditable(ws) } catch (e: Exception) { false }, lastImeEventAt, android.os.SystemClock.elapsedRealtime(),
            )
            val d = io.github.yesman9692.errandy.safety.tools.screen.ShotMask.imeDecision(
                io.github.yesman9692.errandy.safety.tools.screen.Box(r.left, r.top, r.right, r.bottom), dw, dh, count, stats?.second, margin, edit,
            )
            d.box?.let { boxes += it }
            if (d.unknown) unknown = true
        }
        return boxes to unknown
    }

    /** 키보드 아닌 창 중에 입력 포커스(FOCUS_INPUT)를 가진 편집 칸이 있나. */
    private fun inputFocusedEditable(ws: List<AccessibilityWindowInfo>): Boolean =
        ws.filter { it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD }.any { w ->
            try { w.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.isEditable == true } catch (e: Exception) { false }
        }

    /** 키보드 창의 보이는 노드들의 영역(최대 [WIDGET_SCAN_CAP]개). 루트는 빼고 자식부터. 못 읽으면 null. 크기 걸러내기는 [ShotMask.smallNodeStats]가 한다. */
    private fun visibleNodeBoxes(root: AccessibilityNodeInfo?): List<io.github.yesman9692.errandy.safety.tools.screen.ShotMask.NodeBox>? {
        if (root == null) return null
        val out = ArrayList<io.github.yesman9692.errandy.safety.tools.screen.ShotMask.NodeBox>()
        var visited = 0
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && visited++ <= WIDGET_SCAN_CAP) {
            val n = queue.removeFirst()
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                if (!c.isVisibleToUser) continue
                c.getBoundsInScreen(r)
                out += io.github.yesman9692.errandy.safety.tools.screen.ShotMask.NodeBox(io.github.yesman9692.errandy.safety.tools.screen.Box(r.left, r.top, r.right, r.bottom), c.childCount == 0)
                queue.add(c)
            }
        }
        return out
    }

    /**
     * 스크린샷이 찍는 실제 화면 크기(내비게이션 바·컷아웃 포함, 0.2.8 M-10). resources.displayMetrics는 앱 영역 크기라 사진 좌표 환산에 쓰면 어긋난다.
     * DisplayManager의 실제 크기, 못 읽으면 최대 창 크기(WindowManager.maximumWindowMetrics), 그래도 못 읽으면 displaySize().
     */
    fun realDisplaySize(): Pair<Int, Int> {
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
            if (d != null) {
                val p = android.graphics.Point()
                @Suppress("DEPRECATION") d.getRealSize(p)
                if (p.x > 0 && p.y > 0) return p.x to p.y
            }
        } catch (_: Exception) {}
        return metricsSize() // maximumWindowMetrics는 회전을 따르지 않을 수 있어 쓰지 않는다(0.2.15)
    }

    /** 화면 회전(0·1·2·3). 크기만으로는 180도 회전을 알 수 없어 스크린샷 틀(alpha.5 13번)이 함께 기억한다. 못 읽으면 -1. */
    fun displayRotation(): Int = try {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: -1
    } catch (_: Exception) { -1 }

    private fun metricsSize(): Pair<Int, Int> {
        val m = resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }

    /**
     * 제스처 좌표계(phone_status의 screen_width×screen_height)의 화면 크기. 회전하면 가로·세로가 바뀐다(가로면 3120x1440).
     * 0.2.15: 접근성 창 사각형·dispatchGesture 좌표·스크린샷 비트맵(가로면 2340x1080)·칠하기 환산이 모두 같은 회전 좌표계를 쓰도록
     * 호출 때마다 DisplayManager의 현재 실제 크기를 읽는다(앱 리소스의 displayMetrics는 회전 직후 잠깐 이전 값일 수 있다). 못 읽으면 displayMetrics.
     */
    fun displaySize(): Pair<Int, Int> = realDisplaySize()

    /** 키가드(잠금 화면)가 떠 있나. 화면이 꺼져만 있고 잠금이 아니면 false(0.2.11 M-22: 되튕김을 멈추는 기준). */
    fun isKeyguardLockedNow(): Boolean = try { (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked } catch (e: Exception) { false }

    fun isLockedOrOff(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return km.isKeyguardLocked || !pm.isInteractive
    }

    /** 창 안의 모든 노드 글자(글자·설명, 비밀번호 칸 제외). 개발자 옵션 내용 지문(M-16 ①)용 - 최대 600개까지만 훑는다. */
    fun windowTexts(win: Win): List<String> {
        val root = win.root ?: return emptyList()
        val out = ArrayList<String>()
        var visited = 0
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (visited++ > 600 || depth > 30) return
            if (!n.isPassword) {
                n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
                n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }
    /** 설정 앱 창 위쪽의 "누를 수 없는" 제목 글자들 — 메뉴 항목("접근성" 줄)과 구분하려는 것 */
    fun settingsHeaders(win: Win): List<String> = settingsTexts(win, 150).filter { it.top && !it.clickable }.map { it.text }

    /** 설정 계열 창의 글자들과 그 자리(위쪽인가, 누를 수 있는 칸 안인가). 제목 찾기용이라 [maxNodes]개까지만 훑는다. */
    internal fun settingsTexts(win: Win, maxNodes: Int = 300): List<io.github.yesman9692.errandy.safety.tools.screen.SettingsText> {
        val root = win.root ?: return emptyList()
        val limitY = win.bounds.top + (win.bounds.height() * 0.35).toInt()
        val out = ArrayList<io.github.yesman9692.errandy.safety.tools.screen.SettingsText>()
        var visited = 0
        fun walk(n: AccessibilityNodeInfo, underClickable: Boolean, depth: Int) {
            if (visited++ > maxNodes || depth > 25) return
            val clickable = underClickable || n.isClickable
            val t = n.text?.toString()
            if (!t.isNullOrBlank()) {
                val r = Rect()
                n.getBoundsInScreen(r)
                out += io.github.yesman9692.errandy.safety.tools.screen.SettingsText(t, r.top < limitY, clickable, n.viewIdResourceName, n.isVisibleToUser)
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, clickable, depth + 1)
            }
        }
        walk(root, false, 0)
        return out
    }

    // ------------------------------------------------------------------ 조작 기본기

    fun global(id: Int): Boolean = performGlobalAction(id)

    /** 한 획 제스처를 보내고 끝날 때까지 기다린다. 메인 스레드에서 부르지 말 것. */
    fun dispatchStroke(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        val p = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            if (x1 != x2 || y1 != y2) lineTo(x2.toFloat(), y2.toFloat())
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, durationMs.coerceAtLeast(1)))
            .build()
        val latch = CountDownLatch(1)
        var ok = false
        val accepted = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(gestureDescription: GestureDescription?) { latch.countDown() }
        }, null)
        if (!accepted) return false
        latch.await(durationMs + 3000, TimeUnit.MILLISECONDS)
        return ok
    }

    /**
     * alpha.6 화면 저장(A6-FR-026): API 34+에서 [windowId] 창을 창 단위로 찍어 보아 앱이 스크린샷을 막은 창(FLAG_SECURE)인지만 본다. 사진은 쓰지 않는다.
     * 보안 창 오류면 true. 그 밖(성공·다른 오류·시간 초과·API 34 미만)은 false - 표본 판정이 이어서 본다. 메인 스레드에서 부르지 말 것. `[실기]` V-7.
     */
    fun windowShotIsSecure(windowId: Int): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34) return false
        val latch = CountDownLatch(1)
        var secure = false
        try {
            takeScreenshotOfWindow(windowId, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) { try { r.hardwareBuffer.close() } catch (_: Exception) {}; latch.countDown() }
                override fun onFailure(errorCode: Int) { secure = errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW; latch.countDown() }
            })
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) { return false }
        return secure
    }

    /** 화면 전체 사진 (API 30+). 실패하면 null. 메인 스레드에서 부르지 말 것. */
    fun takeBitmap(): Bitmap? {
        repeat(2) { attempt ->
            val latch = CountDownLatch(1)
            var bmp: Bitmap? = null
            var errCode = 0
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    try {
                        val hw = r.hardwareBuffer
                        bmp = Bitmap.wrapHardwareBuffer(hw, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hw.close()
                    } catch (e: Exception) {
                        bmp = null
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) { errCode = errorCode; latch.countDown() }
            })
            latch.await(4, TimeUnit.SECONDS)
            if (bmp != null) return bmp
            if (errCode != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || attempt == 1) return null
            Thread.sleep(450)
        }
        return null
    }
}
