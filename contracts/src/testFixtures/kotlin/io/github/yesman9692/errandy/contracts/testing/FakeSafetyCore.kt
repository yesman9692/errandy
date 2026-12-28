package io.github.yesman9692.errandy.contracts.testing

import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.CoreCall
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.InternalCommands
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Principal
import io.github.yesman9692.errandy.contracts.SafetyCore

/**
 * 가짜 안전 코어: 명령별 대본 응답 · 호출 기록 · 승인 대기 흉내.
 * 대본이 없는 명령은 기준 예시 파일의 첫 정상 경우를 돌려준다(없으면 `{}`). 모르는 명령은 unknown_command.
 */
class FakeSafetyCore(
    /** 대본이 없을 때 기준 예시 파일로 답할지. false면 `{}`. */
    private val goldenDefaults: Boolean = true,
) : SafetyCore {
    private val lock = Any()
    private val scripts = HashMap<String, (CoreCall) -> CoreResult>()
    private val _calls = ArrayList<CoreCall>()
    private val _revoked = ArrayList<ClientId>()

    /** 받은 호출(순서대로). */
    val calls: List<CoreCall> get() = synchronized(lock) { _calls.toList() }
    val revokedClients: List<ClientId> get() = synchronized(lock) { _revoked.toList() }
    @Volatile var serverStoppedCount: Int = 0; private set

    @Volatile var mode: OperatingMode = OperatingMode.FULL
    /** status()가 돌려줄 JSON. 기본 = 기준 예시 `status`의 첫 정상 경우(없으면 최소 꼴). */
    @Volatile var statusJson: String = Golden.runCatching { firstOk("status")?.let { (it.result as CoreResult.Ok).json } }.getOrNull()
        ?: """{"stopped":false,"paused":false,"mode":"full"}"""

    /**
     * 승인 대기 흉내: call()이 응답하기 전에 이 함수를 기다린다(예: 시험이 CompletableDeferred를 await, 또는 delay).
     * 표준 라이브러리만 쓰는 고정물이라 시간 지연은 시험 쪽이 넣는다.
     */
    @Volatile var beforeReply: suspend (CoreCall) -> Unit = {}

    fun script(command: String, responder: (CoreCall) -> CoreResult) { synchronized(lock) { scripts[command] = responder } }
    fun reply(command: String, result: CoreResult) = script(command) { result }
    fun replyGolden(command: String, case: String) = reply(command, Golden.load(command, case).result)
    fun clearScripts() { synchronized(lock) { scripts.clear() } }

    override suspend fun call(call: CoreCall): CoreResult {
        synchronized(lock) { _calls += call }
        beforeReply(call)
        val s = synchronized(lock) { scripts[call.command] }
        if (s != null) return try { s(call) } catch (_: Throwable) { CoreResult.Err(ErrorCodes.INTERNAL_ERROR) }
        if (call.command !in InternalCommands.ALL) return CoreResult.Err(ErrorCodes.UNKNOWN_COMMAND)
        if (!goldenDefaults) return CoreResult.Ok("{}")
        return Golden.runCatching { firstOk(call.command)?.result }.getOrNull() ?: CoreResult.Ok("{}")
    }

    override fun status(principal: Principal): String = statusJson
    override fun operatingMode(): OperatingMode = mode
    override fun onClientRevoked(clientId: ClientId) { synchronized(lock) { _revoked += clientId } }
    override fun onServerStopped() { serverStoppedCount++ }
}
