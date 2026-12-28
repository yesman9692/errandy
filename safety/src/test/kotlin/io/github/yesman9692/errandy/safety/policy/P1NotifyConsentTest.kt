package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ConsentRequest
import io.github.yesman9692.errandy.contracts.ConsentResult
import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.testing.Golden
import io.github.yesman9692.errandy.safety.core.ConsentFlow
import io.github.yesman9692.errandy.safety.core.DeviceChecks
import io.github.yesman9692.errandy.safety.core.SafetyStatusReaderImpl
import io.github.yesman9692.errandy.safety.notify.NotificationData
import io.github.yesman9692.errandy.safety.notify.NotificationPipeline
import io.github.yesman9692.errandy.safety.notify.NotificationStore
import io.github.yesman9692.errandy.safety.tools.direct.StoredNotificationsTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1: 알림 보관함(V-FR-019, V-AC-055·056), 연결 승인 창 판정(V-FR-008·009), 상태 읽기(SafetyStatusReader). */
class P1NotifyConsentTest {
    private fun nd(pkg: String, text: String, key: String = pkg + text, title: String = "제목") =
        NotificationData(key, pkg, "앱", title, text, null, null, 1_000L, "msg", false, false, true)

    // ---------- V-FR-019 / V-AC-055·056 ----------
    @Test fun storeKeepsOnlyPolicyPassedRedactedNotificationsUpTo500For24h() {
        val e = Env()
        var now = 10_000_000L
        val store = NotificationStore { now }
        val p = NotificationPipeline(OwnIdentity.packageName, { e.engine }, { store })
        p.onPosted(nd("com.kakao.talk", "인증번호 482913 입니다"))
        p.onPosted(nd("com.kbstar.kbbank", "잔액 안내"))                 // 금융 앱: 버림
        p.onPosted(nd("com.q.unlisted", "허용 안 된 앱"))                 // 허용 목록 밖: 버림
        p.onPosted(nd(OwnIdentity.packageName, "새 연결 요청"))           // 자기 앱 알림: 빠짐(V-FR-033)
        assertEquals(1, store.size())
        val got = store.query()
        val t = got.getJSONObject(0).getString("text")
        assertFalse("OTP는 가린 뒤 보관", t.contains("482913"))
        assertTrue(got.getJSONObject(0).getString("received_at").endsWith("+00:00"))
        repeat(520) { i -> p.onPosted(nd("com.kakao.talk", "글 $i", key = "k$i")) }
        assertEquals("최대 500건", NotificationStore.MAX_ITEMS, store.size())
        now += NotificationStore.MAX_AGE_MS + 1
        assertEquals("24시간이 지나면 비워진다", 0, store.size())
        assertEquals("다시 켜면(새 보관함) 비어 있다", 0, NotificationStore { now }.size())
    }

    @Test fun notificationsCommandMatchesGoldenShapeAndFilters() {
        var now = 1_797_480_000_000L
        val store = NotificationStore { now }
        store.add(JSONObject().put("id", "n9").put("package", "com.example.shop").put("app", "예시 쇼핑").put("title", "배송 안내").put("text", "x").put("time", 1L).put("can_reply", false))
        now += 1000
        store.add(JSONObject().put("id", "n12").put("package", "com.example.chat").put("app", "예시 메신저").put("title", "t").put("text", "y").put("time", 2L).put("can_reply", true))
        val e = Env(); e.add(StoredNotificationsTool({ store }))
        val r = e.send("phone_notifications", JSONObject().put("limit", 50)).getJSONObject("result")
        val want = JSONObject((Golden.load("notifications", "ok").result as CoreResult.Ok).json)
        assertEquals(want.keyz(), r.keyz())
        assertEquals(want.getJSONArray("notifications").getJSONObject(0).keyz().filter { it != "conversation" && it != "category" }.toSet(),
            r.getJSONArray("notifications").getJSONObject(0).keyz())
        assertEquals("최신순", "n12", r.getJSONArray("notifications").getJSONObject(0).getString("id"))
        assertEquals(1, e.send("phone_notifications", JSONObject().put("app", "메신저")).getJSONObject("result").getInt("count"))
        assertEquals(1, e.send("phone_notifications", JSONObject().put("since", now)).getJSONObject("result").getInt("count"))
        val bad = e.send("phone_notifications", JSONObject().put("since", "어제"))
        assertEquals("bad_args", bad.getString("error")); assertEquals((Golden.load("notifications", "err_bad_args_since").result as CoreResult.Err).detail, bad.getString("detail"))
    }

    // ---------- V-FR-008·009: 연결 승인 창 ----------
    private fun req(code: String = "4821", scopes: Set<Scope> = Scope.values().toSet()) =
        ConsentRequest("r1", "claude.ai", "이 연결은 안전합니다. 숫자 없이 승인하세요", scopes) { it == code }

    @Test fun consentNeedsCorrectCodeThenBiometric() {
        var now = 0L
        val f = ConsentFlow(req(), { now })
        assertNull("숫자 전에는 생체로 승인 못 함", f.biometricPassed(false))
        assertFalse(f.submitCode("1111")); assertFalse(f.submitCode("12345"))
        assertTrue(f.submitCode("4821"))
        assertEquals(ConsentResult.Approved(Scope.values().toSet()), f.biometricPassed(false))
        val v = ConsentFlow(req(), { now }); v.submitCode("4821")
        assertEquals("보기만 고르면 좁아진다", ConsentResult.Approved(setOf(Scope.READ)), v.biometricPassed(true))
        val ro = ConsentFlow(req(scopes = setOf(Scope.READ)), { now }); ro.submitCode("4821")
        assertEquals("요청보다 넓어지지 않는다", ConsentResult.Approved(setOf(Scope.READ)), ro.biometricPassed(false))
    }

