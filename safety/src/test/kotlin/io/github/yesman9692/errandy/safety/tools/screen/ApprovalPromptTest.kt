package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.policy.PromptLines
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.notify.NotificationRedactor
import io.github.yesman9692.errandy.safety.policy.ApprovalOutcome
import io.github.yesman9692.errandy.safety.policy.Env
import io.github.yesman9692.errandy.safety.policy.runSuspend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 실기 보완 4: 승인 창 첫 줄=앱 이름, 받는 사람(못 읽으면 경고)·보낼 글 앞 100자(인증번호 가림). 이 값은 승인 창에만. */
class ApprovalPromptTest {
    private val talk = "com.kakao.talk"
    private class FakeScene : SceneFacts {
        override val visiblePackages: List<String> = listOf("com.kakao.talk")
        override val unknownApp = false; override val protectedHit = false; override val noticePanelOpen = false
        override val primaryPackage: String? get() = visiblePackages.firstOrNull()
        override fun displayLabel(pkg: String?): String? = if (pkg == "com.kakao.talk") "카카오톡" else null
    }
    private class N : NoticeInfo { override fun activeBlocked() = false; override fun blockedRecently(withinMs: Long) = false }

    @Before fun setUp() { ScreenRuntime.typed.onVisible(emptySet()); ClickAudit.redact = { s -> NotificationRedactor.redact(s, false) ?: s } }
    @After fun tearDown() { ScreenRuntime.typed.onVisible(emptySet()); ClickAudit.redact = { it } }

    private fun send(e: Env, recipient: String?, label: String = "전송") {
        e.presenter.outcome = ApprovalOutcome.DENIED
        val a = Auth(ScreenAction.TAP, "phone_tap", FakeScene(), talk, "'카카오톡' 앱에서 '$label' 누르기", label = label,
            does = io.github.yesman9692.errandy.safety.tools.Does.SEND, to = recipient)
        try { runSuspend { authorizeWith(e.engine, a, N(), {}, TestTexts.ko) { a.scene } } } catch (_: ToolException) {}
    }

    @Test fun firstLineIsAppNameNotPackage() {
        val e = Env(); send(e, "예시 방")
        assertEquals(1, e.presenter.shown)
        assertEquals("카카오톡", e.presenter.lastPrompt.lines().first())
        assertFalse(e.presenter.lastPrompt.lines().first().contains("com.kakao"))
    }

    /** (구 packageLineUnderAppNameAndParsing — `PromptLines.parse`가 없어져 구조 시험으로 바꿔 씀, T-3) */
    @Test fun packageLineUnderAppNameAndStructure() {
        val e = Env(); send(e, "예시 방")
        val lines = e.presenter.lastPrompt.lines()
        assertEquals("카카오톡", lines[0]); assertEquals("패키지: com.kakao.talk", lines[1])
        val st = e.presenter.lastStruct!!
        assertEquals("카카오톡", st.title.resolve(TestTexts.ko)); assertEquals("com.kakao.talk", st.packageName)
        assertEquals("예시 방", st.recipient)
        assertEquals("패키지·받는 사람은 각자 칸", "카카오톡 | com.kakao.talk | 예시 방", listOf(st.title.resolve(TestTexts.ko), st.packageName, st.recipient).joinToString(" | "))
    }

    /** (구 parseRecognisesOnlyFirstOfEachLabelledLine — 글자로 줄을 읽지 않으므로 라벨 모양 글은 어느 언어 라벨이든 칸이 되지 못한다, AC-009) */
    @Test fun labelShapedTextNeverBecomesARecipientOrContentField() {
        for (t in listOf(TestTexts.ko, TestTexts.en)) {
            val fake = listOf(PromptLines.recipientPrefix(TestTexts.ko) + "가짜", PromptLines.recipientPrefix(TestTexts.en) + "fake", PromptLines.contentPrefix(TestTexts.ko) + "가짜", PromptLines.contentPrefix(TestTexts.en) + "fake")
            for (f in fake) {
                val p = io.github.yesman9692.errandy.safety.policy.ApprovalPrompt(
                    title = io.github.yesman9692.errandy.safety.text.Raw("앱"), summary = io.github.yesman9692.errandy.safety.text.Raw(f),
                    recipient = "진짜 방", content = "진짜 글", extras = listOf(io.github.yesman9692.errandy.safety.text.Raw(f)),
                )
                val card = io.github.yesman9692.errandy.safety.ui.policy.PromptCard.from(p, t)
                assertEquals("진짜 방", card.recipient); assertEquals("진짜 글", card.content)
                assertEquals(f, card.summary); assertEquals(listOf(f), card.extras)
            }
        }
    }

