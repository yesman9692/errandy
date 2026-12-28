package io.github.yesman9692.errandy.safety.policy

import android.content.Context

data class AppCandidate(val pkg: String, val label: String, val reason: String, val blocked: Boolean)

/**
 * 설치 앱 훑기 (FR-027). 모든 앱 조회 권한(QUERY_ALL_PACKAGES)이 필요하다 — 통합 메모의 매니페스트 항목 참고.
 * 결과는 화면에만 쓰고 PC로 보내지 않는다.
 */
object InstalledApps {
    /**
     * 0.2.7 M-7: 다른 프로필(보안 폴더·듀얼 메신저·업무 프로필)에 설치된 앱의 (패키지, 이름). 기본 프로필의 PackageManager는 이 앱들을 보여 주지 않는다.
     * 패키지 기반 차단은 프로필과 무관하게 이미 적용되므로, 이것은 의심 훑기·새 앱 감시가 놓치지 않게 하려는 것이다. 못 읽으면 빈 목록.
     */
    fun profileApps(ctx: Context): List<Pair<String, String>> = try {
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        um.userProfiles.flatMap { u -> la.getActivityList(null, u).map { it.componentName.packageName to it.label.toString() } }
    } catch (e: Exception) { emptyList() }

    /** 이 사용자 밖의 프로필에 있는 꾸러미 이름만(앱 이름은 읽지 않는다). 못 읽으면 빈 목록. */
    fun otherProfilePackages(ctx: Context): List<String> = try {
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        um.userProfiles.filter { it != android.os.Process.myUserHandle() }.flatMap { u -> la.getActivityList(null, u).map { it.componentName.packageName } }
    } catch (e: Exception) { emptyList() }

    /**
     * 지금 있는 꾸러미(다른 프로필, 안드로이드 15의 "보관" 포함). **하나라도 확실히 못 읽었으면 null**:
     * 못 읽은 것을 지운 것으로 여기면 허용이 통째로 사라진다(10.4 2번). 잠겼거나 일시 중지됐거나 비어 보이는 프로필도 못 읽은 것으로 친다.
     */
    fun presentPackages(ctx: Context): Set<String>? = try {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val own = if (android.os.Build.VERSION.SDK_INT >= 35) {
            pm.getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags.of(android.content.pm.PackageManager.MATCH_ARCHIVED_PACKAGES))
        } else {
            pm.getInstalledApplications(0)
        }.map { it.packageName }
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        val others = um.userProfiles.filter { it != android.os.Process.myUserHandle() }.map { u ->
            if (!um.isUserUnlocked(u) || um.isQuietModeEnabled(u)) null
            else la.getActivityList(null, u).map { it.componentName.packageName }.takeIf { it.isNotEmpty() }
        }
        if (ctx.packageName !in own || others.any { it == null }) null else (own + others.filterNotNull().flatten()).toSet()
    } catch (e: Exception) { null }

    /** [pkg]가 다른 프로필에 남아 있는가. 모르면 null. */
    fun inOtherProfile(ctx: Context, pkg: String): Boolean? = try {
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        um.userProfiles.filter { it != android.os.Process.myUserHandle() }.any { u ->
            try { la.getApplicationInfo(pkg, 0, u); true } catch (e: android.content.pm.PackageManager.NameNotFoundException) { false }
        }
    } catch (e: Exception) { null }

    /** 진단용 한 줄: 프로필 수와 프로필별 앱 개수(앱 이름·패키지는 싣지 않는다, 0.2.8). 못 읽으면 사유 클래스만. */
    fun profileSummary(ctx: Context): String = try {
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        // 0.2.10: 프로필별 (잠김 여부, 개수). 잠긴 프로필(보안 폴더 등)은 0개로 나올 수 있다 - 열리면 다시 훑는다([PolicyRuntime]의 프로필 방송 수신).
        val parts = um.userProfiles.map { u ->
            val unlocked = try { um.isUserUnlocked(u) } catch (e: Exception) { null }
            val quiet = try { um.isQuietModeEnabled(u) } catch (e: Exception) { null }
            val n = try { la.getActivityList(null, u).size.toString() } catch (e: Exception) { "err:" + e.javaClass.simpleName }
            "${if (unlocked == null) "?" else if (unlocked) "unlocked" else "locked"}${if (quiet == true) "+quiet" else ""}:$n"
        }
        "profiles=${parts.size} launcherApps=${parts.map { it.substringAfter(':') }.joinToString(",")} state=${parts.map { it.substringBefore(':') }.joinToString(",")}"
    } catch (e: Exception) { "profiles=err:" + e.javaClass.simpleName }

    @Suppress("DEPRECATION")
    private fun everyApp(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val base = pm.getInstalledApplications(0).map { ai ->
            ai.packageName to (try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { ai.packageName })
        }
        val seen = base.map { it.first }.toHashSet()
        return base + profileApps(ctx).filter { seen.add(it.first) }
    }

    /** 앱 서랍에 나오는 꾸러미(다른 프로필 포함). 못 읽으면 빈 집합. */
    fun launchable(ctx: Context): Set<String> {
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val own = try { ctx.packageManager.queryIntentActivities(main, 0).map { it.activityInfo.packageName } } catch (e: Exception) { emptyList() }
        return (own + profileApps(ctx).map { it.first }).toSet()
    }

    /** 실행할 코드가 없는 꾸러미(화면 꾸밈용 자원 등). 앱 고르기에 보이지 않는다. 못 읽으면 코드가 있는 것으로 둔다. */
    fun codeless(ctx: Context): Set<String> = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getInstalledApplications(0).filter { it.flags and android.content.pm.ApplicationInfo.FLAG_HAS_CODE == 0 }.map { it.packageName }.toSet()
    } catch (e: Exception) { emptySet() }

    fun candidates(ctx: Context): List<AppCandidate> {
        val out = ArrayList<AppCandidate>()
        for ((pkg, label) in everyApp(ctx)) {
            if (PackageNames.normalize(pkg) == ProtectedScreens.OWN_PACKAGE) continue
            val v = SuspiciousAppScanner.evaluate(pkg, label)
            if (v.suspicious) {
                val t = io.github.yesman9692.errandy.safety.text.ResSafetyTexts(ctx)
                val why = if (v.reason == SuspiciousAppScanner.Reason.BUILTIN) t.get(io.github.yesman9692.errandy.safety.R.string.safety_app_why_builtin) else t.get(io.github.yesman9692.errandy.safety.R.string.safety_app_why_name, v.keyword.orEmpty())
                out.add(AppCandidate(pkg, label, why, true))
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    /** 설치된 모든 앱의 (패키지, 이름). 시작 때 "이미 본 앱"과 비교하는 데 쓴다(M-8). */
    fun all(ctx: Context): List<Pair<String, String>> = everyApp(ctx)

    fun labelOf(ctx: Context, pkg: String): String = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }
}
