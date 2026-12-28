package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 실기 보완 8 · 피드백 9번 M-3: 작업 승인 중 작은 창 줄은 짧은 "승인 중 · 보내기 1/3 · 9분"(숫자는 폰이 센 값뿐, "단계" 없음). 읽기 전용(peekPlan)이라 만료를 없애지 않는다(L-2). */
class PlanUsageLineTest {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"

    private fun envWith(spec: PlanSpec): Env {
        val e = Env(); e.engine.issuePlan(PlanGrant(spec, "ch1", e.now))
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.HIGH, eats, "결제 단추", kind = OutKind.PAY, value = krw(5_000)))
        return e
    }

    @Test fun noPlanNoLine() {
        assertNull(PlanStatusLine.of(TestTexts.ko, Env().engine))
    }

    @Test fun lineIsShortWithUsedOverAllowedAndMinutesOnly() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 2, send = listOf(SendLine(talk, "예시 방", 3))))
        var l = PlanStatusLine.of(TestTexts.ko, e.engine)!!
        assertTrue(l, l.startsWith("승인 중 · 결제 0/2") && l.endsWith("분") || l.startsWith("승인 중 · 결제 0/2"))
        assertEquals("한 줄에 들어간다", 1, TextFit.visualLines(l))
        e.send("phone_tap", ch = "ch1")
        l = PlanStatusLine.of(TestTexts.ko, e.engine)!!
        assertTrue(l, l.contains("결제 1/2"))
        assertFalse(l, l.contains("단계") || l.contains("남은") || l.contains("회"))
    }

    @Test fun usageNeverExceedsAllowedAndEmptyWithoutOutboundScope() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        repeat(3) { e.send("phone_tap", ch = "ch1") }
        assertEquals(listOf(Triple(io.github.yesman9692.errandy.safety.policy.PlanItemKind.PAY, 1, 1)), e.engine.livePlan()!!.usage())
        assertTrue(PlanGrant(PlanSpec(apps = listOf(eats)), "c", 0L).usage().isEmpty())
    }

    // ---------- L-2: 읽기 전용·원자적 소멸 ----------
    @Test fun peekDoesNotEndAnExpiredPlanOrWriteTheAuditFile() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        val audit = ArrayList<String>(); e.engine.planAudit = { audit += it }
        e.now += 31 * 60_000L
        assertNull("만료됐으면 말풍선용 읽기는 null", e.engine.peekPlan())
        assertNull(PlanStatusLine.of(TestTexts.ko, e.engine))
        assertTrue("읽기만으로는 기록 파일을 쓰지 않는다: $audit", audit.isEmpty())
        assertTrue("승인은 아직 남아 있고 다음 livePlan 호출이 없앤다", audit.isEmpty() && e.engine.livePlan() == null && audit.single().startsWith("PLAN_ENDED"))
    }

    @Test fun peekReturnsTheLivePlanWithoutSideEffects() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        assertNotNull(e.engine.peekPlan()); assertSame(e.engine.peekPlan(), e.engine.livePlan())
        assertTrue(e.engine.planSecondsLeft() > 0)
    }

    @Test fun concurrentEndPlanWritesTheEndOnceAndReplaceEndsTheOldOnce() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        val audit = java.util.Collections.synchronizedList(ArrayList<String>()); e.engine.planAudit = { audit += it }
        val threads = (1..8).map { Thread { e.engine.endPlan("x") } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertEquals("여러 스레드가 동시에 끝내도 한 번만", 1, audit.count { it.startsWith("PLAN_ENDED") })
        audit.clear()
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(1), payCount = 1), "a", e.now))
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(1), payCount = 1), "b", e.now))
        assertEquals(1, audit.count { it.contains("replaced") }); assertEquals(2, audit.count { it.startsWith("PLAN_ISSUED") })
        assertNotNull(e.engine.peekPlan())
    }

    // ---------- L-5: 읽은 그 승인일 때만 끝낸다 ----------
    @Test fun endPlanIfOnlyEndsTheExpectedPlanAndNeverTheReplacement() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        val audit = ArrayList<String>(); e.engine.planAudit = { audit += it }
        val old = e.engine.peekPlan()!!
        val fresh = PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(1), payCount = 1), "ch2", e.now)
        e.engine.issuePlan(fresh) // 옛 승인을 읽은 뒤 다른 쪽이 새 승인을 발급했다
        audit.clear()
        assertFalse("옛 승인에 대한 판정으로 새 승인을 지우지 않는다", e.engine.endPlanIf(old, PlanEnd.EXPIRED))
        assertSame(fresh, e.engine.peekPlan()); assertTrue(audit.toString(), audit.none { it.startsWith("PLAN_ENDED") })
        assertTrue(e.engine.endPlanIf(fresh, PlanEnd.EXPIRED)); assertNull(e.engine.peekPlan())
        assertFalse("이미 없으면 아무 일도 안 한다", e.engine.endPlanIf(fresh, PlanEnd.EXPIRED)); assertEquals(1, audit.count { it.startsWith("PLAN_ENDED") })
    }

    @Test fun staleExpiryJudgementFromLivePlanOrRevokeCannotKillANewPlan() {
        val e = envWith(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1))
        e.now += 31 * 60_000L // 옛 승인은 만료
        val fresh = PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1), "ch2", e.now)
        e.engine.issuePlan(fresh)
        assertSame("새 승인은 살아 있다", fresh, e.engine.livePlan())
        e.engine.onClientRevoked("ch1") // 다른 기기의 끊김은 새 승인(ch2)과 무관
        assertSame(fresh, e.engine.livePlan())
        e.engine.onClientRevoked("ch2"); assertNull(e.engine.livePlan())
    }

    // ---------- L-6: 같은 승인·꼬리(분) 자리 먼저 ----------
    @Test fun minutesTailKeepsItsSeatEvenWithManyParts() {
        val many = PlanStatusLine.fit("승인 중", listOf("결제 0/2", "보내기 0/3", "게시 0/1", "삭제 0/1"), "12분")
        assertTrue(many, many.endsWith(" · 12분") && TextFit.visualLines(many) == 1 && many.startsWith("승인 중 · 결제 0/2"))
        assertEquals("승인 중 · 보내기 1/3 · 9분", PlanStatusLine.fit("승인 중", listOf("보내기 1/3"), "9분"))
        assertEquals("항목이 없으면 머리와 꼬리", "승인 중 · 5분", PlanStatusLine.fit("승인 중", emptyList(), "5분"))
        for (parts in listOf(listOf("결제 10/20"), listOf("결제 0/2", "보내기 0/3"), listOf("결제 0/2", "보내기 0/3", "게시 0/1", "삭제 0/1")))
            for (tail in listOf("1분", "9분", "30분", "120분")) {
                val l = PlanStatusLine.fit("승인 중", parts, tail)
                assertTrue("꼬리가 밀려나지 않는다: $l", l.endsWith(tail) && TextFit.units(l) <= TextFit.LINE_UNITS)
            }
    }

}
