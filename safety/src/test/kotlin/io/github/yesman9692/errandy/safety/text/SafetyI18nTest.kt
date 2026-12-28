package io.github.yesman9692.errandy.safety.text

import io.github.yesman9692.errandy.contracts.testing.I18nChecks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** :safety 화면 글의 다국어 시험(docs/spec-i18n.md 5.10·AC-013·AC-014): 두 언어 맞춤, 하드코딩 한글. */
class SafetyI18nTest {
    @Test fun bothLanguagesHaveTheSameKeysPlaceholdersAndPlurals() {
        assertEquals(emptyList<String>(), I18nChecks.resourceProblems(File("src/main/res")))
    }

    /** (C) 탐지 자료 전용 파일(5.10 ①): 한글 낱말 표가 코드에 그대로 남는 곳. 리소스 xml로 옮기지 않는다(5.6). */
    private val detectionFiles = setOf(
        "policy/BlockedApps.kt", "tools/screen/AppMatch.kt",
        "tools/screen/SystemProtection.kt", "notify/NotificationRedactor.kt", "tools/screen/WidgetRules.kt",
        "tools/screen/EdgeOverlay.kt", "policy/ToolNames.kt", "tools/screen/ComposeText.kt",
    )

    /**
     * M4(Claude에게 가는 글 영어화)까지 남아 있는 (B) 줄 수 — 파일별 상한. (A) 줄이 하드코딩으로 남으면 이 수를 넘어 실패한다.
     * M4가 끝나면 이 표를 비운다.
     */
    private val pendingClaudeText = emptyMap<String, Int>()

    @Test fun noHardcodedKoreanInSafetyMainExceptDetectionDataAndPendingClaudeText() {
        val root = File("src/main")
        val found = I18nChecks.hardcodedKorean(root, allowFiles = detectionFiles)
        val byFile = found.groupBy { it.substringBefore(':').removePrefix("kotlin/io/github/yesman9692/errandy/safety/") }
        val problems = ArrayList<String>()
        for ((file, lines) in byFile) {
            val allowed = pendingClaudeText[file] ?: 0
            if (lines.size > allowed) problems += "$file: 허용 $allowed 줄인데 ${lines.size}줄 — ${lines.joinToString(" | ")}"
        }
        assertEquals(emptyList<String>(), problems)
    }

    /**
     * AC-006: 탐지 표(낱말·정규식)는 코틀린 코드에 그대로 있고 리소스 xml로 옮겨지지 않았다. 표의 낱말이 리소스 파일에 **탐지 값으로** 있으면
     * 영어 폰에서 한국어 앱의 "보내기"를 못 알아본다 — 화면에 보이는 이름(종류 이름 등)은 탐지 표가 아니다.
     */
    @Test fun detectionTablesStayInCodeNotInResources() {
        val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val quotedKorean = Regex("\"[^\"\n]*[가-힣][^\"\n]*\"")
        for (name in listOf("policy/BlockedApps.kt", "tools/screen/AppMatch.kt", "tools/screen/SystemProtection.kt")) {
            assertTrue("$name 에 한글 탐지 낱말이 코드로 남아 있어야 한다", quotedKorean.findAll(File(src, name).readText()).count() >= 5)
        }
        for (d in listOf("values", "values-ko")) for (f in File("src/main/res/$d").listFiles { x -> x.name.endsWith(".xml") }!!) {
            val text = f.readText()
            assertTrue("${f.name}에 탐지 표 이름이 보인다", !Regex("(OUTBOUND_|SEND_WORDS|PAY_WORDS|FINANCIAL_|DETECT_)").containsMatchIn(text))
        }
    }

    /** FR-006: 언어가 바뀔 때 새 이름으로 바꿔 줄 알림 채널 목록이 중복 없고 두 언어에 모두 이름이 있다. */
    @Test fun localeHookChannelNamesExistInBothLanguages() {
        val ids = io.github.yesman9692.errandy.safety.SafetyLocale.CHANNELS.map { it.first }
        assertEquals(ids.size, ids.toSet().size)
        for ((id, nameRes) in io.github.yesman9692.errandy.safety.SafetyLocale.CHANNELS) {
            for (t in listOf(TestTexts.ko, TestTexts.en)) assertTrue(id, t.get(nameRes).isNotBlank())
            assertTrue(id, TestTexts.ko.get(nameRes) != TestTexts.en.get(nameRes) || id == "safety.handoff")
        }
    }
}