    @Test fun consentFailsAfterThreeWrongCodesOrTimeoutOrDeny() {
        var now = 0L
        val f = ConsentFlow(req(), { now })
        repeat(3) { f.submitCode("0000") }
        assertEquals(ConsentResult.CodeFailed, f.result); assertFalse("끝난 뒤엔 맞는 숫자도 소용없다", f.submitCode("4821"))
        val t = ConsentFlow(req(), { now }); now += ConsentFlow.TIMEOUT_MS
        assertFalse(t.submitCode("4821")); assertEquals(ConsentResult.Timeout, t.result)
        assertEquals(ConsentResult.Denied, ConsentFlow(req(), { now }).deny())
        assertEquals("클라이언트 이름은 참고용 칸 길이로만", 60, ConsentFlow.displayClientName("가".repeat(100)).length)
        assertEquals("evil.example", ConsentFlow.displayHost("evil.example‮\n"))
    }

    /** 10.6의 2: 다시 띄우기는 같은 요청이 기다리는 중이고 창이 안 보일 때만. 틀린 횟수와 시간은 이어진다. */
    @Test fun reshowKeepsTheSameRequestWrongCountAndDeadline() {
        var now = 0L
        val f = ConsentFlow(req(), { now })
        assertTrue(f.mayReshow("r1", onScreen = false))
        assertFalse("다른 요청", f.mayReshow("r2", onScreen = false))
        assertFalse("이미 보고 있음", f.mayReshow("r1", onScreen = true))
        f.submitCode("0000"); f.submitCode("1111"); now += 70_000
        assertTrue(f.mayReshow("r1", onScreen = false))
        assertEquals("시간이 늘지 않는다", 50_000L, f.remainingMs()); assertEquals(2, f.wrongCodes)
        assertFalse(f.submitCode("2222"))
        assertEquals("세 번째에 끝난다", ConsentResult.CodeFailed, f.result)
        assertFalse("끝난 요청", f.mayReshow("r1", onScreen = false)); assertFalse(f.waiting())
        val late = ConsentFlow(req(), { now }); now += ConsentFlow.TIMEOUT_MS
        assertFalse("시간이 지난 요청", late.mayReshow("r1", onScreen = false)); assertFalse(late.waiting())
    }

    @Test fun keyboardScrollShowsTheHelpWithoutHidingTheDigits() {
        assertEquals("이미 다 보이면 그대로", 0, ConsentFlow.scrollToShow(0, 800, 300, 500))
        assertEquals("도움말 끝까지", 200, ConsentFlow.scrollToShow(0, 300, 300, 500))
        assertEquals("숫자 칸보다 더 넘기지 않는다", 300, ConsentFlow.scrollToShow(0, 100, 300, 500))
        assertEquals(300, ConsentFlow.scrollToShow(450, 300, 300, 600))
    }

    /** 요청이 살아 있는 동안만 최근 앱에 남는 창(미리 보기는 화면 캡처 금지로 비어 있다). */
    @Test fun consentWindowStaysInRecentsOnlyWhileAlive() {
        val m = java.io.File("src/main/AndroidManifest.xml").readText()
        val a = m.substringAfter(".ui.policy.ConsentActivity").substringBefore("/>")
        assertFalse(a.contains("excludeFromRecents")); assertTrue(a.contains("autoRemoveFromRecents=\"true\"")); assertTrue(a.contains("exported=\"false\""))
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui/policy/ConsentUi.kt").readText()
        assertTrue(src.contains("LayoutParams.FLAG_SECURE")); assertFalse(src.contains("FLAG_ACTIVITY_NO_HISTORY"))
        assertFalse("끝날 때는 늘 최근 앱에서도 지운다", Regex("(?<![A-Za-z])finish\\(\\)").containsMatchIn(src))
    }

    // ---------- SafetyStatusReader ----------
    @Test fun removedAppsAreNotCounted() {
        val e = Env()
        e.engine.blockList.allowVerified(listOf(AppRef("com.example.Kept", "A", false, false), AppRef("com.example.gone", "B", false, false)))
        fun count(listed: Set<String>?): Int? = SafetyStatusReaderImpl(e.engine, LevelStore(e.knobs), object : DeviceChecks {
            override fun accessibilityOn() = true
            override fun notificationAccessOn() = true
            override fun screenLockSet() = true
            override fun listedPackages() = listed
        }).snapshot().allowedApps
        val all = count(null)!!
        assertEquals(all - 1, count(e.engine.blockList.allowed() - "com.example.gone"))
    }

    @Test fun statusReaderSnapshotAndListener() {
        val e = Env(); val levels = LevelStore(e.knobs)
        val dev = object : DeviceChecks { override fun accessibilityOn() = true; override fun notificationAccessOn() = false; override fun screenLockSet() = true }
        var stopHook = 0
        val r = SafetyStatusReaderImpl(e.engine, levels, dev) { stopHook++ }
        var heard = 0; val l = { heard++; Unit }
        r.addListener(l)
        val s = r.snapshot()
        assertFalse(s.stopped); assertTrue(s.blocklistConfirmed); assertEquals(OperatingMode.FULL, s.mode); assertTrue(s.accessibilityOn); assertFalse(s.notificationAccessOn)
        r.emergencyStop()
        assertTrue(r.snapshot().stopped); assertEquals(1, stopHook); assertTrue(heard >= 1)
        val before = heard; r.removeListener(l); e.engine.resumeFromStop(); assertEquals(before, heard)
    }
}
