package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.PolicyEngine.HereResult
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.PressNote
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import io.github.yesman9692.errandy.safety.tools.screen.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 막힌 앱을 여는 누르기와 앱 열기는 거절하기 전에 여쭤본다. */
class AskBeforePressTest {
    private val memo = "com.q.memo"
    private val shop = "com.q.shop"
    private val bank = "com.kbstar.kbbank"
    private val talk = "com.kakao.talk"
    private val launcher = "com.sec.android.app.launcher"
    private val settings = "com.android.settings"

    private class S(
        override val visiblePackages: List<String>, override val recentsScreen: Boolean = false, override val protectedHit: Boolean = false,
        override val unknownApp: Boolean = false, private val titled: List<String> = emptyList(),
    ) : SceneFacts {
        override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
        override fun blockedAppsInTitle(pkg: String?) = titled
    }

    private inner class Phone(
        val names: MutableMap<String, Set<String>> = mutableMapOf("메모" to setOf(memo), "가게" to setOf(shop), "kb스타뱅킹" to setOf(bank)),
        val allowed: MutableMap<String, String> = mutableMapOf(talk to "카카오톡"), var home: Boolean = false, var drawer: Set<String> = setOf(memo, shop, bank),
    ) : PhoneApps {
        override fun blocked() = names.toMap()
        override fun openCards() = allowed.values.map { LauncherAllow.normLabel(it) }.toSet()
        override fun launchable() = drawer.map { p -> p to (names.entries.firstOrNull { p in it.value }?.key ?: "") } + allowed.toList()
        override fun isBlocked(pkg: String) = names.values.any { pkg in it }
        override fun never(pkg: String) = ProtectedScreens.isProtectedPackage(pkg)
        override fun settingsHome(pkg: String?) = home && pkg == settings
        fun allow(p: String, label: String) { for (k in names.keys.toList()) { val left = names.getValue(k) - p; if (left.isEmpty()) names.remove(k) else names[k] = left }; allowed[p] = label }
    }

    private fun press(
        name: String, pkg: String = launcher, scene: SceneFacts = S(listOf(pkg)), action: ScreenAction = ScreenAction.TAP, short: Boolean = true, checkable: Boolean = false,
        more: List<String> = emptyList(), row: List<String> = emptyList(), does: Does = Does.NONE,
    ) = Auth(action, "phone_tap", scene, pkg, "", label = (listOf(name) + more).joinToString(" / "), does = does).also {
        it.names = listOf(name) + more; it.rowNames = row; if (short) it.opening = OpeningPress(name, checkable)
    }
    private fun opened(a: Auth, p: Phone = Phone()) = LaunchSurfaces.openedApp(a, p)?.pkg

    // ───────── 여는 누르기를 가르는 법 ─────────
    @Test fun `a home icon, a share target and a row on the first settings page open the app`() {
        assertEquals(memo, opened(press("메모")))
        assertEquals("대소문자·빈칸", memo, opened(press(" 메모 ")))
        assertEquals(memo, opened(press("메모", "com.android.intentresolver")))
        assertEquals("좌표 누르기", memo, opened(press("메모", action = ScreenAction.GESTURE_TAP)))
        assertEquals("설정 첫 화면의 줄(설명이 붙어 있다)", memo, opened(press("메모", settings, more = listOf("저장공간, 배터리")), Phone(home = true)))
    }

