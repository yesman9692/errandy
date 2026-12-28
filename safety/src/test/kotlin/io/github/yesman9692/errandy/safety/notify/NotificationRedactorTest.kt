package io.github.yesman9692.errandy.safety.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationRedactorTest {
    private val m = NotificationRedactor.MASK

    @Test fun koreanOtpIsMasked() =
        assertEquals("[Web발신] 인증번호 $m 입니다", NotificationRedactor.redact("[Web발신] 인증번호 123456 입니다"))

    @Test fun englishOtpIsMasked() {
        assertEquals("Your verification code is $m.", NotificationRedactor.redact("Your verification code is 123456."))
        assertEquals("G-$m is your Google verification code", NotificationRedactor.redact("G-123456 is your Google verification code"))
        assertEquals("OTP: $m", NotificationRedactor.redact("OTP: 4821"))
    }

    @Test fun groupedCodeIsMasked() =
        assertEquals("인증 $m 를 입력하세요", NotificationRedactor.redact("인증 123-456 를 입력하세요"))

    @Test fun eightDigitsMaskedNineDigitsNot() {
        assertEquals("인증번호 $m", NotificationRedactor.redact("인증번호 12345678"))
        assertEquals("인증번호 123456789", NotificationRedactor.redact("인증번호 123456789"))
    }

    @Test fun plainNumbersWithoutKeywordStay() {
        assertEquals("오늘 3000원 결제, 주문번호 123456", NotificationRedactor.redact("오늘 3000원 결제, 주문번호 123456"))
    }

    @Test fun farAwayNumberStays() {
        val far = "인증" + "가".repeat(40) + " 123456"
        assertEquals(far, NotificationRedactor.redact(far))
    }

    @Test fun pinInsideWordIsNotAKeyword() =
        assertEquals("shopping 123456", NotificationRedactor.redact("shopping 123456"))

    @Test fun strictModeMasksAnySixDigits() {
        assertEquals("주문번호 $m", NotificationRedactor.redact("주문번호 123456", strictSixDigit = true))
        assertEquals("주문번호 1234567", NotificationRedactor.redact("주문번호 1234567", strictSixDigit = true))
    }

    @Test fun twoCodesBothMasked() =
        assertEquals("인증번호 $m 또는 $m", NotificationRedactor.redact("인증번호 1234 또는 5678"))

    @Test fun nullAndEmptyPassThrough() {
        assertNull(NotificationRedactor.redact(null))
        assertEquals("", NotificationRedactor.redact(""))
    }
}
