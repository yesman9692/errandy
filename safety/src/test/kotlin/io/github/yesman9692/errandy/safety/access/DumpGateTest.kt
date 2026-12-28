package io.github.yesman9692.errandy.safety.access

import io.github.yesman9692.errandy.safety.access.DumpGate.Result
import io.github.yesman9692.errandy.safety.access.DumpGate.W
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** alpha.6 재심사 2 M-9: SceneDump 알림 단추 경로 - 저장 순간의 판정과 수신기 노출. */
class DumpGateTest {
    private val own = "io.github.yesman9692.errandy"
    private val bank = "com.kebhana.hanapush"
    private fun app(pkg: String?, active: Boolean = false) = W(pkg, isApp = true, isSystemUi = false, active = active, focused = false, areaFraction = 1.0)
    private fun sysUi(active: Boolean, area: Double) = W("com.android.systemui", isApp = false, isSystemUi = true, active = active, focused = active, areaFraction = area)
    private fun decide(vararg w: W, handoff: Boolean = false, bad: Set<String> = emptySet()) = DumpGate.decide(w.toList(), own, handoff) { it in bad }

    @Test fun picksTheTopAppWindowEvenWhenSystemUiIsActiveButSmall() {
        // 활성 SystemUI 창이 앞에 있어도 저장 대상은 앱 창이다(작은 상태줄)
        assertEquals(Result.Ok(1), decide(sysUi(true, 0.05), app(bank, active = true)))
        assertEquals(Result.Ok(0), decide(app(bank), app("com.other")))
    }

    @Test fun refusesWhenTheShadeOrASystemWindowCoversHalfTheScreen() {
        assertEquals(Result.Refuse(DumpGate.COVERED), decide(sysUi(true, 0.9), app(bank)))
        assertEquals(Result.Refuse(DumpGate.COVERED), decide(sysUi(true, 0.5), app(bank, active = true)))
        assertTrue("덮지 않는(비활성) 시스템 UI는 거부 사유가 아니다", decide(sysUi(false, 0.9), app(bank, active = true)) is Result.Ok)
    }

    @Test fun neverPicksSystemUiImeOrOwnAppAsTheTopWindow() {
        val ime = W("com.samsung.android.honeyboard", isApp = false, isSystemUi = false, active = true, focused = true, areaFraction = 0.4)
        assertEquals(Result.Ok(2), decide(ime, app(own, active = true), app(bank)))
        assertEquals(Result.Refuse(DumpGate.NO_APP), decide(sysUi(false, 0.1), ime, app(own)))
    }

    @Test fun refusesWhenAnAppWindowHasUnknownPackage() {
        assertEquals(Result.Refuse(DumpGate.UNKNOWN_WINDOW), decide(app(null), app(bank, active = true)))
        assertTrue("가장자리 조각은 제외", decide(W(null, true, false, false, false, 0.02, sliver = true), app(bank, active = true)) is Result.Ok)
    }

    @Test fun refusesBlockedProtectedAndHandoffTurns() {
        assertEquals(Result.Refuse(DumpGate.BLOCKED), decide(app(bank, active = true), app("com.kbstar.kbbank"), bad = setOf("com.kbstar.kbbank")))
        assertEquals(Result.Refuse(DumpGate.HANDOFF), decide(app(bank, active = true), handoff = true))
    }

    // ---- 수신기 노출(소스·매니페스트 구조) ----
    @Test fun buttonReceiverIsAManifestReceiverNotExportedAndTargetedByComponent() {
        val manifest = File("src/debug/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("DumpLaterReceiver") && manifest.contains("android:exported=\"false\"") && !manifest.contains("intent-filter"))
        val code = File("src/debug/kotlin/io/github/yesman9692/errandy/safety/SceneDump.kt").readText()
        assertTrue("명시적 구성요소 PendingIntent", code.contains("Intent(ctx, DumpLaterReceiver::class.java)"))
        assertFalse("동적 등록한 알림 단추 수신기가 없다(API 33 미만에서 내보내지는 길)", code.contains("DEBUG_DUMP_SCENE_LATER") || code.contains("laterReceiver"))
        assertTrue("먼저 알림창을 닫는다", code.contains("GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE"))
        assertTrue("저장 순간에 거부하면 토스트", code.contains("R.string.dump_refused") && code.contains("DumpGate.decide"))
        assertTrue("adb 방송은 DUMP 권한", code.contains("\"android.permission.DUMP\""))
        // 공개판 매니페스트에는 이 수신기가 없다
        assertFalse(File("src/main/AndroidManifest.xml").readText().contains("DumpLaterReceiver"))
    }
}
