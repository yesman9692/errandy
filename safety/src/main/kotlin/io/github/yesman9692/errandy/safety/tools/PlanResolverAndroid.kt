package io.github.yesman9692.errandy.safety.tools

import android.content.Context
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.AppKinds
import io.github.yesman9692.errandy.safety.tools.screen.AppLauncher
import io.github.yesman9692.errandy.safety.tools.screen.AppMatch
import io.github.yesman9692.errandy.safety.tools.screen.SystemProtection

/**
 * 계획서의 앱 이름 해석(안드로이드 쪽). `phone_open_app`과 같은 규칙으로 찾고, 완전 차단·보호 앱은 후보를 세기 전에 걸러
 * 이름이 정확히 맞을 때만 [AppRes.Blocked], 그 밖은 [AppRes.NotFound]다(2026-12-26 결정). 전화·설치 관리자·자동화 앱은 작업 승인에 넣을 수 없다.
 * 접근성 서비스 없이 앱 컨텍스트로 앱 목록을 읽는다(`phone_plan`은 화면을 읽거나 건드리지 않는 직행 등급이다).
 */
class AndroidPlanResolver(private val ctx: Context, private val engine: PolicyEngine) : (String) -> AppRes {
    override fun invoke(query: String): AppRes {
        val m = try {
            AppLauncher.resolve(ctx, query) { pkg -> !engine.isBlockedPackage(pkg) && !SystemProtection.isProtectedPackage(pkg) }
        } catch (e: Exception) { return AppRes.NotFound }
        return when (m) {
            is AppMatch.Result.Found -> {
                val p = m.pick.pkg
                // 자동화 앱만 계획에 넣지 못한다. 전화·스토어 앱도 보통 앱이다(5.2) - 뜻은 Claude의 답이 정한다
                if (AppKinds.isRoutinePackage(p)) AppRes.NotGrantable else AppRes.Found(p, m.pick.label)
            }
            is AppMatch.Result.Ambiguous -> AppRes.Ambiguous(m.picks.map { it.pkg to it.label })
            is AppMatch.Result.NotFound -> if (m.blockedPkg != null && m.exact) AppRes.Blocked else AppRes.NotFound
        }
    }
}