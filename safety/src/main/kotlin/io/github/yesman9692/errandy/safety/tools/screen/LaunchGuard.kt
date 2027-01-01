package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import java.util.Locale
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * 차단 앱을 phone_open_app 말고 다른 길로 여는 것을 막는 규칙 (0.2.7 C-2).
 * 길: 런처 아이콘 탭, 공유 시트 대상 탭, 최근 앱 카드 탭, 링크·딥링크 탭(미리 판정 불가 -> [PostActionGuard]가 사후에 막는다), 어시스턴트·검색창에 앱 이름 입력.
 * 응답은 일반 거부(denied_by_policy, 까닭 policy)이고 맞아떨어진 막힌 앱의 이름을 `blocked_apps`에 싣는다.
 */
/** 설정 계열 창의 글자 하나. [top]: 창 위쪽에 있다. [clickable]: 누를 수 있는 칸이거나 그 안이다. */
internal class SettingsText(val text: String, val top: Boolean, val clickable: Boolean, val id: String? = null, val visible: Boolean = true)

object LaunchSurfaces {
    /**
     * 앱을 띄우거나 앱 이름을 칠 수 있는 화면의 패키지(0.2.8 H-5 ③: 누르기·입력 사전 거부가 같은 집합을 쓴다).
     * 런처(최근 앱 포함)·엣지, 공유 시트, 삼성 공유, Finder, Google 앱, 빅스비, spage.
     */
    val PACKAGES: Set<String> = SystemProtection.LAUNCHER_PACKAGES + EdgeOverlay.HOST_PACKAGES + setOf(
        "android", "com.android.intentresolver", "com.samsung.android.app.sharelive", "com.samsung.android.sharelive",
        "com.google.android.googlequicksearchbox", "com.samsung.android.bixby.agent", "com.samsung.android.app.spage", "com.samsung.android.app.galaxyfinder",
    )

    /** [PACKAGES]이거나 이 폰의 런처인가. */
    private fun isSurface(p: String): Boolean = p in PACKAGES || SystemProtection.isLauncherPackage(p)

    /** 글자를 쳐 넣는 쪽 이름(누르기와 같은 집합). */
    val TYPE_SURFACES: Set<String> = PACKAGES

    /**
     * 0.2.8 M-9: 차단 앱 이름이 들어간 줄(앱 정보·알림·배터리·데이터·앱 타이머·결제 수단)이 나오는 설정 계열 화면. 설정 앱, 디지털 웰빙, Google Play 서비스(GMS) 설정.
     * 디지털 웰빙 패키지는 삼성(forest)·구글(wellbeing)이며 이름으로도 추정한다. [실기 확인: 실제 패키지]
     */
    private val SETTINGS_LIKE: Set<String> = setOf(
        "com.android.settings", "com.samsung.android.settings", "com.samsung.android.forest", "com.google.android.apps.wellbeing", "com.google.android.gms",
    )

    fun isSettingsLike(pkg: String?): Boolean {
        val p = norm(pkg)
        if (p.isEmpty()) return false
        return p in SETTINGS_LIKE || SystemProtection.isSettingsPackage(p) || p.contains("wellbeing") || p.contains(".forest") || p.startsWith("com.google.android.gms.")
    }

    private fun norm(s: String?): String = (s ?: "").trim().lowercase(Locale.ROOT)

    /** [labels]는 정규화(소문자)한 차단 앱 이름들. 일치 규칙은 [NameMatch](단어 경계) 하나. */
    fun rejectsClick(pkg: String?, label: String?, labels: Set<String>): Boolean {
        val p = norm(pkg)
        if (!isSurface(p) && !isSettingsLike(p)) return false
        return NameMatch.containsAny(label, labels)
    }

    fun rejectsTyped(pkg: String?, text: String?, labels: Set<String>): Boolean {
        val p = norm(pkg)
        if (!isSurface(p)) return false
        // 0.2.9 L-19: 입력은 부분 일치(이름이 들어 있으면 거부). 단어 경계 일치는 누르기·제목 판정에만 쓴다 - 검색창에 붙여 쓴 글("토스열어줘")도 막는다.
        val t = norm(text)
        return t.isNotEmpty() && labels.any { it.isNotEmpty() && t.contains(it) }
    }

    /** 누르려는 이름들([texts])이나 설정 화면 제목에 든 막힌 앱의 패키지들. [labels]는 이름 -> 그 이름의 막힌 앱들([BlockedLabels.byLabel]) - 이름이 같은 앱은 모두 센다. */
    fun namedApps(texts: List<String>, labels: Map<String, Set<String>>): List<String> =
        labels.filterKeys { l -> texts.any { NameMatch.contains(it, l) } }.values.flatten().distinct()

    /**
     * 이 설정 화면이 다루는 막힌 앱들. 위쪽 제목에 이름이 들어 있거나, 자리와 상관없이 누를 수 없는 글 하나가 그 이름과 똑같으면 그 앱의 화면이다
     * (작은 화면·큰 글씨에서는 "앱 정보"의 앱 이름이 위쪽을 벗어난다). 다른 앱의 이름도 같은 꼴로 보이면 앱 목록이므로 뒤의 규칙은 쓰지 않는다.
     * [appNames]: 이 폰의 앱 이름들. 필요할 때만 부른다.
     */
    internal fun titledApps(texts: List<SettingsText>, labels: Map<String, Set<String>>, appNames: () -> Set<String>): List<String> {
        if (labels.isEmpty()) return emptyList()
        namedApps(texts.filter { it.top && !it.clickable }.map { it.text }, labels).takeIf { it.isNotEmpty() }?.let { return it }
        val byName = labels.entries.groupBy({ LauncherAllow.normLabel(it.key) }, { it.value })
        val seen = texts.filter { it.visible }.map { LauncherAllow.normLabel(it.text) to it }
        val hits = seen.filter { (name, t) -> !t.clickable && name in byName }
        val name = hits.map { it.first }.distinct().singleOrNull() ?: return emptyList()
        // 누를 수 있는 줄의 이름은 같은 종류의 칸(같은 id)일 때만 목록의 증거로 센다: "앱 정보"에도 스토어 이름 같은 다른 앱 이름이 줄 안에 있다
        val ids = hits.mapNotNull { it.second.id }.toSet()
        val others = seen.filter { (n, t) -> n != name && (!t.clickable || t.id in ids) }.map { it.first }
        if (others.isNotEmpty()) { val apps = appNames(); if (others.any { it in apps || it in byName }) return emptyList() }
        return byName.getValue(name).flatten().distinct()
    }