    @Test fun `anything else is only refused`() {
        assertNull("앱 목록·알림·앱 정보, 첫 화면인지 모르는 설정", opened(press("메모", settings)))
        assertNull("일반 앱", opened(press("메모", talk)))
        val home = Phone(home = true)
        assertNull("강제 중지", opened(press("강제 중지", settings, row = listOf("메모")), home))
        assertNull("스위치", opened(press("메모", settings, checkable = true), home))
        assertNull("길게 누르기", opened(press("메모", action = ScreenAction.LONG_PRESS, short = false)))
        assertNull("밀기·글자 입력", opened(press("메모", action = ScreenAction.GESTURE_TAP, short = false)))
        assertNull("이름 일부", opened(press("메모 열기")))
        assertNull("설명에만 이름이 있다", opened(press("저장공간", settings, more = listOf("메모")), home))
        assertNull("다른 막힌 앱의 이름도 걸린다", opened(press("메모", settings, more = listOf("가게, 사진")), home))
        assertNull("같은 줄의 다른 막힌 앱", opened(press("메모", settings, row = listOf("가게")), home))
        assertNull("쉼표는 최근 앱 카드에서만", opened(press("메모, 새 알림 1개")))
        for (s in listOf(S(listOf(launcher), protectedHit = true), S(listOf(launcher), unknownApp = true), S(listOf(launcher, shop)), S(listOf(launcher), titled = listOf(shop)))) assertNull(opened(press("메모", scene = s)))
    }

    @Test fun `a recents card also matches up to the comma`() {
        val s = S(listOf(launcher), recentsScreen = true)
        assertEquals(memo, opened(press("메모, 실행 중", scene = s))); assertEquals(memo, opened(press("메모", scene = s)))
        assertNull(opened(press("모르는 카드", scene = s)))
    }

    @Test fun `only the activity that opens settings is its first page`() {
        val home = "$settings.homepage.SettingsHomepageActivity"
        assertTrue(LaunchSurfaces.isSettingsHome(home, "$settings.Settings", home)); assertTrue(LaunchSurfaces.isSettingsHome("$settings.Settings", "$settings.Settings", null))
        assertFalse(LaunchSurfaces.isSettingsHome("$settings.SubSettings", "$settings.Settings", home))
        assertFalse(LaunchSurfaces.isSettingsHome(null, null, null)); assertFalse(LaunchSurfaces.isSettingsHome(home, null, null))
    }

    // ───────── 이름이 겹칠 때 ─────────
    @Test fun `apps that share the name`() {
        fun with(vararg p: String, drawer: Set<String>) = opened(press("메모"), Phone(mutableMapOf("메모" to p.toSet()), drawer = drawer))
        assertEquals("하나면 앱 서랍에 없어도", memo, with(memo, drawer = emptySet()))
        assertEquals("열 수 있는 것이 하나", memo, with(memo, "com.q.part", drawer = setOf(memo)))
        assertNull(with(memo, "com.q.memo2", drawer = setOf(memo, "com.q.memo2"))); assertNull(with(memo, "com.q.part", drawer = emptySet()))
        for (p in listOf(bank, "com.google.android.gms")) assertEquals("은행 앱이 섞여도 하나로 정해지면", memo, with(memo, p, drawer = setOf(memo)))
        assertEquals("여쭤볼 앱이 은행", bank, with(bank, "com.q.part", drawer = setOf(bank))); assertNull("보호 앱", with(memo, "com.google.android.permissioncontroller", drawer = setOf(memo)))
        assertNull("허용한 앱과 이름이 같다", opened(press("메모"), Phone(allowed = mutableMapOf("com.ok.memo" to "메모"))))
        assertEquals("은행", bank, opened(press("KB스타뱅킹")))
    }

    @Test fun `open_app asks for an exact name or package and never for part of one or an alias`() {
        fun find(q: String, vararg c: AppMatch.Cand) = AppMatch.resolve(q, c.toList()) { it == talk } as AppMatch.Result.NotFound
        fun c(p: String, l: String) = AppMatch.Cand(p, listOf(l))
        fun ask(r: AppMatch.Result.NotFound) = r.takeIf { it.named }?.let { LaunchSurfaces.oneToAsk(it.blockedPkgs, emptySet(), Phone()::never) }
        assertEquals(memo, ask(find("메모", c(memo, "메모")))); assertEquals(memo, ask(find(memo, c(memo, "메모"))))
        assertNull("일부만", ask(find("메", c(memo, "메모"))))
        find("메모", c(memo, "메모"), c(shop, "메모")).let { assertEquals(listOf(memo, shop), it.blockedPkgs); assertNull("둘", ask(it)) }
        assertEquals(bank, ask(find("뱅킹", c(bank, "뱅킹"))))
        find("유튜브", c("com.google.android.youtube", "YouTube")).let { assertTrue(it.exact); assertNull("별칭", ask(it)) }
        assertTrue("허용한 앱이 있으면 그것을 연다", AppMatch.resolve("메모", listOf(c(memo, "메모"), c(talk, "메모"))) { it == talk } is AppMatch.Result.Found)
    }

