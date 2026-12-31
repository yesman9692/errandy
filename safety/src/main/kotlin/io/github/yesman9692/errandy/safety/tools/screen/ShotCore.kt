package io.github.yesman9692.errandy.safety.tools.screen

import android.graphics.Bitmap
import android.graphics.Rect
import io.github.yesman9692.errandy.contracts.DenyCauses
import io.github.yesman9692.errandy.safety.R
import org.json.JSONObject

/**
 * 화면 사진 한 장을 찍는 공통 길(alpha.6 5.5): `phone_screen mode=image`([ScreenshotTool])와 `phone_navigate action=capture`([CaptureTool])가 **같은 판정 코드**를 쓴다(A6-FR-023).
 * 찍기 전 관문(차단·보호·모르는 창·위젯·가린 줄·알림 배너) -> 오버레이 숨김 + 촬영([hideAndTake]) -> 찍은 뒤 재판정 -> Claude 앱·우리 앱·키보드 칠하기 -> 분할 자르기.
 * 크기 줄이기·JPEG·PNG는 부른 쪽이 한다.
 */
internal sealed class ShotOutcome {
    /** 가려진 화면: 사진을 버렸다. [cause]가 null이면 관문이 정한 이유([ToolCtx.hiddenCause])를 쓴다. */
    class Hidden(val cause: String?, val brief: Boolean = false) : ShotOutcome()
    /** 읽을 앱 화면이 Claude 앱뿐이라 사진 대신 안내를 돌려준다(그대로 도구 결과). */
    class Direct(val json: JSONObject) : ShotOutcome()
    /**
     * 칠하고 자른 사진. [excluded]는 우리가 검게 칠한 사각형(사진 좌표) - FLAG_SECURE 표본에서 빼야 한다. [scene]은 찍기 전 장면.
     */
    class Ok(val bitmap: Bitmap, val scene: Scene, val maskedInfo: JSONObject, val cropArr: IntArray, val excluded: List<IntArray>, val cropped: Boolean) : ShotOutcome()
}

