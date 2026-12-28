package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.ui.core.MethodPick.Card
import io.github.yesman9692.errandy.ui.core.Onboarding
import io.github.yesman9692.errandy.ui.core.Onboarding.AccessPage
import io.github.yesman9692.errandy.ui.core.Onboarding.ConnectAction
import io.github.yesman9692.errandy.ui.core.Onboarding.Ending
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.Step
import io.github.yesman9692.errandy.ui.core.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 한국어 문구를 단언하는 시험은 언어를 명시한 제공자만 쓴다(JVM 기본 로캘에 기대지 않음, docs/spec-i18n.md T-11). */
private val T: UiTexts get() = TestTexts.ko

class OnboardingTest {
    private val steps = Onboarding.steps(lockMissing = false)
    private val allOn = PermKey.values().associateWith { true }
    private fun at(s: Step) = steps.indexOf(s)

    @Test fun orderFollowsSpec() {
        assertEquals(
            listOf(Step.HELLO, Step.PROMISES, Step.LEVEL, Step.APPS, Step.ACCESSIBILITY, Step.ALERTS, Step.CONNECT, Step.FINISH),
            steps,
        )
        // 화면 잠금은 잠금이 없는 폰에만, 약속 다음에
        assertEquals(Step.SCREEN_LOCK, Onboarding.steps(lockMissing = true)[2])
    }

    @Test fun greetingAndEndHaveNoNumber() {
        assertEquals(6, Onboarding.numbered(steps).size)
        assertEquals(7, Onboarding.numbered(Onboarding.steps(true)).size)
    }

    @Test fun oldAndroidDoesNotAskToShowNotifications() {
        assertFalse(PermKey.NOTIFICATIONS in Onboarding.required(Step.ALERTS, 30))
        assertEquals("배터리는 선택(10.4 5번)", listOf(PermKey.NOTIFICATIONS, PermKey.NOTIFICATION_ACCESS), Onboarding.required(Step.ALERTS, 36))
        assertEquals(listOf(PermKey.NOTIFICATIONS, PermKey.NOTIFICATION_ACCESS, PermKey.BATTERY), Onboarding.alertRows(36))
        assertEquals(listOf(PermKey.NOTIFICATION_ACCESS, PermKey.BATTERY), Onboarding.alertRows(30))
    }

    @Test fun resumeUsesTheSavedStepName() {
        assertEquals(at(Step.CONNECT), Onboarding.resume(steps, "CONNECT", 0, allOn, 36))
        assertEquals(at(Step.APPS), Onboarding.resume(steps, "CONNECT", 0, allOn + (PermKey.APP_ACCESS to false) + (PermKey.BATTERY to false), 36))
        // 아직 거기까지 안 갔으면 앞서 나가지 않는다
        assertEquals(at(Step.PROMISES), Onboarding.resume(steps, "PROMISES", 0, emptyMap(), 36))
        assertEquals(0, Onboarding.resume(steps, null, 0, emptyMap(), 36))
        // 저장한 단계가 이번 순서에 없으면 다음 단계
        assertEquals(at(Step.LEVEL), Onboarding.resume(steps, "SCREEN_LOCK", 0, allOn, 36))
    }

    @Test fun oldNumberRecordGoesToFirstUnfinishedStep() {
        assertEquals(at(Step.ACCESSIBILITY), Onboarding.resume(steps, null, 9, allOn + (PermKey.ACCESSIBILITY to false), 36))
        assertEquals(at(Step.CONNECT), Onboarding.resume(steps, null, 9, allOn, 36))
    }

    @Test fun onboardingIsDoneOnlyWhenRequiredSettingsAre() {
        assertTrue(Onboarding.complete(T, allOn, 36))
        assertFalse(Onboarding.complete(T, allOn + (PermKey.APP_ACCESS to false), 36))
        assertFalse(Onboarding.complete(T, emptyMap(), 36))
        assertTrue("선택 항목은 상관없다", Onboarding.complete(T, allOn + (PermKey.CALENDAR to false), 36))
    }

    @Test fun endingHasFourCases() {
        fun e(left: Boolean = false, on: Boolean = true, oauth: Boolean = false, pc: Boolean = false, used: Boolean = false) =
            Onboarding.ending(left, on, oauth, pc, used)
        assertEquals(Ending.SETUP_LEFT, e(left = true, oauth = true))
        assertEquals(Ending.CONNECTED, e(oauth = true))
        assertEquals(Ending.CONNECTED, e(pc = true, used = true))
        assertEquals(Ending.WAITING_PC, e(pc = true))
        assertEquals(Ending.LATER, e())
        assertEquals(Ending.LATER, e(on = false, oauth = true))
    }

