package io.github.yesman9692.errandy.safety.policy

/**
 * 은행 인증 뒤 저절로 이어 가기의 순수 규칙(docs/spec-alpha6.md 5.3, A6-FR-040~043). `reason=auth`·`login` 넘겨주기가 사람이 [다 했어요]를 누르지 않아도 끝나는 때를 가른다.
 * 입력은 **창 번호·패키지·창 구조 열쇠**뿐이다 - 화면 글·설명·사진은 쓰지 않는다(A6-FR-041). 시계와 표본은 주입 값이라 가짜 창 목록으로 시험한다.
 */
object AutoResumeRules {
    /** 시작하고 이만큼 지나야 끝낼 수 있다(A6-FR-040 ①). */
    const val MIN_AGE_MS = 3_000L
    /** 같은 상태가 이만큼 그대로여야 한다(1초 간격 표본 3개, ⑤). */
    const val STABLE_MS = 2_000L
    const val SAMPLES_NEEDED = 3
    /** 이웃한 표본 사이 최대 간격(감시는 1초 간격 - 지연을 조금 허용). 이보다 벌어지면 사이를 본 적이 없다. */
    const val MAX_GAP_MS = 2_500L
    /** 끝난 뒤 이 시간 동안 시작 때의 창·구조로 돌아오면 보호 화면으로 본다(A6-FR-043). 열쇠·창 정보는 이 시간이 지나면 버린다(A6-FR-041). */
    const val GUARD_MS = 60_000L

    /**
     * 한 시점의 맨 위 앱 창. [pkg]·[topWindowId]는 창 목록에서, [key]는 그 앱 창의 요소 꼴 해시(글자·설명 없음, 허용 앱일 때만 - 차단 앱이면 null),
     * [systemUiUp]은 시스템 생체 창 같은 시스템 UI 창이 떠 있나. 모르면 null/false.
     */
    data class Snapshot(val pkg: String?, val topWindowId: Int?, val key: Long?, val systemUiUp: Boolean, /** 비밀번호 칸이나 숫자판 꼴이 보인다(개정 1, 60초 보호가 그 창도 막는다). */ val pinLike: Boolean = false)

    /** 1초 표본: 창 상태 + 지금 화면에 비밀번호 칸이 있나·시스템 창이 덮고 있나·보호 화면이나 Errandy 화면인가·차단 앱이 앞인가. */
    data class Sample(
        val at: Long, val snap: Snapshot,
        val passwordField: Boolean = false, val covering: Boolean = false, val protectedOrOwn: Boolean = false, val blockedApp: Boolean = false,
        /** 앱이 직접 그린 숫자판 꼴(0~9 단추 격자)이 보인다 - 비밀번호 칸(`isPassword`)이 없는 앱 PIN 화면용(검수 H-4, 개정 1). 구조만 보고 글자는 읽지 않는다. */
        val keypad: Boolean = false,
    )

    /** [samples]는 오래된 것부터. 끝낼 때만 true. */
    fun decide(start: Snapshot, startedAt: Long, samples: List<Sample>, now: Long, hasWaiter: Boolean, reason: String): Boolean {
        if (reason != io.github.yesman9692.errandy.contracts.HandoffReasons.AUTH && reason != io.github.yesman9692.errandy.contracts.HandoffReasons.LOGIN) return false // other·final_step·confirm 등은 저절로 끝나지 않는다
        if (start.topWindowId == null) return false // 시작 창 번호를 모르면 "창 번호가 바뀜"을 가를 수 없다(검수 L-1)
        if (now - startedAt <= MIN_AGE_MS) return false // ①
        if (!hasWaiter) return false // ② 받을 Claude가 없으면 사람이 [다 했어요]를 누른다(E5)
        if (start.pkg == null || samples.size < SAMPLES_NEEDED) return false
        val last = samples.takeLast(SAMPLES_NEEDED)
        if (last.last().at - last.first().at < STABLE_MS) return false // ⑤ 1초 간격 3개 = 2초
        // 표본이 1초 안팎 간격으로 이어져야 한다: 못 읽은 긴 구간을 사이에 둔 묵은 표본은 "2초 그대로"가 아니다(검수 M-3). 시계가 거꾸로 가거나 묵은 표본이면 끝내지 않는다
        if (last.zipWithNext().any { (a, b) -> b.at - a.at !in 1..MAX_GAP_MS } || now - last.last().at > MAX_GAP_MS) return false
        if (last.any { it.blockedApp || it.snap.key == null }) return false // FR-042: 차단 앱(요소 꼴을 읽지 않는다)·열쇠를 못 만든 화면은 끝내지 않는다
        val cur = last.last()
        if (cur.snap.pkg != start.pkg) return false // ③ 시작 때와 같은 앱(다른 앱으로 잠깐 나가면 끝나지 않는다)
        // ⑤ 세 표본이 모두 같은 상태여야 한다
        if (last.any { it.snap.pkg != cur.snap.pkg || it.snap.topWindowId != cur.snap.topWindowId || it.snap.key != cur.snap.key }) return false
        // ⑥
        if (cur.passwordField || cur.covering || cur.protectedOrOwn || last.any { it.keypad }) return false // 숫자판 꼴이 한 표본이라도 보이면 앱 PIN 화면일 수 있다(개정 1)
        // ④ 새 화면(창 번호가 바뀜) 또는 같은 창이지만 생체 창이 사라지고 구조가 바뀜
        if (cur.snap.topWindowId != start.topWindowId) return cur.snap.topWindowId != null
        val sawSystemUi = start.systemUiUp || samples.any { it.snap.systemUiUp }
        return sawSystemUi && !cur.snap.systemUiUp && cur.snap.key != null && cur.snap.key != start.key
    }

