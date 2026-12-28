package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLogicTest {
    private fun node(i: Int, text: String, kind: String = "button", click: Boolean = true, pw: Boolean = false) =
        ScreenNode(i, kind, text, click, false, false, false, pw, null, true)

    @Test fun formatterLine() {
        assertEquals("[3] button \"보내기\" · click", ScreenTextFormatter.line(node(3, "보내기")))
    }

    @Test fun formatterHidesPassword() {
        val l = ScreenTextFormatter.line(node(1, "secret1234", "input", false, true))
        assertFalse(l.contains("secret1234"))
        assertTrue(l.contains("password"))
    }

    @Test fun formatterClipsAndOneLine() {
        val l = ScreenTextFormatter.line(node(0, "가\n나\"" + "x".repeat(300)))
        assertFalse(l.contains('\n'))
        assertTrue(l.length < 200)
    }

    @Test fun kindMapping() {
        assertEquals("input", ScreenTextFormatter.kindOf("android.widget.EditText", false, false, false, false))
        assertEquals("imagebutton", ScreenTextFormatter.kindOf("android.widget.ImageButton", false, true, false, false))
        assertEquals("text", ScreenTextFormatter.kindOf("android.widget.TextView", false, false, false, false))
    }






    @Test fun protection() {
        assertTrue(SystemProtection.isProtectedPackage("io.github.yesman9692.errandy"))
        assertTrue(SystemProtection.isProtectedPackage("com.google.android.permissioncontroller"))
        assertFalse(SystemProtection.isProtectedPackage("com.android.settings"))
        assertTrue(SystemProtection.isProtectedSettings(listOf("접근성"), null))
        assertFalse(SystemProtection.isProtectedSettings(listOf("검색", "Wi-Fi"), "com.android.settings.Settings"))
        assertTrue(SystemProtection.isProtectedSettings(emptyList(), "com.android.settings.accessibility.AccessibilitySettings"))
        assertTrue(SystemProtection.isProtectedSettings(listOf("폰 비서"), null, setOf("폰 비서")))
    }

    @Test fun swipeDirections() {
        val d = swipeFor(Direction.DOWN, 0, 0, 100, 1000)
        assertTrue(d[1] > d[3]) // 아래 내용을 보려면 손가락을 위로
        val u = swipeFor(Direction.UP, 0, 0, 100, 1000)
        assertTrue(u[1] < u[3])
        assertEquals(Direction.LEFT, Direction.parse("LEFT"))
        assertNull(Direction.parse("x"))
    }
}
