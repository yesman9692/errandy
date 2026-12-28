package io.github.yesman9692.errandy.safety.notify

import io.github.yesman9692.errandy.safety.policy.Knob
import io.github.yesman9692.errandy.safety.policy.KnobSettings
import io.github.yesman9692.errandy.safety.policy.NotificationPolicy
import io.github.yesman9692.errandy.safety.tools.PolicyGate

/**
 * 알림 쪽(B의 파이프라인)과 정책 쪽(C의 손잡이)을 잇는 순수 코드 — 안드로이드 클래스 없이 JVM에서 시험한다.
 * 목적: 알림을 PC로 보내거나 "지금 떠 있는 알림"으로 보여 줄 때, 완전 차단 목록뿐 아니라 K5·K6·K7이 실제로 적용되게 한다.
 */
object NotifyWiring {
    /** K7 → B의 가리기 설정. off=가리지 않음, all6=모든 6자리 숫자까지, on(기본)=인증 낱말 근처 4~8자리. */
    fun settingsFor(knobs: KnobSettings): NotifySettings {
        val k7 = knobs.get(Knob.K7)
        return NotifySettings(redactOtp = k7 != "off", strictSixDigit = k7 == "all6")
    }

    /**
     * 파이프라인이 "이 앱 알림을 막아야 하나"를 물을 때 쓰는 관문. 정책 관문의 차단 판정에 더해
     * K5(잠금 중 알림 멈춤)·K6(허용한 앱만)을 적용한다. 판정 근거는 [NotificationPolicy.shouldForward] 하나다.
     */
    class Gate(
        private val inner: PolicyGate,
        private val policy: NotificationPolicy,
        private val deviceLocked: () -> Boolean,
    ) : PolicyGate by inner {
        override fun isBlockedPackage(pkg: String?): Boolean =
            inner.isBlockedPackage(pkg) || !policy.shouldForward(pkg, deviceLocked())
    }
}
