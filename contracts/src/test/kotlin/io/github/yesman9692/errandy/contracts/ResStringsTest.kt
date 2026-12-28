package io.github.yesman9692.errandy.contracts

import io.github.yesman9692.errandy.contracts.testing.I18nChecks
import io.github.yesman9692.errandy.contracts.testing.ResStrings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 다국어 시험 도우미(ResStrings)와 검사 부품(I18nChecks)의 자체 시험. */
class ResStringsTest {
    private fun res(en: String, ko: String): File {
        val root = Files.createTempDirectory("res").toFile()
        File(root, "values").mkdirs()
        File(root, "values-ko").mkdirs()
        File(root, "values/s.xml").writeText("<resources>$en</resources>")
        File(root, "values-ko/s.xml").writeText("<resources>$ko</resources>")
        return root
    }

    @Test fun unescapeFollowsAapt() {
        assertEquals("a b", ResStrings.unescape("  a \n   b  "))
        assertEquals("it's", ResStrings.unescape("it\\'s"))
        assertEquals("say \"hi\"", ResStrings.unescape("say \\\"hi\\\""))
        assertEquals("a\nb", ResStrings.unescape("a\\nb"))
        assertEquals("  keep  ", ResStrings.unescape("\"  keep  \""))
        assertEquals("quote removed", ResStrings.unescape("quote \"removed\""))
        assertEquals("·", ResStrings.unescape("\\u00b7"))
        assertFailsWith<IllegalStateException> { ResStrings.unescape("it's") }
    }

    @Test fun koreanFallsBackToDefaultAndPluralsPickByLanguage() {
        val r = res(
            """<string name="a">Hello %1${'$'}s</string><string name="only_en">Only</string>
               <plurals name="n"><item quantity="one">%1${'$'}d item</item><item quantity="other">%1${'$'}d items</item></plurals>""",
            """<string name="a">안녕 %1${'$'}s</string>
               <plurals name="n"><item quantity="other">%1${'$'}d개</item></plurals>""",
        )
        val en = ResStrings.en(r)
        val ko = ResStrings.ko(r)
        assertEquals("Hello Bo", en.get("a", "Bo"))
        assertEquals("안녕 Bo", ko.get("a", "Bo"))
        assertEquals("Only", ko.get("only_en"))
        assertEquals("1 item", en.plural("n", 1))
        assertEquals("2 items", en.plural("n", 2))
        assertEquals("1개", ko.plural("n", 1))
        assertEquals("2개", ko.plural("n", 2))
    }

    @Test fun idNamesReadsStaticIntFields() {
        assertEquals(mapOf(1 to "one", 2 to "two"), ResStrings.idNames(Ids::class.java))
    }

    object Ids {
        @JvmField val one = 1
        @JvmField val two = 2
    }

    @Test fun parityProblemsAreFound() {
        val ok = res(
            """<string name="a">%1${'$'}s of %2${'$'}d</string><string name="brand" translatable="false">Errandy</string>""",
            """<string name="a">%2${'$'}d 중 %1${'$'}s</string>""",
        )
        assertEquals(emptyList(), I18nChecks.resourceProblems(ok))

        val bad = res(
            """<string name="a">%1${'$'}s</string><string name="b">B</string><string name="c">한글</string>""",
            """<string name="a">없음</string><string name="x">X</string><string name="c">C</string>""",
        )
        val p = I18nChecks.resourceProblems(bad).joinToString("\n")
        assertTrue("values-ko에 없음: b" in p, p)
        assertTrue("values에 없음(또는 translatable=false): x" in p, p)
        assertTrue("자리표시가 다름: a" in p, p)
        assertTrue("values(기본 자리)에 한글: c" in p, p)
    }

    @Test fun hardcodedKoreanSkipsCommentsMarkedAndLogLines() {
        val main = Files.createTempDirectory("main").toFile()
        File(main, "kotlin").mkdirs()
        File(main, "res/values-ko").mkdirs()
        File(main, "kotlin/A.kt").writeText(
            """
            // 주석의 한글
            /* 블록 주석의 한글 */
            val ok = "https://example.test" // 줄 끝 주석 한글
            val a = "화면 글"
            val b = listOf("보내기") // i18n:detect
            fun f() { Log.w("t", "로그 한글") }
            val c = "a" + error("내부 오류 한글")
            val d = "섞임" // i18n:log
            """.trimIndent(),
        )
        File(main, "kotlin/Allowed.kt").writeText("val x = \"허용 파일\"")
        File(main, "res/values-ko/s.xml").writeText("<resources><string name=\"a\">한글</string></resources>")
        File(main, "res/other.xml").writeText("<!-- 한글 주석 --><resources><string name=\"a\">한글 값</string></resources>")
        val found = I18nChecks.hardcodedKorean(main, allowFiles = setOf("Allowed.kt"))
        assertEquals(2, found.size, found.joinToString("\n"))
        assertTrue(found.any { it.startsWith("kotlin/A.kt:4:") }, found.toString())
        assertTrue(found.any { it.startsWith("res/other.xml:") }, found.toString())
    }
}
