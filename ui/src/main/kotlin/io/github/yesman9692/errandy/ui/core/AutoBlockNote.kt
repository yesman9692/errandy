package io.github.yesman9692.errandy.ui.core

/** 삼성 폰: 설치하려고 끈 "보안 위험 자동 차단"을 다시 켜 달라는 줄(spec-install 6절 A-2). 켜져 있는지는 알아내지 않는다. */
object AutoBlockNote {
    fun shows(ending: Onboarding.Ending, manufacturer: String?): Boolean =
        ending != Onboarding.Ending.SETUP_LEFT && manufacturer.equals("samsung", ignoreCase = true)
}
