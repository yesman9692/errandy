package io.github.yesman9692.errandy.contracts.testing

/**
 * 시험 고정물 전용 아주 작은 JSON 읽기·쓰기(표준 라이브러리만 — :contracts 규칙).
 * 객체 = LinkedHashMap<String, Any?>(키 순서 유지), 배열 = List<Any?>, 수 = Long 또는 Double, 그 밖 String·Boolean·null.
 * 모듈 본 코드에서는 쓰지 말 것(:safety는 org.json, :mcp·:auth는 kotlinx-serialization).
 */
object MiniJson {
    /** strict = true면 표준 JSON(RFC 8259)처럼 문자열 안의 제어 문자(U+0000~U+001F)를 거부한다 - 기준 예시 파일 검사용. */
    fun parse(text: String, strict: Boolean = false): Any? {
        val p = Parser(text, strict)
        p.ws()
        val v = p.value()
        p.ws()
        if (!p.end()) p.fail("값 뒤에 남은 글자")
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String, strict: Boolean = false): Map<String, Any?> =
        parse(text, strict) as? Map<String, Any?> ?: throw IllegalArgumentException("JSON 객체가 아님: ${text.take(60)}")

    fun stringify(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> sb.append(if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong().toString() else v.toString())
            is Float -> write(sb, v.toDouble())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k.toString()); sb.append(':'); write(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, x)
                }
                sb.append(']')
            }
            is Array<*> -> write(sb, v.toList())
            else -> throw IllegalArgumentException("JSON으로 못 쓰는 값: ${v::class}")
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(val s: String, val strict: Boolean) {
        var i = 0
        fun end() = i >= s.length
        fun fail(msg: String): Nothing = throw IllegalArgumentException("JSON 오류($i): $msg")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            if (end()) fail("값 없음")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else fail("뜻밖의 글자 '$c'")
            }
        }
        fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) fail("'$word' 기대")
            i += word.length
            return v
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws()
                if (end() || s[i] != '"') fail("키 기대")
                val k = str()
                ws()
                if (end() || s[i] != ':') fail("':' 기대")
                i++; ws()
                m[k] = value()
                ws()
                if (end()) fail("객체가 안 닫힘")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> fail("',' 또는 '}' 기대")
                }
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                ws()
                l += value()
                ws()
                if (end()) fail("배열이 안 닫힘")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> fail("',' 또는 ']' 기대")
                }
            }
        }
        fun str(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                if (end()) fail("글이 안 닫힘")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (end()) fail("이스케이프 끝")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("\\u 짧음")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> fail("모르는 이스케이프 '\\$e'")
                        }
                    }
                    else -> {
                        if (strict && c < ' ') fail("문자열 안의 제어 문자 U+%04X(표준 JSON 아님 - 이스케이프 필요)".format(c.code))
                        sb.append(c)
                    }
                }
            }
        }
        fun num(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var frac = false
            if (i < s.length && s[i] == '.') { frac = true; i++; while (i < s.length && s[i].isDigit()) i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                frac = true; i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val t = s.substring(start, i)
            if (t == "-" || t.isEmpty()) fail("수 형식")
            return if (frac) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
    }
}
