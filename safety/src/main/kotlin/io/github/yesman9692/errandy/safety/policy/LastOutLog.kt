package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.tools.OutKind
import org.json.JSONObject

/**
 * phone_status의 last_out(16.3): 연결 기기마다 마지막 나가는 누르기 하나. 답을 못 받은 쪽이 다시 누르기 전에 확인한다.
 * 종류·결과·승인 방식·시각만 메모리에 둔다(받는 분·금액·화면 글·앱·단추 이름은 받지도 않는다).
 */
class LastOutLog(private val clock: () -> Long) {
    private enum class Result { IN_PROGRESS, PRESSED, NOT_PRESSED, UNKNOWN }

    private class Rec(val kind: OutKind, var at: Long, var result: Result = Result.IN_PROGRESS, var approval: String? = null)

    private val byChannel = HashMap<String, Rec>()
    private var current: Rec? = null // 지금 명령의 기록(실행 잠금을 잡은 명령은 하나뿐)
    private var channelNow = ""
    private var before: Rec? = null // 이 명령이 판정을 시작하기 전의 기록(L-18)

    @Synchronized fun commandStarted() { current = null; before = null }

    /** 관문이 나가는 동작을 판정하기 시작했다. 이 명령에서 이미 보낸 누르기가 있으면 덮지 않는다. */
    @Synchronized fun judging(channel: String, kind: OutKind) {
        if (channel.isEmpty()) return
        if (current?.result == Result.PRESSED || current?.result == Result.UNKNOWN) return
        if (current == null) { before = byChannel[channel]; channelNow = channel }
        current = Rec(kind, clock()).also { byChannel[channel] = it }
    }

    /** 누르기를 보내기 직전: 답이 없으면 이대로 unknown으로 남는다. */
    @Synchronized fun pressing(approval: String?) {
        current?.let { it.result = Result.UNKNOWN; it.approval = approval; it.at = clock() }
    }

    @Synchronized fun pressed() {
        current?.takeIf { it.result == Result.UNKNOWN }?.let { it.result = Result.PRESSED }
    }

    /**
     * 명령이 어떻게 끝나든: 누르기를 보내지 않았으면 not_pressed. 다만 앞 기록이 pressed·unknown이면 그것을 되돌린다 -
     * 답을 못 받고 다시 부른 것이 거절돼도 "눌렀을 수 있다"가 가려지지 않는다.
     */
    @Synchronized fun commandEnded(approval: String?) {
        current?.takeIf { it.result == Result.IN_PROGRESS }?.let {
            val sent = before?.takeIf { b -> b.result == Result.PRESSED || b.result == Result.UNKNOWN }
            if (sent != null) { if (byChannel[channelNow] === it) byChannel[channelNow] = sent }
            else { it.result = Result.NOT_PRESSED; it.approval = approval; it.at = clock() }
        }
        current = null
        before = null
    }

    @Synchronized fun remove(channel: String) { byChannel.remove(channel) }

    @Synchronized fun json(channel: String): JSONObject? {
        val r = byChannel[channel] ?: return null
        val o = JSONObject().put("kind", r.kind.name.lowercase()).put("result", r.result.name.lowercase())
        r.approval?.let { o.put("approval", it) }
        o.put("ago_s", ((clock() - r.at) / 1000).coerceAtLeast(0))
        when (r.result) {
            Result.PRESSED -> o.put("note", "Pressed, not confirmed complete. Check the screen.")
            Result.UNKNOWN -> o.put("note", "It may have been pressed. Check the screen before pressing again.")
            else -> {}
        }
        return o
    }
}