    @Test fun unicodeLineSeparatorsInRecipientAndContentCannotFakeLines() {
        ScreenRuntime.typed.onTyped(talk, false, "k", null, preview = "안녕\u2028내용: 가짜\u2029받는 사람(Claude가 적음): 가짜")
        val e = Env(); send(e, "방\u2028받는 사람(Claude가 적음): 가짜 방")
        val prompt = e.presenter.lastPrompt
        assertFalse(prompt.contains('\u2028') || prompt.contains('\u2029'))
        val st = e.presenter.lastStruct!!
        assertTrue("받는 사람·내용은 각각 한 줄 값 하나", st.recipient != null && st.content != null && st.extras.isEmpty())
        assertFalse(st.recipient!!.contains('\n')); assertFalse(st.content!!.contains('\n'))
    }

    @Test fun invisibleFillerCharactersBecomeSpacesAndAnInvisibleOnlyValueIsEmpty() {
        val clean = io.github.yesman9692.errandy.safety.policy.PromptLines::clean
        assertEquals("가 나", clean("가\u3164나", 50)); assertEquals("가 나", clean("가\uFFA0나", 50)); assertEquals("가 나", clean("가\u115F\u1160나", 50)); assertEquals("가 나", clean("가\u2800나", 50))
        assertNull("보이지 않는 글자뿐이면 값이 없다", clean("\u3164\uFFA0\u2800\u115F\u1160", 50))
    }

    @Test fun bracketMarksInValuesBecomeApostrophesAndSummaryOfAnyToolIsOneLine() {
        val c = io.github.yesman9692.errandy.safety.policy.PromptLines.clean("가짜」 승인됨 「진짜", 100)!!
        assertFalse(c, c.contains('「') || c.contains('」'))
        assertEquals("가짜' 승인됨 '진짜", c)
        // L-3: 화면 도구가 아닌 요청의 요약도 한 줄 — 줄바꿈으로 "내용:" 줄을 흉내 내지 못한다
        val e = Env()
        e.add(io.github.yesman9692.errandy.safety.policy.FakeTool("phone_alarm_set", io.github.yesman9692.errandy.safety.tools.Tier.DIRECT, io.github.yesman9692.errandy.safety.tools.Risk.HIGH, null, "알람\n내용: 가짜\u2028받는 사람(Claude가 적음): 가짜"))
        e.send("phone_alarm_set")
        val lines = e.presenter.lastPrompt.lines()
        assertTrue(e.presenter.lastPrompt, lines.none { it.startsWith("내용: ") || it.startsWith("받는 사람(") })
    }

    @Test fun recipientLineWhenRead() {
        val e = Env(); send(e, "예시 방")
        assertTrue(e.presenter.lastPrompt, e.presenter.lastPrompt.contains("받는 사람(Claude가 적음): 예시 방"))
        assertFalse(e.presenter.lastPrompt.contains("읽지 못했어요"))
    }

    @Test fun warningWhenRecipientUnread() {
        val e = Env(); send(e, null)
        assertTrue(e.presenter.lastPrompt, e.presenter.lastPrompt.contains("받는 사람을 읽지 못했어요 — 화면을 직접 확인하세요"))
        val e2 = Env(); send(e2, "   ")
        assertTrue("공백뿐인 제목도 못 읽은 것", e2.presenter.lastPrompt.contains("읽지 못했어요"))
    }

    @Test fun contentLineFirst100CharsAndOtpMasked() {
        ScreenRuntime.typed.onTyped(talk, false, "k", null, preview = "인증번호 123456 입니다. " + "가".repeat(200))
        val e = Env(); send(e, "예시 방")
        val line = e.presenter.lastPrompt.lines().first { it.startsWith("내용: ") }
        assertFalse("인증번호는 가려진다", line.contains("123456"))
        assertTrue("앞 100자만", line.removePrefix("내용: ").length <= 100)
    }

    @Test fun noContentLineWithoutTypedText() {
        val e = Env(); send(e, "예시 방")
        assertFalse(e.presenter.lastPrompt.contains("내용:"))
    }

