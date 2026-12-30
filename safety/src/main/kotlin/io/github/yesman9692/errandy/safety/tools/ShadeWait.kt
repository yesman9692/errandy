package io.github.yesman9692.errandy.safety.tools

import io.github.yesman9692.errandy.contracts.ErrorCodes

/**
 * 알림창 기다림(alpha.5 10번, docs/spec-alpha5.md 5.2). 화면 도구가 "알림창 때문에만" 막혔고 아직 아무 동작도 화면에 보내지 않았다면, 바로 거부하는 대신 [Dispatcher]가
 * 잠깐 기다렸다가 같은 명령을 `preflight`부터 다시 한 번 실행한다. 이 파일은 안드로이드 클래스를 쓰지 않는 순수 규칙과 상태 기계라 가짜 시계로 시험한다.
 *
 * 안전 불변식: 기다리는 동안은 창 목록(모양·패키지)만 본다 - 화면 글·노드 글·사진은 읽지 않는다. 걷힌 뒤의 판정은 다시 실행한 명령이 새 장면으로 관문을 전부 다시 지나며 한다.
 * 상태바를 허용 앱처럼 다루지 않는다(관문은 그대로 막는다).
 */
internal class ShadeWaitSignal(val key: ShadeSceneKey) : RuntimeException(null, null, false, false)

/** [ShadeSceneKey]를 만드는 창 하나의 모양(안드로이드 클래스 없음 - 창 목록에서 뽑은 값만). [isApp] = 앱 유형 창(TYPE_APPLICATION). [target] = 조작 대상 창(Claude 앱·Errandy 자기 앱 제외, `Scene.targets`와 같은 뜻). */
data class ShadeWin(val id: Int, val pkg: String?, val isApp: Boolean, val sliver: Boolean, val systemUi: Boolean, val target: Boolean = false)

/** 대상 창 하나의 지문 재료: 글자·자리 해시와 글자 노드 수. 창을 못 읽었으면(루트 없음) 이 값 자체가 null. */
data class WinPrint(val hash: Int, val textNodes: Int)

/**
 * 장면 열쇠(alpha.5 리뷰 H-1·H-3): 알림창을 기다리기 **전** 화면이 무엇이었는지 기억해, 다시 실행·알림창 닫기 전에 "그 아래 화면이 그대로인가"를 가른다.
 * 앱 유형 창(시스템 UI·오버레이·조각·패키지 모름 제외)의 패키지 집합·창 번호 집합·맨 앞 앱 창 번호를 담고 화면 글은 담지 않는다.
 * 좌표 명령은 **대상 창 전부**(Claude 앱·자기 앱 제외)의 글자·자리 지문을 하나로 합쳐 더한다.
 * 같은 화면이라는 증명이 없으면 다르다고 본다: 지문을 못 읽었거나(null) 글자 노드가 하나도 없으면 지문은 "모름"이고, 모름은 어느 쪽에 있든 일치하지 않는다.
 */
