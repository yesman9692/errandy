package io.github.yesman9692.errandy.safety.notify

import io.github.yesman9692.errandy.safety.tools.PolicyGate
import org.json.JSONObject

/** 안드로이드 알림에서 뽑은 평평한 값. 파이프라인은 안드로이드 클래스를 모른다. */
data class NotificationData(
    val key: String,
    val packageName: String,
    val appLabel: String?,
    val title: String?,
    val text: String?,
    val subText: String?,
    val conversationTitle: String?,
    val postTimeMillis: Long,
    val category: String?,
    val isGroupSummary: Boolean,
    val isOngoing: Boolean,
    val canReply: Boolean,
)

/** PC 로 보낼 알림 한 건. 완전 차단 앱의 알림은 이 객체조차 만들어지지 않는다. */
data class NotificationEvent(
    val id: String,
    val packageName: String,
    val appLabel: String?,
    val title: String?,
    val text: String?,
    val subText: String?,
    val conversationTitle: String?,
    val postTimeMillis: Long,
    val category: String?,
    val canReply: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("package", packageName)
        appLabel?.let { put("app", it) }
        title?.let { put("title", it) }
        text?.let { put("text", it) }
        subText?.let { put("sub_text", it) }
        conversationTitle?.let { put("conversation", it) }
        put("time", postTimeMillis)
        category?.let { put("category", it) }
        put("can_reply", canReply)
    }
}

/** PC 전달 통로. M1 연결부(암호 채널)가 구현해 NotifyHub 에 붙인다. */
fun interface NotificationSink {
    fun deliver(event: JSONObject)
}

/** K7 손잡이. 기본: 가리기 켬, 6자리 전부 가리기 끔. */
data class NotifySettings(val redactOtp: Boolean = true, val strictSixDigit: Boolean = false)

enum class Outcome { DELIVERED, NO_SINK, DUPLICATE, IGNORED, DROPPED_BLOCKED, DROPPED_NO_GATE }

data class PostResult(val outcome: Outcome, val event: NotificationEvent?)

/**
 * 알림 정책: 폰에서 버릴 것은 여기서 버린다(FR-019).
 * 닫힌 쪽 기본값 — 정책 관문이나 전달 통로가 아직 없으면 아무것도 보내지 않는다.
 */
class NotificationPipeline(
    private val ownPackage: String,
    private val gateProvider: () -> PolicyGate?,
    private val sinkProvider: () -> NotificationSink?,
    private val settingsProvider: () -> NotifySettings = { NotifySettings() },
) {
    private val ids = LinkedHashMap<String, String>()
    private val lastSig = LinkedHashMap<String, Int>()
    private var seq = 0L

    /** 전달 가능한 알림이면 이벤트를, 아니면 null. 차단 앱은 id 도 만들지 않는다. */
    @Synchronized
    fun toEvent(d: NotificationData): NotificationEvent? {
        if (d.packageName == ownPackage) return null
        val gate = gateProvider() ?: return null
        if (gate.isBlockedPackage(d.packageName)) return null
        if (d.isGroupSummary || d.isOngoing) return null
        val s = settingsProvider()
        fun clean(x: String?, max: Int): String? {
            val t = x?.take(max * 2)
            val r = if (s.redactOtp) NotificationRedactor.redact(t, s.strictSixDigit) else t
            return r?.take(max)?.takeIf { it.isNotBlank() }
        }
        return NotificationEvent(
            id = idFor(d.key),
            packageName = d.packageName,
            appLabel = d.appLabel?.take(60),
            title = clean(d.title, 200),
            text = clean(d.text, 1_000),
            subText = clean(d.subText, 200),
            conversationTitle = clean(d.conversationTitle, 200),
            postTimeMillis = d.postTimeMillis,
            category = d.category,
            canReply = d.canReply,
        )
    }

    @Synchronized
    fun onPosted(d: NotificationData): PostResult {
        if (d.packageName == ownPackage) return PostResult(Outcome.IGNORED, null)
        val gate = gateProvider() ?: return PostResult(Outcome.DROPPED_NO_GATE, null)
        if (gate.isBlockedPackage(d.packageName)) return PostResult(Outcome.DROPPED_BLOCKED, null)
        val ev = toEvent(d) ?: return PostResult(Outcome.IGNORED, null)
        val sig = listOf(ev.title, ev.text, ev.subText, ev.conversationTitle).hashCode()
        if (lastSig[d.key] == sig) return PostResult(Outcome.DUPLICATE, ev)
        val sink = sinkProvider() ?: return PostResult(Outcome.NO_SINK, ev)
        lastSig[d.key] = sig
        trim(lastSig)
        sink.deliver(ev.toJson())
        return PostResult(Outcome.DELIVERED, ev)
    }

    @Synchronized fun knownIdCount(): Int = ids.size

    private fun idFor(key: String): String {
        ids[key]?.let { return it }
        val id = "n" + (++seq)
        ids[key] = id
        trim(ids)
        return id
    }

    private fun <V> trim(m: LinkedHashMap<String, V>) {
        while (m.size > MAX_TRACKED) m.remove(m.keys.first())
    }

    private companion object { const val MAX_TRACKED = 300 }
}
