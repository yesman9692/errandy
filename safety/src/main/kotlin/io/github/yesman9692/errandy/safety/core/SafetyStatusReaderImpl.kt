package io.github.yesman9692.errandy.safety.core

import io.github.yesman9692.errandy.safety.policy.SystemComponents
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.SafetyStatusReader
import io.github.yesman9692.errandy.safety.policy.LevelStore
import io.github.yesman9692.errandy.safety.policy.PolicyEngine

/** 기기 권한 상태(안드로이드 쪽이 채움 — 시험에서는 가짜). */
interface DeviceChecks {
    fun accessibilityOn(): Boolean
    fun notificationAccessOn(): Boolean
    fun screenLockSet(): Boolean
    /** 앱 고르기 목록에 나올 수 있는 꾸러미(설치돼 있고 실행 코드가 있음, 소문자). 못 읽으면 null. */
    fun listedPackages(): Set<String>? = null
}

/**
 * 계약 [SafetyStatusReader] 구현: 홈 화면·온보딩이 보는 안전 상태. [emergencyStop]은 조이는 동작이라 UI에서 바로 부른다(풀기는 안전 코어 화면에서만).
 * 정지·일시정지·작업 승인·설정이 바뀌면 듣는 쪽을 부른다.
 */
class SafetyStatusReaderImpl(
    private val engine: PolicyEngine,
    private val levels: LevelStore,
    private val device: DeviceChecks,
    private val onEmergencyStop: () -> Unit = {},
) : SafetyStatusReader {
    private val wrapped = HashMap<() -> Unit, () -> Unit>()

    private fun knob(k: Knob): String = engine.knobs.get(k)

    override fun restoreFingerprints() {
        // 화면이 낡았을 수 있다: 지금 값이 새 값일 때만 바꾼다. "안 함" 등을 지문 없이 넓히지 않는다(검수 L-11)
        if (knob(Knob.K36) == "errandy_in_plan") engine.knobs.setVerified(Knob.K36, "errandy")
        engine.knobs.setVerified(Knob.K37, "on")
        engine.knobs.setVerified(Knob.K38, "on")
    }

    override fun snapshot(): SafetySnapshot = SafetySnapshot(
        stopped = engine.isStopped(), paused = engine.isPaused(), blocklistConfirmed = engine.blockList.isReady,
        mode = if (engine.knobs.readOnly) OperatingMode.READ_ONLY else OperatingMode.FULL,
        planActive = engine.hasPlan(),
        accessibilityOn = safe { device.accessibilityOn() }, notificationAccessOn = safe { device.notificationAccessOn() },
        screenLockSet = safe { device.screenLockSet() },
        level = levels.current(), customized = levels.customized(), moneyOff = knob(Knob.K36) == "off",
        inPlanTap = knob(Knob.K36) == "errandy_in_plan",
        moneyWithoutFingerprint = knob(Knob.K36) == "errandy_in_plan" && knob(Knob.K37) == "off",
        replanWithoutFingerprint = knob(Knob.K37) == "off" && knob(Knob.K38) == "off",
        allowedApps = try {
            if (!engine.blockList.isReady) null else {
                // 앱 고르기 목록에 안 보이는 것(지운 앱, 실행 코드가 없는 꾸러미)은 세지 않는다(검수 L-1, 시험)
                val listed = device.listedPackages()
                engine.blockList.allowed().count { !SystemComponents.isSystem(it) && (listed == null || it in listed) }
            }
        } catch (_: Exception) { null },
    )

    override fun emergencyStop() {
        engine.stopNow()
        try { onEmergencyStop() } catch (_: Exception) {}
    }

    override fun addListener(l: () -> Unit) { synchronized(wrapped) { if (l in wrapped) return; val w = { l() }; wrapped[l] = w; engine.addStateListener(w) } }
    override fun removeListener(l: () -> Unit) { synchronized(wrapped) { wrapped.remove(l)?.let { engine.removeStateListener(it) } } }

    private inline fun safe(f: () -> Boolean): Boolean = try { f() } catch (_: Exception) { false }
}
