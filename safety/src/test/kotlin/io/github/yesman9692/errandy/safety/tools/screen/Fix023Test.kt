package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ToolHints
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.ScreenUnavailable
import io.github.yesman9692.errandy.safety.policy.ScreenVerdict
import io.github.yesman9692.errandy.safety.policy.ToolNames
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.3 실기 버그 묶음 시험: 엣지 패널 조각, block_reason, 앱 이름 찾기, 알람 끄기, 직전 입구 토큰, 크래시 가리기. */
class Fix023Test {
    private val dw = 1440
    private val dh = 3120
    private val launcher = "com.sec.android.app.launcher"

    // ---------- 버그 3: 엣지 패널 손잡이 창 모양 ----------
    @Test fun edgeHandleOfLauncherIsIgnorable() {
        val handle = Box(1410, 900, 1440, 1500) // 가장자리에 붙은 가는 세로 막대
        assertTrue(EdgeOverlay.isSliver(handle, dw, dh, 2))
        assertTrue(EdgeOverlay.ignorable(launcher, handle, dw, dh, 2))
        assertTrue("패키지를 모르는 시스템·오버레이 조각은 무시", EdgeOverlay.ignorable(null, handle, dw, dh, 0, isApplicationWindow = false))
    }

    // M-14(0.2.4): 패키지를 모르는 작은 APPLICATION 창은 막힘, 패키지를 모르는 작은 시스템·오버레이 창은 조각
    @Test fun unknownPackageSmallApplicationWindowStaysBlocked() {
        val small = Box(1410, 900, 1440, 1500)
        assertFalse(EdgeOverlay.ignorable(null, small, dw, dh, 0, isApplicationWindow = true))
        assertFalse("창 유형을 모르면(기본값) 닫힌 쪽", EdgeOverlay.ignorable(null, small, dw, dh, 0))
        assertTrue(EdgeOverlay.ignorable(null, small, dw, dh, 0, isApplicationWindow = false))
        assertTrue("패키지를 아는 런처 조각 규칙은 그대로", EdgeOverlay.ignorable(launcher, small, dw, dh, 2, isApplicationWindow = true))
        assertFalse(EdgeOverlay.ignorable("com.kbstar.kbbank", small, dw, dh, 0, isApplicationWindow = false))
    }

    @Test fun smallBankWindowIsNeverIgnored() {
        val handle = Box(1410, 900, 1440, 1500)
        assertFalse("패키지를 아는 일반 앱 창은 작아도 무시하지 않는다", EdgeOverlay.ignorable("com.kbstar.kbbank", handle, dw, dh, 0))
        assertFalse(EdgeOverlay.ignorable("com.kakao.talk", handle, dw, dh, 1))
    }

    @Test fun bigOrBusyUnknownWindowStaysBlocked() {
        assertFalse("큰 창", EdgeOverlay.ignorable(null, Box(0, 0, 1440, 3120), dw, dh, 0))
        assertFalse("가장자리에서 떨어진 중간 창", EdgeOverlay.isSliver(Box(500, 1000, 700, 1200), dw, dh, 0))
        assertFalse("노드가 많은 창", EdgeOverlay.isSliver(Box(1410, 900, 1440, 1500), dw, dh, 10))
        assertFalse("면적 8% 초과", EdgeOverlay.isSliver(Box(1000, 0, 1440, 1000), dw, dh, 0))
    }

    private class P(var wins: List<WindowInfo>, var err: ScreenUnavailable? = null) : ScreenProbe {
        override fun windows(): List<WindowInfo> = err?.let { throw it } ?: wins
        override fun isLockedOrOff() = false
        override fun foregroundPackage(): String? = null
    }

