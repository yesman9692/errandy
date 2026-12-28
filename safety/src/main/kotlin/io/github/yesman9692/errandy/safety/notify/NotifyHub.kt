package io.github.yesman9692.errandy.safety.notify

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import io.github.yesman9692.errandy.safety.tools.PolicyGate

/** 답장 대상: 폰이 직접 읽은 값만 가진다(승인 창 문구의 재료). */
interface ReplyTarget {
    val packageName: String
    val appLabel: String?
    val conversation: String?
    /** @throws android.app.PendingIntent.CanceledException 알림이 이미 사라진 경우 */
    fun send(text: String)
}

/**
 * 알림 리스너와 나머지 앱 사이의 접점(싱글턴).
 * 통합 지점: install(...) 로 정책 관문·PC 전달 통로를 붙인다. install 전에는 모든 알림을 버린다(닫힌 쪽).
 */
object NotifyHub {
    @Volatile private var pipeline: NotificationPipeline? = null
    @Volatile private var service: PhoneNotificationListener? = null
    private val replies = LinkedHashMap<String, ReplyTarget>()

    fun install(
        context: Context,
        gate: () -> PolicyGate?,
        sink: () -> NotificationSink?,
        settings: () -> NotifySettings = { NotifySettings() },
    ) {
        pipeline = NotificationPipeline(context.applicationContext.packageName, gate, sink, settings)
    }

    internal fun attach(s: PhoneNotificationListener?) { service = s }
    fun listenerConnected(): Boolean = service != null

    /** 최근 올라온 알림의 (패키지, 시각) 몇 개. 폰 메모리에만 두고 PC로 보내지 않는다 - 스크린샷 직전 차단 앱 알림 판정용(M-11). */
    private val recent = java.util.ArrayDeque<Pair<String, Long>>()
    private const val RECENT_KEEP = 64

    private fun noteRecent(pkg: String, nowMs: Long) = synchronized(recent) {
        recent.addLast(pkg to nowMs)
        while (recent.size > RECENT_KEEP) recent.removeFirst()
    }

    /** 최근 [withinMs] 안에 알림을 올린 패키지들(자기 앱 제외). */
    fun recentPackages(withinMs: Long, nowMs: Long = System.currentTimeMillis()): List<String> = synchronized(recent) {
        recent.filter { nowMs - it.second <= withinMs }.map { it.first }
    }

    /** 지금 떠 있는 알림의 패키지들. 리스너가 안 붙어 있으면 모른다(null). */
    fun activePackages(): List<String>? {
        val s = service ?: return null
        return try { (s.activeNotifications ?: return null).map { it.packageName } } catch (e: Exception) { null }
    }

    internal fun onPosted(ctx: Context, sbn: StatusBarNotification) {
        if (sbn.packageName != ctx.packageName) noteRecent(sbn.packageName, System.currentTimeMillis())
        val p = pipeline ?: return
        val data = toData(ctx, sbn)
        val r = p.onPosted(data)
        val ev = r.event
        if (ev != null && ev.canReply) register(ev.id, SbnReplyTarget(ctx, sbn, data.appLabel, ev.conversationTitle ?: ev.title))
    }

    /** 지금 떠 있는 알림 중 전달 가능한 것(차단 앱·자기 앱·진행 중 알림 제외, 인증번호 가림). 최신순. */
    fun listActive(limit: Int, packageFilter: String?, sinceMillis: Long?): List<NotificationEvent>? {
        val s = service ?: return null
        val p = pipeline ?: return emptyList()
        val out = ArrayList<NotificationEvent>()
        val all = s.activeNotifications ?: emptyArray()
        for (sbn in all.sortedByDescending { it.postTime }) {
            if (out.size >= limit) break
            if (packageFilter != null && sbn.packageName != packageFilter) continue
            if (sinceMillis != null && sbn.postTime < sinceMillis) continue
            val data = toData(s, sbn)
            val ev = p.toEvent(data) ?: continue
            if (ev.canReply) register(ev.id, SbnReplyTarget(s, sbn, data.appLabel, ev.conversationTitle ?: ev.title))
            out += ev
        }
        return out
    }

    fun replyTarget(id: String): ReplyTarget? = synchronized(replies) { replies[id] }

    private fun register(id: String, t: ReplyTarget) = synchronized(replies) {
        replies.remove(id)
        replies[id] = t
        while (replies.size > MAX_REPLY_TARGETS) replies.remove(replies.keys.first())
    }

    private fun replyAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }

    private fun toData(ctx: Context, sbn: StatusBarNotification): NotificationData {
        val n = sbn.notification
        val x = n.extras
        val big = x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        return NotificationData(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrNull(),
            title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = big ?: x.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = x.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            conversationTitle = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            postTimeMillis = sbn.postTime,
            category = n.category,
            isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            isOngoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            canReply = replyAction(n) != null,
        )
    }

    private class SbnReplyTarget(
        private val ctx: Context,
        private val sbn: StatusBarNotification,
        override val appLabel: String?,
        override val conversation: String?,
    ) : ReplyTarget {
        override val packageName: String = sbn.packageName

        override fun send(text: String) {
            val action = sbn.notification.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
                ?: throw android.app.PendingIntent.CanceledException("no reply action")
            val inputs = action.remoteInputs
            val free = inputs.first { it.allowFreeFormInput }
            val intent = Intent()
            val results = Bundle().apply { putCharSequence(free.resultKey, text) }
            RemoteInput.addResultsToIntent(inputs, intent, results)
            RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            action.actionIntent.send(ctx, 0, intent)
        }
    }

    private const val MAX_REPLY_TARGETS = 100
}
