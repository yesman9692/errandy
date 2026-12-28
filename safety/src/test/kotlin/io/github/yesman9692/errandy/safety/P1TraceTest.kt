package io.github.yesman9692.errandy.safety

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * V-AC-059: 릴리스 빌드에 들어가는 :safety 소스·자원(`src/main`, `src/release`)에 개인 흔적(사람 이름·옛 패키지)이 없다.
 * 찾을 낱말과 옛 앱의 패키지 이름은 git에서 제외한 파일(저장소 뿌리의 `state/`)에만 둔다. 파일이 없으면 건너뛴다.
 */
class P1TraceTest {
    private fun localList(path: String): List<String> {
        val f = File("../state/$path")
        assumeTrue("state/$path 파일이 없어 검사하지 못함", f.isFile)
        val words = f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue("state/$path 파일이 비어 있음", words.isNotEmpty())
        return words
    }

    @Test fun releaseSourcesHaveNoPersonalTraces() {
        val forbidden = localList("personal-words.txt")
        val hits = ArrayList<String>()
        for (dir in listOf("src/main", "src/release")) {
            File(dir).walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml", "json", "txt") }.forEach { f ->
                f.readLines(Charsets.UTF_8).forEachIndexed { i, l -> if (forbidden.any { l.contains(it, ignoreCase = true) }) hits += "${f.path}:${i + 1}" }
            }
        }
        assertTrue("개인 흔적: $hits", hits.isEmpty())
        assertTrue("검사 대상이 있어야 한다", File("src/main/kotlin").walkTopDown().count { it.extension == "kt" } > 50)
    }

    /** 설계서 1.2-1·7.5: 안전 코어 화면은 색을 직접 쓰지 않고 역할 토큰(SafetyColors)만 쓴다. */
    @Test fun safetyScreensUseRoleTokensOnly() {
        val bad = Regex("""Color\.(RED|GRAY|GREEN|BLUE|YELLOW|BLACK|WHITE|rgb|parseColor)|0x[Ff]{2}[0-9A-Fa-f]{6}|"#[0-9A-Fa-f]{6}""")
        val hits = (File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui").walkTopDown() + File("src/main/kotlin/io/github/yesman9692/errandy/safety/overlay").walkTopDown())
            .filter { it.isFile && it.extension == "kt" && it.name != "SafetyColors.kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (bad.containsMatchIn(l)) "${f.name}:${i + 1}" else null } }.toList()
        assertTrue("직접 쓴 색: $hits", hits.isEmpty())
    }

    /** V-FR-035: 옛 앱의 패키지 이름은 어느 소스 묶음에도 글자로 적지 않는다(개발판도 로컬 파일에서 읽는다). */
    @Test fun oldPackageNameIsNotWrittenInSources() {
        val names = localList("coexist/errandy-coexist-packages.txt")
        val hits = File("src").walkTopDown().filter { f -> f.isFile && f.extension in setOf("kt", "xml", "json", "txt") && names.any { it in f.readText(Charsets.UTF_8) } }
            .map { it.path }.toList()
        assertTrue("옛 패키지 이름: $hits", hits.isEmpty())
    }
}
