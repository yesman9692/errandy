package io.github.yesman9692.errandy.safety.alpha5

import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.FakeTool
import io.github.yesman9692.errandy.safety.policy.PlanGrant
import io.github.yesman9692.errandy.safety.policy.PlanSpec
import io.github.yesman9692.errandy.safety.text.Raw
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.screen.ScreenAction
import io.github.yesman9692.errandy.safety.tools.screen.ShotFrame
import io.github.yesman9692.errandy.safety.tools.screen.ShotFrames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** alpha.5 13번: 사진 좌표(A5-AC-019·020). */
class Alpha5CoordsRetryTest {
    @After fun clear() { ShotFrames.clearForTest() }

    // ───────── 좌표 변환 ─────────
    private val full = ShotFrame(0, 0, 1440, 3120, 1080, 2340, 1440, 3120, 0, takenAtMs = 1_000)
    private val split = ShotFrame(0, 1600, 1440, 3120, 1080, 1140, 1440, 3120, 0, takenAtMs = 1_000)
    private fun conv(f: ShotFrame?, x: Int, y: Int, now: Long = 2_000, dw: Int = 1440, dh: Int = 3120, rot: Int = 0) = ShotFrames.convert(f, x, y, now, dw, dh, rot)

    @Test fun `AC-019 자르지 않은 사진 540,1170은 화면 720,1560 - 자른 사진 0,0은 0,1600`() {
        assertEquals(ShotFrames.Conv.Ok(720, 1560), conv(full, 540, 1170))
        assertEquals(ShotFrames.Conv.Ok(0, 1600), conv(split, 0, 0))
        assertEquals(ShotFrames.Conv.Ok(0, 0), conv(full, 0, 0))
        val edge = conv(full, 1079, 2339) as ShotFrames.Conv.Ok
        assertTrue("끝 픽셀은 화면 안에 머문다: ${edge.x},${edge.y}", edge.x in 1438..1439 && edge.y in 3118..3119)
        // 분할 화면의 가운데: 540/1080 -> 720, 570/1140 -> 1600 + 760
        assertEquals(ShotFrames.Conv.Ok(720, 2360), conv(split, 540, 570))
    }

    @Test fun `AC-020 사진 없음·10분 지남·크기나 회전 바뀜·사진 밖·다른 연결 기기의 사진은 거부`() {
        assertTrue(conv(null, 1, 1) is ShotFrames.Conv.Bad)
        assertTrue("10분 + 1ms", conv(full, 1, 1, now = 1_000 + 600_001) is ShotFrames.Conv.Bad)
        assertTrue("10분 이내", conv(full, 1, 1, now = 1_000 + 600_000) is ShotFrames.Conv.Ok)
        assertTrue("시계가 거꾸로 감", conv(full, 1, 1, now = 500) is ShotFrames.Conv.Bad)
        assertTrue("가로로 돌림", conv(full, 1, 1, dw = 3120, dh = 1440, rot = 1) is ShotFrames.Conv.Bad)
        assertTrue("180도 회전(크기는 같다)", conv(full, 1, 1, rot = 2) is ShotFrames.Conv.Bad)
        assertTrue("x가 사진 폭 이상", conv(full, 1080, 5) is ShotFrames.Conv.Bad)
        assertTrue("y가 사진 높이 이상", conv(full, 5, 2340) is ShotFrames.Conv.Bad)
        assertTrue(conv(full, -1, 5) is ShotFrames.Conv.Bad); assertTrue(conv(full, 5, -1) is ShotFrames.Conv.Bad)
        assertTrue("깨진 틀", conv(ShotFrame(10, 10, 10, 10, 1080, 2340, 1440, 3120, 0, 1_000), 1, 1) is ShotFrames.Conv.Bad)
        ShotFrames.put("기기A", full)
        assertEquals(full, ShotFrames.get("기기A")); assertNull("다른 연결 기기의 사진은 쓰지 않는다", ShotFrames.get("기기B"))
        assertTrue(conv(ShotFrames.get("기기B"), 1, 1) is ShotFrames.Conv.Bad)
    }