    /**
     * 끝난 뒤 [GUARD_MS] 동안, 맨 위 창이 시작 때의 창 번호이고 구조 열쇠도 같으면 그 화면은 보호 화면으로 본다(A6-FR-043: 틀린 PIN 대화상자를 닫고 PIN 화면으로 돌아온 경우).
     * 같은 창 번호라도 구조가 바뀐 화면(④의 둘째 갈래로 끝난 경우)은 막지 않는다.
     */
    fun protectedAfterAuto(start: Snapshot, cur: Snapshot, endedAt: Long, now: Long, pinKeys: Set<Long> = emptySet()): Boolean =
        now - endedAt <= GUARD_MS && cur.pkg == start.pkg &&
            ((cur.topWindowId != null && cur.topWindowId == start.topWindowId && cur.key != null && cur.key == start.key) || (cur.pinLike && (cur.key == null || cur.key in pinKeys))) // 넘겨주기 중에 본 숫자판 화면(구조 열쇠)과 열쇠를 못 만든 숫자판만 막는다 - 처음 보는 숫자판(금액 입력 등)은 막지 않는다(재심사 M-7)
}

/**
 * 창 구조 열쇠(글자·설명 없이 요소 꼴만, A6-FR-041): 대상 앱 창마다 (창 종류·영역) + 요소마다 (깊이·클래스 이름·뷰 id·자식 수·입력 칸·비밀번호 칸)의 해시.
 * IME 창·시스템 UI 창·Errandy 창은 넣지 않는다(호출하는 쪽이 거른다). 순수 함수다.
 */
