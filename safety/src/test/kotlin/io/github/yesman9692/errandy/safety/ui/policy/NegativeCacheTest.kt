package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 검수 재심사 1 L-9: 못 읽은 아이콘 기억은 시간이 지나면 잊고, 개수가 한도를 넘지 않는다. */
class NegativeCacheTest {
    @Test fun `만료 전에는 기억하고 만료 뒤에는 잊는다`() {
        val c = NegativeCache(1_000, 10)
        c.add("a", 100)
        assertTrue(c.has("a", 1_099)); assertFalse(c.has("a", 1_100)); assertEquals(0, c.size)
    }

    @Test fun `한도를 넘으면 가장 오래된 것부터 버린다`() {
        val c = NegativeCache(10_000, 3)
        listOf("a", "b", "c", "d").forEachIndexed { i, k -> c.add(k, i.toLong()) }
        assertFalse(c.has("a", 5)); assertTrue(c.has("b", 5)); assertTrue(c.has("d", 5)); assertEquals(3, c.size)
    }

    @Test fun `읽기에 성공하면 지우고 비우기는 전부 지운다`() {
        val c = NegativeCache(10_000, 3); c.add("a", 0); c.add("b", 0)
        c.remove("a"); assertFalse(c.has("a", 1)); c.clear(); assertEquals(0, c.size)
    }
}
