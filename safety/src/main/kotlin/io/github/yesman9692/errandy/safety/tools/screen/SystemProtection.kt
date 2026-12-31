package io.github.yesman9692.errandy.safety.tools.screen

import android.os.Looper
import android.view.accessibility.AccessibilityWindowInfo
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.access.Win

/**
 * 시스템 보호 화면(5.4 1b) 판별 — 자기 앱, 권한 요청·설치 관리자·생체인증 창, 설정의 접근성·기기 관리·앱 설치·개발자 옵션.
 * 정책 관문이 같은 판정을 하더라도 접근성 쪽에서 한 번 더 막는다(이중 방어). 목록에서 뺄 수 없다.
 * 안드로이드 클래스 없이 시험할 수 있게 순수 함수로 둔다.
 */
object SystemProtection {
    /** 자기 앱 패키지(실행 중 값 — [io.github.yesman9692.errandy.safety.policy.OwnIdentity]). */
    val OWN_PACKAGE: String get() = io.github.yesman9692.errandy.safety.policy.OwnIdentity.packageName
    const val SETTINGS_PACKAGE = "com.android.settings"
    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    internal val PROTECTED_PACKAGES: Set<String> get() = STATIC_PROTECTED + OWN_PACKAGE + io.github.yesman9692.errandy.safety.policy.OwnIdentity.coexistProtected
    private val STATIC_PROTECTED = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.samsung.android.biometrics.app.setting",
        "com.samsung.android.bio.face.service",
        "com.samsung.android.authfw",
    )

    /** 설정 앱 화면 위쪽 제목이 이 글자와 같으면 보호 화면. 목록 안의 메뉴 항목("접근성" 줄)은 눌리는 줄이라 제목으로 안 친다. */
    private val SETTINGS_HEADERS = setOf(
        "접근성", "accessibility",
        "기기 관리자", "기기 관리 앱", "기기 관리자 앱", "device admin apps", "device admin",
        "개발자 옵션", "developer options",
        // 개발자 옵션의 하위 화면(0.2.4 실기: 무선 디버깅 화면이 IP·포트·페어링 단추와 함께 읽혔다). 한국어·영어 제목
        "무선 디버깅", "wireless debugging", "usb 디버깅", "usb debugging", "기기 페어링", "pair device",
        "페어링 코드로 기기 페어링", "pair device with pairing code", "qr 코드로 기기 페어링", "pair device with qr code",
        "adb 무선 디버깅", "debugging", "디버깅",
        "알 수 없는 앱 설치", "출처를 알 수 없는 앱", "install unknown apps",
        "특별한 앱 접근", "special app access",
        // 알림 기록 화면: 지나간 알림 제목·내용이 앱 이름과 함께 목록으로 나온다(차단 앱 알림 포함, M-11)
        "알림 기록", "notification history",
        // 0.2.7 M-5: 결제 수단·구독·앱 사용 시간 화면(차단 앱 이름과 금액이 나온다)
        "비접촉 결제", "nfc 비접촉 결제", "contactless payments", "tap & pay",
        "google 결제 및 구독", "결제 및 구독", "payments & subscriptions",
        "앱 타이머", "app timers", "app timer",
    )

    private val SETTINGS_CLASS_HINTS = listOf(
        "AccessibilitySettings", "ToggleAccessibilityService", "DeviceAdmin", "DevelopmentSettings",
        "WirelessDebugging", "AdbWireless", "AdbQrcode", "AdbPairing", "AdbDevicePairing", "DevelopmentSettingsDashboard", "DevelopmentSettingsActivity",
        "InstallUnknownApps", "ExternalSources", "SpecialAccess",
        "NotificationHistory", // [실기 확인: One UI 클래스명 추정 - 설정 > 알림 > 고급 설정 > 알림 기록]
    )

    /** 늘 런처로 보는 앱(최근 앱 화면을 그리는 앱). 최근 앱 화면의 미리보기에는 막힌 앱의 화면 내용이 그대로 보인다(M-11). */
    internal val LAUNCHER_PACKAGES = setOf(
        "com.sec.android.app.launcher", "com.android.launcher3", "com.google.android.apps.nexuslauncher", "com.android.quickstep",
    )
    private val RECENTS_CLASS_HINTS = listOf("RecentsActivity", "RecentsView", "OverviewActivity", "quickstep.RecentsActivity", ".recents.") // [실기 확인: One UI 클래스명 추정]

    /** 이 폰의 런처(기본 홈·홈을 맡을 수 있는 시스템 앱). 앱 조립이 채운다. 런처인지 가리는 데만 쓰고 허용 목록 판정에는 쓰지 않는다. */
    @Volatile var deviceLaunchers: () -> Set<String> = { emptySet() }

    /** 최근 앱 화면의 클래스인가(이 폰의 런처까지). */
    fun showsRecents(pkg: String?, lastClass: String?): Boolean =
        isLauncherPackage(pkg) && lastClass != null && RECENTS_CLASS_HINTS.any { lastClass.contains(it, ignoreCase = true) }

    /** [showsRecents]와 같지만 고정 목록의 런처만 본다. 저절로 이어 가기 판정이 쓴다. 클래스를 모르면(null) 홈 화면과 구분할 수 없어 런처 패키지 전체를 막지는 않는다(홈으로 나갈 길이 막히면 안 된다). */
    fun isRecentsScreen(pkg: String?, lastClass: String?): Boolean =
        pkg != null && pkg in LAUNCHER_PACKAGES && lastClass != null && RECENTS_CLASS_HINTS.any { lastClass.contains(it, ignoreCase = true) }

    fun isProtectedPackage(pkg: String?): Boolean = pkg != null && (pkg in PROTECTED_PACKAGES || io.github.yesman9692.errandy.safety.policy.ProtectedScreens.isSecureFolderPackage(pkg.trim().lowercase()))

    fun isLauncherPackage(pkg: String?): Boolean = pkg != null && pkg.trim().lowercase().let { it in LAUNCHER_PACKAGES || try { it in deviceLaunchers() } catch (_: Exception) { false } }

    /** 설정 앱(기본 설정·삼성 설정·그 검색 도우미)인가. 개발자 옵션 보강(M-16)의 범위를 이 앱들로만 좁혀 다른 앱 오판을 줄인다. */
    fun isSettingsPackage(pkg: String?): Boolean {
        val p = pkg?.trim()?.lowercase() ?: return false
        return p == SETTINGS_PACKAGE || p == "com.samsung.android.settings" ||
            p.startsWith("com.android.settings.") || p.startsWith("com.samsung.android.settings.")
    }

    /**
     * 개발자 옵션 전용 낱말(소문자, 한국어·영어). 설정 앱 창의 노드 글자에 하나라도 들어 있으면 그 창은 보호 화면이다(M-16 ①).
     * One UI 하위 화면은 대부분 같은 클래스(SubSettings)라 제목·클래스 목록만으로는 빈틈이 생겨 내용으로도 판정한다.
     * "빌드 번호"는 일부러 뺐다 - 휴대전화 정보 화면 전체를 막지 않고 그 항목을 누르는 것만 입구에서 막는다(②).
     */
    private val DEV_FINGERPRINTS = listOf(
        "usb 디버깅", "usb debugging", "무선 디버깅", "wireless debugging", "adb 디버깅",
        "oem 잠금 해제", "oem unlocking", "ip 주소 및 포트", "ip address & port", "ip address and port",
        "페어링 코드", "pairing code", "개발자 옵션", "developer options",
    )

    /** 글자들 중 개발자 옵션 전용 낱말이 있나. */
    fun hasDevFingerprint(texts: Iterable<String>): Boolean {
        for (t in texts) {
            val k = t.lowercase()
            if (DEV_FINGERPRINTS.any { k.contains(it) }) return true
        }
        return false
    }

    /** 누르면 개발자 옵션으로 들어가거나 켜는 줄(M-16 ②). 글자를 소문자로 맞춰 포함 여부만 본다. */
    private val DEV_ENTRANCES = listOf("개발자 옵션", "developer options", "빌드 번호", "build number", "무선 디버깅", "wireless debugging")

    /** 설정 앱에서 개발자 옵션 입구를 누르려는 것인가. [label]은 누를 요소 글자와 그 클릭 가능한 조상의 안쪽 글자를 이어 붙인 것이다. */
    fun isDevEntrance(pkg: String?, label: String?): Boolean {
        if (!isSettingsPackage(pkg) || label.isNullOrEmpty()) return false
        val k = label.lowercase()
        return DEV_ENTRANCES.any { k.contains(it) }
    }

    /**
     * @param headers 설정 창의 위쪽에 있는 "누를 수 없는" 글자들(제목줄) — 서비스가 화면을 훑어 모아 준다
     * @param lastClass 그 창에서 마지막으로 본 화면 전환 클래스 이름
     * @param extraHeaders 우리 접근성 서비스 이름 같은 추가 제목(우리 서비스 상세 화면)
     */
    fun isProtectedSettings(headers: List<String>, lastClass: String?, extraHeaders: Set<String> = emptySet()): Boolean {
        if (lastClass != null && SETTINGS_CLASS_HINTS.any { lastClass.contains(it, ignoreCase = true) }) return true
        for (h in headers) {
            val k = h.trim().lowercase()
            if (k in SETTINGS_HEADERS || k in extraHeaders) return true
        }
        return false
    }
}


