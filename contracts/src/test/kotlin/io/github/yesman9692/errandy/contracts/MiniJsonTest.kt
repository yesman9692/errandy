package io.github.yesman9692.errandy.contracts

import io.github.yesman9692.errandy.contracts.testing.MiniJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MiniJsonTest {
    @Test fun roundTrip() {
        val src = """{"a":1,"b":[true,false,null],"c":"줄\n\"따옴표\"\\","d":{"e":-2.5,"f":[]},"g":{}}"""
        val v = MiniJson.parse(src)
        assertEquals(src, MiniJson.stringify(v))
    }

    @Test fun keyOrderKept() {
        assertEquals("""{"z":1,"a":2}""", MiniJson.stringify(MiniJson.parse("""{ "z" : 1 , "a" : 2 }""")))
    }

    @Test fun unicodeEscape() {
        assertEquals("가", MiniJson.parse("\"\\uac00\""))
    }

    @Test fun numbers() {
        assertEquals(12L, MiniJson.parse("12"))
        assertEquals(1.5, MiniJson.parse("1.5"))
        assertEquals(1000.0, MiniJson.parse("1e3"))
    }

    @Test fun rejectsGarbage() {
        assertFailsWith<IllegalArgumentException> { MiniJson.parse("{\"a\":}") }
        assertFailsWith<IllegalArgumentException> { MiniJson.parse("[1,2") }
        assertFailsWith<IllegalArgumentException> { MiniJson.parse("1 2") }
    }
}