data class ShadeSceneKey(
    val packages: Set<String>, val windowIds: Set<Int>, val frontId: Int?,
    /** 지문을 같이 비교해야 하나(좌표 명령). */
    val withFingerprint: Boolean = false,
    /** 대상 창들을 합친 글자·자리 지문 해시. null = 모름(대상 창 없음·못 읽음·글자 0개). */
    val fingerprint: Int? = null,
) {
    /** 열쇠가 같은 장면을 가리키나. 이 열쇠가 지문을 요구하면 양쪽 지문이 **둘 다 알려져 있고 같아야** 한다. [now]는 [withFingerprint]를 같게 만든 것이어야 한다. */
    fun matches(now: ShadeSceneKey?): Boolean =
        matchesShape(now) && (!withFingerprint || (fingerprint != null && now?.fingerprint != null && fingerprint == now.fingerprint))

    /** 창 목록 모양(패키지·창 번호·맨 앞 창)만 같은가 - 지문은 보지 않는다. 알림창을 기다리는 동안과 다시 실행 직전의 가벼운 비교용. */
    fun matchesShape(now: ShadeSceneKey?): Boolean = now != null && packages == now.packages && windowIds == now.windowIds && frontId == now.frontId

    companion object {
        private fun apps(wins: List<ShadeWin>) = wins.filter { it.isApp && it.pkg != null && !it.sliver && !it.systemUi }
        /** 창 목록(맨 위 창부터)에서 맨 앞 앱 창 번호. */
        fun frontId(wins: List<ShadeWin>): Int? = apps(wins).firstOrNull()?.id
        /** 지문을 뜰 창들: 앱 창 중 대상 창만(Claude·자기 앱 제외), 창 번호 순. 순수 함수 - 시험이 된다. */
        fun fingerprintWindows(wins: List<ShadeWin>): List<ShadeWin> = apps(wins).filter { it.target }.sortedBy { it.id }
        /** 대상 창들의 지문 재료를 하나로. 대상 창이 없거나, 하나라도 못 읽었거나, 글자 노드가 합쳐 0개면 null(= 모름). */
        fun combine(parts: List<Pair<Int, WinPrint?>>): Int? {
            if (parts.isEmpty() || parts.any { it.second == null }) return null
            if (parts.sumOf { it.second!!.textNodes } == 0) return null
            return parts.map { it.first to it.second!!.hash }.hashCode()
        }
        /** [print]는 지문을 요구할 때만, 대상 창마다 부른다. */
        fun of(wins: List<ShadeWin>, withFingerprint: Boolean = false, print: (ShadeWin) -> WinPrint? = { null }): ShadeSceneKey {
            val a = apps(wins)
            val fp = if (withFingerprint) combine(fingerprintWindows(wins).map { it.id to print(it) }) else null
            return ShadeSceneKey(a.mapNotNull { it.pkg }.toSet(), a.map { it.id }.toSet(), a.firstOrNull()?.id, withFingerprint, fp)
        }
    }
}

/** 화면 도구 관문이 "알림창 때문에만 막혔고 기다려도 된다"고 알릴 때 던지는 신호가 도구 결과로 바뀐 내부 코드(밖으로 나가지 않는다). */
object ShadeWait {
    /** [ShadeWaitSignal]이 [io.github.yesman9692.errandy.safety.tools.screen.ScreenRuntime.runTool]에서 바뀐 내부 결과 코드. [ErrorCodes.ALL]에 없고 응답으로 나가지 않는다. */
    const val SIGNAL_CODE = "_shade_wait"

    /** 기다린 사이 앞 화면이 바뀌어 다시 실행하지 않을 때 `stale_screen`에 싣는 고정 문장(화면 글 없음). */
    const val STALE_DETAIL = "The screen changed while waiting for the notification shade. Read the screen again."

    const val POLL_MS = 250L
    /** 이만큼 기다려도 그대로면 작은 창이 "알림창을 닫고 계속할게요"로 바뀐다. */
    const val NOTICE_AFTER_MS = 3_000L
    /** 안내 뒤 5초 더(합계 8초) 기다려도 그대로면 알림창을 한 번 접어 본다. */
    const val DISMISS_AT_MS = 8_000L
    /** 접지 못했거나 접어도 그대로면 여기까지 더 지켜본다. 40초에 표 번호로 바뀌기 전에 한 번에 끝나는 길이다. */
    const val TOTAL_MS = 30_000L
    const val AFTER_DISMISS_MS = 500L
    /** 알림창 닫기는 폰 전체로 이 시간에 한 번까지. */
    const val DISMISS_LIMIT_MS = 60_000L
    /** Claude가 `phone_navigate notifications`로 연 알림창은 이 시간 안에는 기다리지도 닫지도 않는다. */
    const val OPENED_BY_CLAUDE_MS = 60_000L
    /** 알림창이 열린 뒤 이만큼 지나서도 안 보이면 "닫힌 적 있다"고 본다(열리는 움직임 중의 장면을 닫힘으로 오해하지 않게). */
    const val CLOSE_SEEN_AFTER_MS = 1_500L