/**
 * 최근 앱 화면 상태 추적 (0.2.7 H-4, 0.2.8 M-11). 화면 클래스 이름 추정([SystemProtection.isRecentsScreen])만으로는 One UI의 실제 클래스가 다르면 빗나가므로 상태로 쥔다.
 *
 * 켜지는 때
 *  1) phone_global("recents")가 성공한 순간(확정).
 *  2) 후보: 다른 앱 창이 앞에 있다가([APP_TO_LAUNCHER_MS] 안) 런처 창이 앞으로 왔는데 그 클래스가 "홈 화면 클래스"로 확인되지 않을 때 - 제스처로 최근 앱에 들어간 경우를 보수적으로 잡는다.
 *     근거: 홈으로 간 것은 LauncherActivity 같은 홈 클래스 이벤트를 내므로 그것은 후보로 보지 않아 일반 홈 화면 사용은 막히지 않는다. 클래스를 모르거나 최근 앱 낱말이면 후보다.
 *     후보는 [CANDIDATE_MS]만 유지한다(홈 이벤트가 클래스를 안 줘서 잘못 걸려도 오래 막히지 않게).
 * 풀리는 때: 지금 창에서 앱이 앞에 있는 것이 확인될 때([activeNow]), 홈 동작([clear]), 시간 제한(도구로 연 것은 런처 창이 보이는 동안 시간으로 풀지 않는다). 확정 상태는 런처 이벤트로 풀지 않는다(런처 이벤트는 최근 앱 화면 자체의 것일 수 있다).
 * 후보 상태는 홈 클래스 런처 이벤트로도 풀린다. 사람이 직접 최근 앱을 연 경우는 기존 클래스 판정이 따로 잡는다.
 * 앱의 창 신호만으로는 풀지 않는다: 최근 앱이 열린 뒤에 직전 앱의 신호가 늦게 오기도 하고, 앱으로 돌아와도 신호가 없기도 하다. 신호가 오면 잠시 뒤 지금 창을 보고([Recents.onWindowEvent]), 표시를 믿기 전에도 본다.
 */
