package io.github.yesman9692.errandy.safety.ui.policy

/** "알림을 보여 줄 앱" 저장 계산(순수). 막은 앱에 남아 있던 선택은 지우지 않는다(전달은 차단이 먼저 막는다). 지워진 앱은 빠진다. */
object NotifyPick {
    class Change(val result: Set<String>, val added: Set<String>, val removed: Set<String>)

    /** [stored] 저장된 선택, [checked] 화면에서 켠 앱(막지 않은 앱), [blocked] 화면의 막은 앱. */
    fun change(stored: Set<String>, checked: Set<String>, blocked: Set<String>): Change {
        val result = checked + stored.filter { it in blocked }
        return Change(result, added = result - stored, removed = stored.filter { it !in blocked && it !in result }.toSet())
    }
}
