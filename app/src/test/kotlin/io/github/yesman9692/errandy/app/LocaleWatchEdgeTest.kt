package io.github.yesman9692.errandy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** tester 보강(FR-006·5.7): 언어 전환 고리의 순수 규칙 `LocaleWatch`의 경계 — 되돌아오기·빈 목록·동시 호출·같은 값 반복. */
class LocaleWatchEdgeTest {
    @Test fun `FR-006 A에서 B로 갔다가 A로 돌아와도 매번 바뀐 것으로 센다`() {
        val w = LocaleWatch("ko-KR")
        assertTrue(w.changed("en-US")); assertTrue("되돌아옴도 변경", w.changed("ko-KR")); assertFalse(w.changed("ko-KR"))
    }

    @Test fun `FR-006 처음 값과 같으면 알리지 않고 빈 목록과 대소문자는 다른 값이다`() {
        val w = LocaleWatch("en-US")
        assertFalse(w.changed("en-US"))
        assertTrue("빈 목록으로 바뀐 것도 변경", w.changed("")); assertFalse(w.changed(""))
        assertTrue(w.changed("EN-us")) // 안드로이드는 정규화된 태그를 준다 — 이 규칙은 글자 그대로 비교(보수적으로 한 번 더 갱신해도 안전)
    }

    @Test fun `FR-006 여러 스레드가 같은 새 언어를 동시에 알려도 정확히 한 번만 바뀐 것으로 센다`() {
        val w = LocaleWatch("ko-KR"); val hits = AtomicInteger(); val n = 32
        val go = CountDownLatch(1); val done = CountDownLatch(n)
        repeat(n) { Thread { go.await(); if (w.changed("en-US")) hits.incrementAndGet(); done.countDown() }.start() }
        go.countDown(); done.await()
        assertEquals(1, hits.get())
    }
}
