package io.github.yesman9692.errandy.safety.tools.screen

import android.view.accessibility.AccessibilityNodeInfo
import io.github.yesman9692.errandy.safety.access.Win

/** Errandy 자기 화면의 표식 id·상수 한 곳(화면과 거부 규칙이 어긋나지 않게, 5.18.1). */
object OwnUi {
    /** 뷰 id 이름 앞부분(`<자원 패키지>:id/`) — 실행 중 값([io.github.yesman9692.errandy.safety.policy.OwnIdentity.resourcePackage]). */
    private val PREFIX: String get() = io.github.yesman9692.errandy.safety.policy.OwnIdentity.resourcePackage + ":id/"
    val SCREEN: String get() = PREFIX + io.github.yesman9692.errandy.contracts.OwnMarkers.SCREEN
    val SENSITIVE: String get() = PREFIX + io.github.yesman9692.errandy.contracts.OwnMarkers.SENSITIVE          // own_sensitive, own_sensitive_field 둘 다 이 접두
    val MASKED: String get() = PREFIX + io.github.yesman9692.errandy.contracts.OwnMarkers.MASKED
    const val MASKED_TEXT = "(masked line)"
    const val SENSITIVE_REASON = "A person-only button inside Errandy (the user must tap it themselves)"
    const val MASKED_REASON = "Masked lines cannot be read or tapped by the assistant (lines holding values such as app names or counts)"
    const val OWN_UNRESOLVED_REASON = "An unresolvable spot inside an Errandy screen cannot be tapped"
    const val UNREGISTERED_REASON = "An element on the Errandy home screen that is not registered as tappable by the assistant (the user must tap it themselves)"
    /** 안전 코어 설정 화면 표식(:safety 전용 자원). */
    val SAFETY_SCREEN: String get() = PREFIX + "safety_screen"
    /** 조상 몇 단계까지 표식을 찾나 */
    const val ANCESTOR_LEVELS = 6
}

/** 순수 규칙(시험이 된다). 안드로이드 노드 없이 값만 본다. */
object OwnRules {
    /** 0.2.21 H-1: 경로 표본 점들 아래 요소의 거부 사유 중 첫 번째(밀기·누르기 가리지 않음). 없으면 null. */
    fun pathDenial(reasons: List<String?>): String? = reasons.firstOrNull { it != null }

    fun isSensitiveId(id: String?): Boolean = id != null && id.startsWith(OwnUi.SENSITIVE)
    fun isMaskedId(id: String?): Boolean = id == OwnUi.MASKED
    fun isScreenId(id: String?): Boolean = id == OwnUi.SCREEN

    /**
     * 자기 앱 창이 허용 화면인가: 전체 깃발(생체인증 진행·교체 확인)이 서 있으면 어떤 창도 아니다. 표식이 있으면 허용,
     * 없으면 부모 창이 허용 화면일 때만(스피너 팝업 등). 표식도 부모도 없으면 보호(닫힌 쪽 기본값).
     */
    fun allowed(flagActive: Boolean, hasMarker: Boolean, parentAllowed: Boolean): Boolean = !flagActive && (hasMarker || parentAllowed)

    /** K33(설계서 3.10, V-FR-047): 끔이면 Errandy의 모든 창이 보호(표식이 있어도 무시). */
    fun allowed(flagActive: Boolean, hasMarker: Boolean, parentAllowed: Boolean, selfUi: Boolean): Boolean = selfUi && allowed(flagActive, hasMarker, parentAllowed)

    /** 뷰 id 이름(`<패키지>:id/<이름>`)에서 이름만. */
    fun entryName(id: String?): String? = id?.substringAfter(":id/", "")?.takeIf { it.isNotEmpty() }

    /**
     * 자기 앱 안 요소 하나의 거부 사유(없으면 null). [chain] = 요소 자신부터 조상까지의 뷰 id 이름.
     * - 사람 전용(own_sensitive*)·가린 줄(own_masked)은 어느 화면이든 거부.
     * - 홈 화면([safetyScreen] = false, V-FR-048): 사슬에서 처음 만나는 `OwnUiCatalog` 요소가 AGENT_OK여야 한다. SENSITIVE면 사람 전용, 목록에 없으면 미등록 = 거부(누르기·좌표·입력 모두).
     * - 안전 설정 화면([safetyScreen] = true): 개정 7 판정 그대로(표식만 본다).
     */
    fun elementDenial(chain: List<String?>, safetyScreen: Boolean): String? {
        for (id in chain) {
            if (isSensitiveId(id)) return OwnUi.SENSITIVE_REASON
            if (isMaskedId(id)) return OwnUi.MASKED_REASON
        }
        if (safetyScreen) return null
        for (id in chain) {
            val name = entryName(id) ?: continue
            when (io.github.yesman9692.errandy.contracts.OwnUiCatalog.HOME[name]) {
                io.github.yesman9692.errandy.contracts.OwnUiCatalog.Kind.AGENT_OK -> return null
                io.github.yesman9692.errandy.contracts.OwnUiCatalog.Kind.SENSITIVE -> return OwnUi.SENSITIVE_REASON
                null -> {}
            }
        }
        return OwnUi.UNREGISTERED_REASON
    }
}

/** 0.2.21 M-5: 가림 판정을 순수 함수로(읽기와 스크린샷이 같은 규칙을 쓰고 시험이 된다). */
object NodeMasking {
    /** 이 줄을 가리나: 자기 앱의 own_masked 줄, 또는 설정 계열 화면의 줄 글자에 차단 앱 이름이 있는 경우. */
    fun shouldMask(ownPkg: Boolean, ownMaskedNode: Boolean, settingsLike: Boolean, text: String, blockedLabels: Set<String>): Boolean =
        (ownPkg && ownMaskedNode) ||
            (blockedLabels.isNotEmpty() && text.isNotEmpty() && settingsLike && NameMatch.containsAny(text, blockedLabels))

