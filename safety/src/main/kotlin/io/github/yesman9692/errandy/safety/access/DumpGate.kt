package io.github.yesman9692.errandy.safety.access

/**
 * 디버그 화면 구조 저장(SceneDump)이 **지금 저장해도 되는지**와 어느 창을 저장할지를 가르는 순수 규칙(alpha.6 재심사 2 M-9). 규칙 자체는 공개판에도 있지만 저장 기능은 디버그 판에만 있다.
 * 맨 위 창은 앱 창(TYPE_APPLICATION) 가운데서만 고른다 - 알림창·시스템 UI·키보드·자기 앱 창은 후보가 아니다.
 */
object DumpGate {
    /** 창 하나: [isApp]은 앱 창(TYPE_APPLICATION), [areaFraction]은 화면 대비 넓이 비율. */
    data class W(val pkg: String?, val isApp: Boolean, val isSystemUi: Boolean, val active: Boolean, val focused: Boolean, val areaFraction: Double, val sliver: Boolean = false)

    sealed interface Result {
        /** [index]는 저장할 맨 위 앱 창의 위치(넘긴 목록 기준). */
        data class Ok(val index: Int) : Result
        data class Refuse(val reason: String) : Result
    }

    const val HANDOFF = "handoff"; const val UNKNOWN_WINDOW = "unknown_window"; const val COVERED = "covered"; const val BLOCKED = "blocked"; const val NO_APP = "no_app"

    /** @param blockedOrProtected 차단 앱이거나 보호 화면인 패키지인가(패키지·화면 클래스 이름만으로). */
    fun decide(wins: List<W>, ownPkg: String, handoffActive: Boolean, blockedOrProtected: (String) -> Boolean): Result {
        if (handoffActive) return Result.Refuse(HANDOFF)
        // 패키지를 모르는 앱 창이 있으면 거부(차단 앱일 수 있다)
        if (wins.any { it.isApp && !it.sliver && it.pkg == null }) return Result.Refuse(UNKNOWN_WINDOW)
        // 알림창·생체 창 같은 시스템 UI 창이 화면 절반 이상을 덮으면 거부(글이 알림·인증번호일 수 있다)
        if (wins.any { it.isSystemUi && (it.active || it.focused) && it.areaFraction >= 0.5 }) return Result.Refuse(COVERED)
        val apps = wins.withIndex().filter { (_, w) -> w.isApp && !w.isSystemUi && !w.sliver && w.pkg != null && w.pkg != ownPkg }
        if (apps.isEmpty()) return Result.Refuse(NO_APP)
        if (apps.any { (_, w) -> blockedOrProtected(w.pkg!!) }) return Result.Refuse(BLOCKED)
        val top = apps.firstOrNull { (_, w) -> w.active || w.focused } ?: apps.first()
        return Result.Ok(top.index)
    }
}
