package io.github.yesman9692.errandy.safety.tutorial

import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.contracts.TutorialApps
import io.github.yesman9692.errandy.contracts.TutorialGuide
import org.json.JSONObject

/**
 * 튜토리얼의 ✓ 판정(spec-first-use 2.5 표). 명령이 끝난 결과만 본다 — 화면 글로 추측하지 않고, 명령을 막거나 바꾸지 않는다.
 * 1 = phone_status, 2 = 앱 열기가 ok, 3 = allow_apps가 든 설정 요청이 지문까지 끝남.
 */
class TutorialTracker(private val now: () -> Long = System::currentTimeMillis, private val appsNow: () -> TutorialApps) : TutorialGuide {
    /** 돌아오는 작은 창. 창 쪽이 붙인다. */
    interface Window {
        fun armed()
        /** 명령을 시작하기 전: 떼고 나서 돌아온다. */
        fun detach()
        fun dropped()
    }

    /** 창을 띄울지 볼 때 쓰는 지금 상태. */
    data class Waiting(
        val step: Int, val last: Boolean, val openedPkg: String?, val atMs: Long,
        val passed: Boolean, val running: Boolean, val lastCommandMs: Long,
    )

    private data class Tip(val step: Int, val last: Boolean, val openedPkg: String?, val atMs: Long)

    @Volatile var window: Window? = null
    private var tip: Tip? = null
    private var running = 0
    private var lastCommandMs = 0L
    private var armed: Int? = null
    private val done = HashSet<Int>()

    override fun arm(step: Int, last: Boolean, openedPkg: String?) {
        synchronized(this) {
            done.remove(step)
            armed = step
            tip = Tip(step, last, openedPkg, now())
        }
        window?.armed()
    }

    override fun seen() {
        synchronized(this) { tip = null }
        window?.dropped()
    }

    override fun cancel() {
        synchronized(this) { armed = null }
        seen()
    }

    @Synchronized fun waiting(): Waiting? = tip?.let { Waiting(it.step, it.last, it.openedPkg, it.atMs, it.step in done, running > 0, lastCommandMs) }

    /** 어떤 명령이든 시작하기 전(읽기 포함). 창을 먼저 뗀다. */
    fun commandStarting() {
        synchronized(this) { running++ }
        window?.detach()
    }

    @Synchronized fun commandFinished() {
        if (running > 0) running--
        lastCommandMs = now()
    }

    @Synchronized override fun passed(): Set<Int> = done.toSet()

    override fun apps(): TutorialApps = appsNow()

    /** phone_status에 답했다. */
    @Synchronized fun statusAnswered() = mark(1)

    /** 명령 하나가 끝났다. [okJson]은 정상 결과의 JSON, 아니면 null. */
    @Synchronized fun commandEnded(command: String, argsJson: String, okJson: String?) {
        if (okJson == null) return
        when (command) {
            InternalCommands.OPEN_APP -> mark(2)
            InternalCommands.SETTINGS_REQUEST -> if (asksToAllowApps(argsJson) && biometric(okJson)) mark(3)
        }
    }

    private fun mark(step: Int) {
        if (armed == step) done.add(step)
    }

    private fun asksToAllowApps(argsJson: String): Boolean = try {
        val changes = JSONObject(argsJson).optJSONArray("changes")
        changes != null && (0 until changes.length()).any { changes.optJSONObject(it)?.optString("key")?.trim() == RequestableSettings.ALLOW_APPS }
    } catch (_: Exception) { false }

    private fun biometric(okJson: String): Boolean = try { JSONObject(okJson).optString("approval") == "biometric" } catch (_: Exception) { false }
}
