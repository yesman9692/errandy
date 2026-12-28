package io.github.yesman9692.errandy.safety.policy

/** 저장값이 깨졌거나 형식이 다를 때. 호출자는 "가장 안전한 쪽"으로 처리한다(fail-closed). */
class StoreCorruptException(msg: String) : Exception(msg)

/** 정책 저장소 추상화. 안드로이드에서는 SharedPreferences, 시험에서는 메모리. 이 저장소는 PC로 나가지 않는다. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getStringSet(key: String): Set<String>?
    fun putStringSet(key: String, value: Set<String>)
    /** 키를 지운다. 없으면 아무 일도 없다. 값의 형식은 보지 않는다. */
    fun remove(key: String)
    /**
     * 여러 키를 한 번에 쓴다(앱 허용 저장 한 번 = 쓰기 한 번). [strings]·[sets]를 쓰고 [removes]를 지운다. 쓰기가 실패하면 false(아무것도 안 썼다고 본다).
     * 기본 구현은 하나씩 쓰므로 안드로이드 저장소는 반드시 다시 정의한다.
     */
    fun putAll(strings: Map<String, String>, sets: Map<String, Set<String>>, removes: Collection<String> = emptyList()): Boolean {
        strings.forEach { (k, v) -> putString(k, v) }; sets.forEach { (k, v) -> putStringSet(k, v) }; removes.forEach { remove(it) }
        return true
    }
}

class InMemoryStore : KeyValueStore {
    val map = HashMap<String, Any>()
    override fun getString(key: String): String? = when (val v = map[key]) {
        null -> null
        is String -> v
        else -> throw StoreCorruptException(key)
    }
    override fun putString(key: String, value: String) { map[key] = value }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = when (val v = map[key]) {
        null -> null
        is Set<*> -> v as Set<String>
        else -> throw StoreCorruptException(key)
    }
    override fun putStringSet(key: String, value: Set<String>) { map[key] = HashSet(value) }
    override fun remove(key: String) { map.remove(key) }
    /** 시험용: true면 [putAll]이 아무것도 쓰지 않고 실패한다. */
    var failWrites = false
    /** 시험용: [putAll] 호출 횟수. */
    var putAllCount = 0
    override fun putAll(strings: Map<String, String>, sets: Map<String, Set<String>>, removes: Collection<String>): Boolean {
        putAllCount++
        if (failWrites) return false
        strings.forEach { (k, v) -> map[k] = v }; sets.forEach { (k, v) -> map[k] = HashSet(v) }; removes.forEach { map.remove(it) }
        return true
    }
}
