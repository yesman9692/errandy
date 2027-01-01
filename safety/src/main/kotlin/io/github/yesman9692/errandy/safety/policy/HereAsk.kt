package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.TextRef

/**
 * 막힌 앱이 화면에 나온 그 자리에서 "허용할까요?"를 여쭤볼지 정하고, 이번 작업에서 이미 받은 답을 기억한다. 안드로이드 없는 순수 코드.
 * 기억은 메모리에만 두고 작업 번호([TaskLedger.mark])에 묶는다. 작업이 끝나면 지워진다.
 * 작업 밖에서 받은 답은 "작업 밖" 묶음에 적는다: 곧 시작한 작업이 이어받고, 마지막 답에서 [OUTSIDE_MS]가 지나면 지워진다.
 */
class HereAsk(private val tasks: TaskLedger, private val isBlocked: (String?) -> Boolean) {
    companion object {
        /** 한 창에 함께 적는 앱의 최대 수. */
        const val MAX_APPS = 3
        /** 한 작업에서 거절과 시간 초과가 합쳐 이만큼이면 더 여쭤보지 않는다. */
        const val MAX_NOT_ALLOWED = 3
        /** 한 앱의 시간 초과가 이만큼이면 더 여쭤보지 않는다. */
        const val MAX_TIMEOUTS = 2
        /** 막힌 앱이 이만큼 뒤에도 있을 때만 여쭤본다(스쳐 가는 창). */
        const val SETTLE_MS = 300L
        /** 작업 밖에서 받은 답을 기억하는 시간. */
        const val OUTSIDE_MS = 10 * 60_000L

        /** 로그인·인증·계정 결제를 맡는 시스템 앱. 이 창을 띄울지에만 쓴다 - 사람이 직접 허용한 것을 막지 않는다. */
        val SIGN_IN: Set<String> = setOf("com.google.android.gms", "com.android.credentialmanager", "com.samsung.android.samsungpassautofill",
            "com.osp.app.signin", "com.sec.android.app.billing")
        fun isSignIn(pkg: String?): Boolean = PackageNames.normalize(pkg)?.let { it in SIGN_IN } ?: false

        /** 이 창으로 허용하지 않는 앱인가: 금융·결제·인증 앱, 이름이 금융처럼 보이는 앱, 로그인을 맡는 시스템 앱. */
        fun neverHere(pkg: String, label: String?): Boolean = isSignIn(pkg) || SuspiciousAppScanner.evaluate(pkg, label).suspicious
    }

    /** 창을 띄울지 볼 때의 바깥 사정. */
    data class Situation(
        val windows: List<WindowInfo>,
        /** 정지·일시정지·잠금. */
        val halted: Boolean = false,
        val handoff: Boolean = false,
        /** 다른 승인 창이나 이 창이 이미 떠 있다. */
        val approvalOpen: Boolean = false,
    )

    sealed class Decision {
        /** 막힌 앱이 없다. */
        object Clear : Decision()
        /** 여쭤본다. [pkgs]는 창에 적을 앱(보이는 이름 그대로). */
        data class Ask(val pkgs: List<String>) : Decision()
        /** 화면을 그대로 두고 막기만 한다. */
        object Leave : Decision()
        /** 지금까지처럼: 앱 창이면 홈으로 보내고 거부한다. */
        object AsBefore : Decision()
    }

    private val lock = Any()
    private var task: String? = null
    private val refused = HashSet<String>()
    private val timeouts = HashMap<String, Int>()
    /** 넘겨받아 직접 하시기로 한 앱. */
    private val own = HashSet<String>()
    private var notAllowed = 0
    /** 이 기억을 맞춘 때까지 끝난 작업의 수. 작업 밖의 기억이 어느 틈의 것인지 가른다. */
    private var gap = 0L
    private var lastAnswer = 0L

    /** 지금 자리의 기억으로 맞춘다. [lock]을 잡고 부른다. */
    private fun sync() {
        val m = tasks.mark()
        val keep = if (task != null) m.id == task else m.ended == gap && m.since - lastAnswer < OUTSIDE_MS
        if (!keep) { refused.clear(); timeouts.clear(); own.clear(); notAllowed = 0 }
        task = m.id; gap = m.ended
    }

    private fun norm(p: String) = PackageNames.normalize(p) ?: p

    /** 창 때문에 막힌 앱들(위젯은 뺀다). */
    fun blockedApps(windows: List<WindowInfo>): List<String> =
        windows.filter { !it.widget && it.pkg != null && isBlocked(it.pkg) }.mapNotNull { it.pkg }.distinctBy { norm(it) }

    fun decide(s: Situation, labelOf: (String) -> String?): Decision {
        val apps = blockedApps(s.windows)
        if (s.windows.any { it.widget && isBlocked(it.pkg) && DefaultBlockList.matches(norm(it.pkg.orEmpty())) }) return Decision.AsBefore
        if (apps.isEmpty()) return Decision.Clear
        // 순서가 뜻이 있다: 은행·인증 앱은 다른 창이 떠 있어도 늘 지금까지처럼 홈으로 보낸다
        if (apps.any { neverHere(it, try { labelOf(it) } catch (_: Exception) { null }) }) return Decision.AsBefore
        if (s.halted || s.handoff) return Decision.AsBefore
        synchronized(lock) {
            sync()
            if (apps.size > MAX_APPS) return Decision.AsBefore
            if (s.approvalOpen) return Decision.Leave
            if (notAllowed >= MAX_NOT_ALLOWED || apps.any { settled(norm(it)) }) return Decision.Leave
        }
        // 여쭤보는 창 자신도 보호 화면이라 닫히는 동안 잠깐 겹친다. 홈으로 보내지 않고 다음 명령에서 다시 본다
        if (s.windows.any { ProtectedScreens.isProtected(it) || it.pkg == null }) return Decision.Leave
        return Decision.Ask(apps)
    }

