package io.github.yesman9692.errandy.contracts

// ── 튜토리얼 "한번 시켜 볼까요?" (spec-first-use 2.5·2.6). 구현 :safety, 호출 :ui ──

/** 튜토리얼에서 시켜 볼 수 있는 것. [map] = 허용한 지도 앱이 있다, [calculator] = 계산기가 아직 안 열려 있다. */
data class TutorialApps(val map: Boolean, val calculator: Boolean)

/**
 * 됐는지는 안전 코어만 판정한다. 화면은 [passed]를 읽기만 한다. 기억은 메모리에만 둔다(앱이 다시 시작되면 잊는다).
 * 여기의 어떤 것도 승인·설정·권한과 이어지지 않는다.
 */
interface TutorialGuide {
    /** [step](1~3)의 단추를 눌렀다. 이 뒤에 끝난 명령만 센다. [last] = 남은 마지막 줄, [openedPkg] = 연 앱. */
    fun arm(step: Int, last: Boolean, openedPkg: String?)

    /** 사람이 튜토리얼로 돌아왔다. 돌아오는 작은 창만 거두고 ✓ 판정은 이어 간다. */
    fun seen()

    /** 기다림을 거둔다. 이미 된 것은 남는다. */
    fun cancel()

    /** [arm] 뒤의 명령으로 확인된 줄. */
    fun passed(): Set<Int>

    fun apps(): TutorialApps
}