    /** 읽은 줄들 (패키지, 가린 뒤 글자) 중 자기 앱 밖에서 가려진 줄이 있으면 사진은 hidden_screen이다(사진은 줄 단위로 칠할 수 없다). */
    fun shotHidden(lines: List<Pair<String?, String>>): Boolean =
        lines.any { (pkg, t) -> pkg != SystemProtection.OWN_PACKAGE && t == OwnUi.MASKED_TEXT }
}

/**
 * Errandy 자기 앱 화면 판정(0.2.21, 5.18.1). 자기 패키지는 보호 목록에 그대로 남고, 허용 화면만 좁게 예외로 푼다.
 * 깃발: 생체인증 진행(90초 만료)·등록 교체 확인 창. 승인 창은 표식이 없어 보호이고, 승인 대기 중에는 엔진이 전부 거부한다.
 */
object OwnGuard {
    private const val BIOMETRIC_MAX_MS = 90_000L
    @Volatile private var biometricUntil = 0L
    @Volatile private var replaceDialog = false
    /** K33 읽기(안전 코어 조립이 채운다). 기본 = 끔(닫힌 쪽). */
    @Volatile var selfUi: () -> Boolean = { false }

    fun biometricStarted(now: Long = System.currentTimeMillis()) { biometricUntil = now + BIOMETRIC_MAX_MS }
    fun biometricEnded() { biometricUntil = 0L }
    fun replaceDialogShown(shown: Boolean) { replaceDialog = shown }
    fun flagActive(now: Long = System.currentTimeMillis()): Boolean = replaceDialog || biometricUntil > now

    private fun hasMarker(win: Win): Boolean {
        val root = win.root ?: return false
        return try { root.findAccessibilityNodeInfosByViewId(OwnUi.SCREEN).isNotEmpty() } catch (e: Exception) { false }
    }

    /** 이 장면의 허용된 자기 앱 창 번호들. 깃발이 서 있으면 비어 있다. */
    fun allowedIds(wins: List<Win>, now: Long = System.currentTimeMillis()): Set<Int> {
        val own = wins.filter { it.pkg == SystemProtection.OWN_PACKAGE && !it.sliver }
        if (own.isEmpty()) return emptySet()
        val flag = flagActive(now)
        if (flag) return emptySet()
        val k33 = try { selfUi() } catch (_: Exception) { false }
        if (!k33) return emptySet() // K33 끔: Errandy 창 전부 보호(V-FR-047)
        val direct = own.filter { OwnRules.allowed(false, hasMarker(it), false, k33) }.map { it.id }.toSet()
        val sub = own.filter { it.id !in direct && it.parentId in direct }.map { it.id }
        return direct + sub
    }

    /** 노드 자신 또는 조상(6단계) 중 민감·가림 표식, 홈 화면이면 등록 목록(OwnUiCatalog)까지 본다 -> 거부 사유, 없으면 null. */
    fun denyReasonFor(node: AccessibilityNodeInfo?): String? {
        if (node == null) return null
        val chain = ArrayList<String?>()
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= OwnUi.ANCESTOR_LEVELS) { chain += cur.viewIdResourceName; cur = cur.parent; depth++ }
        return OwnRules.elementDenial(chain, isSafetyScreen(node))
    }

    /** 이 요소가 안전 코어 설정 화면(safety_screen 표식이 있는 창) 안에 있나. 모르면 false(홈 규칙 = 더 닫힌 쪽). */
    private fun isSafetyScreen(node: AccessibilityNodeInfo): Boolean = try {
        var root: AccessibilityNodeInfo = node
        var guard = 0
        while (guard++ < 64) { root = root.parent ?: break }
        root.findAccessibilityNodeInfosByViewId(OwnUi.SAFETY_SCREEN).isNotEmpty()
    } catch (_: Exception) { false }

    fun isMasked(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= OwnUi.ANCESTOR_LEVELS) {
            if (OwnRules.isMaskedId(cur.viewIdResourceName)) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    /**
     * 0.2.21 H-1 공통 관문: 자기 앱 창 안의 좌표 입력(누르기·밀기·대체 누르기)은 경로 표본 점마다 "그 점의 실제 요소"로 판정한다.
     * 표본 점 아래 요소(자신·누르는 조상)가 사람 전용 단추·가린 줄이면 거부. 요소를 못 찾은 점은 밀기에서는 통과(빈 자리), 누르기에서는 requireOperable이 따로 본다.
     */
    fun requirePath(win: Win, points: List<Pair<Int, Int>>) {
        val reasons = points.map { (px, py) ->
            val hit = NodeReader.elementAt(win, px, py)
            hit?.let { h -> (listOfNotNull(h.node, h.clickTarget) + h.above + h.rest).firstNotNullOfOrNull { denyReasonFor(it) } }
        }
        OwnRules.pathDenial(reasons)?.let { throw ToolException(ErrorCode.DENIED, it) }
    }

    /** 자기 앱 안의 누르기·입력 대상 요소를 확인한다. 표식이 있거나(해석 못 한 자리 포함) 아니면 ToolException(denied_by_policy). */
    fun requireOperable(node: AccessibilityNodeInfo?, resolved: Boolean = true) {
        if (node == null || !resolved) throw ToolException(ErrorCode.DENIED, OwnUi.OWN_UNRESOLVED_REASON)
        denyReasonFor(node)?.let { throw ToolException(ErrorCode.DENIED, it) }
    }
}