    /**
     * 막힌 앱 [pkg]를 누르거나 열기 전에 여쭤볼지. 앱이 아직 화면에 없으므로 창이 아니라 앱을 받는다. 기억과 횟수는 [decide]와 같은 것을 쓴다.
     * [Decision.Leave]는 이미 받은 답이나 횟수 때문이고(까닭은 [causeOf]), [Decision.AsBefore]는 지금까지의 거절 그대로다.
     */
    fun decideApp(pkg: String, s: Situation, labelOf: (String) -> String?): Decision {
        fun never(p: String) = neverHere(p, try { labelOf(p) } catch (_: Exception) { null })
        if (never(pkg) || ProtectedScreens.isProtectedPackage(pkg)) return Decision.AsBefore
        if (!isBlocked(pkg)) return Decision.Clear
        if (blockedApps(s.windows).any(::never)) return Decision.AsBefore
        if (s.halted || s.handoff || s.approvalOpen) return Decision.AsBefore
        if (s.windows.any { ProtectedScreens.isProtected(it) || it.pkg == null }) return Decision.AsBefore
        return synchronized(lock) { sync(); if (notAllowed >= MAX_NOT_ALLOWED || settled(norm(pkg))) Decision.Leave else Decision.Ask(listOf(pkg)) }
    }

    private fun settled(p: String) = p in refused || p in own || (timeouts[p] ?: 0) >= MAX_TIMEOUTS

    private fun outside(ended: Long) = "outside:$ended"
    /** 창을 띄우는 지금 자리(작업 번호 또는 작업 밖의 그 틈). 답을 적을 때 되돌려 준다. */
    fun currentTask(): String = tasks.mark().let { it.id ?: outside(it.ended) }

    /** 거절([허용 안 함], 뒤로 가기). [askedIn]은 창을 띄운 자리 - 그사이 그 작업이 끝났으면 적지 않는다. 작업 밖에서 띄운 뒤 작업이 시작됐으면 그 작업의 답이다. */
    fun noteRefused(pkgs: Collection<String>, askedIn: String?) = note(askedIn) { refused += pkgs.map { norm(it) }; notAllowed++ }
    fun noteTimeout(pkgs: Collection<String>, askedIn: String?) = note(askedIn) { pkgs.forEach { val p = norm(it); timeouts[p] = (timeouts[p] ?: 0) + 1 }; notAllowed++ }
    /** "막힌 앱" 넘겨주기를 [다 했어요]로 끝냈다: 그때 앞에 있던 앱은 이번 작업 동안 여쭤보지 않는다. */
    fun noteDoneByHand(windows: List<WindowInfo>) { val apps = blockedApps(windows); note(currentTask()) { own += apps.map { norm(it) } } }

    private fun note(askedIn: String?, f: () -> Unit) = synchronized(lock) { sync(); if (askedIn == outside(gap) || (task != null && askedIn == task)) { f(); lastAnswer = tasks.now() } }

    /** 지금 막고 있는 앱에 대해 Claude에게 줄 까닭(닫힌 값). */
    fun cause(windows: List<WindowInfo>): String = causeOf(blockedApps(windows))

    /** 거부를 정할 때 본 앱들([pkgs])의 까닭. 창을 다시 읽지 않아 까닭과 이름이 어긋나지 않는다. */
    fun causeOf(pkgs: Collection<String>): String {
        val apps = pkgs.map { norm(it) }
        return synchronized(lock) {
            sync()
            if (apps.any { it in refused }) DenyCauses.APP_REFUSED
            else if (apps.any { (timeouts[it] ?: 0) > 0 }) DenyCauses.APP_NO_ANSWER
            else DenyCauses.BLOCKED_APP
        }
    }
}

/** 막힌 자리의 여쭤보는 창. 금융·의심 앱은 여기에 오지 않으므로([HereAsk.neverHere]) 기간의 처음 값은 "계속"이다. */
internal fun SettingsSheet.Companion.here(apps: List<AppRef>, viewOnly: Boolean, requester: String? = null, floating: Boolean = false): SettingsSheet = SettingsSheet(
    requester = requester?.let { Raw(io.github.yesman9692.errandy.safety.tools.PlanTool.sanitize(it, 60)) } ?: TextRef(R.string.safety_settings_unnamed_device),
    lines = listOf(TextRef(R.string.safety_settings_allow_app, apps.joinToString(", ") { it.label })),
    bigWarnings = emptyList(), secondConfirms = emptyList(), reasonNote = null,
    allowDefault = AllowScope.ALWAYS, ask = AskApps(apps, viewOnly, here = true, floating = floating),
)
