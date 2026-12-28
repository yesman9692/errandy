package io.github.yesman9692.errandy.contracts.testing

import java.io.File

/**
 * 다국어(i18n) 검사 부품(docs/spec-i18n.md 5.10) — 모듈마다 시험이 이 부품을 불러 쓴다.
 *  1. [resourceProblems]: `values/`와 `values-ko/`의 키·자리표시·복수형 항목이 같은가, 빈 값·중복·기본 자리의 한글은 없는가.
 *  2. [hardcodedKorean]: `src/main`의 `.kt`·`.xml`(단 `values-ko/` 제외)에서 주석을 뺀 한글이 허용된 자리에만 있는가.
 */
object I18nChecks {
    private val HANGUL = Regex("[\\uAC00-\\uD7A3\\u3131-\\u318E]")

    /** 줄 끝 표시: 탐지 자료 줄(`// i18n:detect`)·로그 줄(`// i18n:log`, 매니페스트는 `<!-- i18n:log -->`). */
    private val MARK = Regex("(//|<!--)\\s*i18n:(detect|log)")

    /** (D) 줄 판정: 로그·내부 오류 문장. */
    private val LOG_CALL = Regex("\\b(Log\\.\\w+|error|require|requireNotNull|check|checkNotNull)\\(")

    /** 두 언어 리소스의 어긋남 목록(비면 통과). [resRoot] = 모듈의 `src/main/res`. */
    fun resourceProblems(resRoot: File): List<String> {
        val base = ResStrings.parse(File(resRoot, "values"))
        val ko = ResStrings.parse(File(resRoot, "values-ko"))
        val out = ArrayList<String>()
        base.duplicates.forEach { out += "values 중복: $it" }
        ko.duplicates.forEach { out += "values-ko 중복: $it" }
        base.empty.forEach { out += "values 빈 값: $it" }
        ko.empty.forEach { out += "values-ko 빈 값: $it" }

        val baseKeys = base.strings.keys.filter { it !in base.untranslatable }.toSet()
        val koKeys = ko.strings.keys
        (baseKeys - koKeys).forEach { out += "values-ko에 없음: $it" }
        (koKeys - baseKeys).forEach { out += "values에 없음(또는 translatable=false): $it" }
        (baseKeys intersect koKeys).forEach { k ->
            val a = ResStrings.placeholders(base.strings.getValue(k)).sorted()
            val b = ResStrings.placeholders(ko.strings.getValue(k)).sorted()
            if (a != b) out += "자리표시가 다름: $k  en=$a ko=$b"
        }
        (base.strings.values + ko.strings.values).forEach { v ->
            if (ResStrings.unnumberedMultiples(v)) out += "번호 없는 자리표시가 둘 이상: $v"
        }

        val basePl = base.plurals.keys.filter { it !in base.untranslatable }.toSet()
        (basePl - ko.plurals.keys).forEach { out += "values-ko에 복수형 없음: $it" }
        (ko.plurals.keys - basePl).forEach { out += "values에 복수형 없음: $it" }
        (basePl intersect ko.plurals.keys).forEach { k ->
            val en = base.plurals.getValue(k)
            val kr = ko.plurals.getValue(k)
            if (!en.keys.all { it == "one" || it == "other" } || "other" !in en) out += "영어 복수형 항목은 one/other(other 필수): $k ${en.keys}"
            if (kr.keys != setOf("other")) out += "한국어 복수형 항목은 other만: $k ${kr.keys}"
            val a = ResStrings.placeholders(en["other"].orEmpty()).sorted()
            val b = ResStrings.placeholders(kr["other"].orEmpty()).sorted()
            if (a != b) out += "복수형 자리표시가 다름: $k  en=$a ko=$b"
            en["one"]?.let { one ->
                if (ResStrings.placeholders(one).sorted() != a && ResStrings.placeholders(one).isNotEmpty()) {
                    // one은 숫자를 글자로 풀어 쓸 수 있다(예: "1 app" 대신 "One app") — 단 다른 자리표시를 새로 만들면 안 된다
                    if (!a.containsAll(ResStrings.placeholders(one))) out += "복수형 one이 other에 없는 자리표시를 씀: $k"
                }
            }
        }

        // T-10: 기본 자리(영어)에 한글이 있으면 프랑스어 폰이 한국어를 본다
        (base.strings + base.plurals.flatMap { (k, v) -> v.map { (q, s) -> "$k/$q" to s } }.toMap()).forEach { (k, v) ->
            if (HANGUL.containsMatchIn(v) && k !in base.untranslatable) out += "values(기본 자리)에 한글: $k"
        }
        return out
    }

