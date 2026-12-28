package io.github.yesman9692.errandy.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** HR-AC-2(글자 검사): 본 코드에서 토큰 발급 `.issue(`를 부르는 곳은 토큰 화면 하나, 증표를 만드는 곳은 :safety의 증표 장부 하나다. */
class TokenIssueSourceTest {
    private fun mainSources(): List<File> =
        listOf("../app", "../auth", "../contracts", "../mcp", "../safety", "../tunnel", "../ui")
            .map { File(it, "src/main") }.filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    @Test fun onlyTheTokenScreenCallsIssue() {
        val callers = mainSources().filter { f -> f.readText().lines().any { Regex("""\.issue\(""").containsMatchIn(it.substringBefore("//")) } }
            .map { it.name }.sorted()
        assertEquals(listOf("TokenActivity.kt"), callers)
    }

    @Test fun onlyTheTicketBookMakesTickets() {
        val makers = mainSources().filter { f -> f.readText().lines().any { l ->
            val c = l.trimStart()
            !c.startsWith("*") && !c.startsWith("/*") && !c.startsWith("class TokenTicket") && Regex("""(?<!["\w])TokenTicket\(""").containsMatchIn(l.substringBefore("//"))
        } }
            .map { it.name }.sorted()
        assertEquals(listOf("TokenTicketBook.kt"), makers)
    }
}