    /** 누르려는 것의 이름([label])이나, 설정 계열 화면에서 같은 줄의 글([row])에 막힌 앱 이름이 있나. */
    fun rejectsPress(pkg: String?, label: String?, row: List<String>, labels: Set<String>): Boolean =
        rejectsClick(pkg, label, labels) || (isSettingsLike(pkg) && row.any { NameMatch.containsAny(it, labels) })

    /** [rejectsPress]로 이름을 견줄 동작인가. 카드 넘기기와 위아래로 미는 획([GestureShape.scrolls])은 그 자리를 누르지 않는다. 최근 앱 화면의 세로 밀기는 카드를 닫으므로 견준다. */
    fun checksName(action: ScreenAction, turnsCards: Boolean, scrolls: Boolean, recents: Boolean): Boolean = when (action) {
        ScreenAction.TAP, ScreenAction.LONG_PRESS, ScreenAction.GESTURE_TAP -> !turnsCards
        ScreenAction.GESTURE_SWIPE -> !turnsCards && (!scrolls || recents)
        else -> false
    }

    /** 설정 앱의 첫 화면인가: 지금 창의 클래스([shown])가 설정을 여는 액티비티([opens])나 그 본체([target])와 같다. 모르면 아니다. */
    fun isSettingsHome(shown: String?, opens: String?, target: String?): Boolean = shown != null && (shown == opens || shown == target)

    /**
     * 막힌 앱을 여는 누르기면 그 앱, 아니거나 알 수 없으면 null(거절만 한다). 여는 누르기는 다음이 모두 맞을 때만이다:
     * 짧은 누르기이고([Auth.opening]), 앱을 여는 자리이고(런처·공유 창 등, 최근 앱 카드, 설정 첫 화면), 누른 것의 첫 이름이 막힌 앱 이름과 똑같고,
     * 스위치가 아니며 다른 막힌 앱의 이름이 함께 걸리지 않는다.
     */
    internal fun openedApp(a: Auth, phone: PhoneApps): Opened? {
        val press = a.opening ?: return null
        if ((a.action != ScreenAction.TAP && a.action != ScreenAction.GESTURE_TAP) || press.checkable) return null
        val s = a.scene
        if (s.unknownApp || s.protectedHit || s.visiblePackages.any(phone::isBlocked) || s.blockedAppsInTitle(a.pkg).isNotEmpty()) return null
        if (!s.recentsScreen && !isSurface(norm(a.pkg)) && !phone.settingsHome(a.pkg)) return null
        val labels = phone.blocked()
        val first = LauncherAllow.normLabel(press.name.orEmpty())
        val name = listOfNotNull(first, first.substringBefore(',').trim().takeIf { s.recentsScreen })
            .firstOrNull { n -> n.isNotEmpty() && labels.keys.any { LauncherAllow.normLabel(it) == n } } ?: return null
        val same = labels.filterKeys { LauncherAllow.normLabel(it) == name }.values.flatten().toSet()
        if (namedApps(listOfNotNull(press.name, a.label) + a.names + a.cardNames.orEmpty() + a.rowNames, labels).any { it !in same }) return null
        val launchable = phone.launchable()
        if (launchable.any { (p, l) -> !phone.isBlocked(p) && LauncherAllow.normLabel(l) == name }) return null // 허용한 앱과 이름이 같다
        return oneToAsk(same, launchable.map { it.first }.toSet(), phone::never)?.let { Opened(it, name) }
    }

    /** 이름이 같은 막힌 앱들([same]) 가운데 여쭤볼 하나. 여럿이면 앱 서랍에서 열 수 있는 것이 하나일 때만. 은행·결제·인증 앱이나 보호 앱이 섞여 있으면 없다. */
    fun oneToAsk(same: Collection<String>, launchable: Set<String>, never: (String) -> Boolean): String? =
        if (same.any(never)) null else same.singleOrNull() ?: same.filter { it in launchable }.singleOrNull()

    /** 같은 줄의 글까지 볼 누르기인가: 이름이 없거나, 줄 끝의 작은 스위치라 이름이 켜짐·꺼짐뿐일 수 있을 때. 줄 전체는 이름을 스스로 갖고 있다. */
    fun needsRow(label: String, checkable: Boolean, width: Int, windowWidth: Int): Boolean = label.isBlank() || (checkable && width * 2 < windowWidth)

    /** [rowTexts]가 보는 화면 칸들. */
    internal interface RowTree<N : Any> {
        fun parent(n: N): N?
        fun children(n: N): List<N>
        fun clickable(n: N): Boolean
        fun checkable(n: N): Boolean
        fun scrolls(n: N): Boolean
        /** 화면에서 차지한 세로 자리(위, 아래). */
        fun span(n: N): Pair<Int, Int>
        /** 그 칸 자신의 글. 없으면 빈 글. */
        fun own(n: N): String
        /** 줄 이름으로 쓸, 그 칸과 안쪽의 글들. 안 보이면 비어 있다. */
        fun texts(n: N): List<String>
    }

    /**
     * [n]과 같은 줄의 글들. 누를 수 있는 가까운 조상에 글이 있으면 그 칸의 글, 없으면 글이 나올 때까지 몇 칸만 올라간다(스위치만 따로 감싼 틀이 있다).
     * 여러 줄이 든 칸(스크롤되는 목록, 다른 줄에도 누를 것이 있는 칸)에 닿으면 거기서 [n]과 세로로 나란한 칸의 글만 본다: 이름과 스위치가 목록 바로 아래의 형제인 화면이 있다.
     */
    internal fun <N : Any> rowTexts(n: N, tree: RowTree<N>): List<String> {
        val own = tree.own(n)
        val at = tree.span(n)
        fun texts(box: N, beside: Boolean): List<String>? {
            val out = ArrayList<String>(6)
            if (!beside) tree.own(box).takeIf { it.isNotEmpty() }?.let { out += it }
            for (c in tree.children(box)) {
                if (out.size >= 6) break
                if (c != n && (!beside || sameLine(at, tree.span(c)))) out += tree.texts(c)
            }
            return out.takeIf { o -> o.any { it != own } }
        }
        val up = generateSequence(tree.parent(n)) { tree.parent(it) }.take(4).toList()
        val inner = up.takeWhile { !tree.scrolls(it) }
        inner.take(3).firstOrNull { tree.clickable(it) }?.let { texts(it, false) }?.let { return it }
        for (box in up.take(inner.size + 1)) {
            val many = tree.scrolls(box) || tree.children(box).any { c -> c != n && (tree.clickable(c) || tree.checkable(c)) && !sameLine(at, tree.span(c)) }
            texts(box, many)?.let { return it }
            if (many) break
        }
        return emptyList()
    }

