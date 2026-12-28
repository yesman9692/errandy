package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.policy.BiometricProof
import io.github.yesman9692.errandy.safety.policy.ChangeResult
import io.github.yesman9692.errandy.safety.policy.ChangeSource
import io.github.yesman9692.errandy.safety.policy.KeyValueStore
import io.github.yesman9692.errandy.safety.policy.StoreCorruptException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 앱에 들어 있는 기본 항목 하나. [sinceVersion]이 저장된 기본 목록 버전보다 크면 업데이트로 새로 들어온 것이라 꺼진 채 들어온다. */
class DefaultIntent(val sinceVersion: Int, val definition: String)

/** 기본 허용 목록(spec 5.15): 설정 화면 4종, READ, 대상은 설정 앱 하나, extras·주소 없음. */
object IntentDefaults {
    const val VERSION = 1

    private fun settings(name: String, desc: String, action: String) = DefaultIntent(1,
        """{"name":"$name","description":"$desc","action":"$action","kind":"activity","targets":["com.android.settings"],"risk":"READ"}""")

    val ALL: List<DefaultIntent> = listOf(
        settings("settings_wifi", "Open the Wi-Fi settings screen", "android.settings.WIFI_SETTINGS"),
        settings("settings_bluetooth", "Open the Bluetooth settings screen", "android.settings.BLUETOOTH_SETTINGS"),
        settings("settings_display", "Open the display settings screen", "android.settings.DISPLAY_SETTINGS"),
        settings("settings_sound", "Open the sound settings screen", "android.settings.SOUND_SETTINGS"),
    )
}

/**
 * phone_intent 허용 목록 저장소(폰에만 저장, spec 5.15·K26).
 * - 읽기는 누구나. 쓰기 경로는 폰 화면(생체인증 증표)뿐이고 PC·명령 경로에는 연결되지 않는다(source가 PHONE_UI가 아니면 거부).
 * - 추가·완화(스키마 넓히기, 등급 낮추기, 스킴·대상 앱 추가, 켜기)는 생체인증 증표가 필요하다. 삭제·조이기·끄기는 증표 없이 된다.
 * - 저장값이 깨졌으면 목록은 비어 있는 것으로 본다(= phone_intent 꺼짐, fail-closed). 다시 채우지 않는다.
 * - 앱 업데이트로 기본 항목이 늘면 새 항목은 꺼진 채 들어온다.
 */
