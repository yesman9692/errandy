package io.github.yesman9692.errandy.safety.notify

import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.ApprovalResult
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPipelineTest {
    private class FakeGate(val blocked: Set<String>) : PolicyGate {
        override suspend fun check(req: ActionRequest): Decision = Decision.Allow
        override suspend fun requestApproval(prompt: io.github.yesman9692.errandy.safety.policy.ApprovalPrompt, biometric: Boolean) = ApprovalResult.APPROVED
        override fun isBlockedPackage(pkg: String?) = pkg in blocked
        override fun cancelApprovals() {}
    }

    private val sent = mutableListOf<JSONObject>()
    private var gate: PolicyGate? = FakeGate(setOf("com.bank.app"))
    private var sink: NotificationSink? = NotificationSink { sent += it }
    private val p = NotificationPipeline("io.github.yesman9692.errandy", { gate }, { sink })

    private fun n(
        pkg: String = "com.kakao.talk", key: String = "k1", title: String? = "친구", text: String? = "안녕",
        summary: Boolean = false, ongoing: Boolean = false, reply: Boolean = true,
    ) = NotificationData(key, pkg, "앱", title, text, null, null, 1000L, "msg", summary, ongoing, reply)

    @Test fun blockedAppNotificationIsDroppedCompletely() {
        val r = p.onPosted(n(pkg = "com.bank.app", title = "출금 알림", text = "10,000원 출금"))
        assertEquals(Outcome.DROPPED_BLOCKED, r.outcome)
        assertNull(r.event)
        assertTrue(sent.isEmpty())
        assertEquals(0, p.knownIdCount()) // id 도 만들지 않는다
        assertNull(p.toEvent(n(pkg = "com.bank.app")))
    }

    @Test fun normalNotificationIsDeliveredWithOtpMasked() {
        val r = p.onPosted(n(text = "인증번호 123456"))
        assertEquals(Outcome.DELIVERED, r.outcome)
        assertEquals(1, sent.size)
        val j = sent[0]
        assertEquals("인증번호 ●●●●", j.getString("text"))
        assertEquals("com.kakao.talk", j.getString("package"))
        assertTrue(j.getBoolean("can_reply"))
        assertFalse(sent[0].toString().contains("123456"))
    }

    @Test fun failsClosedWithoutGate() {
        gate = null
        assertEquals(Outcome.DROPPED_NO_GATE, p.onPosted(n()).outcome)
        assertTrue(sent.isEmpty())
        assertNull(p.toEvent(n()))
    }

    @Test fun noSinkMeansNothingSent() {
        sink = null
        assertEquals(Outcome.NO_SINK, p.onPosted(n()).outcome)
    }

    @Test fun ownAppSummaryAndOngoingAreIgnored() {
        assertEquals(Outcome.IGNORED, p.onPosted(n(pkg = "io.github.yesman9692.errandy")).outcome)
        assertEquals(Outcome.IGNORED, p.onPosted(n(summary = true)).outcome)
        assertEquals(Outcome.IGNORED, p.onPosted(n(ongoing = true)).outcome)
        assertTrue(sent.isEmpty())
    }

    @Test fun identicalRepostIsDeduplicatedButChangedTextIsSent() {
        assertEquals(Outcome.DELIVERED, p.onPosted(n()).outcome)
        assertEquals(Outcome.DUPLICATE, p.onPosted(n()).outcome)
        assertEquals(Outcome.DELIVERED, p.onPosted(n(text = "다른 말")).outcome)
        assertEquals(2, sent.size)
    }

    @Test fun sameKeyKeepsSameId() {
        val a = p.toEvent(n(key = "x"))
        val b = p.toEvent(n(key = "x", text = "변경"))
        assertNotNull(a)
        assertEquals(a!!.id, b!!.id)
        assertTrue(a.id != p.toEvent(n(key = "y"))!!.id)
    }

    @Test fun strictSettingMasksSixDigits() {
        val strict = NotificationPipeline("me", { gate }, { sink }, { NotifySettings(strictSixDigit = true) })
        assertEquals("주문 ●●●●", strict.toEvent(n(text = "주문 123456"))!!.text)
    }

    @Test fun redactionCanBeTurnedOff() {
        val off = NotificationPipeline("me", { gate }, { sink }, { NotifySettings(redactOtp = false) })
        assertEquals("인증번호 123456", off.toEvent(n(text = "인증번호 123456"))!!.text)
    }
}
