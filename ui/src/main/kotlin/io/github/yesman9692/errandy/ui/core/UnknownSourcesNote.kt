package io.github.yesman9692.errandy.ui.core

/** 설치하려고 켠 "알 수 없는 앱 설치" 허용을 꺼 달라는 줄(spec-install 6절 A-5). 켜져 있는지, 어느 앱인지는 알아내지 않는다. */
object UnknownSourcesNote {
    fun shows(ending: Onboarding.Ending): Boolean = ending != Onboarding.Ending.SETUP_LEFT
}