    /** 세로로 나란한가: 한쪽의 가운데가 다른 쪽 안에 있다. 위아래 이웃 줄과 가장자리만 겹치는 것은 아니다. */
    fun sameLine(a: Pair<Int, Int>, b: Pair<Int, Int>): Boolean {
        fun holds(o: Pair<Int, Int>, i: Pair<Int, Int>): Boolean { val mid = (i.first + i.second) / 2; return i.second > i.first && mid >= o.first && mid < o.second }
        return holds(a, b) || holds(b, a)
    }

    /** 쳐 넣으려는 글에 이름이 든 막힌 앱의 패키지들([rejectsTyped]와 같은 부분 일치). */
    fun typedApps(text: String?, labels: Map<String, Set<String>>): List<String> {
        val t = norm(text)
        return labels.filterKeys { it.isNotEmpty() && t.contains(it) }.values.flatten().distinct()
    }
}

/** 짧은 누르기 하나. [name]: 눌리는 요소의 첫 이름. [checkable]: 스위치·체크 칸이거나 그것을 품고 있다. */
class OpeningPress(val name: String?, val checkable: Boolean)

/** 누르기가 열 막힌 앱과, 화면에서 맞은 이름([LauncherAllow.normLabel]). */
internal class Opened(val pkg: String, val name: String)

/** 이름으로 막힌 앱을 가르는 데 필요한 이 폰의 사정. */
internal interface PhoneApps {
    /** 이름(소문자) -> 그 이름을 쓰는 막힌 앱들([BlockedLabels.byLabel]). */
    fun blocked(): Map<String, Set<String>>
    /** 최근 앱 화면에서 누를 수 있는 카드의 이름([openAppNames]). */
    fun openCards(): Set<String>
    /** 앱 서랍에서 열 수 있는 앱들의 (패키지, 이름). */
    fun launchable(): List<Pair<String, String>>
    fun isBlocked(pkg: String): Boolean
    /** 이 창으로 허용하지 않는 앱인가(은행·결제·인증 앱, 보호 앱). */
    fun never(pkg: String): Boolean
    /** [pkg]의 지금 창이 설정 앱의 첫 화면인가. */
    fun settingsHome(pkg: String?): Boolean
}

/** 막힌 앱의 이름을 누르는 것을 막는 관문. 여는 누르기면 거절하기 전에 한 번 여쭤본다. */
internal object NamedPress {
    class Refusal(val note: String, val apps: List<String>)

    /** 허용됐는데 화면이 달라져 누르지 않았다([ErrorCode.STALE]). */
    const val ALLOWED_STALE = "The user just allowed this app, but the screen changed, so nothing was pressed. Read the screen and press again, or use phone_navigate open_app."

    /** 이름 때문에 거절할 누르기인가. [asked]: 방금 허용된 이름 - 그 이름만 같은, 앱 서랍에서 열 수 없는 앱은 세지 않는다. */
    fun refusal(a: Auth, phone: PhoneApps, asked: String? = null): Refusal? {
        val labels: Map<String, Set<String>> by lazy {
            val all = phone.blocked()
            if (asked == null) all else {
                val launchable = phone.launchable().map { it.first }.toSet()
                all.mapValues { (l, apps) -> if (LauncherAllow.normLabel(l) == asked) apps.filterTo(LinkedHashSet()) { it in launchable } else apps }.filterValues { it.isNotEmpty() }
            }
        }
        // 최근 앱 화면: 이름이 허용한 앱과 같은 카드만 누른다
        val pressing = a.cardNames ?: (a.names + listOfNotNull(a.label))
        if (a.scene.recentsScreen && RecentsCards.refuses(a.action, a.turnsCards, pressing, phone::openCards) { labels.keys })
            return Refusal("최근 앱 화면의 막힌 자리", LaunchSurfaces.namedApps(pressing, labels)) // i18n:log
        // 0.2.7 C-2 ②: 런처·공유 시트·최근 앱·설정에서 차단 앱 이름을 누르면 미리 거부
        if (LaunchSurfaces.checksName(a.action, a.turnsCards, a.scrolls, a.scene.recentsScreen) && LaunchSurfaces.rejectsPress(a.pkg, a.label, a.rowNames, labels.keys))
            return Refusal("차단 앱 열기 시도", LaunchSurfaces.namedApps(listOfNotNull(a.label) + a.rowNames, labels)) // i18n:log
        return null
    }

    /**
     * 이름 관문을 지나 [gate](평소 관문)로 간다. 허용되면 [back]이 준 새 장면으로 처음부터 다시 지난다 - 한 번의 누르기에서 여쭤보기는 한 번뿐이다.
     * @param ask 여쭤보고 답을 기다린다([PolicyEngine.askBefore])
     * @param back 창이 닫히고 원래 화면이 돌아온 뒤의 새 장면. 돌아오지 않으면 null
     * @param refused 정말 거절할 때만 남기는 기록
     */
    suspend fun authorize(
        a: Auth, phone: PhoneApps, ask: suspend (String) -> PolicyEngine.HereAnswer, back: suspend () -> SceneFacts?,
        refused: suspend (String) -> Unit, gate: suspend (Auth) -> Boolean,
    ): Boolean {
        val no = refusal(a, phone) ?: return gate(a)
        val app = LaunchSurfaces.openedApp(a, phone)
        val answer = app?.let { ask(it.pkg) }
        if (app == null || answer?.cause != null) { refused(no.note); throw refusedBy(answer) ?: deniedBy(DenyCauses.POLICY, no.apps) }
        val fresh = a.at(back() ?: throw ToolException(ErrorCode.STALE, ALLOWED_STALE))
        refusal(fresh, phone, app.name)?.let { refused(it.note); throw deniedBy(DenyCauses.POLICY, it.apps) }
        return gate(fresh)
    }

    /** 여쭤본 답(또는 이미 받은 답) 때문에 하지 않는다. 여쭤보지 않은 것이면 null = 지금까지의 거절. */
    fun refusedBy(answer: PolicyEngine.HereAnswer?): ToolException? =
        answer?.cause?.takeIf { it == DenyCauses.APP_REFUSED || it == DenyCauses.APP_NO_ANSWER }?.let { deniedBy(it, answer.apps) }

