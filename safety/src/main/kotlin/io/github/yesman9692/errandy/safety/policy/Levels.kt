package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.text.Text
import io.github.yesman9692.errandy.safety.text.TextRef

/**
 * 맡길 정도 3단계(기획서 6.1): 1 보기만 · 2 함께하기 · 3 맡기기. **단계를 따로 저장하지 않는다** - K30(운영)과 K36(돈의 마지막 단추)에서 계산한다:
 * `K30 = read_only → 1`, 아니면 `K36 = errandy → 3`, 아니면 2. 단계가 정하는 설정은 이 둘뿐이고 나머지는 단계를 바꿔도 그대로다.
 * 1단계로 내려도 K36은 그대로라 [보기만 끝내기] 뒤 돌아올 단계를 안다.
 *
 * K7·K8·K34는 단계와 무관하게 늘 "켬"이 기본이다. 끄려면 항목별로 하나씩, 가장 큰 경고가 적힌 생체 창을 지난다([SettingsRules]).
 */
object LevelPresets {
    val NAME_RES: Map<Int, Int> = mapOf(1 to R.string.safety_level_name_1, 2 to R.string.safety_level_name_2, 3 to R.string.safety_level_name_3)

    /** 단계가 정하는 손잡이: K30·K36 둘뿐. 1단계는 K36을 건드리지 않는다(저장값 그대로 - 돌아올 단계를 알려면). */
    private val TABLE: Map<Int, Map<Knob, String>> = mapOf(
        1 to mapOf(Knob.K30 to "read_only"),
        2 to mapOf(Knob.K30 to "full", Knob.K36 to "user"),
        3 to mapOf(Knob.K30 to "full", Knob.K36 to "errandy"),
    )

    fun valid(level: Int): Boolean = level in SafetyLevels.MIN..SafetyLevels.MAX
    /** K30·K36 저장값 → 단계(6.1). K36 `off`("안 함")는 2단계로 보인다. 깨진 값은 가장 조심 쪽(K30 → 1)이다. */
    fun levelOf(k30: String, k36: String): Int = when {
        k30 == "read_only" -> SafetyLevels.MIN
        k36 == "errandy" || k36 == "errandy_in_plan" -> 3
        else -> 2
    }
    /** 단계 화면이 처음 가리킬 칸: 화면을 다시 만들기 전 고르던 값 > 부른 쪽이 미리 고른 값 > 지금 단계. 범위 밖은 무시. 저장은 하지 않는다. */
    fun initialChoice(saved: Int?, preselect: Int?, current: Int): Int =
        saved?.takeIf { valid(it) } ?: preselect?.takeIf { valid(it) } ?: current
    fun name(t: SafetyTexts, level: Int): String = NAME_RES[level]?.let { t.get(it) } ?: "?"
    /** 단계 이름의 글 참조값(그리는 순간의 언어로 풀린다). */
    fun nameRef(level: Int): Text = NAME_RES[level]?.let { TextRef(it) } ?: Raw("?")

    /** 단계를 고르면 바뀌는 손잡이와 값(K30·K36뿐). */
    fun apply(level: Int): Map<Knob, String> {
        require(valid(level)) { "level" }
        return TABLE.getValue(level)
    }

}

/** 지금 맡길 정도: 저장하지 않고 K30·K36에서 계산한다([LevelPresets.levelOf]). */
class LevelStore(private val knobs: KnobSettings) {
    /** 지금 단계(1~3). */
    fun current(): Int = LevelPresets.levelOf(knobs.get(Knob.K30), knobs.get(Knob.K36))

    /** 기본값과 다른 손잡이 키(계약 키 이름, 예: "K1"). K30·K36은 단계가 정하므로 세지 않는다. 기본값은 단계와 무관하게 하나다(6.2). */
    fun customized(): Set<String> =
        Knob.values().filter { it != Knob.K30 && it != Knob.K36 && knobs.get(it) != it.default }.map { it.id.uppercase() }.toSortedSet()
}

/** 안전 코어 시작 때: 옛 저장값을 새 꼴로 옮기고([migrate]), 새 설치면 1단계(보기만)부터 시작한다([ensureLevel]). */
object SafetyBootstrap {
    private const val OLD_LEVEL = "safety.level"
    private const val K30 = "knob.k30"
    private const val K36 = "knob.k36"

    private fun raw(store: KeyValueStore, key: String): String? = try { store.getString(key) } catch (e: StoreCorruptException) { "\u0000corrupt" }

    /**
     * 저장값 이전(기획서 6.3·SA-FR-61·102). 없앤 손잡이의 키를 지우고, 없앤 K2 값 `minimum`은 `default`로 옮긴다.
     * 옛 단계 키 `safety.level`이 있을 때만 단계 이전을 한다 - 맨 마지막에 그 키를 지우므로 중간에 꺼져 다시 돌아도 같은 결과다. 여러 번 불러도 같다.
     * 옛 단계는 `LevelStore`가 아니라 **글자 그대로** 읽는다(범위가 줄어 4·5가 빈 값으로 읽히면 새 설치로 오해된다).
     */
    fun migrate(store: KeyValueStore) {
        store.remove("knob.k3")
        store.remove("knob.k27") // SA-FR-151: 없앤 손잡이의 저장값
        val k2 = try { store.getString("knob.k2") } catch (e: StoreCorruptException) { null } // 깨진 값은 그대로 둔다(가장 안전한 단계로 읽힌다)
        if (k2 == "minimum") store.putString("knob.k2", "default")
        val old = raw(store, OLD_LEVEL) ?: return
        val level = old.trim().toIntOrNull()?.takeIf { it in 1..5 && it.toString() == old.trim() }
        val k36 = raw(store, K36)
        // 6.3 1: K36이 없으면 옛 단계 4·5는 errandy, 아니면 user. `randy`는 errandy로.
        if (k36 == null) store.putString(K36, if (level != null && level >= 4) "errandy" else "user")
        else if (k36 == "randy") store.putString(K36, "errandy")
        when {
            level == null -> store.putString(K30, "read_only") // 6.3 5: 옛 단계 값이 깨졌으면 K30 = read_only만 적는다
            level == 1 -> { // 6.3 2: 옛 1단계의 K35 켬은 고르신 값이 아니라 단계 표가 넣은 값이다
                store.putString(K30, "read_only"); store.putString("knob.k35", "off"); store.putString(K36, "user")
            }
            else -> {
                // K30이 저장된 적 없으면 기본값(full)과 같은 값을 적어 둔다 - 옛 키를 지운 뒤 새 설치로 오해되지 않게
                if (raw(store, K30) == null) store.putString(K30, "full")
                // 6.3 3: 옛 단계 2 이상에서 설치·전화 안 하기가 켜져 있었으면 돈도 안 하는 것으로(켠 채로 둔다)
                if (raw(store, "knob.k35") == "on") store.putString(K36, "off")
            }
        }
        // 6.3 4
        if (raw(store, "knob.k1") == "risky") store.putString("knob.k1", "outbound")
        store.remove("knob.k4"); store.remove("knob.k28"); store.remove("k29.user")
        store.remove(OLD_LEVEL)
    }

    /** 새 설치(옛 단계 키도 없고 K30도 저장된 적 없음)면 1단계(보기만) 값을 적는다 - 숨은 기본값 없음. K36은 `user`로 둔다. */
    fun ensureLevel(store: KeyValueStore, knobs: KnobSettings) {
        if (raw(store, OLD_LEVEL) != null || raw(store, K30) != null) return
        knobs.setVerified(Knob.K30, "read_only")
        knobs.setVerified(Knob.K36, "user")
    }
}
