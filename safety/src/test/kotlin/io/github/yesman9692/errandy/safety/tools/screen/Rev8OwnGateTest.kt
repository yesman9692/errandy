package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.21 반려 재작업: H-1 자기 앱 입력 경로 공통 관문, M-5 가림 판정. */
class Rev8OwnGateTest {
    // ---------- H-1 ----------
    @Test fun fallbackTapOwnPackageRejectsDescendants() {
        val scroll = "scroll"; val checkbox = "masked-checkbox"
        val chain = listOf(checkbox, "row", scroll) // 그 점의 요소 사슬: 가린 줄 체크박스 -> 줄 -> 스크롤 영역
        assertFalse(FallbackTap.allowedFor(true, chain, checkbox, scroll)) // 자기 앱: 고른 노드(스크롤)의 하위는 거부
        assertTrue(FallbackTap.allowedFor(true, listOf(scroll), scroll, scroll)) // 고른 노드 자신이면 허용(그다음 requireOperable)
        assertTrue(FallbackTap.allowedFor(false, chain, checkbox, scroll)) // 다른 앱은 기존 규칙 그대로
    }

    @Test fun pathDenialRejectsAnyBadSamplePointSwipesIncluded() {
        assertNull(OwnRules.pathDenial(listOf(null, null, null)))
        assertEquals(OwnUi.SENSITIVE_REASON, OwnRules.pathDenial(listOf(null, OwnUi.SENSITIVE_REASON, null)))
        assertEquals(OwnUi.MASKED_REASON, OwnRules.pathDenial(listOf(null, null, null, null, OwnUi.MASKED_REASON)))
    }

    private val src: String by lazy { File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText(Charsets.UTF_8) }

    private fun body(startMarker: String): String {
        val i = src.indexOf(startMarker)
        assertTrue("함수를 찾지 못함: $startMarker", i >= 0)
        val next = src.indexOf("\n}\n", i)
        return src.substring(i, if (next < 0) src.length else next)
    }

    /** 모든 dispatchStroke 호출 앞에는 자기 앱 공통 관문(OwnGuard.requirePath)이 있어야 한다. */
    @Test fun everyStrokeSitePassesOwnPathGate() {
        val guarded = body("private suspend fun ToolCtx.guardedStroke(")
        val plain = body("private fun ToolCtx.plainStroke(")
        assertTrue(guarded.split("OwnGuard.requirePath(").size - 1 >= 2) // 승인 전·후
        assertTrue(plain.contains("OwnGuard.requirePath("))
        assertTrue(guarded.indexOf("OwnGuard.requirePath(") < guarded.indexOf("svc.dispatchStroke("))
        assertTrue(plain.indexOf("OwnGuard.requirePath(") < plain.indexOf("svc.dispatchStroke("))
        // dispatchStroke 호출 줄은 이 두 함수에만 있다
        val calls = Regex("""\.dispatchStroke\(""").findAll(src).count()
        assertEquals(2, calls)
        // 대체 누르기는 자기 앱이면 하위 요소를 거부하는 판정을 쓴다
        assertTrue(src.contains("FallbackTap.allowedFor(own,"))
    }

    // ---------- M-5 ----------
    @Test fun maskingDecision() {
        // F3: 가리는 것은 Errandy 자기 화면의 own_masked 줄뿐이다. 설정 화면의 막힌 앱 이름은 읽힌다
        assertTrue(NodeMasking.shouldMask(true, true))
        assertFalse(NodeMasking.shouldMask(true, false))
        assertFalse(NodeMasking.shouldMask(false, true)); assertFalse(NodeMasking.shouldMask(false, false))
        // 읽기와 사진 어느 쪽에도 막힌 앱 이름으로 가리는 길이 남아 있지 않다. 위젯 때문에 사진을 숨기는 것은 남는다
        val dir = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen")
        assertFalse(java.io.File(dir, "Snapshot.kt").readText().contains("blockedLabels"))
        val shot = java.io.File(dir, "ShotCore.kt").readText()
        assertFalse(shot.contains("BlockedLabels")); assertTrue(shot.contains("widgetShotHidden(scene)") && shot.contains("widgetShotHidden(after)"))
    }
}