    @Test fun blockReasonValues() {
        val e = Env()
        e.engine.probe = P(listOf(WindowInfo("com.kakao.talk", "Chat")))
        assertEquals(ScreenVerdict.Open, e.engine.assessScreen().verdict)
        assertNull(e.engine.assessScreen().reason)
        assertFalse(e.engine.statusJson().has("block_reason"))

        e.engine.probe = P(emptyList(), ScreenUnavailable(BlockReasons.UNKNOWN_WINDOW, "type=1 area=40% nodes=0"))
        var s = e.engine.statusJson()
        assertEquals(BlockReasons.UNKNOWN_WINDOW, s.getString("block_reason"))
        assertEquals("type=1 area=40% nodes=0", s.getString("block_window"))

        e.engine.probe = P(emptyList(), ScreenUnavailable(BlockReasons.ACCESSIBILITY_OFF))
        assertEquals(BlockReasons.ACCESSIBILITY_OFF, e.engine.statusJson().getString("block_reason"))

        e.engine.probe = P(listOf(WindowInfo("com.kbstar.kbbank", "Main")))
        s = e.engine.statusJson()
        assertEquals(BlockReasons.BLOCKED_APP, s.getString("block_reason"))
        assertEquals("막힌 앱의 이름은 blocked_apps에만", "[\"com.kbstar.kbbank\"]", s.remove("blocked_apps").toString()); assertFalse(s.toString().contains("kbstar"))
        assertFalse(s.has("block_window"))

        e.engine.probe = P(listOf(WindowInfo(launcher, "com.android.quickstep.RecentsActivity")))
        assertFalse("최근 앱 화면은 읽힌다", e.engine.statusJson().has("block_reason"))

        e.engine.probe = P(listOf(WindowInfo("com.android.settings", "com.android.settings.NotificationHistoryActivity")))
        s = e.engine.statusJson()
        assertEquals(BlockReasons.PROTECTED_SCREEN, s.getString("block_reason"))
        assertTrue(s.getString("block_window").contains("NotificationHistory"))

        e.engine.probe = null
        assertEquals(BlockReasons.NO_PROBE, e.engine.statusJson().getString("block_reason"))
        val e2 = Env(blockReady = false)
        assertEquals(BlockReasons.BLOCKLIST_UNCONFIRMED, e2.engine.statusJson().getString("block_reason"))
    }

    @Test fun sceneBlockReasonOrder() {
        class F(override val visiblePackages: List<String>, override val unknownApp: Boolean = false, override val protectedHit: Boolean = false,
                override val noticePanelOpen: Boolean = false) : SceneFacts { override val primaryPackage: String? get() = visiblePackages.firstOrNull() }
        class N(val active: Boolean?) : NoticeInfo { override fun activeBlocked() = active; override fun blockedRecently(withinMs: Long) = false }
        fun r(f: F, n: N = N(false), cover: Boolean = false) = SceneBlock.reason(f, { it == "bank" }, f.noticePanelOpen, n, cover, f.protectedHit)
        assertNull(r(F(listOf("a"))))
        assertEquals(BlockReasons.UNKNOWN_WINDOW, r(F(listOf("a"), unknownApp = true)))
        assertEquals(BlockReasons.BLOCKED_APP, r(F(listOf("a", "bank"))))
        assertEquals(BlockReasons.NOTICE_PANEL, r(F(listOf("a"), noticePanelOpen = true), N(null)))
        assertNull("알림창이 열려 있어도 차단 앱 알림이 없다고 확실하면 막지 않는다", r(F(listOf("a"), noticePanelOpen = true), N(false)))
        assertEquals(BlockReasons.SYSTEM_UI_COVERING, r(F(listOf("a")), cover = true))
        assertEquals(BlockReasons.PROTECTED_SCREEN, r(F(listOf("a"), protectedHit = true)))
    }

    // ---------- 개선 4: 앱 이름 찾기 ----------
    private val cands = listOf(
        AppMatch.Cand("com.android.settings", listOf("Settings", "설정", "Settings")),
        AppMatch.Cand("com.kakao.talk", listOf("카카오톡", "카카오톡", "KakaoTalk")),
        AppMatch.Cand("com.kbstar.kbbank", listOf("KB스타뱅킹", "KB스타뱅킹", "KB Star Banking")),
        AppMatch.Cand("com.a.clock1", listOf("시계")), AppMatch.Cand("com.b.clock2", listOf("시계")),
        AppMatch.Cand("com.c.memo", listOf("삼성 메모")), AppMatch.Cand("com.d.memo", listOf("구글 메모")),
    )
    private val openable: (String) -> Boolean = { it != "com.kbstar.kbbank" }

    @Test fun matchesKoreanAndEnglishLabelsAndPackage() {
        assertEquals("com.android.settings", (AppMatch.resolve("설정", cands, openable) as AppMatch.Result.Found).pick.pkg)
        assertEquals("com.android.settings", (AppMatch.resolve(" SETTINGS ", cands, openable) as AppMatch.Result.Found).pick.pkg)
        assertEquals("com.kakao.talk", (AppMatch.resolve("com.kakao.talk", cands, openable) as AppMatch.Result.Found).pick.pkg)
        assertEquals("com.kakao.talk", (AppMatch.resolve("kakaotalk", cands, openable) as AppMatch.Result.Found).pick.pkg)
    }

