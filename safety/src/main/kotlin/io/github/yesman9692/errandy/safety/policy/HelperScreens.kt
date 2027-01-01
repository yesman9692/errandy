package io.github.yesman9692.errandy.safety.policy

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * 보조 화면: 다른 앱이 일을 하다 잠깐 부르는 시스템 화면(파일·사진 고르기, 공유, 다운로드, 인쇄, 캡처·녹화). 하나로 묶어 켜고 끈다([BlockListStore.helpersOn]).
 * 목록은 [FIXED]와 이 폰에서 찾은 [found]의 합이다. 이름이 정확히 같을 때만 보조 화면이다.
 * 화면 판정에만 쓴다 — 켜고 끄는 값과 금융 판정은 [BlockListStore.isBlocked]가 본다.
 */
object HelperScreens {
    /** 고정 목록. 고칠 곳은 여기 하나다. */
    val FIXED: Set<String> = linkedSetOf(
        "com.google.android.documentsui", "com.android.documentsui", // 파일 고르기
        "com.google.android.photopicker", "com.google.android.providers.media.module", "com.android.providers.media.module", // 사진 고르기
        "com.android.intentresolver", "com.samsung.android.app.sharelive", // 공유
        "com.android.providers.downloads.ui", // 다운로드
        "com.android.printspooler", // 인쇄
        "com.samsung.android.app.smartcapture", // 캡처·녹화
    )

    /** 로그인·인증·계정 결제를 맡는 시스템 앱. 이 폰에서 보조 화면을 찾을 때 넣지 않는다 - 여쭤보지 않고 허용되지 않게. */
    val SIGN_IN: Set<String> = setOf("com.google.android.gms", "com.android.credentialmanager", "com.samsung.android.samsungpassautofill",
        "com.osp.app.signin", "com.sec.android.app.billing")
    private fun isSignIn(pkg: String): Boolean = PackageNames.normalize(pkg) in SIGN_IN

    /** 이 폰에서 더 찾은 것(정규화된 이름). */
    @Volatile var found: Set<String> = emptySet()
        internal set

    fun all(): Set<String> = FIXED + found
    fun isHelper(pkg: String?): Boolean = PackageNames.normalize(pkg)?.let { it in FIXED || it in found } ?: false

    /** 폰이 기본으로 정한 앱 하나. [launcher]는 앱 서랍에 아이콘이 있는가(못 읽었으면 true로 준다 = 넣지 않는다). */
    data class Candidate(val pkg: String, val label: String, val system: Boolean, val launcher: Boolean)

    /** 후보 가운데 보조 화면으로 받아들일 것. 하나라도 어긋나면 뺀다. */
    fun accept(candidates: Collection<Candidate>): Set<String> = candidates.filter { c ->
        c.system && !c.launcher && !SuspiciousAppScanner.evaluate(c.pkg, c.label).suspicious && !isSignIn(c.pkg) &&
            !ProtectedScreens.isProtectedPackage(c.pkg)
    }.mapNotNull { PackageNames.normalize(it.pkg) }.filter { !SystemComponents.isSystem(it) }.toSet()

    /** 이 폰의 기본 화면을 다시 찾는다. 앱을 받을 수 있는 것 전부가 아니라 폰이 정한 하나만 본다. 못 찾으면 고정 목록만 남는다. */
    fun refresh(ctx: Context) {
        found = try {
            val launch = InstalledApps.launchable(ctx).mapNotNull { PackageNames.normalize(it) }.toSet()
            accept(QUERIES.mapNotNull { resolve(ctx, it(), launch) })
        } catch (_: Exception) { emptySet() }
    }

    private val QUERIES: List<() -> Intent> = listOf(
        { Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*") },
        { Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*") },
        { Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) },
        { Intent("android.provider.action.PICK_IMAGES") }, // MediaStore.ACTION_PICK_IMAGES(안드로이드 13+)
        { Intent(Intent.ACTION_CHOOSER) },
    )

    @Suppress("DEPRECATION")
    private fun resolve(ctx: Context, i: Intent, launch: Set<String>): Candidate? = try {
        ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.let { a ->
            val p = PackageNames.normalize(a.packageName)
            Candidate(a.packageName, InstalledApps.labelOf(ctx, a.packageName),
                system = a.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0, launcher = launch.isEmpty() || p in launch)
        }
    } catch (_: Exception) { null }
}
