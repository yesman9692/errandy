package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.RequestableSettings
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.ClipRule
import io.github.yesman9692.errandy.ui.core.Consent
import io.github.yesman9692.errandy.ui.core.ConnectGuide.Phase as P
import io.github.yesman9692.errandy.ui.core.ConnectGuide.Primary as B
import io.github.yesman9692.errandy.ui.core.Levels
import io.github.yesman9692.errandy.ui.core.Records
import io.github.yesman9692.errandy.ui.core.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** 한국어 문구를 단언하는 시험은 언어를 명시한 제공자만 쓴다(JVM 기본 로캘에 기대지 않음, docs/spec-i18n.md T-11). */
private val T: UiTexts get() = TestTexts.ko

class TextsTest {
    @Test fun everyTunnelErrorHasItsOwnSentence() {
        val texts = TunnelErrors.ALL.map { Channels.errorText(T, it) }
        assertEquals(TunnelErrors.ALL.size, texts.toSet().size)
        for (code in TunnelErrors.ALL) assertFalse(code, Channels.errorText(T, code).contains(code))
        assertTrue(Channels.errorText(T, "new_code").contains("new_code"))
    }

    @Test fun everyChannelKindHasACard() {
        // Cloudflare 고정 터널은 첫 공개에서 뺐다(HR-FR-58): 카드가 없고, 옛 저장 설정이 남아도 글은 그려진다
        assertEquals(ChannelKind.values().toSet() - ChannelKind.CLOUDFLARE_NAMED, Channels.cards(T).map { it.kind }.toSet())
        assertEquals("Cloudflare", Channels.card(T, ChannelKind.CLOUDFLARE_NAMED).title)
        assertEquals(listOf(ChannelKind.WIFI), Channels.available(T, setOf(ChannelKind.WIFI)).map { it.kind })
        assertTrue(Channels.cards(T).filter { !it.forClaudeAi }.map { it.kind }.containsAll(listOf(ChannelKind.WIFI, ChannelKind.VPN)))
    }

    @Test fun mcpUrlUsesPublicAddressElseBindAddress() {
        assertEquals("https://x.test/mcp", Channels.mcpUrl(ChannelState.Up(ChannelKind.NGROK, "127.0.0.1", 8765, "https://x.test/")))
        assertEquals("http://192.168.0.10:8765/mcp", Channels.mcpUrl(ChannelState.Up(ChannelKind.WIFI, "192.168.0.10", 8765, null)))
        assertNull(Channels.mcpUrl(ChannelState.Off))
    }

    @Test fun levelTableCoversAllLevelsAndUsesContractKeys() {
        assertEquals((SafetyLevels.MIN..SafetyLevels.MAX).toList(), Levels.all(T).map { it.level })
        assertEquals("함께하기", Levels.of(T, SafetyLevels.RECOMMENDED).name)
        assertEquals(SafetyLevels.NAMES, listOf("view", "together", "handle"))
    }

    /** 계약 기본 구현은 맡길 정도 화면을 그냥 연다 — 진짜 구현만 고른 단계를 넘긴다. */
    @Test fun openLevelFallsBackToTheLevelScreen() {
        val screens = io.github.yesman9692.errandy.contracts.testing.FakeSafetyScreens()
        screens.openLevel(3)
        assertEquals(listOf(io.github.yesman9692.errandy.contracts.SafetyScreen.LEVEL), screens.opened.toList())
    }

    /** 접근성 동의 글에 읽는 것·가는 곳·안 읽는 것·저장이 있다(M-5). */
    @Test fun consentSaysWhatIsReadWhereItGoesAndWhatIsNot() {
        val t = Consent.plainText(T)
        for (part in listOf("화면에 보이는 글", "알림", "연결 통로", "Claude", "비밀번호 칸", "허용하지 않은 앱도 이름은 알려 줘요. 은행 앱도 같아요", "이런 앱의 화면은 보내지 않고 이름만 알려요", "따로 두지 않아요")) {
            assertTrue(part, t.contains(part))
        }
        assertEquals("동의하고 설정 열기", Consent.button(T))
    }

    /** 클립보드는 우리 것이거나 읽을 수 없을 때만 비운다(M-3). */
    @Test fun clipboardIsClearedOnlyWhenOursOrUnreadable() {
        assertTrue(ClipRule.shouldClear("Errandy 비밀", "Errandy 비밀"))
        assertTrue(ClipRule.shouldClear(null, "Errandy 비밀"))
        assertFalse(ClipRule.shouldClear("메모", "Errandy 비밀"))
        assertEquals(60_000L, ClipRule.CLEAR_AFTER_MS)
    }

