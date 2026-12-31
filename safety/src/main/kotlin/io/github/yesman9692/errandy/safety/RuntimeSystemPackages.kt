package io.github.yesman9692.errandy.safety

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection

/**
 * 기기마다 다른 시스템 구성 요소 — 지금 쓰는 키보드 하나와 기본 홈(런처) 하나만 허용 목록 판정에서 뺀다(설계서 3.7).
 * 켜진 입력기 전체·홈을 선언한 앱 전체로 넓히면 음성 입력을 가진 일반 앱이나 대체 홈을 가진 앱까지 허용 목록 밖에서 읽히게 된다(닫힌 쪽으로 좁힘).
 */
object RuntimeSystemPackages {
    @Volatile private var cache: Pair<Long, Set<String>>? = null

    fun of(ctx: Context): Set<String> {
        val now = System.currentTimeMillis()
        cache?.let { if (now - it.first < 60_000L) return it.second }
        val out = HashSet<String>()
        try {
            android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.let { ComponentName.unflattenFromString(it)?.packageName }?.let { out += it.lowercase() }
        } catch (_: Exception) {}
        try { defaultHome(ctx)?.let { out += it.lowercase() } } catch (_: Exception) {}
        cache = now to out
        return out
    }

    private val HOME: Intent get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /** 기본 홈. 정해지지 않았으면 고르는 창("android")이 나오므로 null. */
    private fun defaultHome(ctx: Context): String? =
        ctx.packageManager.resolveActivity(HOME, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" }

    @Volatile private var launcherCache: Pair<Long, Set<String>>? = null

    /**
     * 런처일 수 있는 앱: 기본 홈과, 홈을 맡을 수 있는 시스템 앱 전부. 다른 홈을 깔아 써도 최근 앱 화면은 제조사 런처가 그릴 수 있다.
     * **런처인지 가리는 데만** 쓴다. [of]와 달리 허용 목록 판정에는 넣지 않는다.
     */
    fun launchers(ctx: Context): Set<String> {
        val now = System.currentTimeMillis()
        launcherCache?.let { if (now - it.first < 60_000L) return it.second }
        return try {
            val homes = ctx.packageManager.queryIntentActivities(HOME, 0).mapNotNull { it.activityInfo }
                .map { it.packageName to ((it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) }
            pickLaunchers(defaultHome(ctx), homes).also { launcherCache = now to it }
        } catch (_: Exception) { launcherCache?.second ?: emptySet() }
    }

    /** [homes]는 홈을 맡을 수 있는 앱과 시스템 앱인지. 설정 앱도 홈을 맡을 수 있다고 적혀 있어 뺀다. */
    internal fun pickLaunchers(defaultHome: String?, homes: List<Pair<String, Boolean>>): Set<String> =
        (listOfNotNull(defaultHome) + homes.filter { it.second }.map { it.first }).map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "android" && it != SystemProtection.SYSTEM_UI_PACKAGE && !SystemProtection.isSettingsPackage(it) }.toSet()
}