    /** 허용된 뒤 누르지 못하고 끝난 까닭: 화면이나 요소가 달라진 것이면 [ALLOWED_STALE]. 승인 창이 닫힌 까닭은 그대로 둔다. */
    fun afterAllowed(e: ToolException): ToolException =
        if ((e.code == ErrorCode.STALE || e.code == ErrorCode.TARGET_CHANGED) && e.message != APPROVAL_CLOSED_DETAIL && e.message != MONEY_CHANGED_DETAIL) ToolException(ErrorCode.STALE, ALLOWED_STALE) else e
}

/**
 * 제목에 막힌 앱 이름이 있었던 설정 창들. "앱 정보"를 밀면 이름은 위로 사라지고 [강제 중지]·[삭제]는 남으므로, 한 번 맞은 창은 제목이 안 보여도 누르기를 계속 거부한다.
 * 하위 화면에 들어가면 창이 목록에서 잠깐 빠지므로 빠졌다고 지우지 않는다. 최근에 본 [MAX]개만 기억하고, 허용된 앱은 볼 때 지운다.
 */
internal class TitledWindows {
    private val seen = object : LinkedHashMap<Pair<Int, String>, Set<String>>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, String>, Set<String>>): Boolean = size > MAX
    }

    /** 이미 기억한 창인가. */
    @Synchronized fun knows(winId: Int, pkg: String): Boolean = (winId to pkg) in seen

    /** 창 [winId]([pkg])의 지금 제목에서 [named]가 맞았다(없으면 빈 목록). 이 창에서 거부할 막힌 앱들: 지금 제목의 앱, 없으면 전에 맞았던 앱. */
    @Synchronized fun look(winId: Int, pkg: String, named: List<String>, blocked: (String) -> Boolean): List<String> {
        val key = winId to pkg
        val now = named.filter(blocked)
        val all = (seen[key].orEmpty() + now).filterTo(LinkedHashSet(), blocked)
        if (all.isEmpty()) seen.remove(key) else seen[key] = all
        return now.ifEmpty { all.toList() }
    }

    companion object {
        const val MAX = 16
        val shared = TitledWindows()
    }
}

/**
 * 앱 이름 일치 (0.2.8 L-13). 이름이 글에 "단어"로 들어 있을 때만 일치한다: 앞은 글자·숫자가 아니어야 하고, 뒤도 글자·숫자가 아니거나 한글 조사(을·를·이·가·은·는·에·의·로·으로·에서)여야 한다.
 * "토스"는 "토스를 열어줘"에 일치하고 "토스트"에는 안 맞는다. "PASS"는 "Passwords"·"1Password"에 안 맞는다. 이름 길이 하한은 두지 않는다(2자 "토스"도 막힌다).
 */
object NameMatch {
    private val PARTICLES = listOf("으로", "에서", "을", "를", "이", "가", "은", "는", "에", "의", "로") // i18n:detect

    /** [text]에 [label](소문자 정규화된 이름)이 단어로 들어 있나. */
    fun contains(text: String?, label: String): Boolean {
        val t = (text ?: "").lowercase(Locale.ROOT)
        if (t.isEmpty() || label.isEmpty()) return false
        var from = 0
        while (true) {
            val i = t.indexOf(label, from)
            if (i < 0) return false
            val j = i + label.length
            val beforeOk = i == 0 || !t[i - 1].isLetterOrDigit()
            if (beforeOk && afterOk(t, j)) return true
            from = i + 1
        }
    }

    private fun afterOk(t: String, j: Int): Boolean {
        if (j >= t.length || !t[j].isLetterOrDigit()) return true
        val rest = t.substring(j)
        return PARTICLES.any { p -> rest.startsWith(p) && (rest.length == p.length || !rest[p.length].isLetterOrDigit()) }
    }

    fun containsAny(text: String?, labels: Set<String>): Boolean = labels.any { contains(text, it) }
}

/** 화면 도구가 끝난 직후 차단 앱이 화면에 새로 보이나(링크·공유·최근 앱 등으로 열렸을 때) - 보이면 홈으로 나가고 거부한다. */
object PostActionGuard {
    enum class Verdict { NONE, BOUNCE, WATCH }

    /**
     * BOUNCE: 차단 앱이 보인다. WATCH: 동작 전에는 없던 "패키지를 모르는 앱 창"(스플래시 등)이 생겼다 - 일반 앱 것일 수 있어 되튕기지 않고, 패키지가 확정돼
     * 차단 앱이면 이벤트 감시([LaunchWatch])가 즉시 되튕긴다(0.2.8 H-5 ①).
     */
    fun verdict(scene: SceneFacts, isBlocked: (String) -> Boolean, unknownBefore: Boolean): Verdict = when {
        scene.bouncePackages.any(isBlocked) -> Verdict.BOUNCE
        scene.unknownApp && !unknownBefore -> Verdict.WATCH
        else -> Verdict.NONE
    }

    fun shouldBounce(scene: SceneFacts, isBlocked: (String) -> Boolean): Boolean = verdict(scene, isBlocked, true) == Verdict.BOUNCE
}

/**
 * 이벤트 방식 감시 (0.2.8 H-5 ②). 에이전트 조작이 시작·끝날 때마다 감시 창([WINDOW_MS])을 연다. 창이 열려 있는 동안 접근성 서비스가 받는 창 변화 이벤트에서
 * 차단 앱이 보이면 즉시 홈으로 나가고 기록을 남긴다. 폴링과 달리 느린 시작(1초 넘게 걸리는 앱·스플래시 뒤 본 화면)도 놓치지 않고 도구 응답 지연도 없다.
 * 사람이 직접 연 경우는 WorkSession의 사용자 전환 판정으로 뺀다. 감시 창 안에 들어온 다음 명령은 기존 관문(차단 앱이 떠 있는지 다시 본다)이 막는다.
 * 되튕겼다는 표시는 다음 도구 응답·phone_status에 한 번 실린다(되튕긴 앱의 이름은 `bounced_apps`에 따로).
 */
object LaunchWatch {
    const val WINDOW_MS = 10_000L
    const val REBOUNCE_GAP_MS = 1_200L
    const val FLAG = "bounced_blocked_app"