    @Test fun `M-2 분할 화면 칸 경계가 바뀌었으면 사진 좌표를 거부한다 - 같으면 통과`() {
        val c = intArrayOf(0, 1600, 1440, 3120)
        assertEquals(ShotFrames.Conv.Ok(720, 2360), ShotFrames.convert(split, 540, 570, 2_000, 1440, 3120, 0, c))
        for (changed in listOf(intArrayOf(0, 1400, 1440, 3120), intArrayOf(0, 1600, 1440, 3000), intArrayOf(0, 0, 1440, 1500), intArrayOf(0, 0, 1440, 3120))) {
            val r = ShotFrames.convert(split, 540, 570, 2_000, 1440, 3120, 0, changed)
            assertTrue("칸이 바뀜 ${changed.toList()}: $r", r is ShotFrames.Conv.Bad && (r as ShotFrames.Conv.Bad).why.contains("split-screen layout changed"))
        }
        // 자르지 않은 사진: 지금 분할로 바뀌었으면 거부, 전체 화면 그대로면 통과
        assertTrue(ShotFrames.convert(full, 1, 1, 2_000, 1440, 3120, 0, c) is ShotFrames.Conv.Bad)
        assertTrue(ShotFrames.convert(full, 1, 1, 2_000, 1440, 3120, 0, intArrayOf(0, 0, 1440, 3120)) is ShotFrames.Conv.Ok)
        // 같은 식: 분할이면 대상 창의 합집합(화면 밖은 안으로), 아니면 화면 전체
        assertEquals(listOf(0, 1600, 1440, 3120), ShotFrames.cropOf(true, listOf(intArrayOf(0, 1600, 720, 3120), intArrayOf(720, 1700, 1440, 3200)), 1440, 3120).toList())
        assertEquals(listOf(0, 0, 1440, 3120), ShotFrames.cropOf(false, listOf(intArrayOf(0, 1600, 720, 3120)), 1440, 3120).toList())
    }

    @Test fun `L-7 창구 식별자가 없는 연결은 사진 틀을 저장하지 않고 쓰지도 못한다`() {
        ShotFrames.put("", full); assertNull(ShotFrames.get(""))
        assertTrue(conv(ShotFrames.get(""), 1, 1) is ShotFrames.Conv.Bad)
        ShotFrames.put("기기A", full); assertEquals(full, ShotFrames.get("기기A"))
    }

    @Test fun `틀은 연결 기기마다 마지막 한 장만 기억하고 개수 상한이 있다`() {
        for (i in 1..40) ShotFrames.put("c$i", full.copy(takenAtMs = i.toLong()))
        assertNull(ShotFrames.get("c1")); assertEquals(40L, ShotFrames.get("c40")!!.takenAtMs)
        ShotFrames.put("c40", full.copy(takenAtMs = 99)); assertEquals(99L, ShotFrames.get("c40")!!.takenAtMs)
    }

    @Test fun `버전 20 - 눌렀는데 안 바뀌어도 앱이 같은 자리를 다시 누르지 않는다(라디오 포함)`() {
        val code = io.github.yesman9692.errandy.contracts.testing.I18nChecks.stripKotlinComments(
            File("src/main/kotlin/io/github/yesman9692/errandy/safety/tools/screen/ScreenTools.kt").readText())
        assertFalse(code.contains("center_tap")); assertFalse(code.contains("retryCenterIfUnchanged")); assertFalse(code.contains("\"retried\""))
        // 번호·글자 누르기에서 첫 누르기 뒤 요소를 누르는 호출은 [첫 누르기]의 한 번(ACTION_CLICK 실패 때만 좌표)뿐이다
        val tap = code.substringAfter("val ok = if (long) activated.performAction").substringBefore("return out")
        assertEquals(1, Regex("tapCenter[(]").findAll(tap).count())
    }
}
