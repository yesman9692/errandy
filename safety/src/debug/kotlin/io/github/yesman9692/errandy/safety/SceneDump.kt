package io.github.yesman9692.errandy.safety

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.github.yesman9692.errandy.safety.access.AgentAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import io.github.yesman9692.errandy.safety.access.DumpGate
import io.github.yesman9692.errandy.safety.policy.PackageNames
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime
import io.github.yesman9692.errandy.safety.policy.ProtectedScreens
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import java.io.File

/**
 * 개발판 전용 "화면 구조 저장"(alpha.6 A6-FR-070). 출시판에는 들어가지 않는다(같은 이름의 빈 파일이 `src/release/`에 있다).
 * `adb shell am broadcast -a io.github.yesman9692.errandy.DEBUG_DUMP_SCENE --es name <흐름_화면>` 하면 지금 맨 위 앱 창의 요소 꼴·글자·위치를
 * 앱 전용 저장소 `files/fin-dumps/<name>.json`에 JSON으로 쓴다. 이 원본에는 이름·계좌·금액이 들어 있다 - **커밋하지 않는다**.
 * 사람이 이름·계좌·금액을 바꾼 가린 사본만 `safety/src/test/resources/fin-screens/<앱>/<흐름>/<화면>.json`으로 커밋한다
 * (그 꼴: `app`·`flow`·`screen`·`expect`·`window`·`nodes[{t,d,c,e,b:[l,t,r,b],v,click,money_button}]` - `flow`·`expect`·`money_button`은 사람이 채운다).
 */
internal object SceneDump {
    const val ACTION = "io.github.yesman9692.errandy.DEBUG_DUMP_SCENE"
    const val DELAY_MS = 5_000L
    private var receiver: BroadcastReceiver? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun install(svc: AgentAccessibilityService) {
        try {
            receiver?.let { svc.unregisterReceiver(it) }
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { try { dump(svc, i.getStringExtra("name") ?: "dump") } catch (_: Exception) {} }
            }
            receiver = r
            // 보내는 쪽에 android.permission.DUMP를 요구한다(검수 M-8): adb shell은 갖고 있고 일반 앱은 못 보낸다
            val f = IntentFilter(ACTION)
            if (android.os.Build.VERSION.SDK_INT >= 33) svc.registerReceiver(r, f, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
            else svc.registerReceiver(r, f, "android.permission.DUMP", null)
        } catch (_: Exception) {}
    }

    /** 알림 단추 경로: 알림창을 먼저 닫고 [DELAY_MS] 뒤에 저장한다. 저장하는 순간에 알림창·시스템 UI가 덮고 있으면 저장하지 않고 토스트로 알린다(재심사 2 M-9). */
    fun later(svc: AgentAccessibilityService) {
        if (android.os.Build.VERSION.SDK_INT >= 31) try { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) } catch (_: Exception) {}
        main.postDelayed({
            val r = try { dump(svc, "screen_" + java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.ROOT).format(java.util.Date())) } catch (_: Exception) { null }
            android.widget.Toast.makeText(svc, if (r != null) R.string.dump_saved else R.string.dump_refused, android.widget.Toast.LENGTH_LONG).show()
        }, DELAY_MS)
    }

    /** 저장 순간의 판정 + 저장할 맨 위 앱 창. 거부면 null. */
    private fun dump(svc: AgentAccessibilityService, name: String): File? {
        val engine = PolicyRuntime.engineOrNull ?: return null
        val all = svc.readWindows()
        val (dw, dh) = svc.displaySize()
        val ws = all.map { w -> DumpGate.W(PackageNames.normalize(w.pkg), w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION, w.isSystemUi, w.active, w.focused,
            w.bounds.width().toDouble() * w.bounds.height() / (dw.toDouble() * dh).coerceAtLeast(1.0), w.sliver) }
        val gate = DumpGate.decide(ws, svc.packageName, engine.handoff.isActive) { p ->
            engine.isBlockedPackage(p) || ProtectedScreens.isProtected(WindowInfo(p, AgentAccessibilityService.lastClassOf(p)))
        }
        val top = (gate as? DumpGate.Result.Ok)?.let { all[it.index] } ?: return null
        val nodes = JSONArray()
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 60 || nodes.length() >= 1500) return
            n.getBoundsInScreen(r)
            val t = if (n.isPassword) "" else n.text?.toString().orEmpty()
            val d = if (n.isPassword) "" else n.contentDescription?.toString().orEmpty()
            if (t.isNotBlank() || d.isNotBlank() || n.isEditable)
                nodes.put(JSONObject().put("t", t).put("d", d).put("c", n.className?.toString().orEmpty()).put("e", n.isEditable)
                    .put("b", JSONArray(listOf(r.left, r.top, r.right, r.bottom))).put("v", n.isVisibleToUser).put("click", n.isClickable || n.isLongClickable).put("money_button", false))
            for (k in 0 until n.childCount) { val ch = n.getChild(k) ?: continue; walk(ch, depth + 1) }
        }
        top.root?.let { walk(it, 0) }
        val out = JSONObject().put("app", top.pkg ?: "").put("flow", "").put("screen", name).put("expect", "").put("window", top.id).put("nodes", nodes)
        val dir = File(svc.getExternalFilesDir(null) ?: svc.filesDir, "fin-dumps").also { it.mkdirs() }
        return File(dir, name.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json").also { it.writeText(out.toString(1)) }
    }
}

/** 상주 알림에 [5초 뒤 화면 구조 저장] 단추를 더한다(개발판 전용 - 공개판은 같은 이름의 빈 객체). */
object DebugDumpAction {
    fun add(b: android.app.Notification.Builder, ctx: Context) {
        val pi = android.app.PendingIntent.getBroadcast(ctx, 0x6A07, Intent(ctx, DumpLaterReceiver::class.java), // 명시적 구성요소 - 내보내지 않는 매니페스트 수신기
 android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        b.addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.dump_action), pi).build())
    }
}

/** 알림 단추를 받는 매니페스트 수신기(`src/debug/AndroidManifest.xml`, exported=false). 접근성 서비스가 없으면 아무것도 하지 않는다. */
class DumpLaterReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { AgentAccessibilityService.instance?.let { SceneDump.later(it) } }
}