    /** 가장 넓은 단계(맡기기)도 돈이 나갈 때 지문이라고 적는다(기획서 7.3). */
    @Test fun loosestLevelStillSaysWhatNeedsFingerprint() {
        for (word in listOf("지문", "돈")) assertTrue(word, Levels.of(T, 3).ask.contains(word))
    }

    /** 비밀번호 칸에 isSingleLine을 켜면 가림이 풀려 토큰이 그대로 보인다. */
    @Test fun theTunnelTokenFieldStaysMasked() {
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/ConnectMethodDetailActivity.kt").readText()
        assertTrue(src.contains("TYPE_TEXT_VARIATION_PASSWORD"))
        assertFalse(Regex("isSingleLine\\s*=|setSingleLine\\(").containsMatchIn(src))
    }

    private val en: UiTexts get() = TestTexts.en
    private val seoul = TimeZone.getTimeZone("Asia/Seoul")

    @Test fun recordTextsNeverNeedMessageContent() {
        val e = ActivityEntry(0, "내 PC", "phone_tap", "ok", "pay", io.github.yesman9692.errandy.contracts.MoneyValue(java.math.BigDecimal("12000"), "KRW"))
        assertEquals("누르기", Records.action(T, e.action))
        assertEquals("결제 · Claude가 적은 금액 12,000원", Records.outText(T, e))
        assertNull(Records.outText(T, e.copy(outKind = null)))
        assertEquals("내가 거절", Records.outcome(T, "approval_denied"))
        assertEquals("안 됨(x_y)", Records.outcome(T, "x_y"))
        assertEquals("09:00", Records.time(T, 0, seoul))
        assertEquals("1월 1일", Records.day(T, 0, seoul))
        // 영어: 날짜·금액 꼴이 언어별(T-7)
        assertEquals("Tap", Records.action(en, e.action))
        assertEquals("Payment · Amount Claude wrote: ₩12,000", Records.outText(en, e))
        assertEquals("Declined by me", Records.outcome(en, "approval_denied"))
        assertEquals("Failed (x_y)", Records.outcome(en, "x_y"))
        assertEquals("Jan 1", Records.day(en, 0, seoul))
    }

    @Test fun handoffRecordsReadAsEventsNotFailures() {
        assertEquals("사람에게 넘기기", Records.action(T, "phone_handoff"))
        assertEquals("사람에게 넘김", Records.outcome(T, "start:blocked_app")); assertTrue(Records.isOk("start:blocked_app"))
        assertEquals("사람이 마침 · 142초", Records.outcome(T, "end:done:142s")); assertTrue(Records.isOk("end:done:142s"))
        assertEquals("사람이 그만둠 · 35초", Records.outcome(T, "end:cancelled:35s"))
        assertEquals("기다리다 그만둠 · 900초", Records.outcome(T, "end:timeout:900s"))
        assertEquals("넘겨주기 끝 · 3초", Records.outcome(T, "end:finished:3s"))
        assertEquals("사람이 마침", Records.outcome(T, "end:done"))
        assertEquals("Person finished · 142 s", Records.outcome(en, "end:done:142s"))
        assertEquals("Handed to a person", Records.outcome(en, "start:blocked_app"))
        assertFalse("그냥 알 수 없는 코드는 여전히 실패", Records.isOk("x_y"))
    }

    /** alpha.6: 묻기 답·저절로 이어감도 사건으로 읽힌다(A6-FR-015·046). 질문·선택지 글은 기록에 없고 번호뿐이다. */
    @Test fun alpha6AskAndAutoResumeRecordsAreReadable() {
        assertEquals("Claude가 물어봄", Records.outcome(T, "start:confirm")); assertTrue(Records.isOk("start:confirm"))
        assertEquals("Claude가 물어봄 · 답: 맞아요 · 9초", Records.outcome(T, "end:done:9s:confirm:answer=yes"))
        assertEquals("Claude가 물어봄 · 답: 아니에요 · 9초", Records.outcome(T, "end:done:9s:confirm:answer=no"))
        assertEquals("Claude가 물어봄 · 답: 3번째 · 9초", Records.outcome(T, "end:done:9s:confirm:answer=choice:3"))
        assertEquals("Claude가 물어봄 · 답: 직접 · 40초", Records.outcome(T, "end:done:40s:confirm:answer=self"))
        assertEquals("Claude가 물어봄 · 답: 그만 · 5초", Records.outcome(T, "end:cancelled:5s:confirm"))
        assertEquals("인증 뒤 저절로 이어감 · 7초", Records.outcome(T, "end:done:7s:auto"))
        assertEquals("Claude asked · answer: option 2 · 9 s", Records.outcome(en, "end:done:9s:confirm:answer=choice:2"))
        assertEquals("Continued by itself after verification · 7 s", Records.outcome(en, "end:done:7s:auto"))
        assertEquals("옛 기록은 그대로", "사람이 마침 · 142초", Records.outcome(T, "end:done:142s"))
    }

