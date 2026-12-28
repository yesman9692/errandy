package io.github.yesman9692.errandy.safety.policy

import java.text.Normalizer
import java.util.Locale

/**
 * 패키지명 정규화. 완전 차단 비교는 항상 이 함수를 거친다(양쪽 모두).
 * 대소문자·공백·제어문자·보이지 않는 문자·전각 문자를 섞어 목록을 피하려는 시도를 막는다.
 * 안드로이드 패키지명은 원래 대소문자를 구분하지만, 차단 쪽은 구분하지 않는 편이 안전하다(오차단은 허용, 미차단은 불허).
 */
object PackageNames {
    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch) || Character.isISOControl(ch)) continue
            if (ch in '​'..'‏' || ch in '‪'..'‮' || ch in '⁠'..'⁤' || ch == '﻿' || ch == '­') continue
            sb.append(ch)
        }
        var s = sb.toString().lowercase(Locale.ROOT)
        val colon = s.indexOf(':') // "패키지:프로세스" 형태 방어
        if (colon >= 0) s = s.substring(0, colon)
        return s.ifEmpty { null }
    }

    /** 경계가 맞는 접두 일치: "a.b" 는 "a.b" 와 "a.b.c" 에 일치, "a.bc" 에는 불일치. */
    fun matchesPrefix(pkg: String, prefix: String): Boolean = pkg == prefix || pkg.startsWith("$prefix.")
}