    @Test fun ambiguousListsOnlyOpenableApps() {
        val a = AppMatch.resolve("시계", cands, openable) as AppMatch.Result.Ambiguous
        assertEquals(setOf("com.a.clock1", "com.b.clock2"), a.picks.map { it.pkg }.toSet())
        val b = AppMatch.resolve("메모", cands, openable) as AppMatch.Result.Ambiguous
        assertEquals(2, b.picks.size)
        assertTrue(AppMatch.resolve("zzz", cands, openable) is AppMatch.Result.NotFound)
    }

    @Test fun blockedAppLooksLikeNotFoundAndNeverFallsThroughToOtherApp() {
        val r = AppMatch.resolve("KB스타뱅킹", cands, openable)
        assertTrue(r is AppMatch.Result.NotFound)
        assertEquals("com.kbstar.kbbank", (r as AppMatch.Result.NotFound).blockedPkg)
        assertTrue(AppMatch.resolve("com.kbstar.kbbank", cands, openable) is AppMatch.Result.NotFound)
        // 차단 앱 하나 + 열 수 있는 앱 하나가 같은 낱말에 걸려도 목록·개수로 차단 앱이 드러나지 않는다
        val mixed = listOf(AppMatch.Cand("com.kbstar.kbbank", listOf("뱅크 앱")), AppMatch.Cand("com.x.bank", listOf("뱅크 노트")))
        assertEquals("com.x.bank", (AppMatch.resolve("뱅크", mixed, openable) as AppMatch.Result.Found).pick.pkg)
    }

    @Test fun ambiguousResultCarriesCandidatesThroughOkResponse() {
        val o = ambiguousApps(AppMatch.resolve("시계", cands, openable) as AppMatch.Result.Ambiguous)
        assertTrue(o.getBoolean("ambiguous"))
        assertEquals(2, o.getJSONArray("candidates").length())
    }

    // ---------- 버그 2 ----------
    @Test fun claudeAppForegroundAnswerIsOkNotice() {
        val o = claudeAppForeground()
        assertTrue(o.getBoolean("claude_app_foreground"))
        assertTrue(o.getString("message").contains(ToolHints.OPEN_APP))
        assertFalse(o.getString("message").contains("phone_open_app"))
    }

    // ---------- 신규 6: 알람 끄기 ----------
    @Test fun alarmDismissArgs() {
        val t = DirectArgs.parseAlarmDismiss(JSONObject("""{"hour":7,"minute":"10"}"""))
        assertEquals(7, t.hour); assertEquals(10, t.minute); assertNull(t.label)
        assertEquals("기상", DirectArgs.parseAlarmDismiss(JSONObject("""{"label":"기상"}""")).label)
        for (bad in listOf("""{}""", """{"hour":7}""", """{"hour":25,"minute":0}""", """{"label":"a","hour":7,"minute":0}""")) {
            try { DirectArgs.parseAlarmDismiss(JSONObject(bad)); throw AssertionError("거부돼야 함: $bad") } catch (e: io.github.yesman9692.errandy.safety.direct.DirectToolException) {}
        }
    }

    @Test fun alarmDismissIsDirectWrite() {
        assertFalse("alarm_dismiss" in ToolNames.DIRECT_WRITE); assertTrue("alarm_dismiss" in ToolNames.ALWAYS_APPROVE) // M-15: K22와 무관하게 항상 승인
    }

    // ---------- L-25 ----------
    // (P1 이식: previousEntryTokenWindowAndSwapBack 는 버린 코드 시험이라 뺌 — docs/notes/P1.md)

    // ---------- L-23 ----------
    // (P1 이식: crashRedactsJsonCodeAndTok 는 버린 코드 시험이라 뺌 — docs/notes/P1.md)

    // ---------- 버그 3 추가 단서: 포커스·활성이 오버레이 조각으로 넘어간 경우 ----------
    @Test fun foregroundSurvivesFocusOnOverlay() {
        val claude = "com.anthropic.claude"
        val handle = FgWin(launcher, active = true, focused = true, sliver = true, systemUi = false)
        val app = FgWin(claude, active = false, focused = false, sliver = false, systemUi = false)
        assertEquals(claude, Foreground.pick(listOf(handle, app)))
        assertEquals("조각이 뒤에 있어도", claude, Foreground.pick(listOf(app, handle)))
        assertEquals("활성 창이 있으면 그것", "com.kakao.talk",
            Foreground.pick(listOf(handle, app, FgWin("com.kakao.talk", true, false, false, false))))
        assertNull("조각뿐이면 모른다", Foreground.pick(listOf(handle)))
        assertNull(Foreground.pick(listOf(FgWin(null, true, true, false, false))))
    }
}