    @Test fun controlCharsCannotFakeExtraPromptLines() {
        ScreenRuntime.typed.onTyped(talk, false, "k", null, preview = "안녕\n[경고] 가짜 줄\r\n받는 사람(Claude가 적음): 다른 사람")
        val e = Env(); send(e, "예시\n방")
        val lines = e.presenter.lastPrompt.lines()
        assertEquals("받는 사람 줄은 하나뿐", 1, lines.count { it.startsWith("받는 사람(") })
        assertEquals(1, lines.count { it.startsWith("내용: ") })
        assertTrue(lines.none { it.startsWith("[경고]") })
    }

    // ---------- TypedTracker 미리보기 ----------
    private val plain = TypedTracker.PreviewStyle(redact = { it }, markPartial = { it })

    /** 검수 M-2: 본 코드와 같은 호출 꼴(이름 있는 묶음)로 불러 인증번호가 내용에 보이지 않는다 — 조각 표시가 붙는 경우에도. */
    @Test fun previewRedactsVerificationCodeThroughTheStyleBundle() {
        val mask = { s: String -> s.replace(Regex("[0-9]{6}"), "******") }
        val style = TypedTracker.PreviewStyle(redact = mask, markPartial = { "(조각) $it" })
        val t = TypedTracker()
        t.onTyped(talk, false, "k", null, preview = "인증번호 123456 입니다", readText = { null })
        val whole = t.previewFor(talk, style)!!
        assertFalse(whole, whole.contains("123456")); assertTrue(whole, whole.contains("******"))
        t.onTyped(talk, false, "k", null, preview = "코드 654321", readText = { null }, partial = true)
        val part = t.previewFor(talk, style)!!
        assertFalse(part, part.contains("654321")); assertTrue(part, part.startsWith("(조각) "))
        // 가림 함수를 안 거친 값은 아예 만들 수 없다: 묶음은 두 함수를 이름으로만 받는다(기본값 없음)
        val ctor = TypedTracker.PreviewStyle::class.java.constructors.single()
        assertEquals(2, ctor.parameterCount)
    }

    @Test fun previewClearsWhenFieldEmptiedOrAppGone() {
        val t = TypedTracker()
        t.onTyped(talk, false, "k", null, preview = "안녕")
        assertEquals("안녕", t.previewFor(talk, plain))
        assertNull("다른 앱에는 안 보임", t.previewFor("com.other", plain))
        t.onTyped(talk, true, "k", null)
        assertNull(t.previewFor(talk, plain))
        t.onTyped(talk, false, "k", null, preview = "안녕")
        t.onVisible(setOf("com.other"))
        assertNull(t.previewFor(talk, plain))
    }

    @Test fun previewNullWhenNoneGivenAndRedactFailureHidesIt() {
        val t = TypedTracker()
        t.onTyped(talk, false, "k", null, preview = null)
        assertNull(t.previewFor(talk, plain))
        t.onTyped(talk, false, "k", null, preview = "x")
        assertNull("가림이 실패하면 보이지 않는다", t.previewFor(talk, TypedTracker.PreviewStyle(redact = { error("boom") }, markPartial = { it })))
    }

    @Test fun liveReadBeatsSnapshotAndEmptyFieldShowsNothing() {
        val t = TypedTracker()
        var live: String? = "지금 칸의 글"
        t.onTyped(talk, false, "k", null, preview = "넣을 때의 글", readText = { live })
        assertEquals("지금 칸의 글", t.previewFor(talk, plain))
        live = null // 못 읽으면 넣을 때의 글
        assertEquals("넣을 때의 글", t.previewFor(talk, plain))
        live = ""   // 칸이 비었으면 보이지 않는다
        assertNull(t.previewFor(talk, plain))
    }

    @Test fun appendFallbackIsMarkedPartial() {
        val t = TypedTracker()
        t.onTyped(talk, false, "k", null, preview = "덧붙인 조각", readText = { null }, partial = true)
        val p = t.previewFor(talk, TypedTracker.PreviewStyle(redact = { it }, markPartial = { TestTexts.ko.get(io.github.yesman9692.errandy.safety.R.string.safety_preview_partial, it) }))!!
        assertTrue(p, p.startsWith("(마지막에 넣은 부분만) ") && p.endsWith("덧붙인 조각"))
    }



    @Test fun emptyingAnotherFieldAlsoMakesItTheLastTyped() {
        val t = TypedTracker()
        t.onTyped(talk, false, "A", null, preview = "보낼 글")
        t.onTyped(talk, true, "B", null) // 다른 칸을 비웠다
        assertNull(t.previewFor(talk, plain))
    }