/** 요소 하나의 모양(숫자판 판별용, 글자 없음): 누를 수 있나·자식 수·클래스·영역. */
class KeypadNode(val className: String, val clickable: Boolean, val childCount: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * 앱이 직접 그린 숫자판 꼴(검수 H-4): 같은 클래스·같은 크기의 누를 수 있는 잎 요소가 [MIN_KEYS]개 이상 격자(세로 4줄 이상·가로 3칸 이상)로 늘어서 있다.
 * 0~9 단추와 지우기 키가 이 꼴이다. 글자는 보지 않는다(영수증의 숫자 목록은 누를 수 있는 같은 크기 격자가 아니라 걸리지 않는다). 애매하면 숫자판으로 본다.
 */
object KeypadShape {
    const val MIN_KEYS = 10
    /** 키 크기·자리를 이 비율의 허용 오차로 묶는다(347/348px 같은 반올림 차이·dp 변환에 흔들리지 않게, 검수 재심사 H-4). */
    private const val TOL = 0.10

    fun looks(nodes: List<KeypadNode>): Boolean {
        val keys = nodes.filter { it.clickable && it.childCount <= 1 && it.right > it.left && it.bottom > it.top }
        for (anchor in keys) {
            val aw = anchor.right - anchor.left; val ah = anchor.bottom - anchor.top
            val g = keys.filter { it.className == anchor.className && Math.abs((it.right - it.left) - aw) <= aw * TOL && Math.abs((it.bottom - it.top) - ah) <= ah * TOL }
            if (g.size < MIN_KEYS) continue
            // 열·줄 수: 키 폭·높이의 절반 이상 벌어질 때만 새 열·줄(가장자리 ±2px 흔들림은 같은 열·줄)
            val cols = clusters(g.map { it.left }, aw / 2); val rows = clusters(g.map { it.top }, ah / 2)
            if (cols in 3..5 && rows >= 4) return true
        }
        return false
    }

    private fun clusters(values: List<Int>, minGap: Int): Int {
        val v = values.sorted(); if (v.isEmpty()) return 0
        var n = 1; var prev = v[0]
        for (x in v.drop(1)) { if (x - prev >= minGap.coerceAtLeast(1)) n++; prev = x }
        return n
    }
}

object StructureKey {
    data class Node(val depth: Int, val className: String, val viewId: String, val childCount: Int, val editable: Boolean, val password: Boolean)
    data class Win(val type: Int, val left: Int, val top: Int, val right: Int, val bottom: Int, val nodes: List<Node>)

    fun of(wins: List<Win>): Long {
        var h = 1125899906842597L // 큰 소수로 시작하는 64비트 해시(충돌이 드물면 충분하다 - 보안 값이 아니라 "바뀌었나" 비교용)
        fun mix(v: Long) { h = 31 * h + v }
        fun mix(s: String) { for (c in s) mix(c.code.toLong()); mix(-1L) }
        for (w in wins.sortedWith(compareBy({ it.type }, { it.left }, { it.top }, { it.right }, { it.bottom }))) {
            mix(w.type.toLong()); mix(w.left.toLong()); mix(w.top.toLong()); mix(w.right.toLong()); mix(w.bottom.toLong())
            for (n in w.nodes) { mix(n.depth.toLong()); mix(n.className); mix(n.viewId); mix(n.childCount.toLong()); mix(if (n.editable) 1 else 0); mix(if (n.password) 1 else 0) }
            mix(-2L)
        }
        return h
    }
}

/** 저절로 이어 가기 감시가 보는 화면 탐침(alpha.6 A6-FR-041). **글자·설명·사진을 읽는 함수가 없다** - 창 번호·패키지·구조 열쇠·몇 가지 참/거짓만. 시험은 이 인터페이스를 가짜로 꽂는다. */
interface AutoResumeProbe {
    /** 지금의 한 표본. 화면을 못 읽으면 null. */
    fun sample(now: Long): AutoResumeRules.Sample?
}

/**
 * 감시: 1초 시계가 [tick]을 부른다(넘겨주기 중 `auth`·`login`일 때만, 사람이 단추를 누르지 않아도 끝낼 수 있는지 본다). 순수 코드 + 주입 시계·탐침이라 JVM에서 시험한다.
 * 끝낼 때는 [HandoffState.doneAuto]로 `by:"auto"`로 끝내고, 시작 때의 창·열쇠를 [onAutoEnded]로 넘겨 60초 보호(A6-FR-043)를 걸게 한다.
 */
class AutoResumeWatch(private val hs: HandoffState, private val probe: AutoResumeProbe, private val clock: () -> Long) {
    private val samples = ArrayList<AutoResumeRules.Sample>()
    private var forId = -1L
    /** 저절로 끝내기 **직전**에 불린다: (시작 때 스냅샷, 시각). 60초 보호 막이를 먼저 걸어 둔다 - 끝난 뒤에 걸면 기다리던 `wait`가 먼저 돌아와 PIN 화면을 읽을 틈이 생긴다. */
    @Volatile var onAutoEnding: ((AutoResumeRules.Snapshot, Long, Set<Long>) -> Unit)? = null
    /** 막이를 걸었는데 끝내기가 안 됐다(그 사이 사람이 끝냈거나 다른 이유로 끝남): 막이를 거둔다. */
    @Volatile var onAutoAborted: (() -> Unit)? = null

    /** 새 넘겨주기가 시작됐다: 시작 때의 모습을 적어 둔다(탐침이 못 읽으면 첫 표본으로). */
    @Synchronized fun begin(a: HandoffState.Active) {
        samples.clear(); forId = a.id
        if (a.startSnapshot == null) a.startSnapshot = try { probe.sample(clock())?.snap } catch (_: Exception) { null }
    }

    /** 끝났으면 true. */
    @Synchronized fun tick(): Boolean {
        val a = hs.current() ?: run { samples.clear(); return false }
        if (a.reason != io.github.yesman9692.errandy.contracts.HandoffReasons.AUTH && a.reason != io.github.yesman9692.errandy.contracts.HandoffReasons.LOGIN) return false
        if (a.id != forId) begin(a)
        val now = clock()
        val s = try { probe.sample(now) } catch (_: Exception) { null } ?: return false
        samples += s; if (samples.size > 12) samples.removeAt(0)
        val start = a.startSnapshot ?: run { a.startSnapshot = s.snap; return false }
        if (!AutoResumeRules.decide(start, a.startedAt, samples, now, hs.hasRecentWaiter(), a.reason)) return false
        // 넘겨주기 중에 본 숫자판·비밀번호 화면의 구조 열쇠(60초 막이가 이 화면에만 건다)
        val pinKeys = samples.filter { it.snap.pinLike || it.keypad || it.passwordField }.mapNotNull { it.snap.key }.toSet() + listOfNotNull(start.key.takeIf { start.pinLike })
        try { onAutoEnding?.invoke(start, now, pinKeys) } catch (_: Exception) {}
        if (!hs.doneAuto()) { try { onAutoAborted?.invoke() } catch (_: Exception) {}; return false }
        samples.clear()
        return true
    }
}

/** 저절로 끝난 뒤 60초 동안 지키는 막이(A6-FR-043): 시작 때의 창 번호·구조 열쇠. [snapshotNow]가 지금 맨 위 앱 창의 모습을 준다. 60초가 지나면 스스로 버린다(A6-FR-041). */
class AutoResumeGuard(val start: AutoResumeRules.Snapshot, val endedAt: Long, val pinKeys: Set<Long> = emptySet(), val snapshotNow: () -> AutoResumeRules.Snapshot?)
