package io.github.yesman9692.errandy.safety.tools.direct

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import io.github.yesman9692.errandy.safety.direct.DirectLogEntry
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.direct.ExtraSpec
import io.github.yesman9692.errandy.safety.direct.IntentAllowList
import io.github.yesman9692.errandy.safety.direct.IntentBackend
import io.github.yesman9692.errandy.safety.direct.IntentEntry
import io.github.yesman9692.errandy.safety.direct.IntentKind
import io.github.yesman9692.errandy.safety.direct.IntentTarget
import io.github.yesman9692.errandy.safety.direct.intentFlow
import io.github.yesman9692.errandy.safety.direct.intentListFlow
import io.github.yesman9692.errandy.safety.text.SafetyTexts
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject

/** phone_intent: 폰에 저장된 허용 목록의 항목을 이름으로 골라 실행(spec 5.15). 흐름은 [intentFlow]. */
class IntentTool(
    private val allow: IntentAllowList,
    private val backend: IntentBackend,
    private val record: (DirectLogEntry) -> Unit,
    private val texts: SafetyTexts,
) : PhoneTool {
    override val name = "phone_intent"
    override val tier: Tier = Tier.DIRECT
    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = intentFlow(args, policy, allow, backend, record, texts)
}

/** phone_intent_list: 허용 목록 읽기. 바꾸는 도구는 없다(K26). */
class IntentListTool(private val allow: IntentAllowList) : PhoneTool {
    override val name = "phone_intent_list"
    override val tier: Tier = Tier.DIRECT
    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = intentListFlow(args, policy, allow)
}

/**
 * 안드로이드 구현: 대상은 PackageManager 질의로 전부 모으고(선택 창이 뜰 후보 전부), 실행은 해석된 컴포넌트로 고정한다.
 * "모든 앱 조회"(QUERY_ALL_PACKAGES)가 이미 선언돼 있어 매니페스트 queries는 따로 필요 없다.
 * [실기 확인] 접근성 서비스 쪽 컨텍스트로 화면 열기가 되는지(C12), 설정 요청이 설정 앱 하나로만 해석되는지.
 */
class AndroidIntentBackend(private val ctx: Context, private val locked: () -> Boolean) : IntentBackend {
    private fun build(entry: IntentEntry, extras: Map<String, Any>, data: String?): Intent {
        val i = Intent(entry.action)
        if (data != null) i.data = Uri.parse(data)
        for ((k, v) in extras) {
            when (entry.extras[k]) {
                is ExtraSpec.Str -> i.putExtra(k, v as String)
                is ExtraSpec.Num -> i.putExtra(k, (v as Number).toInt())
                is ExtraSpec.Flag -> i.putExtra(k, v as Boolean)
                null -> throw DirectToolException("extras_rejected") // 검증을 통과한 값만 온다 - 방어
            }
        }
        if (entry.kind == IntentKind.ACTIVITY) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return i
    }

    @Suppress("DEPRECATION")
    override fun resolve(entry: IntentEntry, extras: Map<String, Any>, data: String?): List<IntentTarget> {
        val pm = ctx.packageManager
        val i = build(entry, extras, data)
        val infos: List<ResolveInfo> = when (entry.kind) {
            IntentKind.ACTIVITY -> pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)
            IntentKind.SERVICE -> pm.queryIntentServices(i, 0)
            IntentKind.BROADCAST -> pm.queryBroadcastReceivers(i, 0)
        }
        return collect(pm, infos, entry.kind)
    }

    @Suppress("DEPRECATION")
    private fun collect(pm: PackageManager, infos: List<ResolveInfo>, kind: IntentKind): List<IntentTarget> =
        infos.mapNotNull { ri ->
            val ci = if (kind == IntentKind.SERVICE) ri.serviceInfo else ri.activityInfo
            ci?.let { IntentTarget(it.packageName, it.name, it.applicationInfo.loadLabel(pm).toString()) }
        }

    override fun launch(entry: IntentEntry, extras: Map<String, Any>, data: String?, target: IntentTarget) {
        val i = build(entry, extras, data).setComponent(ComponentName(target.packageName, target.className)) // 해석된 그 컴포넌트로 고정
        try {
            when (entry.kind) {
                IntentKind.ACTIVITY -> {
                    val svc: Context = AgentAccessibilityService.instance ?: ctx
                    svc.startActivity(i)
                    try { io.github.yesman9692.errandy.safety.overlay.WorkSession.noteAgentLaunch(target.packageName) } catch (_: Throwable) {}
                    // 개정 1 M-9: 인텐트도 조작이다 - 화면 조작 도구와 같이 10초 감시 창을 연다(정지 중이면 켜지 않는다)
                    try { if (!io.github.yesman9692.errandy.safety.tools.screen.ScreenSettings.isStopped(svc)) io.github.yesman9692.errandy.safety.tools.screen.LaunchWatch.arm() } catch (_: Throwable) {}
                }
                IntentKind.SERVICE -> ctx.startService(i)
                IntentKind.BROADCAST -> ctx.sendBroadcast(i)
            }
        } catch (e: android.content.ActivityNotFoundException) {
            throw DirectToolException("app_not_found")
        } catch (e: SecurityException) {
            throw DirectToolException("tool_failed", "start_denied")
        } catch (e: IllegalStateException) {
            throw DirectToolException("tool_failed", "start_denied")
        }
    }

    override fun isLocked(): Boolean = locked()
    override suspend fun wake(): Boolean = io.github.yesman9692.errandy.safety.policy.PolicyRuntime.engineOrNull?.wake?.wakeToWork() == true
}
