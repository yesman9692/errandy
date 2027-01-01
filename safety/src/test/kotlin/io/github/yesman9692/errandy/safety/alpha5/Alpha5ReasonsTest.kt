package io.github.yesman9692.errandy.safety.alpha5

import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.handledByHand
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.ScreenProbe
import io.github.yesman9692.errandy.safety.policy.ScreenUnavailable
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.policy.runSuspend
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.Auth
import io.github.yesman9692.errandy.safety.tools.screen.ClickAudit
import io.github.yesman9692.errandy.safety.tools.screen.ErrorCode
import io.github.yesman9692.errandy.safety.tools.screen.NoticeInfo
import io.github.yesman9692.errandy.safety.tools.screen.SceneCause
import io.github.yesman9692.errandy.safety.tools.screen.SceneFacts
import io.github.yesman9692.errandy.safety.tools.screen.ScreenAction
import io.github.yesman9692.errandy.safety.tools.screen.ToolException
import io.github.yesman9692.errandy.safety.tools.screen.authorizeWith
import io.github.yesman9692.errandy.safety.tools.screen.deniedBy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** alpha.5 11번: 막힌 이유(A5-AC-009·011~015). 거부할 때 정한 닫힌 값이 응답·last_block·작은 창에 같게 나가고, 목록 의존 거부는 모두 policy 하나다. */
class Alpha5ReasonsTest {
    private val bank = "com.kbstar.kbbank"
    private fun detail(r: JSONObject) = r.optString("detail")
    private fun err(r: JSONObject) = r.optString("error")

