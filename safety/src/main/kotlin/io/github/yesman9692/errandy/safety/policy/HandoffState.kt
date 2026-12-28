package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.HandoffAnswers
import io.github.yesman9692.errandy.contracts.HandoffReasons
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/** 넘겨주기가 끝난 방식. 앞 셋은 Claude에게 한 번 전달되는 결과가 되고, 나머지는 결과 없이 상태만 지운다. */
enum class HandoffClose(val result: Boolean) {
    DONE(true), CANCELLED(true), TIMEOUT(true),
    /** 긴급 정지(wait는 stopped_by_user를 받는다). */
    STOPPED(false),
    /** Claude가 phone_finish로 거둠. */
    FINISHED(false),
    /** 소유 기기 연결이 끊김. */
    DISCONNECTED(false),
    /** 서버가 꺼짐. */
    SERVER_STOPPED(false),
}

/** 엔진이 듣는 쪽(작은 창 카드·알림·작업 기록)에 알리는 사건. */
sealed interface HandoffEvent {
    class Started(val active: HandoffState.Active) : HandoffEvent
    class Ended(val ended: HandoffState.Ended) : HandoffEvent
}

/**
 * 넘겨주기(핑퐁, docs/spec-handoff.md) 상태: 폰(안전 코어)이 갖는다. 순수 코드 + 주입 시계라 가짜 시계로 시험한다.
 *  - 한 번에 하나. 소유 주체(연결 기기 ID)가 있다. 호출이 기다리는 동안에도 어떤 잠금도 쥐지 않는다(기다림은 [changeSignal]을 :core가 잠금 밖에서).
 *  - 15분(고정)이 지나면 시간 초과. [그만할래요]·Claude의 finish 뒤 60초는 새 start를 받지 않는다.
 *  - 끝났는데 받아 갈 호출이 없으면 결과를 소유 기기의 다음 호출에 한 번 싣도록 [DISCARD_MS](30분) 동안 보관한다.
 *  - Claude가 쓴 글([Active.ask])은 카드에만 쓰이고 이 상태 밖(기록·응답)으로 나가지 않는다.
 */
