package io.github.yesman9692.errandy.safety.tools

import android.content.Context
import io.github.yesman9692.errandy.safety.policy.AppRef
import io.github.yesman9692.errandy.safety.policy.InstalledApps
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PolicyEngine
import io.github.yesman9692.errandy.safety.policy.SuspiciousAppScanner
import io.github.yesman9692.errandy.safety.policy.SystemComponents
import io.github.yesman9692.errandy.safety.tools.screen.AppMatch

/**
 * `settings_request`의 allow_apps·deny_apps 앱 이름 해석(설계서 3.12). 허용 추가가 목적이므로 **허용 안 된 앱까지** 찾는다
 * (그래서 앱 이름으로 설치 여부를 캘 수 있다 — 찾지 못함도 느슨한 요청 1시간 3번에 센다, [io.github.yesman9692.errandy.safety.policy.SettingsRequestLimiter.countProbe]).
 * 시스템 구성 요소는 허용 목록 대상이 아니라 찾지 않는다. 이름이 애매하면 찾지 못함으로 본다(창에 엉뚱한 앱이 뜨지 않게).
 */
class AndroidAppRefResolver(private val ctx: Context, private val engine: PolicyEngine) : (String) -> AppRef? {
    override fun invoke(query: String): AppRef? {
        val apps = try { InstalledApps.all(ctx) } catch (_: Exception) { return null }
            .mapNotNull { (p, l) -> PackageNames.normalize(p)?.let { it to l } }.filter { !SystemComponents.isSystem(it.first) }
        val q = query.trim()
        PackageNames.normalize(q)?.let { p -> apps.firstOrNull { it.first == p }?.let { return ref(it.first, it.second) } }
        val m = try { AppMatch.resolve(q, apps.map { AppMatch.Cand(it.first, listOf(it.second)) }) { true } } catch (_: Exception) { return null }
        return if (m is AppMatch.Result.Found) ref(m.pick.pkg, m.pick.label) else null
    }

    private fun ref(p: String, label: String) = AppRef(p, label, engine.blockList.isFinancial(p), SuspiciousAppScanner.evaluate(p, label).suspicious)
}
