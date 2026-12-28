package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.WindowInfo
import io.github.yesman9692.errandy.safety.tools.HandoffTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * alpha.6 M6 화면 저장 `capture`(A6-FR-020~032, A6-AC-020~030). 이 JVM 시험이 확인하는 것은 **정책 관문(읽기 전용·넘겨주기·스크린샷 끔·막힌 앱·속도 제한)·작업당 장수·소스 구조**다.
 * 실제로 찍어 갤러리에 저장되는 길(접근성 서비스·MediaStore)은 가짜로 흉내 낼 수 없어 **실기 필요**(V-5~V-9): 숨김 완료 확인·찍은 뒤 재판정·FLAG_SECURE·알림 3초.
 */
class CaptureToolTest {
    @Before @After fun reset() { CaptureLedger.reset() }

    private fun env(): Pair<Env, FakeTool> {
        val e = Env(); e.probe.wins = listOf(WindowInfo("com.kakao.talk")); e.probe.fg = "com.kakao.talk"
        e.bl.allowVerified(listOf(io.github.yesman9692.errandy.safety.policy.AppRef("com.kakao.talk", "카톡", false, false)))
        return e to e.add(FakeTool("phone_capture", Tier.SIDE, Risk.READ))
    }
    private fun err(r: JSONObject) = r.optString("error")

    @Test fun A6_AC021_readOnlyModeRefusesCapture() {
        val (e, t) = env(); e.store.putString("knob.k30", "read_only")
        assertEquals(ErrorCodes.READ_ONLY_MODE, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun A6_AC011_pendingWhileAHandoffIsActive() {
        val (e, t) = env(); e.add(HandoffTool(e.engine))
        e.engine.beginCommand("A"); e.engine.handoff.start("A", "A", "confirm", "맞나요?", emptyList())
        assertEquals(ErrorCodes.HANDOFF_PENDING, err(e.send("capture", ch = "A"))); assertEquals(0, t.ran)
    }

    @Test fun screenshotOffSettingRefusesCaptureToo() {
        val (e, t) = env(); e.store.putString("knob.k9", "off")
        val r = e.send("capture", ch = "A")
        assertEquals(ErrorCodes.DENIED_BY_POLICY, err(r)); assertEquals(0, t.ran)
    }

    @Test fun A6_AC022_blockedAppInFrontGivesHiddenScreenAndNothingRuns() {
        val (e, t) = env(); e.probe.wins = listOf(WindowInfo("com.kbstar.kbbank"))
        val r = e.send("capture", ch = "A")
        // 읽기 도구와 같이 "정상 결과 + hidden_screen 표식"으로 답한다(:mcp가 안내로 바꾼다)
        assertTrue(r.toString(), r.optBoolean("ok") && r.getJSONObject("result").optBoolean("hidden_screen") || err(r) == ErrorCodes.HIDDEN_SCREEN); assertEquals(0, t.ran)
    }

    @Test fun okWhenAllowedAppIsFront() {
        val (e, t) = env()
        assertTrue(e.send("capture", ch = "A").optBoolean("ok")); assertEquals(1, t.ran)
    }

    @Test fun A6_AC028_tenPerTaskThenRateLimitedAndFinishResets() {
        repeat(CaptureLedger.MAX_PER_TASK) { assertTrue(CaptureLedger.canTake()); CaptureLedger.saved() }
        assertFalse("11번째", CaptureLedger.canTake())
        CaptureLedger.reset()
        assertTrue(CaptureLedger.canTake()); assertEquals(0, CaptureLedger.used())
    }

    // ---- 소스 구조(JVM으로 못 도는 부분의 증거) ----
    private val dir = File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen")

    @Test fun A6_FR023_bothToolsShareTheSameJudgementCode() {
        val shot = File(dir, "ScreenTools.kt").readText(); val cap = File(dir, "CaptureTool.kt").readText()
        assertTrue(shot.contains("shootMasked(c, name, ScreenAction.SCREENSHOT)")); assertTrue(cap.contains("shootMasked(c, name, ScreenAction.CAPTURE)"))
        assertEquals("찍기 전·후 판정 코드는 ShotCore 한 곳", 1, Regex("class ShotOutcome|fun shootMasked").findAll(File(dir, "ShotCore.kt").readText()).count { it.value == "fun shootMasked" })
        // phone_screen mode=image 쪽에는 판정 코드를 되풀이하지 않는다
        assertFalse(shot.contains("widgetShotHidden(after)"))
    }

    @Test fun A6_FR024_takesOnlyAfterHideIsConfirmedAndSavesOnlyAfterSecureCheck() {
        val cap = File(dir, "CaptureTool.kt").readText()
        assertTrue("500ms 안에 알림이 없으면 찍지 않는다", cap.contains("captureHiddenAwait(500)") && cap.contains("if (hidden) { Thread.sleep(150); c.svc.takeBitmap() } else null"))
        assertTrue("저장은 보안 판정 뒤", cap.indexOf("SecureCheck.isPureBlack") in 1 until cap.indexOf("GallerySaver.save"))
        assertTrue("사진은 응답에 싣지 않는다", !cap.contains("data_b64") && !cap.contains("image/jpeg"))
        assertTrue("저장 실패 코드", cap.contains("could not save to the gallery"))
    }

    @Test fun capturePassesAnArgsCheckAndNewAndroidPermissionsAreNotNeeded() {
        val manifest = File("src/main/AndroidManifest.xml")
        val text = if (manifest.exists()) manifest.readText() else ""
        assertFalse(text.contains("READ_MEDIA_IMAGES") || text.contains("WRITE_EXTERNAL_STORAGE"))
        assertTrue(File(dir, "CaptureTool.kt").readText().contains("capture takes no arguments"))
    }
}