    /**
     * 허용 밖 한글 목록 `경로:줄: 내용`(비면 통과). [moduleMain] = `src/main`.
     * 허용: ① [allowFiles]에 든 파일(경로 끝이 같으면 됨) ② 줄 끝 `// i18n:detect`·`// i18n:log` ③ 로그·내부 오류 호출 줄.
     * 주석(`//`·`/* */`·`<!-- -->`)과 `values-ko/`는 검사하지 않는다.
     */
    fun hardcodedKorean(moduleMain: File, allowFiles: Set<String> = emptySet()): List<String> {
        val out = ArrayList<String>()
        moduleMain.walkTopDown().filter { it.isFile && (it.name.endsWith(".kt") || it.name.endsWith(".xml")) }.forEach { f ->
            val rel = f.relativeTo(moduleMain).invariantSeparatorsPath
            if (rel.startsWith("res/values-ko/")) return@forEach
            if (allowFiles.any { rel.endsWith(it) }) return@forEach
            val raw = f.readText().split('\n')
            val stripped = (if (f.name.endsWith(".xml")) stripXmlComments(f.readText()) else stripKotlinComments(f.readText())).split('\n')
            stripped.forEachIndexed { i, line ->
                if (!HANGUL.containsMatchIn(line)) return@forEachIndexed
                val rawLine = raw.getOrElse(i) { "" }
                if (MARK.containsMatchIn(rawLine)) return@forEachIndexed
                if (f.name.endsWith(".kt") && LOG_CALL.containsMatchIn(line)) return@forEachIndexed
                out += "$rel:${i + 1}: ${line.trim()}"
            }
        }
        return out
    }

    /** 한글이 든 줄 수(주석 제외) — 모듈에 남은 하드코딩 수를 세어 보고할 때. */
    fun koreanLineCount(moduleMain: File, perFile: MutableMap<String, Int>? = null): Int {
        var total = 0
        moduleMain.walkTopDown().filter { it.isFile && (it.name.endsWith(".kt") || it.name.endsWith(".xml")) }.forEach { f ->
            val rel = f.relativeTo(moduleMain).invariantSeparatorsPath
            if (rel.startsWith("res/values-ko/")) return@forEach
            val text = f.readText()
            val n = (if (f.name.endsWith(".xml")) stripXmlComments(text) else stripKotlinComments(text)).split('\n').count { HANGUL.containsMatchIn(it) }
            if (n > 0) { total += n; perFile?.put(rel, n) }
        }
        return total
    }

    fun stripXmlComments(src: String): String =
        Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(src) { m -> m.value.replace(Regex("[^\\n]"), " ") }

    /** 코틀린 소스의 주석을 같은 길이의 공백으로 바꾼다(문자열 안의 `//`는 주석이 아니다). */
    fun stripKotlinComments(src: String): String {
        val sb = StringBuilder()
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                src.startsWith("//", i) -> {
                    val j = src.indexOf('\n', i).let { if (it < 0) n else it }
                    repeat(j - i) { sb.append(' ') }
                    i = j
                }
                src.startsWith("/*", i) -> {
                    val j = src.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    for (k in i until j) sb.append(if (src[k] == '\n') '\n' else ' ')
                    i = j
                }
                src.startsWith("\"\"\"", i) -> {
                    val j = src.indexOf("\"\"\"", i + 3).let { if (it < 0) n else it + 3 }
                    sb.append(src, i, j)
                    i = j
                }
                c == '"' || c == '\'' -> {
                    var j = i + 1
                    while (j < n && src[j] != c && src[j] != '\n') {
                        if (src[j] == '\\') j++
                        j++
                    }
                    val end = minOf(j + 1, n)
                    sb.append(src, i, end)
                    i = end
                }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }
}
