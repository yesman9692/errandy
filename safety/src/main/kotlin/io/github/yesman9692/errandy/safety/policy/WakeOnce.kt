package io.github.yesman9692.errandy.safety.policy

import kotlinx.coroutines.delay

/** 깨우기는 한 작업에 한 번(spec-claude-judge 22.1). `phone_finish`가 오거나 명령이 10분 동안 없으면 다시 한 번 쓸 수 있다. */
class WakeOnce(private val clock: () -> Long) {
    private var used = false
    private var last: Long? = null

    @Synchronized fun onCommand(finish: Boolean) {
        val now = clock()
        if (finish || last?.let { now - it >= IDLE_MS } == true) used = false
        last = now
    }

    /** 쓸 수 있으면 쓰고 참. */
    @Synchronized fun take(): Boolean = !used.also { used = true }

    companion object { const val IDLE_MS = 10 * 60_000L }
}

/** [WakeControl]이 폰에 시키는 일. 잠금을 푸는 동작은 없다 — 인증이 필요 없는 키가드를 걷어 달라고 시스템에 청할 뿐이다. */
interface WakeDevice {
    /** 창을 열 수 있나(접근성 서비스가 켜져 있나). */
    fun available(): Boolean
    /** 지금 풀 때 인증이 필요한가(`KeyguardManager.isDeviceLocked`). 못 읽으면 예외를 던져도 된다. */
    fun needsAuth(): Boolean
    fun isInteractive(): Boolean
    /** 화면이 켜졌고 키가드가 없나. */
    fun isOpen(): Boolean
    /** 보이지 않는 창으로 화면을 켠다. [dismiss]면 인증이 필요 없을 때 키가드도 걷어 달라고 청한다. */
    fun launch(dismiss: Boolean)
    fun close()
    /** 그 창이 사라졌나. */
    fun gone(): Boolean
    /** 화면 켜 두기(부를 때마다 시간 제한을 다시 센다). */
    fun hold()
    fun drop()
}

/**
 * "깨워서 조작"(K5 `wake`, spec-claude-judge 22.1). 깨우기는 관문과 따로 된 단계다: 여기서 성공해도 부른 쪽은 관문을 처음부터 다시 지난다.
 * 인증이 필요한 잠금은 풀려 하지 않는다. 앱이 걷고 들어간 경우에만 화면을 켜 둔다.
 */
class WakeControl(
    private val device: WakeDevice,
    private val wakeMode: () -> Boolean,
    clock: () -> Long,
    private val waitMs: Long = 5_000L,
    private val stepMs: Long = 100L,
    private val settleMs: Long = 150L,
) {
    private val once = WakeOnce(clock)
    @Volatile private var holding = false
    /** [release]가 불릴 때마다 늘어난다. 깨우는 사이에 놓으라는 일이 생겼으면 켜 두지 않는다. */
    @Volatile private var generation = 0

    fun onCommand(finish: Boolean) {
        once.onCommand(finish)
        if (finish) release() else if (holding) safe(false) { device.hold(); true }
    }

    fun release() {
        generation++
        if (!holding) return
        holding = false
        safe(false) { device.drop(); true }
    }

    /** 잠겼다는 거절 앞에서: 인증 없이 열리는 상태면 켜고 걷는다. 참이면 부른 쪽이 관문을 다시 지난다. */
    suspend fun wakeToWork(): Boolean {
        if (!ready()) return false
        if (safe(true) { device.needsAuth() }) return false // 인증이 필요하면 손대지 않는다(넘겨주기 때 화면만 켠다)
        if (safe(true) { device.isOpen() }) return false
        if (!once.take()) return false
        val before = generation
        return run(dismiss = true, done = { device.isOpen() }) {
            if (generation == before) { holding = true; device.hold() }
        }
    }

    /** `locked` 넘겨주기가 시작될 때: 화면만 켠다. 참이면 이미 열린 상태(잠기기 전이었다)라 넘겨주기를 끝내면 된다. */
    suspend fun wakeToAsk(): Boolean {
        if (!ready() || safe(true) { device.isInteractive() } || !once.take()) return false
        if (!run(dismiss = false, done = { device.isInteractive() }) {}) return false
        return !safe(true) { device.needsAuth() } && safe(false) { device.isOpen() }
    }

    private fun ready(): Boolean = safe(false) { wakeMode() && device.available() }

    private suspend fun run(dismiss: Boolean, done: () -> Boolean, onDone: () -> Unit): Boolean {
        var ok = false
        try {
            device.launch(dismiss)
            ok = await(done)
            if (ok) onDone() // 창을 닫기 전에 켜 두기를 건다
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            ok = false
        } finally {
            safe(false) { device.close(); true }
        }
        if (!await { device.gone() }) return false
        delay(settleMs) // 창 제거가 접근성 창 목록에 반영되는 시간
        return ok && safe(false, done)
    }

    private suspend fun await(check: () -> Boolean): Boolean {
        var waited = 0L
        while (!safe(false, check)) {
            if (waited >= waitMs) return false
            delay(stepMs); waited += stepMs
        }
        return true
    }

    private inline fun safe(otherwise: Boolean, block: () -> Boolean): Boolean = try { block() } catch (_: Exception) { otherwise }
}