class RecentsState(private val clock: () -> Long = { System.currentTimeMillis() }) {
    companion object {
        const val MAX_MS = 5 * 60_000L
        const val CANDIDATE_MS = 30_000L
        const val APP_TO_LAUNCHER_MS = 3_000L
        /** 앱이 앞에 있는지 두 번 볼 때의 간격(최근 앱으로 드나드는 움직임 중에 잘못 풀지 않게). */
        const val LOOK_GAP_MS = 300L

        /** 최근 앱 화면 클래스로 확정되나(실측: com.android.quickstep.RecentsActivity). */
        fun isRecentsClass(cls: String?): Boolean = cls != null && !cls.startsWith("android.") &&
            (cls.contains("RecentsActivity", true) || cls.contains(".recents.", true) || cls.contains("OverviewActivity", true))

        /** 홈 화면 클래스로 확인되나(최근 앱 낱말이 없고 Launcher/Home 낱말이 있음). 클래스를 모르면 아니다. */
        fun isHomeClass(cls: String?): Boolean {
            if (cls == null || cls.startsWith("android.")) return false
            if (cls.contains("Recents", true) || cls.contains("Overview", true)) return false
            // 클래스의 마지막 이름으로만 본다(패키지 경로의 launcher 낱말에 속지 않는다). 실측 홈: com.sec.android.app.launcher.Launcher, ...activities.LauncherActivity
            val simple = cls.substringAfterLast('.').substringBefore('$')
            return simple.equals("Launcher", true) || simple.endsWith("LauncherActivity", true) || simple.endsWith("HomeActivity", true) || simple.equals("Home", true)
        }

        private fun launcherShown(wins: List<FrontLook>) = wins.any { !it.sliver && SystemProtection.isLauncherPackage(it.pkg) }

        /** 지금 창 목록이 "앱이 앞에 있다"인가: 어느 앱인지 아는 활성 앱 창이 있고(런처·시스템 UI·Errandy 아님) 가장자리 조각이 아닌 런처 창이 하나도 없다. */
        fun appInFront(wins: List<FrontLook>): Boolean {
            fun norm(p: String?) = p?.trim()?.lowercase()
            if (launcherShown(wins)) return false
            return wins.any { w ->
                val p = norm(w.pkg)
                w.isApp && w.active && !w.sliver && !p.isNullOrEmpty() && p != SystemProtection.SYSTEM_UI_PACKAGE && p != SystemProtection.OWN_PACKAGE.lowercase()
            }
        }
    }
    @Volatile private var armedAt = 0L
    @Volatile private var candidate = false
    /** 클래스로 확정한 상태(도구가 연 것이 아님): 홈 클래스 이벤트로 풀린다. */
    @Volatile private var byClass = false
    /** 도구로 연 상태: 런처 창이 보이는 동안은 시간이 지나도 풀지 않는다([activeNow]). */
    @Volatile private var byTool = false
    @Volatile private var lastAppAt = 0L
    /** 최근 앱 요청·런처 신호가 올 때마다 는다. 두 번 보는 사이에 달라졌으면 풀지 않는다. */
    @Volatile private var launcherSeq = 0