class HandoffState(private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val TIMEOUT_MS = 15 * 60_000L
        const val COOLDOWN_MS = 60_000L
        /** [다 했어요] 때 "기다리는 Claude가 있나"를 가르는 최근 기준(H-FR-030). */
        const val RECENT_WAITER_MS = 60_000L
        const val DISCARD_MS = 30 * 60_000L
        /** 같은 연결 기기에서 5분 안에 묻기(confirm)는 5번까지(6번째는 쿨다운, A6-FR-011). */
        const val CONFIRM_WINDOW_MS = 5 * 60_000L
        const val CONFIRM_MAX = 5
        /** [answer]의 번호 값: -1 = [맞아요], -2 = [아니에요], 0~3 = Claude가 준 답의 번호. */
        const val ANSWER_YES = -1
        const val ANSWER_NO = -2
    }

    /** 묻기 카드(reason=confirm)의 모드: [ASKING] = Claude가 준 답을 고르는 중, [HUMAN] = [직접 할게요]를 눌러 사람이 직접 하는 중(시간은 이어 센다, A6-FR-008). 다른 사유는 늘 [HUMAN]. */
    enum class Mode { ASKING, HUMAN }

    class Active(
        val id: Long, val owner: String, val ownerName: String?, val reason: String, val ask: String?, val startedAt: Long,
        /** 묻기 카드의 Claude가 준 답(2~4개, 없으면 폰 고정 [맞아요]/[아니에요]). 카드에만 쓰이고 기록·응답으로 나가지 않는다. */
        val choices: List<String> = emptyList(),
        /** 카드·알림에 먼저 보일 까닭(SA-FR-123). null이면 [reason]의 글을 쓴다. */
        val why: HandoffWhy? = null,
    ) {
        @Volatile var mode: Mode = if (reason == HandoffReasons.CONFIRM) Mode.ASKING else Mode.HUMAN
        /** 저절로 이어 가기(alpha.6 5.3)가 시작 때 적어 둔 값: 맨 위 앱 창의 패키지·번호·구조 열쇠·시스템 생체 창 유무. 글자는 없다. 메모리에만 있다. */
        @Volatile var startSnapshot: AutoResumeRules.Snapshot? = null
    }
    /** [answer]: 묻기 카드의 답(`yes`·`no`·`choice`·`self`, 없으면 null), [index]: choice의 번호(0부터, 아니면 -1). 글은 담지 않는다. */
    class Finished(val id: Long, val owner: String, val close: HandoffClose, val by: String, val tookS: Long, val screenHome: Boolean, val at: Long, val answer: String? = null, val index: Int = -1)
    /** 끝남 알림. [close] = 끝난 방식, [tookS] = 시작부터 끝까지 초. */
    class Ended(val active: Active, val close: HandoffClose, val by: String, val tookS: Long, val screenHome: Boolean, val answer: String? = null, val index: Int = -1)

    sealed interface StartOutcome {
        class Started(val active: Active, val leftS: Long) : StartOutcome
        object Pending : StartOutcome
        object Cooldown : StartOutcome
    }

    /** 소유 기기에게 보이는 지금 상태(소비하지 않음). */
    sealed interface View {
        class Waiting(val leftS: Long) : View
        class Result(val finished: Finished) : View
        object None : View
    }

    private val lock = Any()
    private var active: Active? = null
    private var finished: Finished? = null
    private var cooldownUntil = 0L
    private var waiters = 0
    private var lastWaiterAt = Long.MIN_VALUE
    private var ids = 0L
    @Volatile private var signal: CompletableDeferred<Unit> = CompletableDeferred()

    /** 시작·끝 알림(엔진이 작업 승인 시계·화면·기록에 연결한다). 잠금 밖에서 부른다. */
    @Volatile var onStarted: ((Active) -> Unit)? = null
    @Volatile var onEnded: ((Ended) -> Unit)? = null
    /** 묻기 카드가 [직접 할게요]로 사람 차례로 바뀌었다(카드 모양을 바꾼다). */
    @Volatile var onModeChanged: ((Active) -> Unit)? = null

    // ---------------- 시작 ----------------
    private val confirmTimes = HashMap<String, ArrayList<Long>>()

    fun start(owner: String, ownerName: String?, reason: String, ask: String?, choices: List<String> = emptyList(), why: HandoffWhy? = null): StartOutcome {
        require(reason in HandoffReasons.ALL) { "reason" }
        expireIfDue()
        val a: Active
        synchronized(lock) {
            if (active != null) return StartOutcome.Pending
            val now = clock()
            if (now < cooldownUntil) return StartOutcome.Cooldown
            if (reason == HandoffReasons.CONFIRM) {
                // 같은 연결 기기에서 5분 안에 6번째 묻기는 쿨다운(A6-FR-011). 시작에 성공한 묻기만 센다
                val times = confirmTimes.getOrPut(owner) { ArrayList() }
                times.removeAll { now - it >= CONFIRM_WINDOW_MS }
                if (times.size >= CONFIRM_MAX) return StartOutcome.Cooldown
                times += now
                if (confirmTimes.size > 32) confirmTimes.keys.retainAll { k -> confirmTimes[k]?.any { now - it < CONFIRM_WINDOW_MS } == true }
            }
            if (finished?.owner == owner) finished = null // 같은 소유자의 새 start만 전달 못 한 옛 결과를 버린다(다른 기기의 결과는 건드리지 않는다, 개정 1 L-7)
            a = Active(++ids, owner, ownerName, reason, ask, now, choices, why)
            active = a
            waiters = 0; lastWaiterAt = Long.MIN_VALUE
        }
        fire()
        try { onStarted?.invoke(a) } catch (_: Exception) {}
        return StartOutcome.Started(a, leftS(a))
    }

    // ---------------- 지금 상태 ----------------
    /** 진행 중인 넘겨주기(시간 초과면 여기서 끝낸다). */
    fun current(): Active? { expireIfDue(); return synchronized(lock) { active } }
    val isActive: Boolean get() = current() != null
    /**
     * 부작용 없는 읽기: 진행 중이고 15분이 아직 안 지났나. 감시 스레드·메인 스레드가 부르는 자리(LaunchWatch)는 이것을 쓴다 - [isActive]는 만료 때 끝내기(기록·알림)를 돌린다(개정 1 L-4).
     * 만료는 1초 시계·호출 경로가 [expireIfDue]로 처리한다.
     */
    val isRunning: Boolean get() = synchronized(lock) { active?.let { clock() - it.startedAt < TIMEOUT_MS } == true }

    fun leftS(a: Active): Long = maxOf(0L, (a.startedAt + TIMEOUT_MS - clock() + 999) / 1000)

    /** 15분이 지났으면 시간 초과로 끝낸다. 호출할 때마다·작은 창 1초 시계가 부른다. */
    fun expireIfDue() {
        val due = synchronized(lock) { active?.let { clock() - it.startedAt >= TIMEOUT_MS } == true }
        if (due) end(HandoffClose.TIMEOUT, "timeout", false)
    }

    // ---------------- 끝내기 ----------------
    /** [다 했어요](by="user") 또는 잠금 해제(by="unlock"). 진행 중이었으면 true. [screenHome]: 차단 앱이 앞이라 홈으로 나갔다. */
    fun done(by: String = "user", screenHome: Boolean = false): Boolean {
        // 묻기 카드는 [직접 할게요]를 누른 뒤에만 [다 했어요]로 끝나고(답 self), 고르는 중에는 [다 했어요]가 없다(A6-FR-008)
        val a = synchronized(lock) { active } ?: return false
        if (a.reason == HandoffReasons.CONFIRM) {
            if (a.mode == Mode.ASKING) return false
            return end(HandoffClose.DONE, by, screenHome, HandoffAnswers.SELF, -1)
        }
        return end(HandoffClose.DONE, by, screenHome)
    }

    /**
     * 묻기 카드에서 사람이 답을 골랐다(A6-FR-007): [ANSWER_YES]·[ANSWER_NO]·0..3(Claude가 준 답의 번호). 고르는 중인 묻기 카드일 때만 받고 DONE(by=user)으로 끝낸다.
     * 이 답은 어떤 승인도 만들지 않는다 - 정책 엔진은 답을 입력으로 받지 않는다(A6-FR-014).
     */
    fun answer(code: Int): Boolean {
        val a = synchronized(lock) { active } ?: return false
        if (a.reason != HandoffReasons.CONFIRM || a.mode != Mode.ASKING) return false
        return when {
            code == ANSWER_YES && a.choices.isEmpty() -> end(HandoffClose.DONE, "user", false, HandoffAnswers.YES, -1)
            code == ANSWER_NO && a.choices.isEmpty() -> end(HandoffClose.DONE, "user", false, HandoffAnswers.NO, -1)
            code in a.choices.indices -> end(HandoffClose.DONE, "user", false, HandoffAnswers.CHOICE, code)
            else -> false
        }
    }

    /** [직접 할게요]: 같은 넘겨주기가 사람 차례(HUMAN)로 바뀐다. 시간은 이어서 센다(A6-FR-008). 바뀌었으면 true. */
    fun selfTakeOver(): Boolean {
        val a = synchronized(lock) { active?.takeIf { it.reason == HandoffReasons.CONFIRM && it.mode == Mode.ASKING } ?: return false }
        a.mode = Mode.HUMAN
        fire()
        try { onModeChanged?.invoke(a) } catch (_: Exception) {}
        return true
    }

    /** 저절로 이어 가기(A6-FR-040): 조건이 다 맞았다. `auth`·`login`만 끝낸다. */
    fun doneAuto(): Boolean {
        val a = synchronized(lock) { active } ?: return false
        if (a.reason != HandoffReasons.AUTH && a.reason != HandoffReasons.LOGIN) return false
        return end(HandoffClose.DONE, "auto", false)
    }
    /** [그만할래요]. */
    fun cancel(): Boolean = end(HandoffClose.CANCELLED, "user", false)
    fun onStopped() { end(HandoffClose.STOPPED, "stop", false); synchronized(lock) { finished = null } }
    /**
     * phone_finish: **그 소유 기기가** 부르면 진행 중인 넘겨주기를 거두고 전달 못 한 결과도 버린다. 다른 기기의 finish는 넘겨주기를 건드리지 않는다
     * (기존 규칙대로 작업 승인만 끝낸다, H-AC-019).
     */
    fun onFinished(owner: String) {
        val mine = synchronized(lock) { active?.owner == owner }
        if (mine) end(HandoffClose.FINISHED, "finish", false)
        synchronized(lock) { if (finished?.owner == owner) finished = null }
    }
    fun onClientRevoked(owner: String) {
        val mine = synchronized(lock) { active?.owner == owner }
        if (mine) end(HandoffClose.DISCONNECTED, "disconnect", false)
        synchronized(lock) { if (finished?.owner == owner) finished = null }
    }
    fun onServerStopped() { end(HandoffClose.SERVER_STOPPED, "server", false); synchronized(lock) { finished = null } }
    /** 잠금이 풀렸다: reason=locked인 넘겨주기만 단추 없이 끝난다(D10). */
    fun onUnlocked() {
        val locked = synchronized(lock) { active?.reason == HandoffReasons.LOCKED }
        if (locked) done(by = "unlock")
    }

    private fun end(close: HandoffClose, by: String, screenHome: Boolean, answer: String? = null, index: Int = -1): Boolean {
        val ended: Ended
        synchronized(lock) {
            val a = active ?: return false
            val now = clock()
            val took = maxOf(0L, (now - a.startedAt) / 1000)
            active = null
            if (close.result) finished = Finished(a.id, a.owner, close, by, took, screenHome, now, answer, index)
            // 사람이 그만뒀거나(CANCELLED), Claude가 사람 차례를 스스로 거둔(FINISHED) 뒤 60초는 새 start를 받지 않는다 - start/finish 되풀이로 진동·카드를 괴롭히지 못하게(개정 1 M-4)
            if (close == HandoffClose.CANCELLED || close == HandoffClose.FINISHED) cooldownUntil = now + COOLDOWN_MS
            ended = Ended(a, close, by, took, screenHome, answer, index)
        }
        fire()
        try { onEnded?.invoke(ended) } catch (_: Exception) {}
        return true
    }

    // ---------------- 결과(소유 기기) ----------------
    private fun liveFinished(): Finished? {
        val f = finished ?: return null
        if (clock() - f.at > DISCARD_MS) { finished = null; return null }
        return f
    }

    /** [owner]에게 보이는 상태(소비하지 않음). 진행 중이면 누구에게나 waiting, 끝난 결과는 소유 기기에게만. */
    fun view(owner: String): View {
        expireIfDue()
        synchronized(lock) {
            active?.let { return View.Waiting(leftS(it)) }
            liveFinished()?.takeIf { it.owner == owner }?.let { return View.Result(it) }
            return View.None
        }
    }

    /** 진행 중이 아니고 [owner]의 전달 못 한 결과가 있으면 돌려주고 지운다(한 번 전달). */
    fun consume(owner: String): Finished? {
        expireIfDue()
        synchronized(lock) {
            if (active != null) return null
            val f = liveFinished()?.takeIf { it.owner == owner } ?: return null
            finished = null
            return f
        }
    }

    /** 다음 정상 결과에 실을 `done`을 지우며 돌려준다(취소·시간 초과는 건드리지 않는다). */
    fun takeDone(owner: String): Finished? {
        synchronized(lock) {
            if (active != null) return null
            val f = liveFinished()?.takeIf { it.owner == owner && it.close == HandoffClose.DONE } ?: return null
            finished = null
            return f
        }
    }

    /** [owner]의 전달 못 한 취소·시간 초과가 있으면 지우며 돌려준다(그 호출은 실행하지 않고 이 오류만, H-FR-032). */
    fun takeFailure(owner: String): Finished? {
        synchronized(lock) {
            if (active != null) return null
            val f = liveFinished()?.takeIf { it.owner == owner && it.close != HandoffClose.DONE } ?: return null
            finished = null
            return f
        }
    }

    // ---------------- 기다리는 Claude(H-FR-030) ----------------
    fun waiterEnter() { synchronized(lock) { waiters++; lastWaiterAt = clock() } }
    fun waiterLeave() { synchronized(lock) { if (waiters > 0) waiters--; lastWaiterAt = clock() } }
    /** 지금 기다리는 wait가 있거나 최근 [RECENT_WAITER_MS] 안에 있었나. */
    fun hasRecentWaiter(): Boolean = synchronized(lock) { waiters > 0 || (lastWaiterAt != Long.MIN_VALUE && clock() - lastWaiterAt <= RECENT_WAITER_MS) }

    // ---------------- 변화 알림 ----------------
    /** 다음 상태 변화(시작·끝) 때 완료되는 신호. 기다리는 쪽이 잠금 없이 이것만 기다린다. */
    fun changeSignal(): Deferred<Unit> = signal

    private fun fire() {
        // 바꿔치기를 한 번에: 동시에 두 번 불려도 기다리는 쪽이 버려진 신호를 붙잡지 않는다(개정 1 L-5)
        val old = synchronized(lock) { val o = signal; signal = CompletableDeferred(); o }
        old.complete(Unit)
    }
}
