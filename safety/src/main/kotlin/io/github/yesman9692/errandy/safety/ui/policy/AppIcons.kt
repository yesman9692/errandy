package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * 앱 아이콘을 배경 스레드에서 읽어 주는 곳(검수 M-4): 앱이 수백 개여도 목록 화면이 아이콘 읽기를 기다리며 멈추지 않는다.
 * 한 번 읽은 것은 [LruCache]에 두고(아이콘 모양만 — 같은 앱을 다시 그릴 때 바로), 결과는 메인 스레드에서 돌려준다.
 */
internal object AppIcons {
    /** 화면에 한꺼번에 보이는 줄 수를 넉넉히 덮는 정도만(검수 L-9: 프로세스 내내 사는 큰 캐시가 아이콘 원본을 잡고 있지 않게). */
    internal const val CACHE_SLOTS = 64
    /** 못 읽은 패키지를 다시 묻지 않는 시간·최대 개수(그 뒤엔 다시 읽어 본다 — 나중에 설치·갱신된 앱이 영영 글자 칸으로 남지 않게). */
    internal const val NONE_TTL_MS = 5 * 60_000L
    internal const val NONE_MAX = 128
    private val cache = LruCache<String, Drawable.ConstantState>(CACHE_SLOTS)
    private val none = NegativeCache(NONE_TTL_MS, NONE_MAX) // 메인 스레드에서만 만진다
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "app-icons").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** 메모리가 모자랄 때(onTrimMemory) 부른다: 캐시와 못 읽은 목록을 비운다. 다음에 그릴 때 다시 읽는다. */
    fun trim() { cache.evictAll(); none.clear() }

    /** [onLoaded]는 메인 스레드에서 한 번 불린다(없으면 null). 캐시에 있으면 부른 자리에서 바로. */
    fun load(app: Context, pkg: String, onLoaded: (Drawable?) -> Unit) {
        cache.get(pkg)?.let { onLoaded(it.newDrawable().mutate()); return }
        if (none.has(pkg, SystemClock.uptimeMillis())) { onLoaded(null); return }
        pool.execute {
            val icon: Drawable? = try { app.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }
            main.post {
                if (icon == null) none.add(pkg, SystemClock.uptimeMillis()) else { none.remove(pkg); icon.constantState?.let { cache.put(pkg, it) } }
                onLoaded(icon)
            }
        }
    }
}

/** "못 읽음" 기억: 만료 시간이 지나면 잊고, 개수가 넘치면 가장 오래된 것부터 버린다(순수 — 시험이 된다). */
internal class NegativeCache(private val ttlMs: Long, private val max: Int) {
    private val at = LinkedHashMap<String, Long>()
    fun has(key: String, nowMs: Long): Boolean {
        val t = at[key] ?: return false
        if (nowMs - t >= ttlMs) { at.remove(key); return false }
        return true
    }
    fun add(key: String, nowMs: Long) {
        at.remove(key); at[key] = nowMs
        while (at.size > max) at.remove(at.keys.first())
    }
    fun remove(key: String) { at.remove(key) }
    fun clear() = at.clear()
    val size: Int get() = at.size
}
