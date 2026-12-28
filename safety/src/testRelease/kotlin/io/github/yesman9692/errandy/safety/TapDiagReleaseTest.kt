package io.github.yesman9692.errandy.safety

import org.junit.Assert.assertNull
import org.junit.Test

class TapDiagReleaseTest {
    @Test fun `정식 빌드에는 누름 진단 값이 없다`() {
        assertNull(TapDiag.of("android.widget.Button", inWebView = true, long = false, action = false, gesture = true))
    }
}
