package io.github.yesman9692.errandy.safety

import org.junit.Assert.assertEquals
import org.junit.Test

class TapDiagDebugTest {
    @Test fun `debug 빌드는 누름 방식만 싣는다`() {
        val o = TapDiag.of("android.widget.Button", inWebView = true, long = false, action = false, gesture = true)!!
        assertEquals(setOf("class", "webview", "action_click", "gesture"), o.keys().asSequence().toSet())
        assertEquals(setOf("class", "webview", "gesture"), TapDiag.of(null, true, false, null, true)!!.keys().asSequence().toSet())
    }
}