    @Volatile private var armedUntil = 0L
    @Volatile private var lastBounceAt = 0L
    @Volatile private var streak = 0
    @Volatile private var bounced = false
    /** 아직 알리지 않은 되튕김의 앱(패키지)들. [bouncedApps]를 잡고 읽고 쓴다. */
    private val bouncedApps = LinkedHashSet<String>()
    /** 정지 단추·emergencyStop으로 끈 상태: 다음 에이전트 조작 명령이 감시를 다시 켤 때까지 유지(사람 손만 닿는 길, 0.2.9 M-18 중 유지분). */
    @Volatile private var stopped = false
    /** 작업이 "도구 실행 중 또는 마지막 명령 뒤 90초 이내"인가(서비스가 붙을 때 `WorkSession.guardWindowOpen`을 연결). 감시는 "마지막 조작 뒤 10초"와 이 값 중 더 긴 쪽이다(0.2.10 M-20). 작은 창 수명(5분)과 따로다 - 오래 조용하면 사람이 연 차단 앱을 되튕기지 않는다. */
    @Volatile var sessionActive: () -> Boolean = { false }
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "launch-watch").apply { isDaemon = true } }

    /**
     * 넘겨주기(사람 차례, docs/spec-handoff.md H-FR-008, 개정 1)가 진행 중인가. 켜져 있는 동안 **90초 작업 창([sessionActive])만** 꺼진다:
     * 사람이 직접 연 은행 앱을 되튕기면 넘겨주기가 뜻이 없다. 마지막 조작 뒤 10초 창([armedUntil])과 그 안의 스플래시 재확인·잠금 해제 검사 표시는 지우지 않고 스스로 끝나게 둔다 -
     * Claude 자신의 조작(딥링크·탭·인텐트)이 방금 띄운 차단 앱은 넘겨주기 중이라도 튕긴다(리뷰 H-1). `phone_handoff start`는 조작이 아니라 창을 새로 열지도 닫지도 않는다.
     * :safety 조립이 `engine.handoff.isRunning`(부작용 없는 읽기)으로 연결한다.
     */
    @Volatile var handoffActive: () -> Boolean = { false }

    /** [다 했어요] 직후 조용한 틈의 끝 시각(0이면 없음, 개정 1 M-2). 이 안에서는 90초 작업 창이 다시 켜지지 않는다. */
    @Volatile private var quietUntil = 0L
    /** 기다리는 Claude가 없어 90초 작업 창을 다시 켜지 않는 상태: 다음 조작 명령이 [arm]할 때까지 유지(개정 1 M-2). */
    @Volatile private var resumeGuardAfterNextArm = false

    const val QUIET_AFTER_DONE_MS = 3_000L

    fun arm(now: Long = android.os.SystemClock.elapsedRealtime()) { if (handoffActive()) return; armedUntil = now + WINDOW_MS; stopped = false; resumeGuardAfterNextArm = false }
    fun armed(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean =
        !stopped && (now < armedUntil || (!handoffActive() && !resumeGuardAfterNextArm && now >= quietUntil && sessionActive()))

    /**
     * [다 했어요]·잠금 해제로 사람 차례가 끝났다(개정 1 M-2): 홈 전환·창 목록이 따라올 틈([QUIET_AFTER_DONE_MS])만큼 90초 작업 창을 미룬다.
     * [claudeWaiting]이 거짓이면(기다리는 Claude가 없다) 다음 조작 명령이 [arm]할 때까지 90초 작업 창을 켜지 않는다 - 사람이 쓰던 은행 앱을 토스트와 함께 튕기지 않게.
     */
    fun onHumanDone(claudeWaiting: Boolean, now: Long = android.os.SystemClock.elapsedRealtime()) {
        quietUntil = now + QUIET_AFTER_DONE_MS
        resumeGuardAfterNextArm = !claudeWaiting
    }

    /** phone_finish·작업 종료: 감시를 끄지 않는다(0.2.10 H-7). 일부러 아무것도 하지 않는 자리 - 감시는 마지막 조작 뒤 10초(그리고 "마지막 명령 뒤 90초 이내" 작업 중 표시가 남아 있는 동안) 그대로다. 대가: 그 안에 사람이 은행 앱을 열면 한 번 튕긴다(받아들임). 시간 초과로 작은 창이 닫힌 뒤(마지막 명령 5분 뒤)에는 이미 90초가 지나 튕기지 않는다. */
    fun onWorkFinished() {}

    /** 연속 되튕김 상한(0.2.10 L-27). 그 뒤로는 [REBOUNCE_GAP_MS]가 지날 때까지 다시 튕기지 않는다. */
    const val MAX_STREAK = 5
    const val STREAK_RESET_MS = 5_000L

    fun markBounced(now: Long = android.os.SystemClock.elapsedRealtime(), apps: Collection<String> = emptyList()) {
        streak = if (now - lastBounceAt > STREAK_RESET_MS) 1 else streak + 1
        synchronized(bouncedApps) { bounced = true; bouncedApps += apps }
        lastBounceAt = now
    }
    /** 표시를 읽고 지운다. 되튕긴 적이 없으면 null, 있으면 그 앱의 패키지들. */
    fun takeBounced(): List<String>? = synchronized(bouncedApps) {
        if (!bounced) null else { bounced = false; bouncedApps.toList().also { bouncedApps.clear() } }
    }
    fun consumeBounced(): Boolean = takeBounced() != null

    /**
     * 순수 판정: 이 이벤트로 되튕겨야 하나. 감시 창 안에서 차단 앱이 보이면 "사람이 연 앱"인지와 상관없이 무조건 되튕긴다(0.2.9 H-6).
     * 되튕긴 뒤 [REBOUNCE_GAP_MS] 안에 같은 차단 앱이 다시 앞에 와도 다시 튕긴다(0.2.10 L-27). 연속 [MAX_STREAK]회를 넘으면 간격이 지날 때까지 멈춘다(무한 반복 방지).
     * [appWindowBlocked]는 차단 앱의 "앱 창"이 보이는지(오버레이는 세지 않는다, 0.2.10).
     */
    fun shouldBounceOnEvent(now: Long, armedNow: Boolean, lastBounceAt: Long, streak: Int, keyguardLocked: Boolean, appWindowBlocked: () -> Boolean): Boolean {
        if (!armedNow) return false
        // 0.2.11 M-22: 잠금 화면에서는 되튕기지 않는다(사용자가 잠금 화면에서 결제 앱을 직접 여는 것까지 튕기면 안 된다). 화면 도구는 잠금 중 전부 거부되므로 잃는 보호는 없다.
        // 사람이 연 앱으로 오판해 막는 일도 없다: 잠금이 풀린 뒤 앞에 남은 차단 앱은 그때 오는 이벤트로 다시 판정되고, 감시가 켜져 있으면 되튕긴다.
        if (keyguardLocked) return false
        if (now - lastBounceAt < REBOUNCE_GAP_MS && streak >= MAX_STREAK) return false
        return appWindowBlocked()
    }

    // ---------- 0.2.12 L-32: 잠금 해제 직후 한 번 검사 ----------
    const val UNLOCK_CHECK_MS = 5 * 60_000L
    /** 감시가 켜진 동안 잠금 화면에서 차단 앱이 보였다는 표시(만료 시각). 0이면 없음. 감시가 꺼진 상태에서는 만들어지지 않는다 - 사람의 평소 잠금 화면 결제는 건드리지 않는다. */
    @Volatile private var unlockCheckUntil = 0L

    /** 잠금이 풀린 뒤 표시를 유지하며 다시 보는 시간과 간격(0.2.13 L-35). 창 목록이 잠금 직후 늦게 따라올 수 있다. */
    const val UNLOCK_RECHECK_WINDOW_MS = 3_000L
    const val UNLOCK_RECHECK_GAP_MS = 300L
    /** 잠금이 풀린 뒤 첫 판정 시각(0이면 아직). */
    @Volatile private var unlockSeenAt = 0L

    fun markUnlockCheck(now: Long = android.os.SystemClock.elapsedRealtime()) { unlockCheckUntil = now + UNLOCK_CHECK_MS; unlockSeenAt = 0L }
    fun unlockCheckPending(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean = unlockCheckUntil != 0L && now < unlockCheckUntil
    /** 표시를 쓰고 지운다. */
    fun consumeUnlockCheck() { unlockCheckUntil = 0L; unlockSeenAt = 0L }

    enum class UnlockStep { KEEP_CHECKING, DONE }

    /**
     * 순수 판정(0.2.13 L-35): 표시는 실제로 판정한 뒤 지운다. 되튕겼으면 끝. 아니면 첫 판정 시각 [seenAt]부터 [UNLOCK_RECHECK_WINDOW_MS] 동안은 계속 다시 본다(그 뒤 끝).
     */
    fun unlockStep(now: Long, seenAt: Long, bounced: Boolean): UnlockStep =
        if (bounced || (seenAt != 0L && now - seenAt >= UNLOCK_RECHECK_WINDOW_MS)) UnlockStep.DONE else UnlockStep.KEEP_CHECKING

    enum class Action { NONE, BOUNCE, MARK_UNLOCK_CHECK }

    /**
     * 순수 판정(이벤트·잠금 해제 방송 공통).
     *  - 잠금 중: 되튕기지 않는다(M-22). 감시가 켜져 있고 차단 앱이 보이면 "잠금 해제 직후 한 번 검사" 표시만 남긴다.
     *  - 잠금이 풀린 뒤: 감시가 켜져 있거나 표시가 있으면 판정한다(표시는 감시 여부와 상관없이 그 한 번은 되튕긴다).
     */
    fun decide(now: Long, armedNow: Boolean, unlockPending: Boolean, keyguardLocked: Boolean, lastBounceAt: Long, streak: Int, appWindowBlocked: Boolean): Action {
        if (keyguardLocked) return if (armedNow && appWindowBlocked) Action.MARK_UNLOCK_CHECK else Action.NONE
        if (!armedNow && !unlockPending) return Action.NONE
        return if (shouldBounceOnEvent(now, true, lastBounceAt, streak, false) { appWindowBlocked }) Action.BOUNCE else Action.NONE
    }

    /** 잠금 해제 방송(ACTION_USER_PRESENT)에서 부른다. 표시가 있을 때만 한 번 판정한다. */
    fun onUserPresent(svc: AgentAccessibilityService) {
        if (!unlockCheckPending()) return
        pool.execute { try { handle(svc, null, 0) } catch (_: Exception) {} }
    }

    /** 정지 단추: 감시를 즉시 끈다. 에이전트 조작 명령이 다시 [arm]할 때까지 꺼져 있다. */
    fun disarm() { armedUntil = 0L; stopped = true; unlockCheckUntil = 0L; resumeGuardAfterNextArm = false; quietUntil = 0L }

    /** 되튕겼음을 폰에 알린다(앱 이름은 넣지 않는다, 0.2.9 H-6). */
    fun bounceNotice(t: io.github.yesman9692.errandy.safety.text.SafetyTexts): String = t.get(io.github.yesman9692.errandy.safety.R.string.safety_bounce_notice)
    fun toast(svc: AgentAccessibilityService) {
        io.github.yesman9692.errandy.safety.overlay.WorkSession.showBlocked()
        try { android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(svc, bounceNotice(io.github.yesman9692.errandy.safety.text.ResSafetyTexts(svc)), android.widget.Toast.LENGTH_LONG).show() } } catch (_: Exception) {}
    }

    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val dirty = java.util.concurrent.atomic.AtomicBoolean(false)
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "launch-watch-timer").apply { isDaemon = true } }
    /** 패키지를 모르는 앱 창(스플래시 등)이 남아 있는 동안 다시 보는 간격과 최대 횟수(≈ 4.5초). 이벤트가 합쳐져 빠져도 패키지가 확정되는 때를 놓치지 않는다. */
    private const val RECHECK_MS = 300L
    private const val RECHECK_MAX = 15

    /**
     * 접근성 서비스의 창 변화 이벤트에서 부른다(메인 스레드). 판정은 별도 스레드에서 한다.
     * 이벤트 패키지가 차단 앱이면 합치지 않고 즉시 되튕긴다. 그 밖의 이벤트는 판정이 도는 중이면 "다시 볼 것" 표시만 켜 두고, 판정이 끝나면 한 번 더 돈다(0.2.9 M-16).
     */
    fun onWindowEvent(svc: AgentAccessibilityService, pkg: String?) {
        if (!armed() && !unlockCheckPending()) return
        val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return
        if (pkg != null && engine.isBlockedPackage(pkg)) {
            pool.execute { try { handle(svc, pkg, 0) } catch (_: Exception) {} }
            return
        }
        dirty.set(true)
        if (!pending.compareAndSet(false, true)) return
        pool.execute {
            try {
                while (dirty.getAndSet(false)) handle(svc, pkg, 0)
            } catch (_: Exception) {
            } finally {
                pending.set(false)
                if (dirty.get() && armed()) onWindowEvent(svc, null) // 끝나는 순간에 들어온 이벤트
            }
        }
    }

    /** 여쭤보는 창의 답은 여기서 기다린다. 감시 스레드([pool])를 붙들면 그동안 은행 앱을 튕기지 못한다. */
    private val asker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "here-ask").apply { isDaemon = true } }
    private val asking = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 막힌 앱을 홈으로 보내지 않아도 되는가. 여쭤볼 수 있으면 다른 스레드에 맡기고 바로 돌아온다. 여쭤보지 않기로 한 앱이면 화면을 그대로 둔다(관문은 계속 막는다).
     * 은행·결제·인증 앱처럼 이 창으로 허용하지 않는 것은 false = 지금까지처럼 홈으로. [seen]은 감시가 본 앱 창들 - 관문의 창 목록이 늦어도 은행 앱을 놓치지 않는다.
     */
    internal fun askInstead(engine: io.github.yesman9692.errandy.safety.policy.PolicyEngine, seen: Collection<String> = emptyList()): Boolean =
        if (seen.any { engine.isBlockedPackage(it) && io.github.yesman9692.errandy.safety.policy.HereAsk.neverHere(it, engine.appLabel(it)) }) false
        else when (engine.hereDecision()) {
            is io.github.yesman9692.errandy.safety.policy.HereAsk.Decision.Ask -> {
                if (asking.compareAndSet(false, true)) asker.execute {
                    try { kotlinx.coroutines.runBlocking { engine.askHere() } } catch (_: Exception) {} finally { asking.set(false) }
                }
                true
            }
            io.github.yesman9692.errandy.safety.policy.HereAsk.Decision.Leave -> true
            io.github.yesman9692.errandy.safety.policy.HereAsk.Decision.Clear, io.github.yesman9692.errandy.safety.policy.HereAsk.Decision.AsBefore -> false
        }

    /** 누르기 직후 막힌 앱이 앞에 와서 여쭤본 결과. [cause]는 거부할 까닭(닫힌 값), 없으면 원래 결과를 그대로 낸다. [apps]는 그 막힌 앱의 패키지들. */
    internal class AfterPress(val allowed: Boolean, val cause: String?, val apps: List<String> = emptyList())

    /**
     * 누르기 직후 막힌 앱이 앞에 왔을 때: 그 자리에서 여쭤보고 답을 기다린다. null = 지금까지처럼 홈으로 보내고 거부한다(은행·결제·인증 앱 등).
     * [seen]은 방금 본 앱 창들이다.
     */
    internal suspend fun askAfterPress(engine: io.github.yesman9692.errandy.safety.policy.PolicyEngine, seen: Collection<String>): AfterPress? {
        if (seen.any { engine.isBlockedPackage(it) && io.github.yesman9692.errandy.safety.policy.HereAsk.neverHere(it, engine.appLabel(it)) }) return null
        val D = io.github.yesman9692.errandy.contracts.DenyCauses
        val a = engine.askHereFull()
        val apps = a.apps.ifEmpty { seen.filter { engine.isBlockedPackage(it) } }
        return when (a.result) {
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.ALLOWED -> AfterPress(true, null)
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.CLEARED -> AfterPress(false, null)
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.REFUSED -> AfterPress(false, D.APP_REFUSED, apps)
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.NO_ANSWER -> AfterPress(false, D.APP_NO_ANSWER, apps)
            // 여쭤보지 않기로 했거나 못 띄웠다. 누르기는 이미 나갔으므로 "누르지 않았다"로 읽힐 blocked_app 대신 policy
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.LEFT -> AfterPress(false, a.cause.takeIf { it != D.BLOCKED_APP } ?: D.POLICY, apps)
            io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult.AS_BEFORE -> null
        }
    }

    private fun handle(svc: AgentAccessibilityService, pkg: String?, attempt: Int) {
        val engine = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val blockedPkg = pkg != null && engine.isBlockedPackage(pkg)
        val locked = svc.isKeyguardLockedNow()
        val armedNow = armed(now)
        val pendingUnlock = !locked && unlockCheckPending(now)
        if (!armedNow && !pendingUnlock) return
        // 0.2.10: 이벤트 패키지만으로는 되튕기지 않는다(오버레이·시스템 창의 이벤트일 수 있다). 차단 앱의 "앱 창"이 목록에 있을 때만.
        val q = QuickScene.of(svc.quickWindowPackages())
        val appBlocked = q.bouncePackages.any { engine.isBlockedPackage(it) }
        // 0.2.13 L-35: 잠금 중이라도 감시가 켜져 있는 동안 차단 패키지 이벤트가 오면 창이 목록에 없어도 표시를 남긴다(잠금 직후 창 목록이 늦게 따라올 수 있다)
        val seenBlocked = appBlocked || (locked && blockedPkg)
        if (pendingUnlock && unlockSeenAt == 0L) unlockSeenAt = now
        val action = decide(now, armedNow, pendingUnlock, locked, lastBounceAt, streak, seenBlocked)
        when (action) {
            Action.MARK_UNLOCK_CHECK -> { markUnlockCheck(now); return }
            Action.BOUNCE -> {
                if (!askInstead(engine, q.bouncePackages)) {
                    markBounced(now, q.bouncePackages.filter { engine.isBlockedPackage(it) })
                    svc.global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                    toast(svc)
                    try { blockingSuspend { engine.check(io.github.yesman9692.errandy.safety.tools.ActionRequest("launch_watch", null, io.github.yesman9692.errandy.safety.tools.Risk.BLOCKED, "차단 앱이 화면에 나타남(이벤트 감시) - 홈으로 나감")) } } catch (_: Exception) {} // i18n:log
                }
                if (pendingUnlock) consumeUnlockCheck() // 판정해 되튕겼으니 표시를 지운다
                return
            }
            Action.NONE -> {}
        }
        // 잠금 해제 뒤 3초 동안 300ms 간격으로 다시 본다. 표시는 판정한 뒤(되튕김) 또는 3초가 지난 뒤에 지운다
        if (pendingUnlock) {
            if (unlockStep(now, unlockSeenAt, false) == UnlockStep.DONE) { consumeUnlockCheck(); return }
            timer.schedule({ pool.execute { try { handle(svc, null, attempt + 1) } catch (_: Exception) {} } }, UNLOCK_RECHECK_GAP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            return
        }
        // 패키지를 모르는 앱 창이 있으면(스플래시: 루트를 못 읽는 시작 창) 패키지가 확정될 때까지 다시 본다
        // (이벤트 패키지가 차단 앱인데 앱 창이 아직 목록에 없는 경우도 같이 다시 본다)
        if (!locked && (q.unknownApp || blockedPkg) && attempt < RECHECK_MAX && armed(now)) {
            timer.schedule({ pool.execute { try { handle(svc, null, attempt + 1) } catch (_: Exception) {} } }, RECHECK_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}

/** 가벼운 창 점검 결과를 정책 관문용 장면 값으로 바꾼 것. 앱 창 유형인데 패키지를 모르면 unknownApp. */
class QuickScene private constructor(
    override val visiblePackages: List<String>, override val unknownApp: Boolean, override val bouncePackages: List<String> = visiblePackages,
) : SceneFacts {
    override val protectedHit: Boolean = false
    override val noticePanelOpen: Boolean = false
    override val primaryPackage: String? get() = visiblePackages.firstOrNull()

    companion object {
        /** [wins]는 (패키지, 앱 창 유형인가). 못 읽었으면(null) 빈 장면. */
        fun of(wins: List<Pair<String?, Boolean>>?): QuickScene {
            val w = wins ?: return QuickScene(emptyList(), false)
            return QuickScene(w.mapNotNull { it.first }.distinct(), w.any { it.first == null && it.second }, w.filter { it.second }.mapNotNull { it.first }.distinct())
        }
    }
}

/** 일시 중단하지 않는 정책 점검(check)을 일반 스레드에서 부르는 작은 도우미. 2초 안에 안 끝나면 포기한다. */
internal fun <T> blockingSuspend(block: suspend () -> T): T? {
    var out: Result<T>? = null
    val latch = java.util.concurrent.CountDownLatch(1)
    block.startCoroutine(Continuation(EmptyCoroutineContext) { out = it; latch.countDown() })
    latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
    return out?.getOrNull()
}

/** 차단 앱의 이름들과 그 이름의 패키지(PackageManager 이름 + 실행 화면(액티비티) 이름 + 한국어·영어 이름 + 다른 프로필 앱 이름, 정규화·소문자). 잠깐 기억한다(차단 목록 변경은 곧 반영). */
object BlockedLabels {
    private const val TTL_MS = 30_000L
    @Volatile private var cache: Pair<Long, Map<String, Set<String>>>? = null
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    /** 차단 목록이 바뀔 때마다 오르는 세대 번호. 모으기를 시작한 세대와 끝난 세대가 다르면 그 결과를 기억에 쓰지 않는다(0.2.10 L-25). */
    private val generation = java.util.concurrent.atomic.AtomicLong(0)
    private val refresher = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "blocked-labels").apply { isDaemon = true } }

    /**
     * 이름을 모으는 일(앱 전체 훑기 + 패키지 리소스 읽기)은 수백 ms가 걸려 눌러 보는 동작마다 하면 느려진다(0.2.8 M-14).
     * 기억이 있으면 오래됐어도 바로 돌려주고 뒤에서 새로 모은다(차단 목록 변경은 한 번의 갱신 뒤 반영). 처음에는 기다려서 모은다.
     */
    fun collect(svc: AgentAccessibilityService, policy: PolicyGate): Set<String> = byLabel(svc, policy).keys

    /** 이름(소문자) -> 그 이름을 쓰는 막힌 앱의 패키지들. */
    fun byLabel(svc: AgentAccessibilityService, policy: PolicyGate): Map<String, Set<String>> {
        val now = System.currentTimeMillis()
        val c = cache
        if (c != null) {
            if (now - c.first >= TTL_MS && refreshing.compareAndSet(false, true)) {
                refresher.execute { try { val g = generation.get(); store(gather(svc, policy), g) } catch (_: Exception) {} finally { refreshing.set(false) } }
            }
            return c.second
        }
        val gen = generation.get()
        val fresh = gather(svc, policy)
        store(fresh, gen)
        return fresh
    }

    /** 서비스가 붙을 때 미리 모아 둔다. */
    fun prewarm(svc: AgentAccessibilityService, policy: PolicyGate) {
        if (cache == null && refreshing.compareAndSet(false, true)) {
            refresher.execute { try { val g = generation.get(); store(gather(svc, policy), g) } catch (_: Exception) {} finally { refreshing.set(false) } }
        }
    }

    /** 모으기를 시작한 세대가 지금 세대와 같을 때만 기억한다(그사이 차단 목록이 바뀌었으면 버린다). 호출 쪽은 시작 전에 세대를 읽는다. */
    private fun store(v: Map<String, Set<String>>, startedGen: Long) { if (generation.get() == startedGen) cache = System.currentTimeMillis() to v }

    /** 차단 목록이 바뀌었을 때(사용자 추가 등) 다음 호출에서 새로 모으게 한다. */
    fun invalidate() { generation.incrementAndGet(); cache = null }

    private fun gather(svc: AgentAccessibilityService, policy: PolicyGate): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        fun add(pkg: String, label: String) { val l = label.trim().lowercase(Locale.ROOT); if (l.isNotEmpty()) out.getOrPut(l) { LinkedHashSet() } += pkg }
        try {
            val pm = svc.packageManager
            @Suppress("DEPRECATION")
            for (ai in pm.getInstalledApplications(0)) {
                if (!policy.isBlockedPackage(ai.packageName)) continue
                try { add(ai.packageName, pm.getApplicationLabel(ai).toString()) } catch (_: Exception) {}
                val resId = ai.labelRes
                if (resId != 0) try {
                    val ctx = svc.createPackageContext(ai.packageName, 0)
                    for (loc in listOf(Locale.KOREAN, Locale.ENGLISH)) {
                        val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(loc) }
                        try { add(ai.packageName, ctx.createConfigurationContext(conf).resources.getString(resId)) } catch (_: Exception) {}
                    }
                } catch (_: Exception) {}
            }
            // 0.2.8 L-12: 런처가 보여 주는 이름은 액티비티 라벨일 수 있다
            val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            for (ri in pm.queryIntentActivities(main, 0)) {
                if (policy.isBlockedPackage(ri.activityInfo.packageName)) try { add(ri.activityInfo.packageName, ri.loadLabel(pm).toString()) } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        // 다른 프로필(보안 폴더·듀얼 메신저)의 앱 이름
        try {
            for ((pkg, label) in io.github.yesman9692.errandy.safety.policy.InstalledApps.profileApps(svc)) if (policy.isBlockedPackage(pkg)) add(pkg, label)
        } catch (_: Exception) {}
        // 길이 하한은 두지 않는다("토스"는 막혀야 한다). 오탐은 단어 경계 일치([NameMatch])로 줄인다.
        return out
    }
}