    // ───────── 여쭤보고 이어서 ─────────
    private inner class Rig(val phone: Phone = Phone()) {
        val e = Env()
        init { e.engine.tasks.taskStarted(); e.probe.wins = listOf(WindowInfo(launcher, "Main")); e.probe.fg = launcher; e.presenter.allowScope = AllowScope.ALWAYS
            e.bl.allowVerified(listOf(launcher, settings, talk).map { AppRef(it, it, false, false) }, AllowScope.ALWAYS); e.bl.onChanged = { if (!e.bl.isBlocked(memo)) phone.allow(memo, "메모") } }
        var pressed = 0; val logged = ArrayList<String>(); var back: () -> SceneFacts? = { S(listOf(launcher)) }; var gated: Auth? = null
        fun answer(o: ApprovalOutcome) { e.presenter.outcome = o; e.presenter.allowScope = AllowScope.ALWAYS }
        fun press(a: Auth = press("메모")): ToolException? = try {
            runSuspend { NamedPress.authorize(a, phone, { e.engine.askBefore(it, "phone_tap") }, { back() }, { logged += it }) { now -> gated = now; authorizeWith(e.engine, now, Quiet, {}, TestTexts.ko) { now.scene } } }
            pressed++; null
        } catch (x: ToolException) { x }
        fun ask(p: String = memo) = runSuspend { e.engine.askBefore(p, "phone_open_app") }
    }
    private object Quiet : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    @Test fun `allowing goes on with the press on the screen read again`() {
        val r = Rig(); r.answer(ApprovalOutcome.APPROVED); val fresh = S(listOf(launcher)); r.back = { fresh }
        assertNull(r.press()); assertEquals(1, r.pressed); assertEquals(1, r.e.presenter.shown)
        assertTrue(r.gated!!.scene === fresh); assertTrue("거절 기록은 없다", r.logged.isEmpty())
        assertEquals(listOf(memo), r.e.presenter.lastSettings!!.ask!!.apps.map { it.pkg }); assertFalse(r.e.presenter.lastSettings!!.ask!!.floating)
        assertNull("다음부터는 묻지 않는다", r.press()); assertEquals(1, r.e.presenter.shown)
    }

    @Test fun `refusing or not answering presses nothing and says why`() {
        for ((o, cause) in listOf(ApprovalOutcome.DENIED to DenyCauses.APP_REFUSED, ApprovalOutcome.TIMEOUT to DenyCauses.APP_NO_ANSWER)) {
            val r = Rig(); r.answer(o); val x = r.press()!!
            assertEquals(ErrorCode.DENIED, x.code); assertEquals(DenyCauses.detail(cause), x.message); assertEquals(listOf(memo), x.blocked)
            assertEquals(0, r.pressed); assertEquals(1, r.logged.size)
            assertEquals("not_sent", PressNote.refused("phone_tap", false)); assertNull("앱 열기에는 이름만", PressNote.refused("phone_open_app", false))
        }
    }

    @Test fun `one memory for presses, open_app and apps already on the screen`() {
        val r = Rig(); r.answer(ApprovalOutcome.DENIED); r.press()
        assertEquals(DenyCauses.APP_REFUSED, r.press()!!.message!!.removePrefix(DenyCauses.DETAIL_PREFIX)); assertEquals(DenyCauses.APP_REFUSED, r.ask().cause)
        r.e.probe.wins = listOf(WindowInfo(memo)); assertEquals(DenyCauses.APP_REFUSED, runSuspend { r.e.engine.askHereFull() }.cause)
        assertEquals(1, r.e.presenter.shown)
        val x = Rig(); x.answer(ApprovalOutcome.DENIED); x.e.probe.wins = listOf(WindowInfo(memo)); runSuspend { x.e.engine.askHereFull() }
        x.e.probe.wins = listOf(WindowInfo(launcher)); assertEquals(DenyCauses.APP_REFUSED, x.ask().cause); assertEquals(1, x.e.presenter.shown)
    }

