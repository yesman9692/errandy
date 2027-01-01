package io.github.yesman9692.errandy.safety

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.notify.NotificationData
import io.github.yesman9692.errandy.safety.notify.NotificationPipeline
import io.github.yesman9692.errandy.safety.notify.NotificationSink
import io.github.yesman9692.errandy.safety.notify.NotifySettings
import io.github.yesman9692.errandy.safety.notify.NotifyWiring
import io.github.yesman9692.errandy.safety.notify.Outcome
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.handledByHand
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.NotificationPolicy
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.ScreenUnavailable
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.direct.unblockedSessions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 금융·결제 완전 차단이 "모든 경로"에서 지켜지는지 한 곳에서 확인하는 통합 시험:
 * 화면 읽기·스크린샷·조작·앱 열기·직행(답장·미디어)·알림(전달·목록)·상태 보고, 그리고 정지·차단 목록 미확인 상태.
 * 실제 안드로이드 클래스가 필요한 부분(접근성 창 목록, 미디어 세션 목록)은 실기 확인 항목이다.
 */
class FinancialBlockIntegrationTest {
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"

    private fun JSONObject.err() = optString("error")
    private fun JSONObject.res() = optJSONObject("result")

    private val screenReads = listOf("phone_read_screen", "phone_screenshot")
    private val screenActs = listOf("phone_tap", "phone_long_press", "phone_type", "phone_scroll", "phone_gesture", "phone_open_app")

    private fun screenEnv(vararg wins: WindowInfo): Pair<Env, Map<String, FakeTool>> {
        val e = Env()
        e.probe.wins = wins.toList()
        val tools = LinkedHashMap<String, FakeTool>()
        for (n in screenReads) tools[n] = e.add(FakeTool(n, Tier.SIDE, Risk.READ))
        for (n in screenActs) tools[n] = e.add(FakeTool(n, Tier.SIDE, Risk.LOW_WRITE))
        tools["phone_global"] = e.add(FakeTool("phone_global", Tier.SIDE, Risk.LOW_WRITE))
        return e to tools
    }

