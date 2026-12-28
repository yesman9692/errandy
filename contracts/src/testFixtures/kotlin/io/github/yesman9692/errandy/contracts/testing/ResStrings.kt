package io.github.yesman9692.errandy.contracts.testing

import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * 다국어(i18n) 시험 도우미: 모듈 소스의 `src/main/res`의 `values`·`values-ko` 폴더 xml을 직접 읽어 안드로이드 문자열 리소스처럼 답한다.
 * Robolectric 없이 JVM 시험에서 "지금 언어의 글"을 얻기 위한 것이다(docs/spec-i18n.md 5.10).
 *
 * 안드로이드(aapt2)와 같게 다루는 규칙만 구현한다:
 *  - 앞뒤 공백 제거, 연속 공백 한 칸으로(큰따옴표 안은 그대로)
 *  - `\n`·`\t`·`\'`·`\"`·`\@`·`\?`·`\\`·`\uXXXX`, 이스케이프 안 한 큰따옴표는 지워짐(묶기), 이스케이프 안 한 작은따옴표는 오류
 *  - 번호 붙은 자리표시(`%1$s`), 복수형 `<plurals>`(영어 one/other, 한국어 other)
 *  - 기본 자리(`values/`)는 영어, `values-ko/`는 한국어. 한국어에 없는 키는 기본 자리로 물러남(안드로이드와 같음)
 *
 * 표준 라이브러리(JDK)만 쓴다(:contracts 시험 고정물 규칙).
 */