    // ───────── preflight(첫 관문)의 이유 ─────────
    @Test fun `차단 앱이 보이면 조작은 reason=blocked_app, 읽기는 hidden_screen + reason`() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x")); e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
        e.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo(bank)); e.handledByHand()
        val t = e.send("phone_tap")
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(t)); assertEquals("reason=blocked_app", detail(t))
        val r = e.send("phone_read_screen").getJSONObject("result")
        assertTrue(r.getBoolean("hidden_screen")); assertEquals("blocked_app", r.getString("reason"))
        for (o in listOf(t, r)) { assertEquals(bank, o.getJSONArray("blocked_apps").join(",").trim('"')); o.remove("blocked_apps") }
        assertFalse("막힌 앱의 이름은 blocked_apps 칸에만 있다", (t.toString() + r.toString()).contains("kbstar"))
    }

    @Test fun `보호 화면은 조작도 읽기도 reason=protected_screen`() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x")); e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
        e.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo("com.android.settings", "DevelopmentSettings"))
        for (n in listOf("phone_tap", "phone_read_screen")) { val r = e.send(n); assertEquals(n, ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(n, "reason=protected_screen", detail(r)) }
    }

    @Test fun `앱을 모르는 창은 unknown_window, 창을 못 읽으면·제공자가 없으면 screen_unavailable`() {
        val e = Env(); e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        fun probeThrowing(why: String) = object : ScreenProbe {
            override fun windows(): List<WindowInfo> = throw ScreenUnavailable(why)
            override fun isLockedOrOff() = false; override fun foregroundPackage(): String? = null
        }
        e.engine.probe = probeThrowing(BlockReasons.UNKNOWN_WINDOW); assertEquals("reason=unknown_window", detail(e.send("phone_tap")))
        e.engine.probe = probeThrowing(BlockReasons.NO_WINDOWS); assertEquals("reason=screen_unavailable", detail(e.send("phone_tap")))
        e.engine.probe = probeThrowing(BlockReasons.SCREEN_ERROR); assertEquals("reason=screen_unavailable", detail(e.send("phone_tap")))
        e.engine.probe = null; assertEquals("reason=screen_unavailable", detail(e.send("phone_tap")))
    }

    // ───────── 정책 관문(check)의 이유 ─────────
    private fun deny(e: Env, req: ActionRequest): Decision.Deny = runSuspend { e.engine.check(req) } as Decision.Deny

    @Test fun `check의 거부 이유가 5-1 표대로 나온다`() {
        val e = Env()
        fun tap(summary: String = "x", kind: OutKind? = null, pkg: String = "com.kakao.talk", risk: Risk = Risk.LOW_WRITE) = ActionRequest("phone_tap", pkg, risk, summary, kind = kind)
        assertEquals(DenyCauses.POLICY, deny(e, tap(risk = Risk.BLOCKED)).cause)
        assertEquals("대상 앱이 차단 목록에 따라 달라지므로 policy 하나", DenyCauses.POLICY, deny(e, tap(pkg = bank)).cause)
        assertEquals(DenyCauses.POLICY, deny(e, tap(pkg = "com.q.never.allowed")).cause)
        e.knobs.change(Knob.K35, "on", null) // 설치·전화 안 하기: 승인 창 없이 거부
        assertEquals(DenyCauses.TURNED_OFF, deny(e, ActionRequest("phone_tap", "com.kakao.talk", Risk.LOW_WRITE, "x", kind = OutKind.INSTALL, does = io.github.yesman9692.errandy.safety.tools.Does.INSTALL)).cause)
        e.engine.disableTool("phone_tap"); assertEquals(DenyCauses.TOOL_DISABLED, deny(e, tap()).cause)
        val e2 = Env(); e2.knobs.change(Knob.K9, "off", null)
        val shot = deny(e2, ActionRequest("phone_screenshot", null, Risk.READ, "x")); assertEquals(DenyCauses.SCREENSHOT_OFF, shot.cause)
        // 화면 판정(check 안): 차단 앱·보호 화면
        val e3 = Env(); e3.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo(bank))
        assertEquals(DenyCauses.BLOCKED_APP, deny(e3, tap()).cause)
        val read = deny(e3, ActionRequest("phone_read_screen", null, Risk.READ, "x")); assertEquals(ErrorCodes.HIDDEN_SCREEN, read.reason); assertEquals(DenyCauses.BLOCKED_APP, read.cause)
        e3.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo("com.android.settings", "DevelopmentSettings")); assertEquals(DenyCauses.PROTECTED_SCREEN, deny(e3, tap()).cause)
        // 이유 없는 거부(속도 제한 등)는 cause가 없다
        assertNull((runSuspend { Env().apply { engine.stopNow() }.engine.check(tap()) } as Decision.Deny).cause)
    }

    // ───────── 16개 값이 모두 어딘가에서 실제로 쓰인다 ─────────
    @Test fun `AC-009 닫힌 값 16개가 모두 safety 소스의 어느 자리에서 쓰인다`() {
        val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val code = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(it.readText()) }
        val constNames = mapOf(DenyCauses.NOTICE_PANEL to "NOTICE_PANEL", DenyCauses.SYSTEM_UI_COVERING to "SYSTEM_UI_COVERING", DenyCauses.PROTECTED_SCREEN to "PROTECTED_SCREEN",
            DenyCauses.BLOCKED_APP to "BLOCKED_APP", DenyCauses.APP_REFUSED to "APP_REFUSED", DenyCauses.APP_NO_ANSWER to "APP_NO_ANSWER", DenyCauses.UNKNOWN_WINDOW to "UNKNOWN_WINDOW", DenyCauses.SCREEN_UNAVAILABLE to "SCREEN_UNAVAILABLE", DenyCauses.OVERLAY_IN_PATH to "OVERLAY_IN_PATH",
            DenyCauses.OTHER_WINDOW_IN_PATH to "OTHER_WINDOW_IN_PATH", DenyCauses.TURNED_OFF to "TURNED_OFF", DenyCauses.HUMAN_ONLY to "HUMAN_ONLY", DenyCauses.TOOL_DISABLED to "TOOL_DISABLED",
            DenyCauses.SCREENSHOT_OFF to "SCREENSHOT_OFF", DenyCauses.RECENTS_PHOTO to "RECENTS_PHOTO", DenyCauses.POLICY to "POLICY")
        assertEquals(DenyCauses.ALL, constNames.keys)
        for ((_, n) in constNames) assertTrue("DenyCauses.$n 를 쓰는 자리가 있어야 한다", Regex("DenyCauses\\.$n\\b").containsMatchIn(code))
    }

    @Test fun `AC-015 옛 보호 화면 고정 문장은 safety에 남아 있지 않다`() {
        val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val all = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
        for (old in listOf("This is a protected screen (block_reason=", "Denied because a system window", "ErrorDetails.PROTECTED_SCREEN", "ErrorDetails.SYSTEM_UI_COVERING", "protectedNote"))
            assertFalse("남아 있음: $old", all.contains(old))
    }

    @Test fun `화면 도구의 DENIED 던지기는 모두 이유가 붙는다(OwnGuard의 사람 전용 설명 제외)`() {
        val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen")
        for (f in listOf("ScreenTools.kt", "ScreenRuntime.kt")) {
            val bare = Regex("""ToolException\(ErrorCode\.DENIED\)""").findAll(File(root, f).readText()).count()
            assertEquals("$f 에 이유 없는 denied_by_policy 던지기가 남아 있다", 0, bare)
        }
    }

    // ───────── 오라클 금지(A5-AC-011) ─────────
    private class OneScene(override val visiblePackages: List<String> = listOf("com.kakao.talk")) : SceneFacts {
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
    }
    private class NoNotice : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    @Test fun `AC-011 차단 앱·허용 안 된 앱·설치 안 된 이름 열기는 응답이 바이트까지 같고 앱 이름이 없다`() {
        fun openDetail(pkg: String): String? {
            val e = Env()
            return try { runSuspend { authorizeWith(e.engine, Auth(ScreenAction.OPEN_APP, "phone_open_app", OneScene(), pkg, "열기", label = "x"), NoNotice(), {}, TestTexts.ko) { OneScene() } }; null }
            catch (t: ToolException) { t.code + "|" + t.message }
        }
        val a = openDetail(bank); val b = openDetail("com.q.not.allowed.app"); val c = openDetail("com.never.installed.example")
        assertEquals("denied_by_policy|reason=policy", a); assertEquals(a, b); assertEquals(a, c)
        // 런처 이름 누르기·되튕김과 같은 값
        assertEquals("reason=policy", deniedBy(DenyCauses.POLICY).message)
        assertEquals("reason=policy", DenyCauses.detail(DenyCauses.POLICY))
        assertFalse(a!!.contains("kbstar")); assertFalse(b!!.contains("allowed"))
    }

    // ───────── last_block(A5-AC-012)·거부 뒤 재판정 금지(A5-AC-014) ─────────
    @Test fun `AC-012 거부 뒤 화면이 정상이 돼도 last_block은 그 거부의 이유와 경과를 보이고 10분 뒤 null`() {
        val e = Env()
        e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, "com.kakao.talk", "x"))
        assertTrue("처음엔 없다", e.engine.statusJson().isNull("last_block"))
        e.probe.wins = listOf(WindowInfo("com.kakao.talk"), WindowInfo(bank)); e.handledByHand()
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(e.send("phone_tap")))
        e.probe.wins = listOf(WindowInfo("com.kakao.talk")) // 화면이 걷혔다
        e.now += 3_000
        val lb = e.engine.statusJson().getJSONObject("last_block")
        assertEquals("denied_by_policy", lb.getString("code")); assertEquals("blocked_app", lb.getString("reason")); assertEquals(3L, lb.getLong("age_s"))
        assertEquals("거부 뒤 화면을 다시 판정하지 않는다", "blocked_app", e.engine.lastBlockReason)
        assertFalse("도구 이름·앱은 담지 않는다", lb.toString().contains("tap") || lb.toString().contains("kbstar"))
        e.now += 9 * 60_000L
        assertEquals(0L.coerceAtLeast(lb.getLong("age_s")), 3L); assertTrue(e.engine.statusJson().getJSONObject("last_block").getLong("age_s") >= 540)
        e.now += 61_000L
        assertTrue("10분 1초 뒤에는 null", e.engine.statusJson().isNull("last_block"))
    }

    @Test fun `이유 없는 오류와 읽기 가림도 last_block에 남는다 - 마지막 하나만`() {
        val e = Env()
        e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ, null, "읽기"))
        e.probe.wins = listOf(WindowInfo(bank))
        e.send("phone_read_screen")
        val lb = e.engine.statusJson().getJSONObject("last_block"); assertEquals("hidden_screen", lb.getString("code")); assertEquals("blocked_app", lb.getString("reason"))
        e.probe.wins = listOf(WindowInfo("com.kakao.talk")); e.engine.stopNow(); e.send("phone_read_screen")
        val l2 = e.engine.statusJson().getJSONObject("last_block"); assertEquals("stopped_by_user", l2.getString("code")); assertFalse(l2.has("reason"))
    }

    @Test fun `AC-014 noteBlock은 받은 이유를 그대로 쓰고 화면을 다시 보지 않는다`() {
        val e = Env()
        e.engine.noteBlock(ErrorCodes.DENIED_BY_POLICY, DenyCauses.NOTICE_PANEL)   // 화면은 열려 있다
        assertEquals("notice_panel", e.engine.lastBlockReason)
        e.engine.noteBlock(ErrorCodes.DENIED_BY_POLICY, "xyz"); assertNull("목록 밖 값은 버린다", e.engine.lastBlockReason)
        e.engine.noteBlock(ErrorCodes.APP_NOT_FOUND, DenyCauses.POLICY); assertNull("denied·hidden이 아니면 막힘 이유가 아니다", e.engine.lastBlockReason)
    }

    // ───────── 보호 갈래 로컬 기록(A5-AC-013) ─────────
    @Test fun `AC-013 보호 화면 거부는 갈래 이름을 폰 로컬 기록에만 남기고 응답에는 이유 값뿐`() {
        val lines = ArrayList<String>(); val oldSink = ClickAudit.sink
        ClickAudit.sink = { lines += it }; ClickAudit.resetProtectedBranchThrottleForTest()
        try {
            val e = Env()
            val scene = object : SceneFacts {
                override val visiblePackages = listOf("com.kakao.talk"); override val unknownApp = false; override val protectedHit = true; override val noticePanelOpen = false
                override val primaryPackage: String? = "com.kakao.talk"; override val protectedBranch: String? = "settings_header"
            }
            val t = try { runSuspend { authorizeWith(e.engine, Auth(ScreenAction.TAP, "phone_tap", scene, "com.kakao.talk", "x", label = "버튼"), NoNotice(), {}, TestTexts.ko) { scene } }; null } catch (x: ToolException) { x }
            assertEquals("reason=protected_screen", t!!.message)
            assertEquals(listOf("PROTECTED_BRANCH branch=settings_header"), lines)
            assertFalse("응답에는 갈래가 없다", t.message!!.contains("settings_header"))
            // 같은 갈래는 10초에 한 번만
            try { runSuspend { authorizeWith(e.engine, Auth(ScreenAction.TAP, "phone_tap", scene, "com.kakao.talk", "x", label = "버튼"), NoNotice(), {}, TestTexts.ko) { scene } } } catch (_: ToolException) {}
            assertEquals(1, lines.size)
        } finally { ClickAudit.sink = oldSink }
    }

    @Test fun `이유 고르는 순서는 SceneBlock과 같다 - 모르는 창 차단 앱 알림창 보호 화면`() {
        fun scene(u: Boolean = false, vis: List<String> = listOf("com.kakao.talk"), p: Boolean = false, n: Boolean = false, cover: Boolean = false, pe: Boolean = p && !cover) = object : SceneFacts {
            override val visiblePackages = vis; override val unknownApp = u; override val protectedHit = p || cover; override val noticePanelOpen = n
            override val systemUiCovering = cover; override val protectedHitExceptSystemUi = pe; override val primaryPackage: String? = vis.firstOrNull()
        }
        val e = Env(); val blocked = e.engine::isBlockedPackage; val notice = object : NoticeInfo { override fun activeBlocked() = true; override fun blockedRecently(withinMs: Long) = false }
        assertEquals(DenyCauses.UNKNOWN_WINDOW, SceneCause.of(scene(u = true, vis = listOf(bank), n = true), blocked, notice))
        assertEquals(DenyCauses.BLOCKED_APP, SceneCause.of(scene(vis = listOf(bank), n = true), blocked, notice))
        assertEquals(DenyCauses.NOTICE_PANEL, SceneCause.of(scene(n = true, cover = true), blocked, notice))
        assertEquals(DenyCauses.SYSTEM_UI_COVERING, SceneCause.of(scene(cover = true), blocked, object : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }))
        assertEquals(DenyCauses.PROTECTED_SCREEN, SceneCause.of(scene(p = true, cover = true, pe = true), blocked, object : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }))
        assertEquals(DenyCauses.POLICY, SceneCause.of(scene(), blocked, object : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }))
    }
}
