package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.graphics.Rect
import android.text.SpannableStringBuilder
import android.text.method.TransformationMethod
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.TextView

/**
 * 한글 낱말이 줄 끝에서 쪼개지지 않게("있어/요", "금/액") 보이는 글에만 한글 사이에 U+2060(줄바꿈 금지 문자)을 넣는다(검수 L-15).
 * [TransformationMethod]라 `text`는 그대로고, 접근성에도 원래 글을 준다. 한 낱말이 줄보다 길면 안드로이드가 알아서 쪼갠다.
 */
internal object KeepWords : TransformationMethod {
    private const val JOINER = "\u2060"

    private fun hangul(c: Char) = c in '\uAC00'..'\uD7A3'

    /** 줄바꿈 금지 문자를 넣을 자리(그 자리 앞뒤가 모두 한글 글자). */
    fun joinPoints(s: CharSequence): List<Int> = (1 until s.length).filter { hangul(s[it - 1]) && hangul(s[it]) }

    override fun getTransformation(source: CharSequence, view: View?): CharSequence {
        val at = joinPoints(source)
        if (at.isEmpty()) return source
        val out = SpannableStringBuilder(source)
        for (i in at.asReversed()) out.insert(i, JOINER)
        return out
    }

    override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) = Unit
}

internal class KeepWordsCheckBox(context: Context) : CheckBox(context) {
    init { transformationMethod = KeepWords }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = text
    }
}

internal class KeepWordsTextView(context: Context) : TextView(context) {
    init { transformationMethod = KeepWords }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = text
    }
}
