package io.github.yesman9692.errandy.ui.core

/** 복사해 둔 것의 흔적. 비밀 값은 없다 — 마감 시각(부팅 뒤 흐른 ms), 클립 이름표, 몇 번째 부팅인지. */
data class ClipMark(val deadline: Long, val label: String, val boot: Int)

/** [ClipMark]를 프로세스가 죽어도 남게 두는 곳. */
interface ClipStore {
    fun load(): ClipMark?
    fun save(mark: ClipMark)
    fun forget()
}

/** 시스템 클립보드. */
interface ClipPort {
    /** 지금 클립의 이름표. 비었거나 읽을 수 없으면 null(안드로이드 10부터 앱이 뒤에 있으면 못 읽는다). */
    fun label(): String?
    fun clear()
}

/** 클립보드를 비워도 되나(M-3). */
object ClipRule {
    const val CLEAR_AFTER_MS = 60_000L

    /**
     * 60초 타이머와 "다 옮겼어요"에서 쓴다. 읽을 수 없으면([current] = null) 확인할 수 없으므로 **비운다**
     * (토큰이 남는 쪽이 더 위험하다). 읽혔는데 남의 것이면 건드리지 않는다.
     */
    fun shouldClear(current: String?, ours: String): Boolean = current == null || current == ours
}

/**
 * 복사 뒤 지우기의 순서(M-1). 마감 시각을 저장해 두므로 앱이 밀려 종료되거나 죽어도, 다시 뜨면 이어서 지운다.
 * [now] = 부팅 뒤 흐른 ms, [boot] = 몇 번째 부팅인지(재부팅하면 [now]가 처음부터라 함께 본다).
 */
class ClipKeeper(private val store: ClipStore, private val clip: ClipPort, private val now: () -> Long, private val boot: () -> Int) {
    /** 복사 **전에** 부른다(복사 직후 죽어도 흔적이 남게). */
    fun remember(label: String) = store.save(ClipMark(now() + ClipRule.CLEAR_AFTER_MS, label, boot()))

    /** 60초가 됐거나 사람이 "다 옮겼어요"를 눌렀다. */
    fun expire() {
        val mark = store.load() ?: return
        // 지난 부팅의 흔적이면 지금 클립은 우리 것일 수 없다(클립보드는 재부팅에 비워진다)
        if (mark.boot == boot() && ClipRule.shouldClear(clip.label(), mark.label)) clip.clear()
        store.forget()
    }

    /**
     * 앱이 뜬 직후와 화면이 초점을 얻었을 때. 시한이 지났고 이름표가 우리 것일 때만 비운다.
     * [focused](화면에 초점이 있어 클립을 읽을 수 있음)인데 이름표가 없으면 클립이 빈 것이라 흔적을 지운다.
     * 초점 없이 읽지 못하면 흔적을 남겨 다음 초점 때 다시 본다. 아직 시한 전이면 남은 ms를 돌려준다(타이머를 다시 걸게).
     */
    fun clearIfDue(focused: Boolean): Long? {
        val mark = store.load() ?: return null
        // 재부팅했으면 지난 것으로 본다
        val left = if (mark.boot == boot()) mark.deadline - now() else 0L
        if (left in 1..ClipRule.CLEAR_AFTER_MS) return left
        when (clip.label()) {
            mark.label -> {
                clip.clear()
                store.forget()
            }
            null -> if (focused) store.forget()
            else -> store.forget()
        }
        return null
    }
}
