package io.github.yesman9692.errandy.safety.overlay

/** 작은 창이 붙는 쪽. */
enum class DockSide { LEFT, RIGHT }

/** 기억하는 값(A6-FR-082): 쪽·높이(화면 높이에 대한 비율)·숨김 여부. 화면 모양 값이지 안전 설정이 아니다. */
data class DockState(val side: DockSide = DockSide.LEFT, val yFrac: Float = DockRules.DEFAULT_Y_FRAC, val hidden: Boolean = false)

/**
 * 작은 창 치우기·꺼내기의 순수 규칙(docs/spec-alpha6.md 3.6·5.5a, A6-FR-080~086). 안드로이드 클래스 없이 시험한다. 길이는 dp, 좌표는 화면 픽셀.
 */
object DockRules {
    const val HANDLE_W_DP = 12
    const val HANDLE_H_DP = 56
    /** 누를 수 있는 영역은 안쪽으로 이만큼 넓힌다(보이는 폭은 12dp 그대로). */
    const val HIT_INWARD_DP = 48
    /** 창 가로의 이 비율 이상이 화면 밖으로 나가 있으면 숨긴다. */
    const val HIDE_FRACTION = 0.5
    /** 손잡이를 안쪽으로 이만큼 넘게 끌면 나온다. */
    const val PULL_OUT_DP = 24
    /** 나올 때 가장자리에서 안쪽으로 이만큼 띄운다. */
    const val INSET_DP = 12
    const val DEFAULT_Y_FRAC = 0.1f
    /** 주의 상태(막힘·일시정지·정지됨): 0.5초 간격으로 세 번 깜빡이고 그 뒤 주황을 유지한다. */
    const val BLINK_INTERVAL_MS = 500L
    const val ALERT_BLINKS = 3
    /** 숨긴 채 작업이 시작되면 두 번 깜빡인다(작업 중임을 알림, A6-FR-083). */
    const val START_BLINKS = 2

    /** 놓은 자리가 숨김 조건이면 그 쪽, 아니면 null. [leftPx]는 창 왼쪽 가장자리(화면 밖이면 음수), [widthPx]는 창 폭. */
    fun dockSideOnDrop(leftPx: Int, widthPx: Int, screenWidthPx: Int): DockSide? {
        if (widthPx <= 0 || screenWidthPx <= 0) return null
        val outLeft = maxOf(0, -leftPx)
        val outRight = maxOf(0, leftPx + widthPx - screenWidthPx)
        return when {
            outLeft >= widthPx * HIDE_FRACTION && outLeft >= outRight -> DockSide.LEFT
            outRight >= widthPx * HIDE_FRACTION -> DockSide.RIGHT
            else -> null
        }
    }

    /** 손잡이를 안쪽으로 끌었나: [dxPx] = 손가락이 시작점에서 가로로 움직인 거리(오른쪽 +). 왼쪽 손잡이는 +, 오른쪽 손잡이는 −가 안쪽이다. */
    fun pulledOut(side: DockSide, dxPx: Float, density: Float): Boolean {
        val inward = if (side == DockSide.LEFT) dxPx else -dxPx
        return inward > PULL_OUT_DP * density
    }

    /** 높이 비율 -> 화면 높이 기준 위쪽 좌표. 손잡이가 화면 밖으로 나가지 않게 당긴다. */
    fun topFor(yFrac: Float, screenHeightPx: Int, handleHeightPx: Int): Int {
        val maxTop = (screenHeightPx - handleHeightPx).coerceAtLeast(0)
        return (yFrac * screenHeightPx).toInt().coerceIn(0, maxTop)
    }

    fun yFracOf(topPx: Int, screenHeightPx: Int): Float = if (screenHeightPx <= 0) DEFAULT_Y_FRAC else (topPx.toFloat() / screenHeightPx).coerceIn(0f, 1f)

    /** 나온 작은 창의 왼쪽 위치: 가장자리 [INSET_DP] 안쪽. */
    fun restoredLeft(side: DockSide, widthPx: Int, screenWidthPx: Int, density: Float): Int {
        val inset = (INSET_DP * density).toInt()
        return if (side == DockSide.LEFT) inset else (screenWidthPx - widthPx - inset).coerceAtLeast(0)
    }

    /** 손잡이 창(누르는 영역 포함)의 왼쪽 위치: 왼쪽이면 0, 오른쪽이면 화면 오른쪽 끝에 붙는다. */
    fun handleLeft(side: DockSide, screenWidthPx: Int, handleWidthPx: Int): Int = if (side == DockSide.LEFT) 0 else (screenWidthPx - handleWidthPx).coerceAtLeast(0)

    fun handleWidthPx(density: Float): Int = ((HANDLE_W_DP + HIT_INWARD_DP) * density).toInt()
    fun handleHeightPx(density: Float): Int = (HANDLE_H_DP * density).toInt()

    /** 주의가 필요한 상태(막힘·일시정지·정지됨, D-7)인가. 일하는 중·생각 중·답 기다림은 손잡이 색을 바꾸지 않는다. */
    fun needsAttention(blocked: Boolean, paused: Boolean, stopped: Boolean, error: Boolean = false): Boolean = blocked || paused || stopped || error

    /** 주의 상태가 시작된 뒤 [elapsedMs]에 손잡이가 주황으로 보이나(깜빡이는 동안 번갈아, 끝나면 계속 주황). 처음은 켜짐. */
    fun alertVisible(elapsedMs: Long): Boolean {
        val phase = (elapsedMs / BLINK_INTERVAL_MS).toInt()
        return if (phase >= ALERT_BLINKS * 2) true else phase % 2 == 0
    }

    /** 숨긴 채 시작할 때 손잡이가 보이는지(두 번 깜빡: 켜-꺼-켜-꺼 뒤 평소 모양). */
    fun startBlinkVisible(elapsedMs: Long): Boolean {
        val phase = (elapsedMs / BLINK_INTERVAL_MS).toInt()
        return if (phase >= START_BLINKS * 2) true else phase % 2 == 0
    }
}

/** 기억 저장소의 최소 꼴(시험은 메모리, 실제는 SharedPreferences). */
interface DockPrefs {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

/** 쪽·높이·숨김 여부를 `overlay_dock` 아래 세 값으로 기억한다(A6-FR-082). 깨진 값은 기본값으로 읽는다. */
class OverlayDockStore(private val prefs: DockPrefs) {
    fun load(): DockState {
        val side = if (prefs.getString(K_SIDE) == "right") DockSide.RIGHT else DockSide.LEFT
        val y = prefs.getString(K_Y)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: DockRules.DEFAULT_Y_FRAC
        val hidden = prefs.getString(K_HIDDEN) == "1"
        return DockState(side, y, hidden)
    }

    fun save(s: DockState) {
        prefs.putString(K_SIDE, if (s.side == DockSide.RIGHT) "right" else "left")
        prefs.putString(K_Y, s.yFrac.coerceIn(0f, 1f).toString())
        prefs.putString(K_HIDDEN, if (s.hidden) "1" else "0")
    }

    companion object {
        const val K_SIDE = "overlay_dock.side"
        const val K_Y = "overlay_dock.y_frac"
        const val K_HIDDEN = "overlay_dock.hidden"
    }
}

/** 안드로이드 구현: 앱 전용 SharedPreferences(`overlay_dock`). 화면 모양 값뿐이라 안전 설정 저장소와 따로 둔다. */
internal class SharedPrefsDockPrefs(ctx: android.content.Context) : DockPrefs {
    private val sp = ctx.getSharedPreferences("overlay_dock", android.content.Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
}