class IntentAllowList(
    private val store: KeyValueStore,
    private val defaults: List<DefaultIntent> = IntentDefaults.ALL,
    private val currentVersion: Int = IntentDefaults.VERSION,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private companion object {
        const val K_LIST = "intent.list"
        const val K_VERSION = "intent.v"
        val LOCK = Any()
    }

    /** [entries]는 모든 항목(꺼진 것 포함). [corrupt]면 저장값이 깨져 비어 있는 것으로 취급 중. */
    class State(val entries: List<IntentEntry>, val corrupt: Boolean)

    private fun decode(raw: String): List<IntentEntry>? {
    return try {
        val arr = JSONArray(raw)
        val out = ArrayList<IntentEntry>()
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            // 저장된 글도 붙여넣기와 같은 검증을 다시 거친다. 검증을 못 넘는 항목은 그 항목만 버린다(나머지는 유지, 규칙이 나중에 조여져도 목록 전체가 막히지 않게).
            val def = rec.optJSONObject("def") ?: continue
            val r = IntentDefinitions.parse(def.toString()) as? DefinitionResult.Ok ?: continue
            if (out.any { it.name == r.entry.name }) continue
            out.add(r.entry.copy(enabled = rec.optBoolean("enabled", false)))
        }
        out
    } catch (e: JSONException) { null }
    }

    private fun encode(list: List<IntentEntry>): String {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("def", it.definitionJson()).put("enabled", it.enabled)) }
        return arr.toString()
    }

    private fun save(list: List<IntentEntry>) { store.putString(K_LIST, encode(list)) }

    private fun defaultEntry(d: DefaultIntent, enabled: Boolean): IntentEntry? =
        (IntentDefinitions.parse(d.definition) as? DefinitionResult.Ok)?.entry?.copy(enabled = enabled)

    fun state(): State = synchronized(LOCK) {
        val raw = try { store.getString(K_LIST) } catch (e: StoreCorruptException) { return State(emptyList(), true) }
        if (raw == null) { // 처음: 기본 항목을 켠 채로 넣는다
            val seeded = defaults.filter { it.sinceVersion <= currentVersion }.mapNotNull { defaultEntry(it, true) }
            save(seeded); store.putString(K_VERSION, currentVersion.toString())
            return State(seeded, false)
        }
        var list = decode(raw) ?: return State(emptyList(), true)
        val storedVersion = try { store.getString(K_VERSION)?.toIntOrNull() } catch (e: StoreCorruptException) { null } ?: currentVersion
        if (storedVersion < currentVersion) { // 업데이트로 늘어난 기본 항목: 꺼진 채로
            val add = defaults.filter { it.sinceVersion > storedVersion && it.sinceVersion <= currentVersion }
                .mapNotNull { defaultEntry(it, false) }.filter { n -> list.none { it.name == n.name } }
            list = list + add
            save(list); store.putString(K_VERSION, currentVersion.toString())
        }
        State(list, false)
    }

    fun entries(): List<IntentEntry> = state().entries

    /** 호출 때 쓰는 조회: 켜진 항목만. 없거나 꺼져 있으면 null(어느 쪽인지 구분하지 않는다). */
    fun find(name: String): IntentEntry? = entries().firstOrNull { it.name == name && it.enabled }

    /** 이 정의를 저장하려면 생체인증이 필요한가. 새 항목이거나 옛 항목보다 느슨하면 true. */
    fun needsBiometric(entry: IntentEntry): Boolean {
        val old = entries().firstOrNull { it.name == entry.name } ?: return true
        return !IntentDefinitions.isNotLooser(old, entry)
    }

    private fun checkSource(source: ChangeSource): ChangeResult? =
        if (source != ChangeSource.PHONE_UI) ChangeResult.Rejected("remote_change_forbidden") else null

    /** 추가 또는 교체. 새 항목은 켜진 채 저장된다. 교체는 조이는 경우만 증표 없이 되고, 켜짐 상태는 옛 항목을 따른다. */
    fun upsert(entry: IntentEntry, proof: BiometricProof?, source: ChangeSource = ChangeSource.PHONE_UI): ChangeResult = synchronized(LOCK) {
        checkSource(source)?.let { return it }
        val st = state()
        if (st.corrupt) return ChangeResult.Rejected("store_corrupt")
        val old = st.entries.firstOrNull { it.name == entry.name }
        val loosen = old == null || !IntentDefinitions.isNotLooser(old, entry)
        if (loosen && (proof == null || !proof.consume(clock()))) return ChangeResult.NeedBiometric
        val stored = entry.copy(enabled = if (loosen) true else old!!.enabled)
        save(if (old == null) st.entries + stored else st.entries.map { if (it.name == entry.name) stored else it })
        ChangeResult.Ok
    }

    /** 저장값이 깨졌을 때의 탈출구: 목록을 빈 채로 다시 쓴다(= phone_intent 꺼짐, 조이는 쪽이라 인증 없이). 기본 항목은 다시 채우지 않는다. */
    fun clearAll(source: ChangeSource = ChangeSource.PHONE_UI): ChangeResult = synchronized(LOCK) {
        checkSource(source)?.let { return it }
        save(emptyList()); store.putString(K_VERSION, currentVersion.toString())
        ChangeResult.Ok
    }

    /** 삭제: 생체인증 없이(조이는 쪽). */
    fun delete(name: String, source: ChangeSource = ChangeSource.PHONE_UI): ChangeResult = synchronized(LOCK) {
        checkSource(source)?.let { return it }
        val st = state()
        if (st.corrupt) return ChangeResult.Rejected("store_corrupt")
        if (st.entries.none { it.name == name }) return ChangeResult.Rejected("unknown_entry")
        save(st.entries.filter { it.name != name })
        ChangeResult.Ok
    }

    /** 끄기는 증표 없이, 켜기는 생체인증 뒤에만. */
    fun setEnabled(name: String, enabled: Boolean, proof: BiometricProof?, source: ChangeSource = ChangeSource.PHONE_UI): ChangeResult = synchronized(LOCK) {
        checkSource(source)?.let { return it }
        val st = state()
        if (st.corrupt) return ChangeResult.Rejected("store_corrupt")
        val old = st.entries.firstOrNull { it.name == name } ?: return ChangeResult.Rejected("unknown_entry")
        if (old.enabled == enabled) return ChangeResult.Ok
        if (enabled && (proof == null || !proof.consume(clock()))) return ChangeResult.NeedBiometric
        save(st.entries.map { if (it.name == name) it.copy(enabled = enabled) else it })
        ChangeResult.Ok
    }
}
