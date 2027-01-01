package io.github.yesman9692.errandy.safety.tools.screen

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import org.json.JSONObject

/** phone_open_app의 앱 찾기와 자리(자동/옆 칸/전면) 처리 — 5.13 ②③ */
object AppLauncher {
    class AppRef(val pkg: String, val label: String)

    /**
     * 앱 찾기: 패키지 이름 -> 이름 정확히 일치 -> 이름 포함 순서(규칙은 [AppMatch]). 먼저 현재 언어 이름으로 찾고, 못 찾으면
     * 한국어·영어 이름까지 넣어 다시 찾는다(폰이 영어일 때 "설정"이 안 열리던 문제).
     * @param openable 열어도 되는 앱인가(차단·보호 앱이면 false). 후보를 세기 전에 걸러 차단 앱 존재가 새지 않게 한다.
     */
    fun resolve(svc: android.content.Context, query: String, openable: (String) -> Boolean): AppMatch.Result {
        val pm = svc.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = pm.queryIntentActivities(main, 0)
        val current = infos.map { AppMatch.Cand(it.activityInfo.packageName, listOf(it.loadLabel(pm).toString())) }
        val first = AppMatch.resolve(query, current, openable)
        if (first !is AppMatch.Result.NotFound || (first.blockedPkg != null && first.named)) return first
        val wide = infos.map { ri ->
            AppMatch.Cand(ri.activityInfo.packageName, listOf(ri.loadLabel(pm).toString()) + localizedLabels(svc, ri, pm))
        }
        val second = AppMatch.resolve(query, wide, openable)
        if (first.exact) return if (second is AppMatch.Result.NotFound && second.named) second else first // 별칭만 맞았다: 다른 언어의 이름이기도 한지만 더 본다
        // 이름 일부만 맞은 막힌 앱이 있었으면 여는 판정은 그대로 첫 결과다. 다른 언어 이름이 정확히 맞는 것만 더 알아본다
        return if (first.blockedPkg != null && !(second is AppMatch.Result.NotFound && second.exact)) first else second
    }

    /** 한국어·영어로 본 앱 이름(현재 폰 언어와 무관). 못 읽으면 빈 목록. */
    private fun localizedLabels(svc: android.content.Context, ri: android.content.pm.ResolveInfo, pm: android.content.pm.PackageManager): List<String> {
        val ai = ri.activityInfo
        val resId = if (ai.labelRes != 0) ai.labelRes else ai.applicationInfo.labelRes
        if (resId == 0) return emptyList()
        return try {
            val pkgCtx = svc.createPackageContext(ai.packageName, 0)
            listOf(java.util.Locale.KOREAN, java.util.Locale.ENGLISH).mapNotNull { loc ->
                val conf = android.content.res.Configuration(pkgCtx.resources.configuration).apply { setLocale(loc) }
                try { pkgCtx.createConfigurationContext(conf).resources.getString(resId) } catch (e: Exception) { null }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun launchIntent(svc: AgentAccessibilityService, pkg: String, adjacent: Boolean): Intent? {
        val i = svc.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        if (adjacent) flags = flags or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
        return i.addFlags(flags)
    }

    /** 분할 판정용 창 목록(시스템 UI·가장자리 조각 제외). 자기 작은 창을 빼는 일은 [SplitCheck]가 한다. */
    private fun splitWindows(svc: AgentAccessibilityService): List<SplitCheck.W> =
        svc.readWindows().filter { !it.isSystemUi && it.pkg != null && !it.sliver }.map { SplitCheck.W(it.pkg, it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }

    /** 분할 화면이 이미 있을 수 있나(넉넉한 기준 - 있는 분할을 다시 불러 끄지 않게). */
    private fun splitActive(svc: AgentAccessibilityService): Boolean {
        val (w, h) = svc.displaySize()
        return SplitCheck.splitLikely(splitWindows(svc), w, h, SystemProtection.OWN_PACKAGE)
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(200)
        }
        return cond()
    }

    /** 대상 앱이 분할 화면의 한쪽 칸으로 다른 창과 나란히 화면을 나누고 있는가(자기 작은 창은 세지 않는다, [SplitCheck]) */
    private fun sideVisible(svc: AgentAccessibilityService, pkg: String): Boolean {
        val (w, h) = svc.displaySize()
        return SplitCheck.isSideBySide(splitWindows(svc), pkg, w, h, SystemProtection.OWN_PACKAGE)
    }

    /** `note: side_unavailable`에 붙는 이유 낱말(고정 어휘 - 앱 이름·화면 글 없음). */
    const val REASON_SCREEN_NOT_SPLITTABLE = "screen_not_splittable"
    const val REASON_SPLIT_NOT_VERIFIED = "split_not_verified"

    /**
     * @param place "auto" | "side" | "front" (Claude가 요청한 값 그대로 `requested`로 돌려준다)
     * @param forceFront 화면에 낯선 앱·보호 화면·차단 앱이 있어 옆 칸으로 열면 안 되는 경우(그 화면이 옆에 남는다). 옆 칸 요청이었으면 말없이 바꾸지 않고 note로 알린다.
     * @return `{app, requested, placement(실제 자리), side_verified, note?, reason?}`
     */
    fun open(svc: AgentAccessibilityService, app: AppRef, place: String, forceFront: Boolean = false): JSONObject {
        val out = JSONObject().put("app", app.label).put("requested", place)
        val wantedSide = (place == "side") || (place == "auto" && ScreenSettings.preferSide(svc))
        val wantSide = wantedSide && !forceFront
        if (wantedSide && forceFront) out.put("note", ErrorCode.SIDE_UNAVAILABLE).put("reason", REASON_SCREEN_NOT_SPLITTABLE)
        var placed = "front"
        if (wantSide) {
            val alreadySplit = splitActive(svc)
            var toggled = false
            if (!alreadySplit) {
                // 분할 화면을 켠다. 이미 분할 상태에서 다시 부르면 꺼지므로 먼저 확인했다.
                toggled = svc.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                Thread.sleep(700)
            }
            val i = launchIntent(svc, app.pkg, adjacent = true)
            var launched = false
            if (i != null) launched = try { svc.startActivity(i); true } catch (e: Exception) { false }
            val ok = launched && waitFor(3000) { sideVisible(svc, app.pkg) }
            if (ok) {
                placed = "side"
                if (toggled) WorkSession.openedSplit = true
            } else {
                // 옆 칸이 안 된다: 기록하고 전면으로 넘어간다(K23). 켠 분할 화면은 닫는다.
                out.put("note", ErrorCode.SIDE_UNAVAILABLE).put("reason", REASON_SPLIT_NOT_VERIFIED)
                if (toggled && splitActive(svc)) {
                    svc.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                    Thread.sleep(500)
                }
            }
        }
        if (placed == "front") {
            if (WorkSession.openedSplit && splitActive(svc)) {
                svc.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                WorkSession.openedSplit = false
                Thread.sleep(500)
            }
            val i = launchIntent(svc, app.pkg, adjacent = false) ?: throw ToolException(ErrorCode.APP_NOT_FOUND)
            try { svc.startActivity(i) } catch (e: Exception) { throw ToolException(ErrorCode.ACTION_FAILED, "Could not open the app") }
            waitFor(3000) { svc.readWindows().any { it.pkg == app.pkg } }
        }
        out.put("placement", placed).put("side_verified", placed == "side")
        WorkSession.noteAgentLaunch(app.pkg)
        return out
    }
}
