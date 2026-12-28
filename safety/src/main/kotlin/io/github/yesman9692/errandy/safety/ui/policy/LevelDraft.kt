package io.github.yesman9692.errandy.safety.ui.policy

import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.safety.policy.ChangePlan
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.LevelPresets
import io.github.yesman9692.errandy.safety.policy.SettingChange

/**
 * 맡길 정도 화면의 저장 전 상태(순수 값 — JVM 시험 대상). 화면에서 고른 것은 [plan]으로 바꿔 [SettingsUi]의 규칙(좁히기 바로, 넓히기 지문)에 넘긴다.
 * 여기서는 아무것도 저장하지 않는다. [stored]는 화면이 읽은 저장값, [currentLevel]은 그 저장값으로 계산한 단계(저장하지 않는다 - 6.1).
 * 고른 값 묶음은 하나다: 단계(`level`)와 그 밖에 바꾼 손잡이([others]).
 */
internal class LevelDraft(currentLevel: Int, stored: Map<Knob, String>) {
    var currentLevel = currentLevel; private set
    private var stored: Map<Knob, String> = stored.toMap()
    var level = currentLevel; private set
    /** 단계 밖에서 바꾼 손잡이(K36 포함: 단계 안에서 `off`↔`user`처럼 단계가 안 바뀌는 선택도 여기). */
    private val others = LinkedHashMap<Knob, String>()

    /** 값 [k]의 지금 고른 값. 단계를 골랐으면 그 단계가 정하는 값(K30·K36)이 먼저 보인다. */
    fun value(k: Knob): String = others[k] ?: (if (level != currentLevel) LevelPresets.apply(level)[k] else null) ?: stored.getValue(k)
    /** 기본값과 다른가("바꿈" 표시 - 6.2). K30·K36은 단계가 정하므로 표시하지 않는다. */
    fun changed(k: Knob): Boolean = k != Knob.K30 && k != Knob.K36 && value(k) != k.default
    /** 기본값과 다른 세부 항목 수(설정 화면에만 보인다). */
    val changedCount: Int get() = Knob.values().count { changed(it) }

    /** 단계를 고른다. 돈 설정을 따로 골랐던 것은 그 단계의 값으로 돌아간다. 같은 단계를 다시 골라도 같다. */
    fun pick(to: Int) { require(LevelPresets.valid(to)); level = to; others.remove(Knob.K36) }

    fun set(k: Knob, v: String) {
        require(k != Knob.K30) { "K30" }
        if (v == stored.getValue(k)) others.remove(k) else others[k] = v
        // 13.4: 시작할 때 지문을 켜면 계획을 바꿀 때 지문도 함께 켠다
        if (k == Knob.K37 && v == "on") { if (stored.getValue(Knob.K38) == "on") others.remove(Knob.K38) else others[Knob.K38] = "on" }
        // 돈 설정을 바꾸면 단계 표시가 따라 움직인다(2단계에서 "지문 뒤 Errandy"로 바꾸면 3단계, 거꾸로도). 보기만(1단계)에서는 단계가 그대로다.
        if (k == Knob.K36 && level != SafetyLevels.MIN) level = LevelPresets.levelOf("full", v)
    }

    /** 지금(저장하면) 보기만인가 — 흐리게 할지의 기준. */
    val viewOnly: Boolean get() = level == SafetyLevels.MIN

    fun plan(): ChangePlan {
        val desired = LinkedHashMap<Knob, String>()
        if (level != currentLevel) desired.putAll(LevelPresets.apply(level))
        desired.putAll(others)
        val changes = desired.mapNotNull { (k, v) -> stored.getValue(k).let { cur -> if (cur == v) null else SettingChange.KnobSet(k, cur, v) } }
        val byLevel = changes.filter { it.knob == Knob.K30 || it.knob == Knob.K36 }
        val rest = changes - byLevel.toSet()
        val out = ArrayList<SettingChange>()
        if (level != currentLevel && byLevel.isNotEmpty()) out += SettingChange.Level(currentLevel, level, byLevel) else out += byLevel
        out += rest
        return ChangePlan(out, live = stored)
    }

    val dirty: Boolean get() = plan().changes.isNotEmpty()

    /** 화면이 읽은 뒤 다른 곳에서 저장값이 바뀌었나(그러면 낡은 화면으로 저장하지 않는다). */
    fun stale(level: Int, now: Map<Knob, String>): Boolean = level != currentLevel || now != stored

    /** 바로 저장한 것(보기만 끝내기·편의 시트)만 반영한다 — 저장 전 고른 것은 남긴다. */
    fun savedNow(k: Knob, v: String) { stored = stored + (k to v); others.remove(k) }

    /** 화면을 다시 만들 때 고르던 것을 되살리는 글. */
    fun save(): String = "$level|" + others.entries.joinToString(";") { "${it.key.name}=${it.value}" }

    fun restore(saved: String) {
        val to = saved.substringBefore('|').toIntOrNull()?.takeIf { LevelPresets.valid(it) } ?: return
        pick(to)
        for (part in saved.substringAfter('|').split(';')) {
            val k = Knob.values().firstOrNull { it.name == part.substringBefore('=') } ?: continue
            val v = part.substringAfter('=')
            if (k != Knob.K30 && k.rank(v) >= 0) set(k, v)
        }
    }

    companion object {
        /** 눈금 위의 자리(0..n-1). */
        fun position(k: Knob, v: String): Float = k.indexOf(v).coerceAtLeast(0).toFloat()
    }
}
