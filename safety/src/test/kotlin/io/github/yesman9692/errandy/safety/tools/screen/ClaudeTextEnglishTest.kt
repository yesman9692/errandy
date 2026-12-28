package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ToolHints
import io.github.yesman9692.errandy.safety.policy.ErrorDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** M4(AC-010~012): Claude에게 가는 글은 영어 한 가지로 고정이고 폰 언어·기본 로캘을 타지 않는다. 화면 글 자체(앱의 한국어 화면)는 그대로다. */
class ClaudeTextEnglishTest {
    private val hangul = Regex("[가-힣]")

    @Test fun `고정 문장 상수에 한글이 없고 비어 있지 않다`() {
        val all = listOf(
            ErrorDetails.NO_NODES, ErrorDetails.READ_ONLY, ErrorDetails.PAUSED,
            ScreenTextFormatter.LEGEND, OwnUi.MASKED_TEXT, OwnUi.SENSITIVE_REASON, OwnUi.MASKED_REASON, OwnUi.OWN_UNRESOLVED_REASON, OwnUi.UNREGISTERED_REASON,
            AppNames.UNKNOWN_FOR_CLAUDE,
        ) + ToolHints.ALL_TEXTS
        for (t in all) { assertTrue(t, t.isNotBlank()); assertFalse("한글이 남음: $t", hangul.containsMatchIn(t)) }
    }

    @Test fun `화면 읽기 형식 낱말은 영어이고 범례가 쓰는 속성 낱말과 줄이 같다`() {
        val kinds = listOf(
            ScreenTextFormatter.kindOf("android.widget.EditText", false, false, false, false),
            ScreenTextFormatter.kindOf("android.widget.ImageButton", false, true, false, false),
            ScreenTextFormatter.kindOf("android.widget.Switch", false, true, true, false),
            ScreenTextFormatter.kindOf("android.widget.CheckBox", false, true, true, false),
            ScreenTextFormatter.kindOf("android.widget.RadioButton", false, true, true, false),
            ScreenTextFormatter.kindOf("android.widget.Button", false, true, false, false),
            ScreenTextFormatter.kindOf("android.widget.ImageView", false, false, false, false),
            ScreenTextFormatter.kindOf("android.widget.Spinner", false, true, false, false),
            ScreenTextFormatter.kindOf("x.Y", false, false, true, false), ScreenTextFormatter.kindOf("x.Y", false, false, false, true),
            ScreenTextFormatter.kindOf("x.Y", false, true, false, false), ScreenTextFormatter.kindOf("x.Y", false, false, false, false),
        )
        for (k in kinds) assertFalse(k, hangul.containsMatchIn(k))
        val line = ScreenTextFormatter.line(ScreenNode(1, "button", "OK", true, true, true, true, false, false, false, "pos(1,2) 3x4"))
        assertEquals("[1] button \"OK\" · click,long,scroll,edit,unchecked,disabled · pos(1,2) 3x4", line)
        for (w in listOf("click", "long", "scroll", "edit", "checked", "unchecked", "disabled")) assertTrue("범례에 $w", ScreenTextFormatter.LEGEND.contains(w))
    }

    @Test fun `기본 로캘이 한국어여도 같은 글이 나온다`() {
        val saved = Locale.getDefault()
        try {
            val a = Locale.forLanguageTag("ko-KR").also { Locale.setDefault(it) }.let { ScreenTextFormatter.line(ScreenNode(2, "input", "q", true, false, false, true, false, null, true)) + ErrorDetails.PAUSED }
            val b = Locale.forLanguageTag("en-US").also { Locale.setDefault(it) }.let { ScreenTextFormatter.line(ScreenNode(2, "input", "q", true, false, false, true, false, null, true)) + ErrorDetails.PAUSED }
            assertEquals(a, b)
        } finally { Locale.setDefault(saved) }
    }
}