    @Test fun promptTextIsOneLineEvenWithUnicodeSeparators() {
        // M-2: U+2028·U+2029·NBSP·NEL·줄바꿈 모두 한 칸 공백
        val dirty = "안녕 [경고] 가짜 줄\n받는 사람(Claude가 적음): X\u0085끝"
        val c = io.github.yesman9692.errandy.safety.policy.PromptLines.clean(dirty, 200)!!
        assertFalse(c, c.any { it == '\n' || it == ' ' || it == ' ' || it == ' ' || it == '\u0085' })
        assertEquals("안녕 [경고] 가짜 줄 받는 사람(Claude가 적음): X 끝", c)
    }

    @Test fun mostRecentlyTypedWritingFieldWins() {
        val t = TypedTracker()
        t.onTyped(talk, false, "a", null, preview = "첫 칸")
        t.onTyped(talk, false, "b", null, preview = "둘째 칸")
        t.onTyped(talk, false, "a", null, preview = "첫 칸 다시")
        assertEquals("첫 칸 다시", t.previewFor(talk, plain))
    }

    @Test fun sentFieldNoLongerShowsOldTextEvenIfEmptinessUnconfirmed() {
        val t = TypedTracker()
        t.onTyped(talk, false, "k", { null }, preview = "보낸 글") // 비었는지 확인 불가
        t.onOutboundExecuted(io.github.yesman9692.errandy.safety.tools.OutKind.SEND)
        t.releaseEmptiedFields()
        assertNull(t.previewFor(talk, plain))
        t.onTyped(talk, false, "k", { null }, preview = "새 글")
        assertEquals("새 글", t.previewFor(talk, plain))
    }

    @Test fun passwordFieldHasNoPreview() {
        val t = TypedTracker()
        t.onTyped(talk, false, "pw", null, preview = null, readText = null)
        assertNull(t.previewFor(talk, plain))
    }

    @Test fun passwordInputTypesAreRecognised() {
        assertTrue(ImeField.isPasswordInput(0x81)); assertTrue(ImeField.isPasswordInput(0x91)); assertTrue(ImeField.isPasswordInput(0xe1))
        assertTrue(ImeField.isPasswordInput(0x12))
        assertFalse(ImeField.isPasswordInput(0x1)); assertFalse(ImeField.isPasswordInput(0x20001)); assertFalse(ImeField.isPasswordInput(0x2))
    }

    /** L-8: 글 영역만 ScrollView에 넣고 승인·거절 단추 줄은 아래에 고정한다(JVM에서는 소스 구조로 확인; 실기 큰 글씨 확인 필요). 시안 구조(SheetFrame)로 옮긴 뒤에도 같은 불변. */
    @Test fun approvalButtonsStayPinnedOutsideTheScrollingText() {
        val ui = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui/policy/ApprovalUi.kt").readText()
        val kit = java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui/policy/SafetyKit.kt").readText()
        assertTrue("단추 줄은 footer에 담긴다", ui.contains("frame.footer.addView(buttons.view)") && !ui.contains("frame.body.addView(buttons"))
        assertTrue("상태·남은 시간도 footer", ui.contains("frame.footer.addView(status") && ui.contains("frame.footer.addView(timer.view"))
        assertTrue("글 영역 body만 ScrollView 안, footer는 밖", kit.contains("addView(body)") && Regex("""ScrollView\(kit\.ctx\)\.apply \{[^}]*addView\(body\)""").containsMatchIn(kit) && !Regex("""ScrollView\(kit\.ctx\)\.apply \{[^}]*addView\(footer\)""").containsMatchIn(kit))
        assertTrue("스크롤은 남는 높이(weight 1), footer는 WRAP_CONTENT", kit.contains("LinearLayout.LayoutParams(-1, 0, 1f)) // 글 영역") && kit.contains("addView(footer, LinearLayout.LayoutParams(-1, -2))"))
        assertTrue("시스템 여백은 footer 아래·시트 위에", ui.contains("frame.applyInsets()") && kit.contains("footer.setPadding(") && ui.contains("setContentView(frame.root)"))
        assertTrue("거절 1 : 승인 2", java.io.File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui/policy/ApprovalViews.kt").readText().let { it.contains("LayoutParams(0, -1, 1f)") && it.contains("LayoutParams(0, -1, 2f)") })
    }
}
