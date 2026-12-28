package io.github.yesman9692.errandy.safety.policy

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.concurrent.ConcurrentHashMap

/**
 * 다른 프로필 전용 앱 점검 (0.2.13 M-24 a). 삼성 보안 폴더 같은 프로필의 앱은 LauncherApps 조회가 막혀 설치 훑기에 안 보일 수 있다.
 * 창 목록에 나온 패키지가 기본 사용자에 설치돼 있지 않으면(getApplicationInfo가 NameNotFound 등) "다른 프로필 전용 앱"으로 보고,
 * 창 제목과 패키지명에 금융 낱말 판정을 한다. 걸리면 확인 대기(차단)에 넣고 "새 앱 확인 필요" 알림을 보낸다. 낱말에 안 걸리는 앱은 그대로 둔다.
 * 판정은 창 목록을 읽는 자리에서 동기로 끝나므로(창을 쓰는 쪽보다 먼저) 판정이 끝나기 전에 그 창이 쓰이는 일이 없다 - 판정을 못 하면(예외) 닫힌 쪽으로 확인 대기에 넣는다.
 */
object OtherProfileGuard {
    private const val CACHE_MS = 60_000L
    private val installedCache = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    enum class Verdict { IGNORE, SUSPICIOUS }

    /** 순수 판정. [otherProfileOnly]가 아니면 무시, 맞으면 패키지명과 창 제목에 낱말 판정(기본 목록 포함). */
    fun verdict(otherProfileOnly: Boolean, pkg: String?, title: String?): Verdict =
        if (otherProfileOnly && SuspiciousAppScanner.evaluate(pkg, title).suspicious) Verdict.SUSPICIOUS else Verdict.IGNORE

    /** 기본 사용자에 설치돼 있지 않으면 true(조회가 어떤 이유로든 실패해도 true - 닫힌 쪽). 잠깐 기억한다. */
    fun isOtherProfileOnly(ctx: Context, pkg: String, now: Long = System.currentTimeMillis()): Boolean {
        installedCache[pkg]?.let { if (now - it.first < CACHE_MS) return it.second }
        val other = try { ctx.packageManager.getApplicationInfo(pkg, 0); false } catch (e: PackageManager.NameNotFoundException) { true } catch (e: Exception) { true }
        installedCache[pkg] = now to other
        return other
    }

    /** 창 하나를 본다. 반드시 그 창을 쓰기 전에(창 목록을 읽는 자리에서) 부른다. */
    fun observe(ctx: Context, engine: PolicyEngine, rawPkg: String?, title: String?) {
        val p = PackageNames.normalize(rawPkg) ?: return
        if (p == ProtectedScreens.OWN_PACKAGE || !engine.blockList.isReady || engine.blockList.isBlocked(p)) return
        if (engine.blockList.isReviewed(p)) return // 0.2.14 L-37: 사용자가 폰에서 생체인증으로 확인한 패키지는 다시 확인 대기·알림으로 올리지 않는다
        val v = try { verdict(isOtherProfileOnly(ctx, p), p, title) } catch (e: Exception) { Verdict.SUSPICIOUS }
        if (v != Verdict.SUSPICIOUS) return
        engine.blockList.addPending(p)
        try {
            val pi = PendingIntent.getActivity(ctx, 7002, Intent(ctx, io.github.yesman9692.errandy.safety.ui.policy.BlockListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val t = io.github.yesman9692.errandy.safety.text.ResSafetyTexts(ctx)
            PolicyNotifier.post(ctx, 7002, t.get(io.github.yesman9692.errandy.safety.R.string.safety_notif_profile_title), t.get(io.github.yesman9692.errandy.safety.R.string.safety_notif_profile_text), pi)
        } catch (_: Exception) {}
    }
}