    /** 연결 사건 코드(:auth가 저장, 5.9)를 앱 언어로 풀고, 모르는 값(옛 한국어 줄)은 그대로 보여 준다(AC-018). */
    @Test fun connectionEventCodesAreDecodedInTheAppLanguage() {
        assertEquals("연결 기기 추가", Records.action(T, "client_added"))
        assertEquals("Device connected", Records.action(en, "client_added"))
        assertEquals("연결 끊김", Records.action(T, "client_revoked"))
        assertEquals("Device disconnected", Records.action(en, "client_revoked"))
        assertEquals("인증 실패 3회(최근 1시간)", Records.action(T, "auth_failed:3"))
        assertEquals("3 failed sign-ins (last hour)", Records.action(en, "auth_failed:3"))
        assertEquals("1 failed sign-in (last hour)", Records.action(en, "auth_failed:1"))
        assertEquals("auth_failed:x", Records.action(en, "auth_failed:x"))
        // 옛 한국어 줄·모르는 값은 그대로
        assertEquals("연결 기기 추가", Records.action(en, "연결 기기 추가"))
        assertEquals("인증 실패 5회(최근 1시간)", Records.action(en, "인증 실패 5회(최근 1시간)"))
        assertEquals("unknown_thing", Records.action(T, "unknown_thing"))
    }

    @Test fun clientLinesAndScopesFollowTheAppLanguage() {
        val c = io.github.yesman9692.errandy.contracts.ConnectedClient(
            io.github.yesman9692.errandy.contracts.ClientId("id"), io.github.yesman9692.errandy.contracts.ClientKind.BEARER, "내 PC", null, setOf(Scope.READ), 0, null,
        )
        assertEquals("토큰 · 이 기기가 할 수 있는 일: 보기만\n1월 1일 09:00 연결 · 아직 안 씀", Records.clientLine(T, c, seoul))
        assertEquals("Token · What this device can do: View only\nConnected Jan 1 09:00 · Not used yet", Records.clientLine(en, c, seoul))
        assertEquals("보기·조작·화면을 열지 않고 바로 하기(알람·일정 등)", Records.scopes(T, Scope.values().toSet()))
        assertEquals("View·Control·Do it without the screen (alarms, calendar and so on)", Records.scopes(en, Scope.values().toSet()))
    }

