package io.github.yesman9692.errandy.safety.tools.screen

import android.os.Build
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.overlay.WorkSession
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/** 작업당 화면 저장 장수(alpha.6 A6-FR-029). `phone_finish`나 새 작업이 시작되면 0으로 돌아간다. */
object CaptureLedger {
    const val MAX_PER_TASK = 10
    private val count = AtomicInteger(0)
    fun used(): Int = count.get()
    /** 한 장을 더 저장해도 되나. */
    fun canTake(): Boolean = count.get() < MAX_PER_TASK
    fun saved() { count.incrementAndGet() }
    fun reset() { count.set(0) }
}

/**
 * `phone_navigate action=capture`(내부 명령 `capture`, alpha.6 5.5): 지금 화면을 폰이 직접 찍어 갤러리 `Pictures/Errandy`에 PNG로 저장한다. 사진은 Claude에게 보내지 않는다.
 * 관문은 `phone_screen mode=image`와 같은 코드([shootMasked])다. 숨김 완료를 확인한 뒤 찍고(500ms 안에 알림이 없으면 `screenshot_failed`), FLAG_SECURE면 저장하지 않는다(`capture_blocked`).
 */
class CaptureTool : ScreenTool("phone_capture", operating = false) {
    /** 시험이 갈아 끼우는 저장소(기본: MediaStore). */
    internal var storeFor: (ToolCtx) -> GalleryStore = { MediaStoreGallery(it.svc.contentResolver) }

    override suspend fun exec(c: ToolCtx, args: JSONObject): JSONObject {
        if (args.length() > 0) throw ToolException(ErrorCode.BAD_ARGS, "capture takes no arguments")
        // 작업당 10장(A6-FR-029): 찍기 전에 센다 - 남은 장수가 없으면 화면도 건드리지 않는다
        if (!CaptureLedger.canTake()) throw ToolException(ErrorCodes.RATE_LIMITED, "capture limit for this task")
        val res = when (val r = shootMasked(c, name, ScreenAction.CAPTURE) {
            // 숨김이 실제로 끝났다는 알림을 메인 스레드에서 받은 뒤에 찍는다(500ms 안에 없으면 찍지 않는다, A6-FR-024)
            val hidden = WorkSession.captureHiddenAwait(500)
            // 숨김을 바꿨다고 알린 순간에는 아직 새 화면이 그려지기 전일 수 있다: phone_screen mode=image와 같은 150ms를 더 기다린 뒤 찍는다
            try { if (hidden) { Thread.sleep(150); c.svc.takeBitmap() } else null } finally { WorkSession.captureHidden(false) }
        }) {
            is ShotOutcome.Hidden -> return (if (r.cause == null) hidden(c) else hidden(c, r.cause, r.apps)).apply { if (r.brief) put(RETRY_SOON, true) }
            is ShotOutcome.Direct -> return r.json
            is ShotOutcome.Ok -> r
        }
        val bmp = res.bitmap
        // FLAG_SECURE(A6-FR-026): API 34+는 창 단위 촬영의 보안 창 오류, 그 아래(와 보조로 34+도)는 대상 영역 표본이 순수 검정
        val secure = (Build.VERSION.SDK_INT >= 34 && windowSecure(c, res)) ||
            SecureCheck.isPureBlack(intArrayOf(0, 0, bmp.width, bmp.height), res.excluded) { x, y -> bmp.getPixel(x, y) }
        if (secure) throw ToolException(ErrorCodes.CAPTURE_BLOCKED)
        val bos = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        val file = GallerySaver.fileName(System.currentTimeMillis())
        when (GallerySaver.save(storeFor(c), bos.toByteArray(), file)) {
            is GallerySaver.Result.Saved -> {}
            GallerySaver.Result.Failed -> throw ToolException(ErrorCodes.TOOL_FAILED, "could not save to the gallery")
        }
        CaptureLedger.saved()
        val app = res.scene.primary()?.let { res.scene.appLabel(it.pkg) } ?: ""
        val financial = res.scene.targets.any { c.policy.isFinancialPackage(it.pkg) }
        ClickAudit.recordCapture(app, file) // 폰 로컬 기록: "화면 저장 · <앱 이름> · <파일 이름>"(화면 글은 없다, A6-FR-031)
        WorkSession.captureSaved(financial) // 작은 창 안내 3초(금융 앱이면 5초 + "다 쓰면 지워 주세요", A6-FR-030)
        WorkSession.touch()
        return JSONObject().put("saved", true).put("album", GallerySaver.ALBUM).put("file", file)
            .put("width", bmp.width).put("height", bmp.height).put("cropped", res.cropped)
    }

    /** API 34+: 맨 앞 앱 창 하나를 창 단위로 찍어 보며 "보안 창" 오류인지만 본다(사진은 쓰지 않는다). 모르면(오류·시간 초과) false - 표본 판정이 이어서 본다. */
    private fun windowSecure(c: ToolCtx, res: ShotOutcome.Ok): Boolean = try {
        val id = res.scene.primary()?.id
        id != null && c.svc.windowShotIsSecure(id)
    } catch (_: Exception) { false }
}