    /** 알림창 기다림이 켜졌는지는 명령 상태다(리뷰 M-3): [io.github.yesman9692.errandy.safety.tools.PolicyGate.shadeWaitArmed] - Dispatcher가 명령 안에서만 켜고 끈다. 전역 값이 아니다. */

    private val lock = Any()
    private var openedAt: Long? = null
    private var closedSinceOpen = false
    private var lastDismissAt: Long? = null

    /** 시험용: 상태를 처음으로. */
    fun resetForTest() = synchronized(lock) { openedAt = null; closedSinceOpen = false; lastDismissAt = null }

    /** Claude가 알림창을 열었다(GlobalTool notifications 성공). */
    fun noteOpenedByClaude(nowMs: Long) = synchronized(lock) { openedAt = nowMs; closedSinceOpen = false }

    /** Claude가 연 알림창을 닫았다: "Claude가 열었다" 표시를 지운다. */
    fun noteClosed() = synchronized(lock) { openedAt = null; closedSinceOpen = false }

    /** 장면을 읽을 때마다 알림창이 보이는지 알린다. Claude가 연 알림창이 한 번이라도 닫혔으면 그 예외는 풀린다. */
    fun observe(panelOpen: Boolean, nowMs: Long) = synchronized(lock) {
        val o = openedAt ?: return@synchronized
        if (!panelOpen && nowMs - o >= CLOSE_SEEN_AFTER_MS) closedSinceOpen = true
    }

    /** Claude가 연 알림창이 60초 안이고 그 뒤 닫힌 적이 없으면 true(= 기다리지 않는다). */
    fun claudeOpenedStillOpen(nowMs: Long): Boolean = synchronized(lock) {
        val o = openedAt ?: return@synchronized false
        !closedSinceOpen && nowMs - o in 0 until OPENED_BY_CLAUDE_MS
    }

    /** 관문이 알림창 막힘에서 기다려도 되나: 이번 명령에 Dispatcher가 켰고([armed]) ∧ 이 도구가 아직 동작을 안 보냈고 ∧ Claude가 연 알림창이 아니다(A5-FR-004). */
    fun canWait(armed: Boolean, dispatched: Boolean, nowMs: Long): Boolean = armed && !dispatched && !claudeOpenedStillOpen(nowMs)

    /** 알림창 닫기를 보내도 되나(폰 전체 60초에 한 번). 되면 지금 시각으로 센다. */
    fun tryTakeDismiss(nowMs: Long): Boolean = synchronized(lock) {
        val l = lastDismissAt
        if (l != null && nowMs - l in 0 until DISMISS_LIMIT_MS) return@synchronized false
        lastDismissAt = nowMs
        true
    }
}

/** 순수 판정. */
object ShadeRules {
    /**
     * 알림창 막힘(A5-FR-001): 차단 앱 보임·앱 모르는 창·다른 보호 화면은 없고 오직 알림창(알림 노출) 또는 시스템 UI 덮음 때문에만 막힌 상태.
     * [protectedExceptSystemUi]는 시스템 UI 덮음 갈래를 뺀 보호 화면 판정(최근 앱·보호 패키지·설정 머리글·개발자 옵션 등).
     */
    fun shadeOnly(unknownApp: Boolean, visibleBlocked: Boolean, noticeHides: Boolean, systemUiCovering: Boolean, protectedExceptSystemUi: Boolean): Boolean =
        !unknownApp && !visibleBlocked && (noticeHides || systemUiCovering) && !protectedExceptSystemUi

    /** 기다리는 동안 250ms마다 보는 가벼운 판정(창 목록 모양만): 알림창이 아직 막고 있나. [activeBlocked] = 차단 앱 알림이 떠 있나(모르면 null = 있다고 본다). */
    fun stillShade(panelOpen: Boolean, activeBlocked: Boolean?, systemUiCovering: Boolean): Boolean = (panelOpen && activeBlocked != false) || systemUiCovering
}

