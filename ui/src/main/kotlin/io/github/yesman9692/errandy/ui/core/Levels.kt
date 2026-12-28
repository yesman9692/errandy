package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.ui.R

/**
 * 맡길 정도 단계 글(기획서 7.3) — 화면에 **보여 주기만** 한다. 실제 값을 정하고 바꾸는 것은 안전 코어(:safety)뿐이다.
 * :ui는 :safety를 볼 수 없어 글을 따로 둔다. 단계 이름·한 줄 소개·늘 보이는 한 줄은 :safety의 같은 글과 두 언어 모두 같아야 한다(:app 시험이 확인).
 */
data class LevelInfo(
    val level: Int,
    val name: String,
    val oneLine: String,
    val can: String,
    val ask: String,
    val never: String,
)

object Levels {
    /** 단계 하나의 글 리소스 번호 묶음. */
    private class LevelRes(val name: Int, val oneLine: Int, val can: Int, val ask: Int, val never: Int)

    private val RES: List<LevelRes> = listOf(
        LevelRes(R.string.ui_level_1_name, R.string.ui_level_1_one, R.string.ui_level_1_can, R.string.ui_level_1_ask, R.string.ui_level_1_never),
        LevelRes(R.string.ui_level_2_name, R.string.ui_level_2_one, R.string.ui_level_2_can, R.string.ui_level_2_ask, R.string.ui_level_2_never),
        LevelRes(R.string.ui_level_3_name, R.string.ui_level_3_one, R.string.ui_level_3_can, R.string.ui_level_3_ask, R.string.ui_level_3_never),
    )

    /**
     * [startOff] = 시작할 때 지문 꺼짐(K37), [inPlan] = 마지막 단추가 "처음 계획 안이면 바로". 둘 다 기본(false)이면 기획서 7.3의 글 그대로고,
     * 아니면 "여쭤보는 것"과 3단계 한 줄 소개가 실제 동작을 따라간다(13.6).
     */
    fun all(t: UiTexts, startOff: Boolean = false, inPlan: Boolean = false): List<LevelInfo> = RES.mapIndexed { i, r ->
        val level = i + 1
        val money = level == 3 && !inPlan
        val ask = when {
            level == SafetyLevels.MIN -> r.ask
            startOff -> if (money) R.string.ui_level_3_ask_start_off else R.string.ui_level_2_ask_start_off
            money -> r.ask
            else -> R.string.ui_level_2_ask
        }
        val oneLine = if (level == 3 && inPlan) R.string.ui_level_3_one_in_plan else r.oneLine
        LevelInfo(level, t.get(r.name), t.get(oneLine), t.get(r.can), t.get(ask), t.get(r.never))
    }

    fun of(t: UiTexts, level: Int): LevelInfo = all(t)[level.coerceIn(SafetyLevels.MIN, SafetyLevels.MAX) - 1]

    /** 첫 설정의 단계 카드를 토크백이 한 번에 읽는 글: 이름 · 추천 · 한 줄 소개, 고른 카드는 펼쳐진 세 줄까지. */
    fun cardSpeech(t: UiTexts, info: LevelInfo, on: Boolean): String = listOfNotNull(
        t.get(R.string.ui_onb_level_name, info.level, info.name),
        t.get(R.string.ui_onb_level_pick).takeIf { info.level == SafetyLevels.RECOMMENDED },
        info.oneLine,
    ).plus(if (on) listOf(t.get(R.string.ui_lv_can) + " " + info.can, t.get(R.string.ui_lv_ask) + " " + info.ask, t.get(R.string.ui_lv_never) + " " + info.never) else emptyList()).joinToString(", ")

    fun floorNote(t: UiTexts): String = t.get(R.string.ui_level_floor_note)
}