    @Test fun `the count is shared and unasked apps keep the old reason`() {
        val r = Rig(); r.answer(ApprovalOutcome.DENIED)
        for (p in listOf("com.q.a", "com.q.b", "com.q.c")) r.ask(p)
        assertEquals(3, r.e.presenter.shown); assertEquals(DenyCauses.POLICY, DenyCauses.parse(r.press()!!.message)); assertEquals(DenyCauses.BLOCKED_APP, r.ask(shop).cause); assertEquals(3, r.e.presenter.shown)
        val t = Rig(); t.answer(ApprovalOutcome.TIMEOUT); repeat(3) { assertEquals(DenyCauses.APP_NO_ANSWER, t.ask().cause) }; assertEquals("시간 초과는 한 번만 더", 2, t.e.presenter.shown)
    }

    @Test fun `bank and sign-in apps get the window, protected apps never do`() {
        for (p in listOf(bank, "com.samsung.android.spay", "com.q.mywallet") + HelperScreens.SIGN_IN) {
            val r = Rig(); r.e.bl.disallow(listOf(p)); r.answer(ApprovalOutcome.APPROVED); assertEquals(p, HereResult.ALLOWED, r.ask(p).result); assertFalse(p, r.e.bl.isBlocked(p)); assertEquals(1, r.e.presenter.shown)
        }
        val r = Rig(); r.answer(ApprovalOutcome.APPROVED)
        r.ask("com.google.android.permissioncontroller").let { assertEquals(HereResult.AS_BEFORE, it.result); assertEquals(DenyCauses.BLOCKED_APP, it.cause) }; assertEquals(0, r.e.presenter.shown)
        r.answer(ApprovalOutcome.DENIED); assertEquals(DenyCauses.APP_REFUSED, DenyCauses.parse(r.press(press("KB스타뱅킹"))!!.message))
        r.e.presenter.lastSettings!!.let { assertNull(it.ask); assertEquals(1, it.secondConfirms.size); assertTrue(it.rows.isEmpty()) }; assertEquals(1, r.e.presenter.shown)
    }

    @Test fun `no window while stopped, paused, locked, on a protected or unknown screen`() {
        val set = listOf<(Env) -> Unit>({ it.engine.stopNow() }, { it.engine.pauseNow("user") }, { it.probe.locked = true },
            { it.probe.wins = listOf(WindowInfo("com.google.android.permissioncontroller")) }, { it.probe.wins = listOf(WindowInfo(null)) })
        set.forEachIndexed { i, f -> val r = Rig(); r.answer(ApprovalOutcome.APPROVED); f(r.e); assertEquals("$i", HereResult.AS_BEFORE, r.ask().result); assertEquals(0, r.e.presenter.shown) }
    }

    @Test fun `allowed but the screen changed - nothing is pressed`() {
        val r = Rig(); r.answer(ApprovalOutcome.APPROVED); r.back = { null }
        r.press()!!.let { assertEquals(ErrorCode.STALE, it.code); assertEquals(NamedPress.ALLOWED_STALE, it.message) }; assertEquals(0, r.pressed); assertFalse(r.e.bl.isBlocked(memo))
        for (c in listOf(ErrorCode.STALE, ErrorCode.TARGET_CHANGED)) NamedPress.afterAllowed(ToolException(c, "moved")).let { assertEquals(ErrorCode.STALE, it.code); assertEquals(NamedPress.ALLOWED_STALE, it.message) }
        for (x in listOf(ToolException(ErrorCode.TARGET_CHANGED, APPROVAL_CLOSED_DETAIL), ToolException(ErrorCode.APPROVAL_DENIED))) assertTrue(NamedPress.afterAllowed(x) === x)
        assertTrue(NamedPress.ALLOWED_STALE.length <= io.github.yesman9692.errandy.safety.tools.ErrorDetail.MAX)
    }

