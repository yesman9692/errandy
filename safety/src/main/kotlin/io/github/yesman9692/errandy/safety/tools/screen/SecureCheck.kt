package io.github.yesman9692.errandy.safety.tools.screen

/**
 * FLAG_SECURE 화면 판정(alpha.6 A6-FR-026): API 30~33은 앱이 스크린샷을 막으면 그 부분이 순수 검정으로 찍힌다. 대상 영역을 [GRID]x[GRID] 격자로 표본해
 * (우리가 칠한 곳은 빼고) [THRESHOLD] 이상이 순수 검정이면 막힌 화면으로 본다. 어두운 화면(검은 바탕에 글자)은 순수 검정이 아닌 점이 있어 저장된다.
 * API 34+는 창 단위 촬영의 보안 창 오류로 가른다([windowErrorIsSecure]). 순수 함수 - 실제 폰에서 맞는지는 실기(V-6·V-7)다.
 */
object SecureCheck {
    const val GRID = 64
    const val THRESHOLD = 0.99
    /** 표본이 이보다 적으면(대부분 우리가 칠한 곳) 판정하지 않는다 - 막힌 화면으로 보지 않는다. */
    const val MIN_SAMPLES = 64

    /** 대상 영역([region] = l,t,r,b, 사진 픽셀)의 격자 점 가운데 [excluded]에 안 드는 점들의 색이 [THRESHOLD] 이상 순수 검정(RGB 0)이면 true. */
    fun isPureBlack(region: IntArray, excluded: List<IntArray>, pixel: (Int, Int) -> Int): Boolean {
        val w = region[2] - region[0]; val h = region[3] - region[1]
        if (w <= 0 || h <= 0) return false
        var total = 0; var black = 0
        for (gy in 0 until GRID) for (gx in 0 until GRID) {
            val x = region[0] + ((gx + 0.5) * w / GRID).toInt().coerceIn(0, w - 1)
            val y = region[1] + ((gy + 0.5) * h / GRID).toInt().coerceIn(0, h - 1)
            if (excluded.any { x >= it[0] && x < it[2] && y >= it[1] && y < it[3] }) continue
            total++
            if (pixel(x, y) and 0x00FFFFFF == 0) black++
        }
        return total >= MIN_SAMPLES && black.toDouble() / total >= THRESHOLD
    }

    /** API 34+ `takeScreenshotOfWindow`의 실패 코드가 보안 창인가(`AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` = 6). */
    fun windowErrorIsSecure(errorCode: Int): Boolean = errorCode == 6
}