    @Synchronized fun onRecentsRequested() { armedAt = clock(); candidate = false; byClass = false; byTool = true; launcherSeq++ }
    @Synchronized fun clear() { armedAt = 0L; candidate = false; byClass = false; byTool = false; lastAppAt = 0L }

    fun active(): Boolean {
        val a = armedAt
        if (a == 0L) return false
        if (!byTool && clock() - a > (if (candidate) CANDIDATE_MS else MAX_MS)) { armedAt = 0L; candidate = false; return false }
        return true
    }

    /**
     * [active]를 믿기 전에 지금 창을 본다: 앱이 앞에 있는 것이 [LOOK_GAP_MS] 간격으로 두 번 이어서 맞으면 표시를 풀고 false.
     * [first]는 부르는 쪽이 이미 읽어 판정에 쓰는 창 목록이다(그 목록에 런처 창이 있으면 풀지 않는다). [again]은 새로 읽은 목록(못 읽으면 null = 그대로 막음).
     * [mayWait]가 false(메인 스레드)면 기다리지 않고 막힌 채로 둔다.
     */
    fun activeNow(first: List<FrontLook>, mayWait: Boolean, sleep: (Long) -> Unit, again: () -> List<FrontLook>?): Boolean {
        if (!active()) return false
        val seq = launcherSeq
        if (byTool && clock() - armedAt > MAX_MS && first.isNotEmpty() && !launcherShown(first)) { release(seq); return active() }
        if (!mayWait || !appInFront(first)) return true
        sleep(LOOK_GAP_MS)
        val second = again() ?: return active()
        if (appInFront(second)) release(seq)
        return active()
    }

    @Synchronized private fun release(seq: Int) {
        if (seq != launcherSeq) return
        clear()
        lastAppAt = clock() // 앱이 앞에 있었다: 이어서 런처가 오면 지금처럼 후보로 본다
    }

    /** 창 전환 이벤트. */
    @Synchronized fun onWindowEvent(pkg: String?, cls: String?) {
        if (pkg == null) return
        val p = pkg.trim().lowercase()
        if (p == SystemProtection.SYSTEM_UI_PACKAGE || p == SystemProtection.OWN_PACKAGE) return
        val now = clock()
        if (SystemProtection.isLauncherPackage(p)) {
            launcherSeq++
            if (active()) { // 시간이 지난 표시는 여기서 지워져 아래에서 새로 켜진다
                if ((candidate || byClass) && isHomeClass(cls)) clear() // 후보·클래스 확정은 홈 클래스가 확인되면 푼다
                else if (!byTool && isRecentsClass(cls)) { armedAt = now; candidate = false; byClass = true }
                else if (candidate && lastAppAt > armedAt) armedAt = now // 앱에 갔다가 다시 왔다
                return
            }
            if (isRecentsClass(cls)) { armedAt = now; candidate = false; byClass = true; lastAppAt = 0L; return } // 0.2.10: 클래스가 확정 표지
            val cameFromApp = lastAppAt != 0L && now - lastAppAt <= APP_TO_LAUNCHER_MS
            lastAppAt = 0L
            if (cameFromApp && !isHomeClass(cls)) { armedAt = now; candidate = true }
            return
        }
        lastAppAt = now
    }
}

