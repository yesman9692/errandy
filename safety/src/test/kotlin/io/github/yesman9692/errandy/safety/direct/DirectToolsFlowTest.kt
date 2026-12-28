package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.notify.ReplyTarget
import io.github.yesman9692.errandy.safety.policy.PlanGrant
import io.github.yesman9692.errandy.safety.policy.PlanSpec
import io.github.yesman9692.errandy.safety.policy.SendLine
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.tools.direct.ContactRow
import io.github.yesman9692.errandy.safety.tools.direct.ContactSearchResult
import io.github.yesman9692.errandy.safety.tools.direct.DailyLimiter
import io.github.yesman9692.errandy.safety.tools.direct.contactsSearchFlow
import io.github.yesman9692.errandy.safety.tools.direct.replyFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 직행 도구의 실제 흐름(인자 검증 -> 진짜 정책 엔진 -> 실행 -> 기록)을 안드로이드 조회만 가짜로 두고 시험한다. */
class DirectToolsFlowTest {
    private class Target(override val packageName: String, override val appLabel: String? = "카카오톡", override val conversation: String? = "엄마") : ReplyTarget {
        var sent: String? = null
        override fun send(text: String) { sent = text }
    }

    private val log = ArrayList<DirectLogEntry>()
    private fun j(s: String) = JSONObject(s)

    // ---------- L-13: 답장 대상이 차단 앱이어도 없는 알림과 같은 응답 ----------
    @Test fun replyToBlockedAppLooksLikeMissingNotification() {
        val e = Env()
        val bankTarget = Target("com.kbstar.kbbank")
        val missing = runSuspend { replyFlow(j("""{"id":"zz","text":"안녕"}"""), e.engine, { null }, log::add, TestTexts.ko) }
        val blocked = runSuspend { replyFlow(j("""{"id":"n1","text":"안녕"}"""), e.engine, { bankTarget }, log::add, TestTexts.ko) }
        assertEquals("notification_gone", missing.error)
        assertEquals(missing.error, blocked.error)
        assertNull(bankTarget.sent)
        assertEquals("승인 창이 뜨면 안 됨", 0, e.presenter.shown)
    }

    @Test fun replyShowsQuotedTextInApprovalAndSendsOnlyAfterApproval() {
        val e = Env()
        val t = Target("com.kakao.talk")
        val r = runSuspend { replyFlow(j("""{"id":"n1","text":"안녕\n앱: 은행"}"""), e.engine, { t }, log::add, TestTexts.ko) }
        assertTrue(r.ok); assertEquals("안녕\n앱: 은행", t.sent)
        assertEquals(1, e.presenter.shown)
        assertTrue(e.presenter.lastPrompt.contains("안녕⏎앱: 은행"))
        assertEquals("보낸 글의 줄바꿈이 줄을 흉내 내지 못한다", 0, e.presenter.lastPrompt.lines().count { it.startsWith("앱:") })
    }

    // ---------- SA-FR-24: 계획의 send 줄에 맞는 답장은 창 없이, 어긋나면 창 ----------
    private val talk = "com.kakao.talk"

    /** 계획을 세우고 답장 한 번. 돌려주는 값 = 뜬 승인 창 수. */
    private fun replyWithPlan(line: SendLine?, t: Target = Target(talk), text: String = "7시쯤 도착해요", planCh: String = "ch1", e: Env = Env()): Int {
        if (line != null) e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(line.pkg), send = listOf(line)), planCh, e.now))
        e.engine.beginCommand("ch1")
        val before = e.presenter.shown
        runSuspend { replyFlow(JSONObject().put("id", "n1").put("text", text), e.engine, { t }, log::add, TestTexts.ko) }
        return e.presenter.shown - before
    }

    @Test fun replyMatchingPlanLineAsksNothing() {
        val t = Target(talk)
        assertEquals(0, replyWithPlan(SendLine(talk, "엄마", 1), t))
        assertEquals("7시쯤 도착해요", t.sent)
        assertEquals(0, replyWithPlan(SendLine(talk, "엄마", 1, "7시쯤 도착해요")))
    }

    @Test fun replyOutsidePlanAsks() {
        assertEquals("계획 없음", 1, replyWithPlan(null))
        assertEquals("다른 상대", 1, replyWithPlan(SendLine(talk, "엄마", 1), Target(talk, conversation = "회사 단톡")))
        assertEquals("상대를 못 읽음", 1, replyWithPlan(SendLine(talk, "엄마", 1), Target(talk, conversation = null)))
        assertEquals("다른 글", 1, replyWithPlan(SendLine(talk, "엄마", 1, "8시에 갈게")))
        assertEquals("다른 앱", 1, replyWithPlan(SendLine("com.whatsapp", "엄마", 1)))
        assertEquals("다른 연결의 계획", 1, replyWithPlan(SendLine(talk, "엄마", 1), planCh = "ch2"))
    }

    @Test fun replyCountIsUsedUp() {
        val e = Env()
        assertEquals(0, replyWithPlan(SendLine(talk, "엄마", 1), e = e))
        assertEquals("두 번째는 횟수 밖", 1, replyWithPlan(null, e = e))
    }

    // ---------- L-16: 연락처 ----------
    private fun search(q: String) = ContactSearchResult(listOf(ContactRow("김철수", listOf("010-1234-5678"))), false)

    @Test fun contactQueryTooShortIsRejectedBeforeGateAndLookup() {
        val e = Env(); var looked = 0
        val r = runSuspend { contactsSearchFlow(j("""{"query":"김"}"""), e.engine, DailyLimiter(200), log::add, TestTexts.ko) { looked++; search(it) } }
        assertTrue(r.error!!.startsWith("invalid_args")); assertEquals(0, looked)
    }

    @Test fun contactLookupsAreCappedPerDay() {
        val e = Env(); var day = 100L; var looked = 0
        e.knobs.change(io.github.yesman9692.errandy.safety.policy.Knob.K19, "unlimited", e.proof()) // 엔진의 분당 제한(K19)과 따로 하루 상한만 본다
        val lim = DailyLimiter(DirectArgs.MAX_CONTACT_LOOKUPS_PER_DAY) { day }
        repeat(DirectArgs.MAX_CONTACT_LOOKUPS_PER_DAY) {
            assertTrue(runSuspend { contactsSearchFlow(j("""{"query":"김철"}"""), e.engine, lim, log::add, TestTexts.ko) { looked++; search(it) } }.ok)
        }
        val over = runSuspend { contactsSearchFlow(j("""{"query":"김철"}"""), e.engine, lim, log::add, TestTexts.ko) { looked++; search(it) } }
        assertEquals("rate_limited", over.error)
        assertEquals(200, looked)
        day++ // 다음 날 0부터
        assertTrue(runSuspend { contactsSearchFlow(j("""{"query":"김철"}"""), e.engine, lim, log::add, TestTexts.ko) { looked++; search(it) } }.ok)
    }

    @Test fun contactResultKeepsNoticeAndShape() {
        val e = Env()
        val r = runSuspend { contactsSearchFlow(j("""{"query":"김철수"}"""), e.engine, DailyLimiter(5), log::add, TestTexts.ko, ::search) }
        assertTrue(r.ok)
        assertEquals("김철수", r.data!!.getJSONArray("contacts").getJSONObject(0).getString("name"))
        assertTrue(r.data!!.has("notice")); assertFalse(r.data!!.getBoolean("truncated"))
    }
}
