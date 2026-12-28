package io.github.yesman9692.errandy.safety.tools.direct

import android.app.NotificationManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.direct.DirectArgs.VolumeStream
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONObject

/** 볼륨 조회·조절(미디어·벨소리·알림). 방해금지 중에는 일부 볼륨을 못 바꾼다(volume_blocked). */
class VolumeTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_volume"

    private fun androidStream(s: VolumeStream) = when (s) {
        VolumeStream.MEDIA -> AudioManager.STREAM_MUSIC
        VolumeStream.RING -> AudioManager.STREAM_RING
        VolumeStream.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
    }

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy,
        risk = { v -> if (v.set) Risk.LOW_WRITE else Risk.READ },
        parse = DirectArgs::parseVolume,
        summarize = { v -> if (v.set) env.texts.get(R.string.safety_sum_volume_set, v.stream?.name?.lowercase().orEmpty()) else env.texts.get(R.string.safety_sum_volume_get) },
    ) { v ->
        val am = env.context.getSystemService(AudioManager::class.java)
        if (v.set) {
            val s = androidStream(v.stream!!)
            val target = DirectArgs.resolveLevel(v, am.getStreamMaxVolume(s))
            try {
                am.setStreamVolume(s, target, 0) // 0 = 소리·화면 표시 없이
            } catch (e: SecurityException) {
                throw DirectToolException("volume_blocked", "This volume cannot be changed while Do Not Disturb is on")
            }
        }
        val streams = if (v.stream != null) listOf(v.stream) else VolumeStream.values().toList()
        ok {
            for (st in streams) {
                val s = androidStream(st)
                put(st.name.lowercase(), JSONObject().put("level", am.getStreamVolume(s)).put("max", am.getStreamMaxVolume(s)))
            }
        }
    }
}

/** 손전등(권한 불필요). 카메라가 쓰이는 중이면 camera_in_use. */
class FlashlightTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_flashlight"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy, { Risk.LOW_WRITE }, DirectArgs::parseOnOff,
        summarize = { on -> env.texts.get(if (on) R.string.safety_sum_flash_on else R.string.safety_sum_flash_off) },
    ) { on ->
        val cm = env.context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            val ch = cm.getCameraCharacteristics(it)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: throw DirectToolException("tool_failed", "no flash unit")
        try {
            cm.setTorchMode(id, on)
        } catch (e: CameraAccessException) {
            throw DirectToolException("camera_in_use")
        }
        ok { put("state", if (on) "on" else "off") }
    }
}

/**
 * 방해금지. 알림 정책 접근 권한 필요(없으면 permission_missing, 조회만은 권한 없이도 된다).
 * [확인 필요] 최신 안드로이드에서 앱이 켠 방해금지가 사용자가 직접 켠 것과 같게 동작하는지는 실기에서 확인.
 */
class DndTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_dnd"

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult = runGuarded(
        args, policy,
        risk = { d -> if (d.state == DirectArgs.DndState.STATUS) Risk.READ else Risk.LOW_WRITE },
        parse = DirectArgs::parseDnd,
        summarize = { d -> env.texts.get(R.string.safety_sum_dnd, d.state.name.lowercase()) },
    ) { d ->
        val nm = env.context.getSystemService(NotificationManager::class.java)
        if (d.state != DirectArgs.DndState.STATUS) {
            if (!nm.isNotificationPolicyAccessGranted) throw DirectToolException("permission_missing", "notification policy access")
            nm.setInterruptionFilter(
                when {
                    d.state == DirectArgs.DndState.OFF -> NotificationManager.INTERRUPTION_FILTER_ALL
                    d.mode == DirectArgs.DndMode.ALARMS -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                    d.mode == DirectArgs.DndMode.NONE -> NotificationManager.INTERRUPTION_FILTER_NONE
                    else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                },
            )
        }
        val label = when (nm.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
            else -> "unknown"
        }
        ok { put("dnd", label) }
    }
}