/** 최근 앱 화면에서 되는 누르기(순수 함수): 이름이 허용한 앱과 같은 카드만. 카드를 넘기는 가로 밀기는 누르기가 아니다. */
object RecentsCards {
    private val TOUCHES = setOf(ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP, ScreenAction.GESTURE_SWIPE)
    private val TYPES = setOf(ScreenAction.TYPE, ScreenAction.TYPE_SUBMIT)

    /** 이 동작을 거절하나. [names]는 눌리는 요소와 그 안의 이름들. */
    fun refuses(action: ScreenAction, turnsCards: Boolean, names: List<String>, open: () -> Set<String>, blocked: () -> Set<String>): Boolean = when (action) {
        in TYPES -> true
        in TOUCHES -> !turnsCards && !allowedCard(names, open(), blocked())
        else -> false
    }

    /**
     * 허용한 앱 하나의 카드인가. [open]은 허용한 앱의 이름([LauncherAllow.normLabel]), [blocked]는 막힌 앱의 이름.
     * 막힌 앱 이름이 섞였거나(이름이 같은 앱 포함) 앱 이름이 없거나 여러 앱을 묶은 것이면 아니다.
     */
    fun allowedCard(names: List<String>, open: Set<String>, blocked: Set<String>): Boolean {
        val parts = names.flatMap { it.split(" / ", "\n") }.map(LauncherAllow::normLabel).filter { it.isNotEmpty() }
        if (parts.any { NameMatch.containsAny(it, blocked) }) return false
        return parts.mapNotNull { p -> listOf(p, p.substringBefore(',').trim()).firstOrNull { it in open } }.distinct().size == 1
    }

    /** 가로로 길게 미는 것만 카드 넘기기다. 세로로 밀면 카드가 닫힐 수 있어 누르기와 같이 본다. */
    fun turns(longSwipe: Boolean, x1: Int, y1: Int, x2: Int, y2: Int): Boolean = longSwipe && Math.abs(x2 - x1) > Math.abs(y2 - y1)
}

/** 최근 앱 표시를 풀지 볼 때 쓰는 창 하나의 모양(안드로이드 클래스 없음). [isApp] = 앱 유형 창, [sliver] = 가장자리 조각. */
data class FrontLook(val pkg: String?, val isApp: Boolean, val active: Boolean, val sliver: Boolean)

/** 프로세스 하나에 하나뿐인 최근 앱 상태. */
object Recents {
    val state = RecentsState()