    @Test fun connectButtonDependsOnWhatIsInUse() {
        fun a(sel: Card?, using: Card?, oauth: Boolean = false, pc: Boolean = false) = Onboarding.connectAction(sel, using, oauth, pc)
        assertEquals(ConnectAction.DETAIL, a(Card.NGROK, null))
        assertEquals(ConnectAction.DETAIL, a(Card.NGROK, Card.QUICK, oauth = true))
        assertEquals(ConnectAction.GUIDE, a(Card.NGROK, Card.NGROK))
        assertEquals(ConnectAction.GUIDE, a(Card.QUICK, Card.QUICK, pc = true))
        assertEquals(ConnectAction.TOKEN, a(Card.PC, Card.PC, oauth = true))
        assertEquals(ConnectAction.NEXT, a(Card.PC, Card.PC, pc = true))
        assertEquals(ConnectAction.NEXT, a(Card.NGROK, Card.NGROK, oauth = true))
    }

    @Test fun accessibilityAsksForConsentFirstAndNeverGuessesTheBlock() {
        fun p(on: Boolean = false, consented: Boolean = true, still: Boolean = false, help: String? = null, sdk: Int = 36) =
            Onboarding.accessPage(on, consented, still, help, sdk)
        assertEquals(AccessPage.CONSENT, p(consented = false, help = Onboarding.HELP_RETRY))
        assertEquals("답하기 전에는 묻기만 한다", AccessPage.ASK, p())
        assertEquals(AccessPage.BLOCKED, p(help = Onboarding.HELP_INFO))
        assertEquals(AccessPage.RETRY, p(help = Onboarding.HELP_RETRY))
        assertEquals(AccessPage.STILL, p(still = true))
        assertEquals(AccessPage.ON, p(on = true, consented = false))
        assertEquals("13 미만에는 제한된 설정이 없다", AccessPage.CONSENT, p(sdk = 30))
        assertEquals(AccessPage.CONSENT, p(sdk = 32, help = Onboarding.HELP_INFO))
        assertEquals(AccessPage.ASK, p(sdk = 33))
        assertEquals("켜졌으면 묻지 않는다", AccessPage.ON, p(on = true))
    }

    /** 10.6의 1: 접근성은 켜졌고 알림 읽기만 막혔을 때도 [네] → 푸는 화면 → [앱 목록 열기] → 다로 넘어간다. */
    @Test fun alertsHelpSurvivesWhenAccessibilityIsOn() {
        val granted = mapOf(PermKey.ACCESSIBILITY to true, PermKey.NOTIFICATION_ACCESS to false)
        var help: String? = null
        fun shown(): AccessPage {
            if (Onboarding.clearsHelp(Step.ALERTS, granted)) help = null // 그릴 때마다 하는 일
            return Onboarding.accessPage(false, true, false, help, 34)
        }
        assertEquals(AccessPage.ASK, shown())
        help = Onboarding.HELP_INFO
        assertEquals(AccessPage.BLOCKED, shown())
        help = Onboarding.HELP_RETRY
        assertEquals(AccessPage.RETRY, shown())
    }

    @Test fun helpIsClearedOnlyForThePermissionOfThisStep() {
        val both = mapOf(PermKey.ACCESSIBILITY to true, PermKey.NOTIFICATION_ACCESS to true)
        assertTrue(Onboarding.clearsHelp(Step.ACCESSIBILITY, both))
        assertTrue(Onboarding.clearsHelp(Step.ALERTS, both))
        assertFalse(Onboarding.clearsHelp(Step.ACCESSIBILITY, both + (PermKey.ACCESSIBILITY to false)))
        assertFalse(Onboarding.clearsHelp(Step.CONNECT, both))
    }

    @Test fun backGoesOneScreenAtATime() {
        // 처음 안내: "아직 안 되나요?" → 다 → 푸는 화면 → 묻는 화면 → 가
        fun walk(asks: Boolean): List<AccessPage?> {
            val seen = ArrayList<AccessPage?>()
            var page: AccessPage? = AccessPage.STILL
            var help: String? = Onboarding.HELP_RETRY
            while (page != null) {
                val b = Onboarding.helpBack(page, asks)!!
                seen += b.page
                page = b.page
                help = b.help
                // 저장한 값으로 다시 그려도 같은 화면
                if (page != null) assertEquals(page, Onboarding.accessPage(false, true, false, help, 34))
            }
            assertNull(help)
            return seen
        }
        assertEquals(listOf(AccessPage.RETRY, AccessPage.BLOCKED, AccessPage.ASK, null), walk(asks = true))
        // [권한 점검]에서 연 것에는 묻는 화면이 없다
        assertEquals(listOf(AccessPage.RETRY, AccessPage.BLOCKED, null), walk(asks = false))
        assertNull(Onboarding.helpBack(AccessPage.CONSENT, true))
        assertNull(Onboarding.helpBack(AccessPage.ON, true))
        assertNull(Onboarding.helpBack(null, true))
    }

    @Test fun finishFooterIsPinnedUpToTwoThirds() {
        assertTrue(Onboarding.pinned(400, 600))
        assertFalse(Onboarding.pinned(401, 600))
    }
}
