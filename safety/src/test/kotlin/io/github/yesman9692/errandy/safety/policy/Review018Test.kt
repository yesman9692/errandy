package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.krw
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.Auth
import io.github.yesman9692.errandy.safety.tools.screen.ClickAudit
import io.github.yesman9692.errandy.safety.tools.screen.NameGroups
import io.github.yesman9692.errandy.safety.tools.screen.SceneFacts
import io.github.yesman9692.errandy.safety.tools.screen.ScreenAction
import io.github.yesman9692.errandy.safety.tools.screen.TypedTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.17 검수 반려(docs\review-0.2.17.md) 수정 시험 - 종류 판정 단일 관문·D9 해제 조건·금액·기록·재판정. */
class Review018Test {
    private val eats = "com.coupang.eats"
    private val talk = "com.kakao.talk"
    private fun err(r: org.json.JSONObject) = r.optString("error")

    // ---------- H-1: 종류 판정 단일 관문 ----------




    // ---------- H-2: D9 해제 조건 ----------

    // ---------- M-1: 묶음 사이 금액 ----------

    // ---------- M-2·M-5: 분리된 기록 ----------
    @Test fun planAuditLogIsSeparateAndKeepsRecentLines() {
        val f = File.createTempFile("plan_audit", ".log"); f.delete()
        val log = PlanAuditLog(f)
        log.record("PLAN_USED kind=PAY app=x krw=22900")
        repeat(1500) { log.record("CLICK app=x kind=- rule=일반 name=n$it") }
        val rec = log.recent(2000)
        assertTrue(rec.size in PlanAuditLog.KEEP..1300 + 100)
        assertTrue(rec.last().contains("n1499"))
        f.delete()
    }

    private class Scene(override val visiblePackages: List<String> = listOf("com.x")) : SceneFacts {
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }


    // ---------- M-3 ----------
    @Test fun planStatusLineShowsRemaining() {
        val e = Env(); assertNull(PlanStatusLine.of(TestTexts.ko, e.engine))
        e.engine.issuePlan(PlanGrant(PlanSpec(apps = listOf(eats), payPkg = eats, payMax = krw(30_000), payCount = 1), "c1", System.currentTimeMillis()))
        val line = PlanStatusLine.of(TestTexts.ko, e.engine)!!
        assertTrue(line, line.startsWith("승인 중") && line.contains("결제 0/1") && line.endsWith("분"))
    }

    // ---------- M-6 ----------

    // ---------- 낱말 표 보강: SNS 공유 ----------
}
