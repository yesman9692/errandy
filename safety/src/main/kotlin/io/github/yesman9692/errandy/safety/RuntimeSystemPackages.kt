package io.github.yesman9692.errandy.safety

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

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
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                ?.takeIf { it != "android" }?.let { out += it.lowercase() } // 기본 홈이 정해지지 않았으면 고르는 창("android")이 나온다
        } catch (_: Exception) {}
        cache = now to out
        return out
    }
}