    // ---------------------------------------------------------------- 화면 계층
    @Test fun blockedAppVisibleInSplitScreenHidesEverythingAndStopsEveryAction() {
        val (e, tools) = screenEnv(WindowInfo(talk, "Chat"), WindowInfo(bank, "Main")) // 분할 화면: 하나만 차단 앱이어도 화면 전체가 가려진다
        e.handledByHand()
        for (n in screenReads) {
            val r = e.send(n)
            assertTrue(n, r.getBoolean("ok"))
            assertTrue(n, r.res()!!.getBoolean("hidden_screen"))
            assertEquals("까닭·이름뿐이고 화면 내용은 없다: $r", setOf("hidden_screen", "reason", "blocked_apps"), r.res()!!.keys().asSequence().toSet())
            assertEquals("허용한 앱은 적지 않는다", "[\"$bank\"]", r.res()!!.getJSONArray("blocked_apps").toString())
            assertEquals(0, tools[n]!!.ran)
        }
        for (n in screenActs - "phone_open_app") {
            val r = e.send(n)
            assertEquals(n, ErrorCodes.DENIED_BY_POLICY, r.err())
            assertEquals(0, tools[n]!!.ran)
        }
        // 0.2.5: 앱 열기는 가려진 화면에서도 된다(열 앱이 차단·보호 앱이면 도구와 check가 막는다 - 아래 테스트)
        assertTrue(e.send("phone_open_app").getBoolean("ok"))
        assertEquals("승인 창이 뜨면 안 됨", 0, e.presenter.shown)
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.send("phone_global", JSONObject().put("action", "back")).err())
        assertTrue("홈으로 나가기만 된다", e.send("phone_global", JSONObject().put("action", "home")).getBoolean("ok"))
    }

    @Test fun statusReportHidesForegroundWhenBlockedAppIsVisible() {
        val (e, _) = screenEnv(WindowInfo(bank, "Main"))
        val s = e.engine.statusJson()
        assertTrue(s.getBoolean("hidden_screen"))
        assertFalse(s.has("foreground"))
        assertEquals("앞을 막은 앱의 이름만", "[\"$bank\"]", s.remove("blocked_apps").toString())
        // 차단 목록·후보는 상태 보고에 없다(AC-218)
        assertFalse(s.toString().contains("kbstar") || s.has("blocklist") || s.has("blocked"))
        e.probe.wins = listOf(WindowInfo(talk, "Chat")); e.probe.fg = talk
        assertEquals(talk, e.engine.statusJson().getString("foreground"))
    }

    @Test fun screenToolsAreRefusedWhenScreenStateCannotBeRead() {
        val (e, tools) = screenEnv(WindowInfo(talk, "Chat"))
        val broken = object : ScreenProbe {
            override fun windows(): List<WindowInfo> = throw ScreenUnavailable("no_windows") // 접근성 꺼짐·창 목록 실패·앱 이름 불명
            override fun isLockedOrOff() = false
            override fun foregroundPackage(): String? = null
        }
        e.engine.probe = broken
        for (n in screenReads + screenActs) {
            assertEquals(n, ErrorCodes.DENIED_BY_POLICY, e.send(n).err()) // 모르는 상태를 안전하다고 보지 않는다
            assertEquals(0, tools[n]!!.ran)
        }
        e.engine.probe = null
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.send("phone_read_screen").err())
    }

    // ---------------------------------------------------------------- 직행 계층
    @Test fun directToolsAreOffUntilTheBlocklistIsConfirmed() {
        val e = Env(blockReady = false)
        val names = listOf("phone_alarm_set", "phone_timer_set", "phone_calendar_list", "phone_calendar_add", "phone_contacts_search",
            "phone_media", "phone_volume", "phone_flashlight", "phone_dnd", "phone_active_notifications", "phone_reply_notification")
        for (n in names) {
            val t = e.add(FakeTool(n, Tier.DIRECT, Risk.LOW_WRITE))
            assertEquals(n, ErrorCodes.BLOCKLIST_UNCONFIRMED, e.send(n).err())
            assertEquals(0, t.ran)
        }
    }

    @Test fun replyingToABlockedAppNotificationIsDeniedWithoutAnApprovalWindow() {
        val e = Env()
        val t = e.add(FakeTool("phone_reply_notification", Tier.DIRECT, Risk.HIGH, target = bank, summary = "답장"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.send("phone_reply_notification").err())
        assertEquals(0, t.ran); assertEquals(0, e.presenter.shown)
        // 같은 도구가 일반 앱에는 승인 창을 띄운다(항상 승인)
        val ok = e.add(FakeTool("phone_reply_notification", Tier.DIRECT, Risk.HIGH, target = talk, summary = "답장"))
        assertTrue(e.send("phone_reply_notification").getBoolean("ok"))
        assertEquals(1, e.presenter.shown); assertEquals(1, ok.ran)
    }

    @Test fun openingABlockedAppFromACleanScreenIsDenied() {
        // 지금 화면에는 차단 앱이 없다. 앱 이름을 패키지로 풀어 보니 차단 앱이면 관문이 거부한다(OpenAppTool은 check 전에 isBlockedPackage도 본다).
        val (e, _) = screenEnv(WindowInfo(talk, "Chat"))
        val t = e.add(FakeTool("phone_open_app", Tier.SIDE, Risk.LOW_WRITE, target = bank, summary = "앱 열기"))
        assertEquals(ErrorCodes.DENIED_BY_POLICY, e.send("phone_open_app").err())
        assertEquals(0, t.ran); assertEquals(0, e.presenter.shown)
    }

    @Test fun mediaSessionsOfBlockedAppsAreInvisible() {
        val e = Env()
        val sessions = listOf(bank, talk, "com.kbcard.cxh.appcard", "COM.KBSTAR.KBBANK:svc")
        assertEquals(listOf(talk), unblockedSessions(sessions, { it }, e.engine))
        val unconfirmed = Env(blockReady = false)
        assertTrue(unblockedSessions(sessions, { it }, unconfirmed.engine).isEmpty()) // 확인 전에는 전부 가린다
    }

    @Test fun emergencyStopRefusesDirectToolsToo_andResumeIsTheOnlyWayBack() {
        val e = Env()
        val t = e.add(FakeTool("phone_alarm_set", Tier.DIRECT, Risk.LOW_WRITE))
        assertTrue(e.send("phone_alarm_set").getBoolean("ok"))
        e.engine.stopNow()
        assertEquals(ErrorCodes.STOPPED_BY_USER, e.send("phone_alarm_set").err())
        assertEquals(1, t.ran)
        e.engine.resumeFromStop() // 폰 앱 화면(사용자 손)에서만 부르는 함수
        assertTrue(e.send("phone_alarm_set").getBoolean("ok"))
    }

    // ---------------------------------------------------------------- 알림 계층
    private fun data(pkg: String, key: String = "k-$pkg", text: String = "안녕") =
        NotificationData(key, pkg, "앱", "제목", text, null, null, 1000L, "msg", false, false, true)

    private class Rig(val e: Env, var locked: Boolean = false) {
        val sent = mutableListOf<JSONObject>()
        val np = NotificationPolicy(e.store, e.knobs, e.bl)
        val gate = NotifyWiring.Gate(e.engine, np) { locked }
        val pipe = NotificationPipeline("io.github.yesman9692.errandy", { gate }, { NotificationSink { sent += it } }, { NotifyWiring.settingsFor(e.knobs) })
    }

    @Test fun blockedAppNotificationsNeverReachTheSinkOrTheActiveList() {
        val r = Rig(Env())
        assertEquals(Outcome.DROPPED_BLOCKED, r.pipe.onPosted(data(bank, text = "출금 10,000원")).outcome)
        assertNull(r.pipe.toEvent(data(bank))) // phone_active_notifications 경로도 같은 판정
        assertEquals(Outcome.DELIVERED, r.pipe.onPosted(data(talk)).outcome)
        assertEquals(1, r.sent.size)
        assertFalse(r.sent.toString().contains(bank))
    }

    @Test fun nothingIsForwardedBeforeBlocklistConfirmation() {
        val r = Rig(Env(blockReady = false))
        assertEquals(Outcome.DROPPED_BLOCKED, r.pipe.onPosted(data(talk)).outcome)
        assertTrue(r.sent.isEmpty())
    }

    @Test fun k5LockedBehaviourDrivesNotificationForwarding() {
        val r = Rig(Env(), locked = true)
        assertEquals("기본(K5): 잠겨 있어도 알림 전달은 계속(AC-211)", Outcome.DELIVERED, r.pipe.onPosted(data(talk, "a")).outcome)
        assertEquals(ChangeOk, r.e.knobs.change(Knob.K5, "stop_notif", null).javaClass.simpleName)
        assertEquals(Outcome.DROPPED_BLOCKED, r.pipe.onPosted(data(talk, "b")).outcome)
        r.locked = false
        assertEquals(Outcome.DELIVERED, r.pipe.onPosted(data(talk, "c")).outcome)
    }

    @Test fun k6AllowlistLimitsForwardingToTheListedApps() {
        val r = Rig(Env())
        r.np.setAllowList(setOf(talk), io.github.yesman9692.errandy.safety.policy.BiometricProof.issueAfterUserVerification(System.currentTimeMillis()))
        r.e.knobs.change(Knob.K6, "allowlist", null)
        assertEquals(Outcome.DELIVERED, r.pipe.onPosted(data(talk)).outcome)
        assertEquals(Outcome.DROPPED_BLOCKED, r.pipe.onPosted(data("com.google.android.gm")).outcome)
        assertNull(r.pipe.toEvent(data("com.google.android.gm")))
    }

    @Test fun k7DrivesOtpMasking() {
        val r = Rig(Env())
        fun textOf(t: String, key: String): String = r.pipe.onPosted(data(talk, key, t)).event!!.text!!
        assertFalse("기본: 인증 낱말 근처 숫자는 가림", textOf("인증번호 123456", "a").contains("123456"))
        assertTrue("기본: 낱말 없는 6자리는 그대로", textOf("주문번호 654321", "b").contains("654321"))
        r.e.knobs.change(Knob.K7, "all6", null) // 더 안전한 쪽 - 인증 없이
        assertFalse(textOf("주문번호 654321", "c").contains("654321"))
        r.e.knobs.change(Knob.K7, "off", r.e.proof()) // 더 편한 쪽 - 생체인증 증표 필요
        assertTrue(textOf("인증번호 123456", "d").contains("123456"))
        assertEquals(NotifySettings(redactOtp = false, strictSixDigit = false), NotifyWiring.settingsFor(r.e.knobs))
    }

    private companion object { const val ChangeOk = "Ok" }
}