    @Test fun `a hidden app with the same name does not block the press that was just allowed, another app still does`() {
        val r = Rig(Phone(mutableMapOf("메모" to setOf(memo, "com.q.part")), drawer = setOf(memo))); r.answer(ApprovalOutcome.APPROVED)
        assertNull(r.press()); assertEquals(1, r.pressed)
        assertEquals("다음 누르기에서는 다시 센다", ErrorCode.DENIED, r.press()!!.code)
        val x = Rig(); x.answer(ApprovalOutcome.APPROVED); val a = press("메모"); x.back = { x.phone.names["메모"] = setOf("com.q.new"); x.phone.drawer = setOf("com.q.new"); S(listOf(launcher)) }
        assertEquals(ErrorCode.DENIED, x.press(a)!!.code); assertEquals("한 번의 누르기에서 한 번만", 1, x.e.presenter.shown)
    }

    @Test fun `allowing the app does not stand for sending`() {
        val r = Rig(); r.answer(ApprovalOutcome.APPROVED); r.press(press("메모", does = Does.SEND))
        assertEquals("허용 창과 보내기 창", 2, r.e.presenter.shown); assertEquals(1, r.pressed)
        val x = Rig(); x.answer(ApprovalOutcome.DENIED); x.press(press("메모", does = Does.SEND)); assertEquals("허용을 거절하면 보내기는 묻지 않는다", 1, x.e.presenter.shown); assertNull(x.e.engine.lastOutcome)
    }

    // ───────── 창이 떠 있는 동안 ─────────
    @Test fun `a read that waited reads the screen as usual after the answer`() {
        for (o in listOf(ApprovalOutcome.DENIED, ApprovalOutcome.TIMEOUT, ApprovalOutcome.APPROVED)) {
            val r = Rig(); r.answer(o); val read = r.e.add(FakeTool("phone_read_screen", Tier.FULL, Risk.READ))
            r.e.add(object : PhoneTool { override val name = "phone_tap"; override val tier = Tier.FULL
                override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult { r.e.engine.askBefore(memo, name); return ToolResult(true) } })
            var out: JSONObject? = null; var t: Thread? = null
            r.e.presenter.during = { t = Thread { out = r.e.send("phone_read_screen") }.also { it.start() }; Thread.sleep(200); assertEquals(0, read.ran); assertNull(out) }
            kotlinx.coroutines.runBlocking { r.e.disp.handle(JSONObject().put("id", 1).put("cmd", "phone_tap").put("args", JSONObject())) }; r.e.presenter.during = null; t!!.join(5_000)
            assertTrue("$o $out", out!!.getBoolean("ok")); assertFalse(out.toString(), out!!.getJSONObject("result").has(ErrorCodes.HIDDEN_SCREEN)); assertEquals(1, read.ran); assertNull(r.e.engine.hereLast)
        }
    }

    @Test fun `a question already open is shared only for the same app`() {
        val r = Rig(); r.answer(ApprovalOutcome.DENIED); val got = java.util.concurrent.ConcurrentHashMap<String, String>(); val ts = ArrayList<Thread>()
        r.e.presenter.during = { for (p in listOf(memo, shop)) ts += Thread { kotlinx.coroutines.runBlocking { got[p] = r.ask0(p) } }.also { it.start() }; Thread.sleep(300); assertEquals("다른 앱은 바로 지금의 거절", setOf(shop), got.keys.toSet()) }
        r.ask(); ts.forEach { it.join(5_000) }
        assertEquals(DenyCauses.APP_REFUSED, got[memo]); assertEquals(DenyCauses.BLOCKED_APP, got[shop]); assertEquals(1, r.e.presenter.shown)
    }
    private suspend fun Rig.ask0(p: String) = e.engine.askBefore(p, "phone_tap").cause!!
}