    @Test fun recordsCodeHasNoHangulStringConstants() {
        val src = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/ui/core/Records.kt").readText()
        val code = src.lines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/**") }
        assertFalse("Records.kt에 한글 문자열 상수가 없다", code.any { Regex("\"[^\"]*[가-힣][^\"]*\"").containsMatchIn(it) })
        assertFalse(java.io.File("src/main/res/values/ui_records.xml").exists())
    }

    @Test fun scopesAndTokenNames() {
        assertEquals("보기만", Records.scopes(T, setOf(Scope.READ)))
        assertEquals("내 PC", Records.tokenName(T, "  "))
        assertEquals("My PC", Records.tokenName(en, "  "))
        assertEquals(40, Records.tokenName(T, "a".repeat(100)).length)
    }

    @Test fun commandLineCarriesTheTokenOnce() {
        val cmd = String(Records.claudeCommand("https://x.test/mcp", "abc123".toCharArray()))
        assertEquals("claude mcp add --transport http errandy https://x.test/mcp --header \"Authorization: Bearer abc123\"", cmd)
    }

    @Test fun urlsWithShellCharactersAreRejected() {
        assertTrue(Records.isSafeUrl("https://my.example.com:8443"))
        assertTrue(Records.isSafeUrl("http://192.168.0.10:8765/mcp"))
        assertFalse(Records.isSafeUrl("https://a.com/;rm -rf"))
        assertFalse(Records.isSafeUrl("https://a.com/\"x"))
        assertFalse(Records.isSafeUrl("ftp://a.com"))
    }
}

class ConnectGuideTest {
    private val g = io.github.yesman9692.errandy.ui.core.ConnectGuide

    @Test fun pcRouteAlwaysOffersTokenEvenOverHttps() {
        assertEquals(B.TOKEN, g.primary(g.GROUP_PC, P.HTTPS))
        assertEquals(B.TOKEN, g.primary(g.GROUP_PC, P.LOCAL))
        assertEquals(B.NONE, g.primary(g.GROUP_PC, P.OFF))
    }

    @Test fun claudeAiRouteNeedsHttpsAndSaysSo() {
        assertEquals(B.CLAUDE, g.primary(g.GROUP_CLAUDE_AI, P.HTTPS))
        assertEquals(B.NONE, g.primary(g.GROUP_CLAUDE_AI, P.LOCAL))
        assertTrue(g.needHttpsNote(T, g.GROUP_CLAUDE_AI, P.LOCAL)!!.contains("https"))
        assertNull(g.needHttpsNote(T, g.GROUP_PC, P.LOCAL))
    }

    @Test fun phaseFollowsServerAndAddress() {
        assertEquals(P.OFF, g.phase(false, "https://x"))
        assertEquals(P.LOCAL, g.phase(true, null))
        assertEquals(P.LOCAL, g.phase(true, "http://192.168.0.2:8765"))
        assertEquals(P.HTTPS, g.phase(true, "https://x.test"))
    }

    @Test fun stepsPointAtTheCurrentOne() {
        assertEquals(0, g.steps(T, g.GROUP_CLAUDE_AI, P.OFF).second)
        assertEquals(1, g.steps(T, g.GROUP_CLAUDE_AI, P.HTTPS).second)
        assertEquals(1, g.steps(T, g.GROUP_PC, P.HTTPS).second)
        assertEquals(3, g.steps(T, g.GROUP_PC, P.OFF).first.size)
    }

    @Test fun groupWithoutExplicitChoiceFollowsSavedChannel() {
        // 홈에서 들어옴(갈래 없음) + 저장된 WIFI → pc
        assertEquals(g.GROUP_PC, g.resolveGroup(null, ChannelKind.WIFI, null))
        assertEquals(g.GROUP_PC, g.resolveGroup(null, ChannelKind.VPN, null))
        assertEquals(g.GROUP_ADVANCED, g.resolveGroup(null, ChannelKind.USER_TUNNEL, null))
        assertEquals(g.GROUP_ADVANCED, g.resolveGroup(null, ChannelKind.CLOUDFLARE_NAMED, null))
        assertEquals(g.GROUP_CLAUDE_AI, g.resolveGroup(null, ChannelKind.NGROK, null))
        assertEquals(g.GROUP_CLAUDE_AI, g.resolveGroup(null, ChannelKind.CLOUDFLARE_QUICK, null))
        // 저장된 통로가 없으면 온보딩에서 기억해 둔 갈래, 그것도 없으면 중립
        assertEquals(g.GROUP_PC, g.resolveGroup(null, null, g.GROUP_PC))
        assertEquals(g.GROUP_NEUTRAL, g.resolveGroup(null, null, null))
        // 부른 쪽이 정해 준 갈래가 우선
        assertEquals(g.GROUP_CLAUDE_AI, g.resolveGroup(g.GROUP_CLAUDE_AI, ChannelKind.WIFI, g.GROUP_PC))
    }

    @Test fun neutralGroupMakesNoRouteClaims() {
        assertEquals(B.NONE, g.primary(g.GROUP_NEUTRAL, P.OFF))
        assertNull(g.needHttpsNote(T, g.GROUP_NEUTRAL, P.LOCAL))
        assertFalse(g.showClaudeHowto(g.GROUP_NEUTRAL))
        assertFalse(g.showClaudeHowto(g.GROUP_PC))
        assertTrue(g.showClaudeHowto(g.GROUP_CLAUDE_AI))
    }

    @Test fun enteringWithoutGroupThenStartingAChannelFollowsThatChannel() {
        // 홈에서 들어옴(갈래 없음, 중립) + 켠 통로 → 그 통로의 갈래
        assertEquals(g.GROUP_CLAUDE_AI, g.groupAfterStart(false, g.GROUP_NEUTRAL, ChannelKind.NGROK))
        assertEquals(g.GROUP_CLAUDE_AI, g.groupAfterStart(false, g.GROUP_PC, ChannelKind.CLOUDFLARE_QUICK))
        assertEquals(g.GROUP_PC, g.groupAfterStart(false, g.GROUP_CLAUDE_AI, ChannelKind.WIFI))
        assertEquals(g.GROUP_ADVANCED, g.groupAfterStart(false, g.GROUP_NEUTRAL, ChannelKind.USER_TUNNEL))
        // 부른 쪽이 갈래를 정해 줬거나 통로 종류를 모르면 그대로
        assertEquals(g.GROUP_PC, g.groupAfterStart(true, g.GROUP_PC, ChannelKind.NGROK))
        assertEquals(g.GROUP_NEUTRAL, g.groupAfterStart(false, g.GROUP_NEUTRAL, null))
    }

    @Test fun startingAChannelDoesNotCollapseAnOpenedAdvancedSection() {
        // 고급을 펼친 채 VPN을 켜면 갈래는 pc로 바뀌어도 펼친 칸은 그대로
        val newGroup = g.groupAfterStart(false, g.GROUP_ADVANCED, ChannelKind.VPN)
        assertEquals(g.GROUP_PC, newGroup)
        assertTrue(g.keepAdvancedOpen(true, newGroup, startedCardIsAdvanced = true))
        assertTrue(g.keepAdvancedOpen(true, newGroup, startedCardIsAdvanced = false))
        // 안 펼쳤는데 고급 카드를 켰으면 보이게, 둘 다 아니면 접힌 채
        assertTrue(g.keepAdvancedOpen(false, newGroup, startedCardIsAdvanced = true))
        assertFalse(g.keepAdvancedOpen(false, g.GROUP_CLAUDE_AI, startedCardIsAdvanced = false))
        assertTrue(g.keepAdvancedOpen(false, g.GROUP_ADVANCED, startedCardIsAdvanced = false))
    }

    @Test fun neutralGroupOverHttpsShowsClaudeButtonTokenButtonAndHowto() {
        assertEquals(B.CLAUDE, g.primary(g.GROUP_NEUTRAL, P.HTTPS))
        assertTrue(g.showTokenToo(g.GROUP_NEUTRAL, P.HTTPS))
        assertTrue(g.showHowto(g.GROUP_NEUTRAL, P.HTTPS))
        // https가 아니면 중립은 순서 카드도 없다
        assertFalse(g.showHowto(g.GROUP_NEUTRAL, P.LOCAL))
        assertFalse(g.showHowto(g.GROUP_NEUTRAL, P.OFF))
        // PC 갈래는 https여도 순서 카드가 없다(주 단추가 토큰)
        assertFalse(g.showHowto(g.GROUP_PC, P.HTTPS))
        assertTrue(g.showHowto(g.GROUP_CLAUDE_AI, P.OFF))
    }

    @Test fun helloDelaysNeverRunShortOfLines() {
        val k = io.github.yesman9692.errandy.ui.widget.Kit
        assertEquals(k.HELLO_DELAYS, k.helloDelays(5))
        assertEquals(3, k.helloDelays(3).size)
        val seven = k.helloDelays(7)
        assertEquals(7, seven.size)
        assertEquals(seven.sorted(), seven)
        assertEquals(0, k.helloDelays(0).size)
    }

    @Test fun claudeAiHowtoIsTheShortApprovedText() {
        val all = g.claudeAiHowto(T) + g.claudeAiNotes(T)
        for (s in listOf("로그인", "설정 › 커넥터", "사용자 지정 커넥터 추가", "4자리", "[연결]을 다시")) assertTrue(s, all.contains(s))
    }

    @Test fun turnedOffOutcomeReadsAsATurnedOffThing() {
        assertEquals("꺼 둔 일", Records.outcome(T, "turned_off"))
    }

    @Test fun levelCardSpeechHasNameRecommendationAndOneLineAndOnlyTheChosenCardExpands() {
        val two = Levels.of(T, 2); val one = Levels.of(T, 1)
        val on = Levels.cardSpeech(T, two, true); val off = Levels.cardSpeech(T, two, false)
        assertEquals("2 · 함께하기, 추천, ${two.oneLine}", off)
        assertTrue(on, on.startsWith(off) && on.contains(two.can) && on.contains(two.ask) && on.contains(two.never))
        assertEquals("1 · 보기만, ${one.oneLine}", Levels.cardSpeech(T, one, false))
    }
}