    private const val LOOK_AFTER_MS = 500L
    private val looker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "recents-look").apply { isDaemon = true } }
    private var look: java.util.concurrent.ScheduledFuture<*>? = null

    /** 창 전환 이벤트(메인 스레드). 표시가 켜져 있는데 앱의 신호가 오면, 화면이 바뀔 틈을 두고 지금 창을 보고 풀지 정한다. */
    fun onWindowEvent(svc: AgentAccessibilityService, pkg: String, cls: String?) {
        state.onWindowEvent(pkg, cls)
        if (SystemProtection.isLauncherPackage(pkg) || !state.active()) return
        look?.cancel(false)
        look = looker.schedule({ try { svc.readWindowsOrNull()?.let { showing(svc, it) } } catch (_: Exception) {} }, LOOK_AFTER_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun looks(wins: List<Win>) = wins.map { FrontLook(it.pkg, it.type == AccessibilityWindowInfo.TYPE_APPLICATION, it.active, it.sliver) }

    /** 최근 앱 화면으로 봐야 하나. [wins]는 부르는 쪽이 판정에 쓰는 바로 그 창 목록(조각 포함해도 된다). */
    fun showing(svc: AgentAccessibilityService, wins: List<Win>): Boolean {
        if (!state.active()) return false
        val mayWait = Looper.myLooper() != Looper.getMainLooper()
        return state.activeNow(looks(wins), mayWait, { Thread.sleep(it) }) { svc.readWindowsOrNull()?.let(::looks) }
    }
}


/** 런처 창 노드 하나의 모양(글자는 담지 않는다): 클래스, 뷰 아이디, 크기, 왼쪽 위치, 누를 수 있나, 글자가 있나. */
data class ShapeNode(val className: String, val viewId: String, val width: Int, val height: Int, val left: Int, val clickable: Boolean, val hasText: Boolean)

/**
 * 최근 앱 화면의 노드 모양 판정 (0.2.9 M-17). 클래스 이름만 보면 One UI의 실제 클래스가 다를 때 놓치므로 모양을 더한다. 판정은 보수적이다(확실하지 않으면 false -> 기존 30초 후보 규칙이 맡는다).
 *  1) 작업 카드/최근 앱 컨테이너 표지: 클래스·창 패키지 자신의 뷰 아이디에 taskview·recentsview·overview 낱말.
 *  2) 큰 카드 노드(가로 25%·세로 30% 이상)가 서로 다른 가로 위치에 2개 이상.
 * 창 클래스가 홈이면([homeClass]) 큰 작업 카드 표지만 본다: 픽셀 런처는 최근 앱도 홈과 같은 클래스라 클래스로는 가를 수 없다.
 * [실기 확인: One UI 9 최근 앱 화면의 실제 노드 모양] - 진단용 [summary]를 phone_status block_window로 받아 기준을 다듬는다.
 */
object RecentsShape {
    private val CLASS_WORDS = listOf("taskview", "recentsview", "overviewpanel", "recentsactivity")
    private val ID_WORDS = listOf("task_view", "recents_view", "overview", "snapshot")
    private val CARD_IDS = listOf("task_view", "snapshot")

    /** 큰 카드: 가로 25%·세로 30% 이상. 홈 화면의 페이지 컨테이너처럼 화면을 거의 다 덮는 노드(가로 90%·세로 70% 이상)는 카드가 아니다(0.2.12 실측: 홈에서도 cards=16). */
    private fun isCard(n: ShapeNode, dw: Int, dh: Int) =
        n.width * 4 >= dw && n.height * 10 >= dh * 3 && !(n.width * 10 >= dw * 9 && n.height * 10 >= dh * 7)
    private fun isIcon(n: ShapeNode, dw: Int, dh: Int) = n.clickable && n.hasText && n.width * 4 < dw && n.height * 6 < dh

    fun looks(nodes: List<ShapeNode>, windowPkg: String?, dw: Int, dh: Int, homeClass: Boolean = false): Boolean {
        if (dw <= 0 || dh <= 0) return false
        val pkg = (windowPkg ?: "").trim().lowercase()
        if (homeClass) return nodes.any { n ->
            n.width * 4 >= dw && n.height * 10 >= dh * 3 &&
                (n.className.contains("TaskView", true) || (pkg.isNotEmpty() && n.viewId.lowercase().let { it.startsWith("$pkg:id/") && CARD_IDS.any { w -> it.contains(w) } }))
        }
        val marker = nodes.any { n ->
            val c = n.className.lowercase(); val id = n.viewId.lowercase()
            CLASS_WORDS.any { c.contains(it) } || (pkg.isNotEmpty() && id.startsWith("$pkg:id/") && ID_WORDS.any { id.contains(it) })
        }
        if (marker) return true
        // 0.2.10 M-21: 추천 앱 줄 때문에 아이콘 격자 조건이 빗나가므로 "큰 카드 2개 이상"을 우선한다(아이콘 수로 부정하지 않는다)
        return nodes.filter { isCard(it, dw, dh) }.map { it.left }.distinct().size >= 2
    }

    /** 진단용 한 줄: 창 클래스와 노드 종류별 개수만(글자·아이디 없음). */
    fun summary(windowClass: String?, nodes: List<ShapeNode>, dw: Int, dh: Int): String {
        val kinds = nodes.groupingBy { it.className.substringAfterLast('.').ifEmpty { "?" } }.eachCount().entries.sortedByDescending { it.value }.take(8)
            .joinToString(",") { "${it.key}=${it.value}" }
        return "launcher class=${windowClass ?: "?"} nodes=${nodes.size} icons=${nodes.count { isIcon(it, dw, dh) }} cards=${nodes.count { isCard(it, dw, dh) }} kinds[$kinds]"
    }
}
