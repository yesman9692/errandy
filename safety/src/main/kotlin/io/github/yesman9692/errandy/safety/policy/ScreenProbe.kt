package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.BlockReasons

/** 지금 화면에 보이는 창 하나. 분할 화면·팝업 창까지 전부 나열해야 한다(spec 5.4 판정 범위). */
data class WindowInfo(
    val pkg: String?, val className: String? = null, val ownAllowed: Boolean = false,
    /** 창이 아니라 런처·엣지 창 안의 위젯 하위 트리 패키지(실기 보완 7). 이 경우 화면 전체를 가리는 판정은 금융 기본 목록·K8로 막힌 앱일 때만. */
    val widget: Boolean = false,
)

/**
 * 화면 상태 제공자. 접근성 서비스(개발자 A)가 구현해 [PolicyEngine]에 꽂는다.
 * 제공자가 없으면 화면 계층(옆 칸·전면) 도구는 전부 거부된다 — 정책 관문은 모르는 상태를 안전하다고 보지 않는다.
 */
interface ScreenProbe {
    /** 보이는 모든 창(떠 있는 창 포함). 가져오지 못하면 빈 목록이 아니라 [ScreenUnavailable]을 던져라. */
    fun windows(): List<WindowInfo>
    /** 화면이 잠겼거나(키가드) 꺼져 있나. */
    fun isLockedOrOff(): Boolean
    /** [isLockedOrOff]가 화면을 못 읽어 잠긴 것으로 친 것뿐이고, 시스템은 잠겨 있지 않다고 확인했다. 거절은 그대로이고 까닭 글만 가른다. */
    fun unreadableButUnlocked(): Boolean = false
    /** 맨 앞 앱 패키지. 모르면 null. */
    fun foregroundPackage(): String?
    /**
     * phone_status 보고용 맨 앞 앱: 화면 전환 직후 창 목록이 잠깐 이전 앱을 앞으로 보여 주는 경우(0.2.7)를 줄이려고 새로 계산한다. 계산에 실패하면 [foregroundPackage] 값.
     * 차단·보호 판정에는 쓰지 않는다(그 판정은 항상 [windows]를 새로 읽는다).
     */
    fun foregroundFresh(): String? = foregroundPackage()
}

/** [msg]는 [BlockReasons] 값 중 하나(없으면 screen_error로 본다). [detail]은 진단용 창 모양(type·면적·노드 수) - 패키지 이름은 넣지 않는다. */
class ScreenUnavailable(msg: String = BlockReasons.SCREEN_ERROR, val detail: String? = null) : Exception(msg)

sealed class ScreenVerdict {
    /** 읽거나 조작해도 되는 화면. */
    object Open : ScreenVerdict()
    /** 완전 차단 앱이 하나라도 보임 -> "가려진 화면". 되는 조작은 홈뿐. */
    object Hidden : ScreenVerdict()
    /** 시스템 보호 화면(자기 앱·승인·권한·접근성 설정 등) -> 읽기·조작 모두 거부. */
    object Protected : ScreenVerdict()
    /** 화면 상태를 알 수 없음. */
    object Unavailable : ScreenVerdict()
}

/** 시스템 보호 화면 판정 (spec 5.4 1b). 목록에서 뺄 수 없다. */
object ProtectedScreens {
    /** 자기 앱 패키지(실행 중 값 — [OwnIdentity]). */
    val OWN_PACKAGE: String get() = OwnIdentity.packageName

    internal val PACKAGES: Set<String> get() = STATIC_PACKAGES + OWN_PACKAGE + OwnIdentity.coexistProtected
    private val STATIC_PACKAGES = setOf(
        "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.samsung.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.samsung.android.packageinstaller",
    )

    /** 설정 앱 중 막을 화면의 클래스 낱말(소문자). 설정 앱 검색 같은 일반 화면은 막지 않는다(AC-202). [확인 필요: One UI 9 실제 클래스명] */
    internal val SETTINGS_PACKAGES = setOf("com.android.settings", "com.samsung.android.settings")
    private val SETTINGS_CLASS_WORDS = listOf(
        "accessib", "deviceadmin", "device_admin", "development", "wirelessdebugging", "wireless_debugging", "adbwireless", "adbqrcode", "adbpairing", "adbdevicepairing", "adb_", "installappsources", "externalsources",
        "managedeviceadmins", "specialaccess", "notificationaccess", "notificationlistener",
        "notificationhistory", "notification_history", // 알림 기록 화면(M-11) [실기 확인: One UI 클래스명 추정]
    )
    /** 최근 앱 화면을 그리는 런처와 그 화면의 클래스 낱말(M-11). 홈 화면까지 막지 않도록 클래스로만 가른다. [실기 확인] */
    internal val LAUNCHER_PACKAGES = setOf("com.sec.android.app.launcher", "com.android.launcher3", "com.google.android.apps.nexuslauncher", "com.android.quickstep")
    private val RECENTS_CLASS_WORDS = listOf("recentsactivity", "recentsview", "overviewactivity", "quickstep.recentsactivity", ".recents.")

    /** 삼성 보안 폴더 앱 자체와 그 계열(0.2.13 M-24 b): 보안 폴더 설정·관리 화면은 보호 화면. */
    internal val SECURE_FOLDER_PACKAGES = setOf("com.samsung.knox.securefolder", "com.sec.knox.containeragent", "com.samsung.android.knox.containercore")
    /** 정확 일치 또는 접두 일치(경계 기준)만. 이름에 securefolder가 들어간 아무 앱까지 막지 않는다(0.2.14 L-39). */
    fun isSecureFolderPackage(p: String?): Boolean = p != null && SECURE_FOLDER_PACKAGES.any { PackageNames.matchesPrefix(p, it) }

    fun isProtected(w: WindowInfo): Boolean {
        val p = PackageNames.normalize(w.pkg) ?: return false
        if (p == OWN_PACKAGE && w.ownAllowed) return false // 0.2.21: 표식이 확인된 자기 앱 허용 화면만 좁게 푼다(5.18.1)
        if (p in PACKAGES || isSecureFolderPackage(p)) return true
        if (p in LAUNCHER_PACKAGES) {
            val c = (w.className ?: "").lowercase()
            return RECENTS_CLASS_WORDS.any { c.contains(it) }
        }
        if (p in SETTINGS_PACKAGES) {
            val c = (w.className ?: "").lowercase()
            return SETTINGS_CLASS_WORDS.any { c.contains(it) }
        }
        return false
    }

    fun isProtectedPackage(pkg: String?): Boolean = PackageNames.normalize(pkg)?.let { it in PACKAGES || isSecureFolderPackage(it) } ?: false
}
