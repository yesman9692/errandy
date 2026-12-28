package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.testing.I18nChecks
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.ChecklistSummary
import io.github.yesman9692.errandy.ui.core.Consent
import io.github.yesman9692.errandy.ui.core.ConnectGuide
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.core.HomeInput
import io.github.yesman9692.errandy.ui.core.Levels
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** :ui 화면 글의 다국어 시험(docs/spec-i18n.md 5.10·AC-013·AC-014): 두 언어 맞춤, 하드코딩 한글, 영어 표본, 복수형. */
class UiI18nTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en
    private val hangul = Regex("[\\uAC00-\\uD7A3]")

    @Test fun bothLanguagesHaveTheSameKeysPlaceholdersAndPlurals() {
        val problems = I18nChecks.resourceProblems(File("src/main/res"))
        assertEquals(emptyList<String>(), problems)
    }

    /** `:ui` 본 코드에 하드코딩 한글이 없다(AC-013) — 임시 허용 목록 없음. */
    @Test fun noHardcodedKoreanInUiMain() {
        val found = I18nChecks.hardcodedKorean(File("src/main"), allowFiles = emptySet())
        assertEquals(emptyList<String>(), found)
    }

    /** 정의만 있고 쓰이지 않는 글(죽은 키)이 없다 — 번역할 일이 늘지 않게. */
    @Test fun everyUiKeyIsUsedByTheCode() {
        val code = File("src/main/kotlin").walkTopDown().filter { it.name.endsWith(".kt") }.joinToString("\n") { it.readText() }
        val defined = ResUiTexts.STRING_NAMES.values.filter { it.startsWith("ui_") } + ResUiTexts.PLURAL_NAMES.values.filter { it.startsWith("ui_") }
        for (k in defined) assertTrue("쓰이지 않는 키: $k", code.contains("R.string.$k") || code.contains("R.plurals.$k"))
    }

    private fun input(
        settingsLeft: Int = 0,
        windowMs: Long = 0,
        server: ServerState = ServerState.Stopped,
        channel: ChannelState = ChannelState.Off,
        level: Int = 2,
    ): HomeInput {
        val pending = PermKey.values().take(settingsLeft)
        return HomeInput(
            safety = SafetySnapshot(false, false, true, OperatingMode.FULL, false, true, true, true, level, emptySet()),
            server = server, channel = channel, clients = 2, windowMs = windowMs, usage = null,
            checklist = ChecklistSummary(10, 10 + settingsLeft, settingsLeft == 0, pending, pending, false),
            addressChanged = false,
        )
    }

    @Test fun settingsLeftValueInBothLanguages() {
        fun value(t: io.github.yesman9692.errandy.ui.core.UiTexts, n: Int) = Home.view(t, input(settingsLeft = n)).rows.first { it.action.id == "home_settings_open" }.value
        assertEquals("1 left", value(en, 1))
        assertEquals("2 left", value(en, 2))
        assertEquals("2개 남음", value(ko, 2))
        assertEquals("권한 모두 켜짐", value(ko, 0))
        assertEquals("All permissions on", value(en, 0))
    }

    @Test fun homeSampleInEnglish() {
        val v = Home.view(
            en, input(windowMs = 61_000, server = ServerState.Running("127.0.0.1", 8765), channel = ChannelState.Up(ChannelKind.WIFI, "192.168.0.10", 8765, null)),
        )
        assertEquals("Standing by", v.headline)
        assertEquals("Ask Claude to run an errand", v.subline)
        assertEquals("about 2 min", Home.remaining(en, 61_000))
        assertEquals("Waiting for a new device", v.rows.first { it.action.id == "home_channel_change" }.value)
        assertEquals("Trust level", v.rows.first { it.action.id == "home_level_open" }.action.label)
        assertEquals("Together", v.rows.first { it.action.id == "home_level_open" }.value)
        assertEquals("Emergency stop", v.emergencyStop!!.label)
        assertEquals("Open Claude", v.big.label)
        // 한국어 폰의 화면
        val k = Home.view(
            ko, input(windowMs = 61_000, server = ServerState.Running("127.0.0.1", 8765), channel = ChannelState.Up(ChannelKind.WIFI, "192.168.0.10", 8765, null)),
        )
        assertEquals("곁에서 대기 중", k.headline)
        assertEquals("Claude에게 심부름을 시켜 보세요", k.subline)
        assertEquals("맡길 정도", k.rows.first { it.action.id == "home_level_open" }.action.label)
        assertEquals("함께하기", k.rows.first { it.action.id == "home_level_open" }.value)
    }

    @Test fun englishTextsContainNoKoreanAndKoreanContainsKorean() {
        for (code in TunnelErrors.ALL) {
            assertFalse(code, hangul.containsMatchIn(Channels.errorText(en, code)))
            assertTrue(code, hangul.containsMatchIn(Channels.errorText(ko, code)))
        }
        assertEquals(TunnelErrors.ALL.size, TunnelErrors.ALL.map { Channels.errorText(en, it) }.toSet().size)
        assertFalse(hangul.containsMatchIn(Consent.plainText(en)))
        assertFalse(hangul.containsMatchIn(Checklist.items(en, 36).joinToString { it.title + it.reason + it.howTo.orEmpty() }))
        assertFalse(hangul.containsMatchIn(Levels.all(en).joinToString { it.name + it.oneLine + it.can + it.ask + it.never }))
        assertFalse(hangul.containsMatchIn(Step.values().joinToString { en.get(it.labelRes) }))
        val g = ConnectGuide
        assertFalse(hangul.containsMatchIn(g.claudeAiHowto(en) + g.claudeAiNotes(en) + g.steps(en, g.GROUP_PC, ConnectGuide.Phase.OFF).first.joinToString()))
    }

    /** 브랜드 이름(Errandy·Claude)과 쓰는 곳이 인용하는 화면 이름은 두 언어에서 같은 자리에 같은 이름이 있다. */
    @Test fun levelNamesFollowTheGlossary() {
        assertEquals(listOf("View only", "Together", "Hand over"), Levels.all(en).map { it.name })
        assertEquals(listOf("보기만", "함께하기", "맡기기"), Levels.all(ko).map { it.name })
    }

    @Test fun textsDoNotDependOnTheDefaultLocale() {
        val before = Locale.getDefault()
        try {
            val results = listOf(Locale.forLanguageTag("ko-KR"), Locale.US, Locale.forLanguageTag("tr-TR"), Locale.forLanguageTag("ar-EG")).map { l ->
                Locale.setDefault(l)
                Home.view(en, input(settingsLeft = 2, windowMs = 61_000)).rows.map { it.value } + Channels.usageText(en, io.github.yesman9692.errandy.contracts.TunnelUsage(0, 1234567, 5_000_000, null, null))
            }
            assertEquals(1, results.toSet().size)
        } finally {
            Locale.setDefault(before)
        }
        assertNotEquals(Home.view(ko, input(settingsLeft = 2)).rows.map { it.value }, Home.view(en, input(settingsLeft = 2)).rows.map { it.value })
    }
}