/** [hideAndTake]는 작은 창 등을 숨기고 한 장 찍은 뒤 되돌린다(못 찍으면 null). 호출한 쪽이 숨기는 방법(고정 150ms 대기 / 숨김 완료 확인)을 정한다. */
internal suspend fun shootMasked(c: ToolCtx, toolName: String, action: ScreenAction, hideAndTake: () -> Bitmap?): ShotOutcome {
        val scene = c.settledScene()
        if (c.authorize(Auth(action, toolName, scene, scene.primaryPackage, c.texts.get(R.string.safety_sum_screenshot)))) {
            // 가린 까닭이 "방금 온 알림" 하나뿐일 때만 잠깐이라고 알린다. 다른 까닭이 함께 있으면 지금처럼 답한다
            val brief = c.hiddenCause == DenyCauses.POLICY && recentNoticeOnly(c.notices) && !scene.unknownOverlay && !c.widgetShotHidden(scene) && !maskedLinesShown(c, scene)
            io.github.yesman9692.errandy.safety.StepDiag.mark("shot_hidden_gate cause=${c.hiddenCause} recentNotice=${c.notices.blockedRecently(SCREENSHOT_NOTICE_WINDOW_MS)} listener=${c.notices.listenerConnected()}")
            return ShotOutcome.Hidden(null, brief)
        }
        if (scene.unknownOverlay) return ShotOutcome.Hidden(DenyCauses.UNKNOWN_WINDOW) // L-28: 패키지를 모르는 앱 아닌 창이 있으면 사진에 뭐가 찍힐지 모른다
        if (scene.targets.isEmpty()) {
            if (scene.claudeOnly) return ShotOutcome.Direct(claudeAppForeground { c.openableLast(it) })
            throw ToolException(ErrorCode.NO_TARGET, "There is no app screen to capture (the Claude app screen is not captured)")
        }
        if (c.widgetShotHidden(scene)) return ShotOutcome.Hidden(DenyCauses.POLICY).also { io.github.yesman9692.errandy.safety.StepDiag.mark("shot_hidden_widget") } // H-3·M-18: 런처·엣지 창이 보이는데 차단 앱 위젯 제공자가 있거나 확인 못 하면 사진에 잔액이 찍힐 수 있다
        if (maskedLinesShown(c, scene)) return ShotOutcome.Hidden(DenyCauses.POLICY).also { io.github.yesman9692.errandy.safety.StepDiag.mark("shot_hidden_masked") } // 0.2.21 M-5: 읽기에서 가리는 줄(설정 화면의 차단 앱 이름)이 사진에는 그대로 찍힌다
        val imeBeforePaint = c.svc.imePaint()
        val imeBefore = imeBeforePaint.first
        val imeUnknownBefore = imeBeforePaint.second // 0.2.8 L-11: 찍기 전의 키보드 영역도 칠한다(찍는 사이 키보드가 사라져도 사진에는 찍혔을 수 있다)
        val bmp: Bitmap? = hideAndTake()
        if (bmp == null) throw ToolException(ErrorCode.SCREENSHOT_FAILED)
        // 찍는 사이 차단 앱이 나타났을 수 있다: 다시 확인해서 그렇다면 사진을 버린다
        val after = c.scene()
        if (after.unknownApp || after.visiblePackages.any { c.policy.isBlockedPackage(it) } || after.protectedHit ||
            after.recentsScreen || after.unknownOverlay || c.widgetShotHidden(after) || maskedLinesShown(c, after) || noticeHides(after, c.notices) || c.notices.blockedRecently(SCREENSHOT_NOTICE_WINDOW_MS)
        ) {
            io.github.yesman9692.errandy.safety.StepDiag.mark("shot_hidden_after unknownApp=${after.unknownApp} overlay=${after.unknownOverlay}")
            val cause = SceneCause.of(after, c.policy::isBlockedPackage, c.notices).let { if (it == DenyCauses.POLICY && after.recentsScreen) DenyCauses.RECENTS_PHOTO else it }
            // 모르는 창만 걸렸으면 찍기 전 확인과 같은 까닭(unknown_window)을 알린다. 가리는 것은 그대로다
            val onlyOverlay = cause == DenyCauses.POLICY && after.unknownOverlay && !c.widgetShotHidden(after) && !maskedLinesShown(c, after) &&
                !c.notices.blockedRecently(SCREENSHOT_NOTICE_WINDOW_MS)
            val brief = cause == DenyCauses.POLICY && recentNoticeOnly(c.notices) && !after.unknownOverlay && !c.widgetShotHidden(after) && !maskedLinesShown(c, after)
            return ShotOutcome.Hidden(if (onlyOverlay) DenyCauses.UNKNOWN_WINDOW else cause, brief)
        }

        // 0.2.7 C-1·M-2: Claude 앱·우리 앱 창(팝업 포함)과 키보드 영역을 검게 칠한다. 칠한 뒤에 자르므로 합친 사각형이 Claude 칸을 덮어도 새지 않는다.
        // 0.2.8 M-10: 좌표 환산은 사진이 찍는 실제 화면 크기(displayMetrics 아님)로, 사각형마다 24px 여유를 둔다. 분할 자르기도 같은 크기를 쓴다.
        val (dw, dh) = c.svc.realDisplaySize()
        // 0.2.21: 허용된 자기 앱 화면은 칠하지 않는다(승인 창 등 허용되지 않은 자기 앱 창은 그대로 칠한다)
        val maskWins = scene.wins.map { w -> (if (scene.isOwnAllowed(w)) null else w.pkg) to Box(w.bounds.left, w.bounds.top, w.bounds.right, w.bounds.bottom) } +
            after.wins.map { w -> (if (after.isOwnAllowed(w)) null else w.pkg) to Box(w.bounds.left, w.bounds.top, w.bounds.right, w.bounds.bottom) }
        val imeNow = c.svc.imePaint()
        val maskIme = imeBefore + imeNow.first
        val masks = ShotMask.scale(ShotMask.maskBoxes(maskWins, maskIme), dw, dh, bmp.width, bmp.height, ShotMask.PAD_PX)
        // 진단(0.2.12): 무엇을 몇 개 칠했는지(개수만, 이름·영역 없음) - 칠하기가 과하거나 모자랄 때 어느 쪽인지 알려 준다
        val maskedInfo = JSONObject()
            .put("claude", maskWins.map { it.first }.count { ClaudeApp.isClaude(it) })
            .put("own", maskWins.map { it.first }.count { it == SystemProtection.OWN_PACKAGE })
            .put("keyboard", maskIme.distinct().size)
            .put("keyboard_unknown", imeNow.second || imeUnknownBefore)
        val painted = if (masks.isEmpty()) bmp else {
            val m = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: throw ToolException(ErrorCode.SCREENSHOT_FAILED)
            val cv = android.graphics.Canvas(m)
            val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; style = android.graphics.Paint.Style.FILL }
            masks.forEach { cv.drawRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(), paint) }
            m
        }
        var shot = painted
        var offL = 0; var offT = 0
        // 사진이 덮는 화면 좌표 사각형(13번 좌표 틀) - 변환할 때와 같은 식(ShotFrames.cropOf, 리뷰 M-2)
        val split = scene.appWins.size > scene.targets.size
        val cropArr = ShotFrames.cropOf(split, scene.targets.map { intArrayOf(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }, dw, dh)
        // 분할 화면에서 Claude 앱 쪽은 잘라 낸다
        if (split) {
            val u = Rect(scene.targets[0].bounds)
            scene.targets.drop(1).forEach { u.union(it.bounds) }
            val sx = bmp.width.toFloat() / dw
            val sy = bmp.height.toFloat() / dh
            val l = (u.left * sx).toInt().coerceIn(0, bmp.width - 1)
            val t = (u.top * sy).toInt().coerceIn(0, bmp.height - 1)
            val w = ((u.width() * sx).toInt()).coerceIn(1, bmp.width - l)
            val h = ((u.height() * sy).toInt()).coerceIn(1, bmp.height - t)
            shot = Bitmap.createBitmap(painted, l, t, w, h)
            offL = l; offT = t
        }
        val excluded = masks.map { intArrayOf(it.left - offL, it.top - offT, it.right - offL, it.bottom - offT) }
        return ShotOutcome.Ok(shot, scene, maskedInfo, cropArr, excluded, split)
}
