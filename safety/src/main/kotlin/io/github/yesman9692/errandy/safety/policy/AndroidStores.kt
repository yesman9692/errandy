package io.github.yesman9692.errandy.safety.policy

import android.content.Context
import android.content.SharedPreferences

/** 정책 값 저장소. 앱 전용 저장소에만 두고 PC로 보내지 않는다. 쓰기는 즉시 디스크로(commit). */
class SharedPrefsStore(ctx: Context, name: String = "policy_c") : KeyValueStore {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = try { sp.getString(key, null) } catch (e: ClassCastException) { throw StoreCorruptException(key) }
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).commit() }
    override fun getStringSet(key: String): Set<String>? = try { sp.getStringSet(key, null)?.toSet() } catch (e: ClassCastException) { throw StoreCorruptException(key) }
    override fun putStringSet(key: String, value: Set<String>) { sp.edit().putStringSet(key, HashSet(value)).commit() }
    override fun remove(key: String) { sp.edit().remove(key).commit() }
    override fun putAll(strings: Map<String, String>, sets: Map<String, Set<String>>, removes: Collection<String>): Boolean {
        val e = sp.edit()
        strings.forEach { (k, v) -> e.putString(k, v) }; sets.forEach { (k, v) -> e.putStringSet(k, HashSet(v)) }; removes.forEach { e.remove(it) }
        return e.commit() // 한 번에 디스크로: 도중에 꺼져도 일부만 남지 않는다
    }
}