class ResStrings private constructor(
    /** "en" 또는 "ko". */
    val lang: String,
    private val strings: Map<String, String>,
    private val plurals: Map<String, Map<String, String>>,
) {
    private val locale: Locale = Locale(lang)

    val stringKeys: Set<String> get() = strings.keys
    val pluralKeys: Set<String> get() = plurals.keys

    fun has(name: String): Boolean = name in strings

    /** 문자열 리소스 [name]. [args]가 있으면 `String.format`으로 채운다. */
    fun get(name: String, vararg args: Any): String {
        val raw = strings[name] ?: error("문자열 리소스 없음($lang): $name")
        return if (args.isEmpty()) raw else String.format(locale, raw, *args)
    }

    /** 복수형 리소스 [name]. 영어는 count==1이면 one, 아니면 other. 한국어는 항상 other. */
    fun plural(name: String, count: Int, vararg args: Any): String {
        val items = plurals[name] ?: error("복수형 리소스 없음($lang): $name")
        val quantity = if (lang == "en" && count == 1 && "one" in items) "one" else "other"
        val raw = items[quantity] ?: error("복수형 항목 없음($lang): $name/$quantity")
        return String.format(locale, raw, *(if (args.isEmpty()) arrayOf<Any>(count) else args))
    }

    /** 한 폴더(`values` 또는 `values-ko`)를 읽은 결과. */
    class Parsed(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
        /** `translatable="false"`로 표시된 이름. */
        val untranslatable: Set<String>,
        /** 같은 이름이 둘 이상의 파일(또는 한 파일 안)에 있으면 여기에 모인다(aapt는 중복을 오류로 본다). */
        val duplicates: List<String>,
        /** 아무 `<string>`이나 `<plurals>` 항목이 비어 있으면 이름. */
        val empty: List<String>,
    )

    companion object {
        /** 영어(기본 자리 `values/`만). */
        fun en(resDir: File): ResStrings = load(resDir, "en")

        /** 한국어(`values-ko/` 위에 `values/`를 깔아 둠 — 한국어에 없는 키는 기본 자리 값). */
        fun ko(resDir: File): ResStrings = load(resDir, "ko")

        fun load(resDir: File, lang: String): ResStrings {
            require(lang == "en" || lang == "ko") { "지원하지 않는 언어: $lang" }
            val base = parse(File(resDir, "values"))
            if (lang == "en") return ResStrings("en", base.strings, base.plurals)
            val ko = parse(File(resDir, "values-ko"))
            return ResStrings("ko", base.strings + ko.strings, base.plurals + ko.plurals)
        }

        /** 폴더 안 모든 `.xml`의 `<string>`·`<plurals>`를 읽는다. 폴더가 없으면 빈 결과. */
        fun parse(dir: File): Parsed {
            val strings = LinkedHashMap<String, String>()
            val plurals = LinkedHashMap<String, Map<String, String>>()
            val untranslatable = LinkedHashSet<String>()
            val dup = ArrayList<String>()
            val empty = ArrayList<String>()
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.sortedBy { it.name } ?: emptyList()
            for (f in files) {
                val root = documentBuilder().parse(f).documentElement
                var n: Node? = root.firstChild
                while (n != null) {
                    if (n is Element) {
                        val name = n.getAttribute("name")
                        when (n.tagName) {
                            "string" -> {
                                if (name in strings || name in plurals) dup += "$name (${f.name})"
                                val v = unescape(n.textContent, "${f.name}:$name")
                                if (v.isEmpty()) empty += name
                                strings[name] = v
                                if (n.getAttribute("translatable") == "false") untranslatable += name
                            }
                            "plurals" -> {
                                if (name in strings || name in plurals) dup += "$name (${f.name})"
                                val items = LinkedHashMap<String, String>()
                                var c: Node? = n.firstChild
                                while (c != null) {
                                    if (c is Element && c.tagName == "item") {
                                        val v = unescape(c.textContent, "${f.name}:$name")
                                        if (v.isEmpty()) empty += "$name/${c.getAttribute("quantity")}"
                                        items[c.getAttribute("quantity")] = v
                                    }
                                    c = c.nextSibling
                                }
                                plurals[name] = items
                                if (n.getAttribute("translatable") == "false") untranslatable += name
                            }
                            "string-array", "integer-array", "array" -> error("이 도우미가 모르는 글 리소스 요소: <${n.tagName}> (${f.name}) — 문자열 배열은 쓰지 않는다")
                            else -> Unit   // color·style·dimen·id 등 글이 아닌 리소스
                        }
                    }
                    n = n.nextSibling
                }
            }
            return Parsed(strings, plurals, untranslatable, dup, empty)
        }

        private fun documentBuilder() = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()

        /**
         * aapt2의 문자열 처리. [where]는 오류 메시지용.
         * 이스케이프 안 한 작은따옴표는 aapt가 빌드 오류로 보므로 여기서도 오류로 한다(시험이 먼저 잡게).
         */
        fun unescape(raw: String, where: String = ""): String {
            val out = StringBuilder()
            var quoted = false
            var pendingSpace = false
            var i = 0
            // 큰따옴표 밖의 연속 공백은 한 칸, 맨 앞·맨 뒤 공백은 지운다
            fun emit(c: Char, literal: Boolean) {
                if (!literal && !quoted && c.isWhitespace()) {
                    if (out.isNotEmpty()) pendingSpace = true
                    return
                }
                if (pendingSpace) { out.append(' '); pendingSpace = false }
                out.append(c)
            }
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '\\' && i + 1 < raw.length -> {
                        val d = raw[i + 1]
                        i += 2
                        when (d) {
                            'n' -> emit('\n', true)
                            't' -> emit('\t', true)
                            '\'', '"', '@', '?', '\\' -> emit(d, true)
                            'u' -> {
                                require(i + 4 <= raw.length) { "\\u 이스케이프가 짧음 ($where)" }
                                emit(raw.substring(i, i + 4).toInt(16).toChar(), true)
                                i += 4
                            }
                            else -> emit(d, true)
                        }
                        continue
                    }
                    c == '"' -> quoted = !quoted
                    c == '\'' && !quoted -> error("작은따옴표는 \\'로 써야 함 — aapt 오류 ($where)")
                    else -> emit(c, false)
                }
                i++
            }
            return out.toString()
        }

        private val PLACEHOLDER = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]")

        /** 값 안의 자리표시(`%1$s` 등)를 순서대로. `%%`는 뺀다. */
        fun placeholders(value: String): List<String> =
            PLACEHOLDER.findAll(value).map { it.value }.filter { it != "%%" }.toList()

        /** 번호 없는 자리표시가 둘 이상이면 안드로이드 린트가 막는다("여러 개는 번호를 붙여라"). */
        fun unnumberedMultiples(value: String): Boolean =
            placeholders(value).count { !Regex("%\\d+\\$").containsMatchIn(it) } > 1

        /** `R$string`·`R$plurals` 같은 클래스의 `static int` 필드를 `번호 → 이름`으로(리소스 번호를 이름으로 풀 때). */
        fun idNames(rClass: Class<*>): Map<Int, String> {
            val m = HashMap<Int, String>()
            for (f in rClass.fields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers) && f.type == Int::class.javaPrimitiveType) {
                    val id = f.getInt(null)
                    val prev = m.put(id, f.name)
                    require(prev == null) { "같은 리소스 번호 $id 가 ${rClass.simpleName}.$prev 와 ${f.name} 에 있음" }
                }
            }
            return m
        }
    }
}
