package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.contracts.ToolHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 실기 보완 10번: Claude에게 보이는 문구(오류 설명·안내 표식) 속 phone_* 이름은 공개 도구여야 한다. 내부 등록 이름(정책 키)은 문구에 쓰지 않는다. */
class ToolHintsTest {
    private val root = File("src/main/kotlin/io/github/yesman9692/errandy/safety")

    @Test fun claudeVisibleTextsNameOnlyPublicTools() {
        assertTrue("소스 폴더를 못 찾으면 이 시험이 아무것도 검사하지 못한다: ${root.absolutePath}", root.isDirectory)
        val visibleLine = Regex("""ToolException\(|ErrorDetails|"hint"|"message"|"note"|"detail"|CLAUDE_APP_FOREGROUND_MESSAGE\s*=""")
        val bad = mutableListOf<String>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEachIndexed { i, line ->
                if (!visibleLine.containsMatchIn(line)) return@forEachIndexed
                // 줄 안의 문자열 리터럴만 본다(함수 호출 인자로 쓴 등록 이름 상수는 제외)
                for (lit in Regex(""""((?:[^"\\]|\\.)*)"""").findAll(line)) {
                    for (m in ToolHints.NAME_REGEX.findAll(lit.groupValues[1])) {
                        if (m.value !in ToolHints.PUBLIC_TOOL_NAMES) bad += "${f.name}:${i + 1} ${m.value}"
                    }
                }
            }
        }
        assertTrue("Claude에게 보이는 문구에 공개 도구가 아닌 이름: $bad", bad.isEmpty())
    }

    @Test fun foregroundMessageUsesHints() {
        assertTrue(CLAUDE_APP_FOREGROUND_MESSAGE.contains(ToolHints.OPEN_APP))
        assertEquals(true, claudeAppForeground().getString("message").contains("phone_navigate"))
    }
}