/** 상태 기계가 쓰는 바깥 세계. 안드로이드 구현은 [io.github.yesman9692.errandy.safety.tools.screen.AndroidShadeEnv], 시험은 가짜 시계와 장면 순서. */
interface ShadeEnv {
    fun now(): Long
    fun sleep(ms: Long)
    /** 알림창이 아직 막고 있나(창 목록만 본다). 못 읽으면 true(그대로로 본다). */
    fun stillBlocked(): Boolean
    /** 지금 창 목록으로 만든 장면 열쇠(지문 없음 - 창 목록만 본다). 못 읽으면 null. 기본 null(= 열쇠를 못 만든다). */
    fun sceneKey(): ShadeSceneKey? = null
    /** 정지 또는 일시정지가 눌렸나. 없으면 null. */
    fun interrupted(): ShadeWaiter.Interrupt?
    /** 작은 창 문구: 기다림 시작 / 3초 뒤 / 닫지 못했을 때. */
    fun showWait()
    fun showClosing()
    fun showStill()
    /** 알림창을 닫아도 되나(API 31 이상 ∧ 폰 전체 60초에 1회 ∧ 잠금 아님 ∧ 지금 앞에 차단·모르는 앱 창 없음). 되면 한도를 센다. */
    fun takeDismiss(): Boolean
    fun dismiss(): Boolean
    /** 끝났다(작은 창이 "일하는 중"으로 붙들던 것을 푼다). */
    fun finished()
}

class ShadeWaiter(private val env: ShadeEnv) {
    enum class Interrupt { STOPPED, PAUSED }
    sealed class Outcome {
        /** 걷혔다 - 같은 명령을 다시 실행한다. */
        object Cleared : Outcome()
        /** 끝내 그대로다 - 다시 실행하되 기다림 없이(지금처럼 거부 + reason). */
        object StillBlocked : Outcome()
        data class Interrupted(val kind: Interrupt) : Outcome()
        /** 기다리는 사이 앞 화면이 바뀌었다(다른 앱·홈·창 변화) - 다시 실행하지 않고 알림창도 닫지 않는다(리뷰 H-1). */
        object SceneChanged : Outcome()
    }

    /** [startKey]: 기다리기 전 장면 열쇠. 걷힌 뒤·알림창을 닫기 전에 지금과 같은지 본다(창 목록 모양만; 지문은 다시 실행한 관문이 본다). null이면 비교하지 않는다(시험 전용 길). */
    fun run(startKey: ShadeSceneKey? = null): Outcome {
        try {
            val t0 = env.now()
            env.showWait()
            var noticeShown = false
            var dismissTried = false
            while (true) {
                env.interrupted()?.let { return Outcome.Interrupted(it) }
                if (!env.stillBlocked()) return if (sameScene(startKey)) Outcome.Cleared else Outcome.SceneChanged
                val el = env.now() - t0
                if (el >= ShadeWait.NOTICE_AFTER_MS && !noticeShown) { env.showClosing(); noticeShown = true }
                if (el >= ShadeWait.TOTAL_MS) return Outcome.StillBlocked
                if (el >= ShadeWait.DISMISS_AT_MS && !dismissTried) {
                    // 8초를 기다렸는데도 그대로: 알림창을 한 번만 접어 본다(사용자가 알림을 보는 중일 수 있어 바로 닫지 않았다)
                    dismissTried = true
                    if (!sameScene(startKey)) return Outcome.SceneChanged // 사용자가 그사이 다른 앱으로 옮겼으면 알림창을 닫지 않는다
                    if (env.takeDismiss()) { env.dismiss(); env.sleep(ShadeWait.AFTER_DISMISS_MS) }
                    env.interrupted()?.let { return Outcome.Interrupted(it) }
                    if (env.stillBlocked()) env.showStill() // 닫지 못했다: 올려 달라고 하고 30초까지 더 지켜본다
                    continue
                }
                env.sleep(minOf(ShadeWait.POLL_MS, (if (dismissTried) ShadeWait.TOTAL_MS else ShadeWait.DISMISS_AT_MS) - el))
            }
        } finally {
            env.finished()
        }
    }

    private fun sameScene(startKey: ShadeSceneKey?): Boolean = startKey == null || startKey.matchesShape(env.sceneKey())
}
