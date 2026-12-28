package io.github.yesman9692.errandy.ui.core

/**
 * 업데이트(덮어 설치) 뒤에 접근성이 꺼졌는가(spec-first-use 10.4 0-나). "업데이트 때문에"라고 말하지는 않는다 — 글은 "꺼질 수 있어요"까지다.
 * [recorded] = 접근성이 켜진 것을 마지막으로 봤을 때의 lastUpdateTime(0 = 본 적 없음: 이 기능이 없던 판에서 올라온 것).
 */
object AccUpdate {
    fun after(on: Boolean, onboardingDone: Boolean, recorded: Long, firstInstall: Long, lastUpdate: Long): Boolean =
        !on && onboardingDone && if (recorded > 0) recorded != lastUpdate else firstInstall != lastUpdate
}
