package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.ClientId
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** V-FR-022·V-AC-038. */
class RateLimitTest {

    @Test fun thirtyFailuresPerMinuteThen429() {
        val rig = Rig()
        repeat(30) { assertEquals(401, rig.status("Bearer nope")) }
        val d = rig.wrong()
        assertEquals(429, (d.result as AuthResult.Denied).httpStatus)
        assertNull((d.result as AuthResult.Denied).wwwAuthenticate)
        assertEquals(1, d.retryAfterSec)
    }

    @Test fun failuresWithoutAHeaderCountToo() {
        val rig = Rig()
        repeat(30) { assertEquals(401, rig.status(null)) }
        assertEquals(429, rig.status(null))
    }

    @Test fun validTokenPassesDuringLockout() {
        val rig = Rig()
        val header = rig.header()
        repeat(100) { rig.wrong() }
        assertEquals(429, rig.status("Bearer nope"))
        assertEquals(200, rig.status(header))
        assertEquals(429, rig.status("Bearer nope"))   // 성공이 실패 제한을 풀지도 않는다
    }

    @Test fun delayDoublesUpTo300UnderContinuousAttackAndResetsAfterQuiet() {
        val rig = Rig()
        val delays = ArrayList<Int>()
        var until = 0L
        repeat(1_500) {
            val d = rig.wrong()
            if (d.retryAfterSec > 0 && rig.clock.now >= until) {   // 새로 정해진 대기
                delays += d.retryAfterSec
                until = rig.clock.now + d.retryAfterSec * 1000L
            }
            rig.clock.advance(1_000)
        }
        assertEquals(listOf(1, 2, 4, 8, 16, 32, 64, 128, 256, 300, 300), delays.take(11))
        rig.clock.advance(400_000)
        assertEquals(401, rig.status("Bearer nope"))
    }

    @Test fun waitingRequestsDoNotExtendTheDelay() {
        val rig = Rig()
        repeat(31) { rig.wrong() }
        rig.clock.advance(1_000)
        assertEquals(2, rig.wrong().retryAfterSec)
        repeat(20) { assertEquals(2, rig.wrong().retryAfterSec) }
        rig.clock.advance(1_500)
        assertEquals(1, rig.wrong().retryAfterSec)   // 남은 시간
    }

    @Test fun clockGoingBackDoesNotLockForever() {
        val rig = Rig()
        repeat(40) { rig.wrong() }
        rig.clock.advance(-86_400_000)
        assertEquals(401, rig.status("Bearer nope"))
    }

    @Test fun loopbackHasNoPerAddressLimit() {
        for (address in listOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost", "::ffff:127.0.0.1", null)) {
            val rig = Rig()
            repeat(20) { assertEquals(401, rig.status("Bearer nope", address), "$address") }
        }
    }

    @Test fun wifiAddressAlsoGetsTenPerMinuteThenFiveMinutes() {
        val rig = Rig()
        val header = rig.header()
        repeat(10) { assertEquals(401, rig.status("Bearer nope", "192.168.0.7")) }
        val d = rig.wrong("192.168.0.7")
        assertEquals(429, (d.result as AuthResult.Denied).httpStatus)
        assertEquals(300, d.retryAfterSec)
        assertEquals(401, rig.status("Bearer nope", "192.168.0.8"))   // 다른 주소는 그대로
        assertEquals(200, rig.status(header, "192.168.0.7"))          // 맞는 토큰은 통과
        rig.clock.advance(299_000)
        assertEquals(429, rig.status("Bearer nope", "192.168.0.7"))
        rig.clock.advance(1_000)
        assertEquals(401, rig.status("Bearer nope", "192.168.0.7"))
    }

    @Test fun manyAddressesStillHitTheGlobalBucket() {
        val rig = Rig()
        repeat(30) { assertEquals(401, rig.status("Bearer nope", "10.0.0.$it")) }
        assertEquals(429, rig.status("Bearer nope", "10.0.1.1"))
    }

