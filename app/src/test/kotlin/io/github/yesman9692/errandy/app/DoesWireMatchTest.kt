package io.github.yesman9692.errandy.app

import io.github.yesman9692.errandy.mcp.DOES_VALUES
import io.github.yesman9692.errandy.safety.tools.Does
import org.junit.Assert.assertEquals
import org.junit.Test

/** 도구 목록의 `does` 값(:mcp)과 폰이 받아 읽는 값(:safety)이 한 글자도 다르지 않다. */
class DoesWireMatchTest {
    @Test fun mcpValuesEqualSafetyWire() {
        assertEquals(Does.WIRE, DOES_VALUES)
        for (w in DOES_VALUES) assertEquals(w, Does.parse(w)?.wire)
    }
}