    @Test fun each_device_gets_120_requests_per_minute() {
        val rig = Rig()
        val a = rig.header("a")
        val b = rig.header("b")
        repeat(120) { assertEquals(200, rig.status(a)) }
        val d = rig.auth.decide(a, "127.0.0.1")
        assertEquals(429, (d.result as AuthResult.Denied).httpStatus)
        assertEquals(60, d.retryAfterSec)
        assertEquals(200, rig.status(b))                    // 다른 기기는 무관
        assertEquals(401, rig.status("Bearer nope"))        // 실패 한 통에도 안 들어감
        rig.clock.advance(60_000)
        assertNotNull(rig.auth.decide(a, "127.0.0.1").result as? AuthResult.Ok)
    }

    @Test fun quietDevicesAreForgotten() {
        val clock = FixedClock()
        val limit = DeviceRequestLimit(clock)
        repeat(20) { limit.tryAcquire(ClientId("old-$it")) }
        clock.advance(60_000)
        limit.tryAcquire(ClientId("now"))
        assertEquals(1, limit.trackedDevices)
    }

    // ── V-FR-023 ②: 1분 묶음 + 한 시간에 한 줄 요약 ──

    @Test fun failuresAreLoggedAsOneLinePerMinuteAndStatus() {
        val rig = Rig()
        val start = rig.clock.now
        repeat(33) { rig.wrong() }
        assertEquals(emptyList(), rig.lines)   // 분이 안 끝남
        rig.clock.advance(61_000)
        rig.auth.authenticate(rig.header(), "127.0.0.1")
        assertEquals(listOf(Line(start, 401, "/mcp", 30), Line(start, 429, "/mcp", 3)), rig.lines)
    }

    @Test fun flushSendsTheOpenMinuteOnShutdown() {
        val rig = Rig()
        rig.wrong()
        rig.auth.flushFailureLog()
        assertEquals(listOf(Line(rig.clock.now, 401, "/mcp", 1)), rig.lines)
        rig.auth.flushFailureLog()
        assertEquals(1, rig.lines.size)
    }

    private fun Rig.summaries() = activity.all().filter { it.action.startsWith(AuthEvents.AUTH_FAILED_PREFIX) }

    @Test fun activityGetsOneSummaryPerHour() {
        val rig = Rig()
        val header = rig.header()
        repeat(5) { rig.wrong() }
        rig.clock.advance(60_000)
        rig.status(header)
        assertEquals(listOf(AuthEvents.authFailed(5)), rig.summaries().map { it.action })
        repeat(10) {
            rig.clock.advance(60_000)
            rig.wrong()
        }
        rig.clock.advance(60_000)
        rig.status(header)
        assertEquals(1, rig.summaries().size)
        rig.clock.advance(50 * 60_000L)
        rig.status(header)
        assertEquals(AuthEvents.authFailed(10), rig.summaries().last().action)
        assertEquals("unauthorized", rig.summaries().last().outcome)
        assertNull(rig.summaries().last().clientName)
    }

    @Test fun summaryIsNotLostAfterALongQuiet() {
        val rig = Rig()
        val start = rig.clock.now
        repeat(3) { rig.wrong() }
        rig.clock.advance(5 * 3_600_000L)
        rig.status(rig.header())
        assertEquals(AuthEvents.authFailed(3), rig.summaries().single().action)
        assertEquals(start, rig.summaries().single().atMs)   // 일어난 때
    }

    @Test fun deviceLimitRejectionsAreLoggedButNotSummarised() {
        val rig = Rig()
        val header = rig.header()
        repeat(125) { rig.status(header) }
        rig.clock.advance(60_000)
        rig.status(header)
        assertEquals(listOf(429 to 5), rig.lines.map { it.status to it.count })
        assertEquals(emptyList(), rig.summaries())
    }
}
