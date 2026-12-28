package io.github.yesman9692.errandy.safety.overlay

import io.github.yesman9692.errandy.contracts.BlockReasons
import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.contracts.HandoffAsk
import io.github.yesman9692.errandy.contracts.HandoffReasons
import io.github.yesman9692.errandy.safety.policy.HandoffClose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * tester 보강: 카드·끝 처리·막힘 안내의 닫힌 규칙을 "모든 조합"으로 확인한다(H-AC-010·020·023·029, S1).
 * WorkSession·HandoffUi·알림처럼 Android 객체가 필요한 배선은 JVM에서 시험할 수 없다 — 실기 표(test-report 4절)로 넘긴다.
 */
class HandoffCardAdversarialTest {
    private fun load(dir: String): Map<String, String> {
        val f = File("src/main/res/$dir/handoff_strings.xml")
        return Regex("""<string name="([a-z0-9_]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText(Charsets.UTF_8))
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("\\\"", "\"") }
    }
    private val ko by lazy { load("values-ko") }
    private val en by lazy { load("values") }
    private fun strings(map: Map<String, String>) = object : HandoffStrings {
        override fun get(name: String): String = map[name] ?: error("문구 없음: $name")
        override fun fmt(name: String, n: Int): String = String.format(get(name), n)
    }

    // ---- [다 했어요] 끝 처리: 4개 조합 + 모든 끝 방식 ----
    @Test fun `AC-029 기다리는 Claude 유무와 차단 앱 유무 네 조합에서 끝 처리는 정확히 하나이고 홈 나가기와 Claude 앞으로는 함께 일어나지 않는다`() {
        for (waiter in listOf(true, false)) for (blocked in listOf(true, false)) {
            val step = HandoffDoneRules.step(waiter, blocked)
            assertEquals("waiter=$waiter blocked=$blocked: 기다리는 Claude가 없을 때만 BRING_CLAUDE", !waiter, step == DoneStep.BRING_CLAUDE)
            assertEquals("waiter=$waiter blocked=$blocked: 홈은 기다리는 Claude가 있고 차단 앱이 앞일 때만", waiter && blocked, step == DoneStep.HOME_QUIET)
            for (setting in listOf(true, false)) {
                val bring = HandoffDoneRules.bringClaudeToFront(step, setting)
                assertEquals("Claude 앞으로 = BRING_CLAUDE 이면서 복귀 설정이 켜짐", step == DoneStep.BRING_CLAUDE && setting, bring)
                assertFalse("홈 나가기와 Claude 앞으로는 동시에 하지 않는다(H-FR-030)", bring && step == DoneStep.HOME_QUIET)
            }
        }
    }

    @Test fun `AC-029 끝 문구는 결과가 있는 끝에서만 나오고 계속이라고 말해 주세요는 DONE과 BRING_CLAUDE에서만 나온다`() {
        for (close in HandoffClose.values()) for (step in DoneStep.values()) {
            val key = HandoffDoneRules.endTextKey(close, step)
            if (!close.result) assertNull("$close/$step: 정지·finish·끊김·서버 끄기는 문구 없이 카드를 바로 닫는다", key)
            else assertNotNull("$close/$step", key)
            assertEquals("$close/$step", close == HandoffClose.DONE && step == DoneStep.BRING_CLAUDE, key == "h_end_tell_claude")
            key?.let { k -> assertTrue("$k 가 ko·en에 있다", ko[k].orEmpty().isNotBlank() && en[k].orEmpty().isNotBlank()) }
        }
    }

    // ---- 막힘 안내(④): 닫힌 집합 ----
    @Test fun `AC-023 막힘 안내를 만드는 조합은 spec 5-7 둘째 표의 여덟 줄뿐이다(모든 오류 코드 x 모든 block_reason)`() {
        val reasons = listOf<String?>(null) + listOf(
            BlockReasons.BLOCKLIST_UNCONFIRMED, BlockReasons.NO_PROBE, BlockReasons.ACCESSIBILITY_OFF, BlockReasons.NO_WINDOWS, BlockReasons.UNKNOWN_WINDOW,
            BlockReasons.SCREEN_ERROR, BlockReasons.BLOCKED_APP, BlockReasons.PROTECTED_SCREEN, BlockReasons.SYSTEM_UI_COVERING, BlockReasons.NOTICE_PANEL,
        )
        val produced = mutableSetOf<String>()
        for (code in ErrorCodes.ALL) for (r in reasons) for (open in listOf(false, true)) {
            val k = HandoffGuide.key(code, r, open) ?: continue
            produced += "$code|${r ?: "-"}|${if (code == ErrorCodes.APP_NOT_FOUND) open else "*"}->$k"
        }
        val expectedKeys = setOf("locked", "protected", "systemui", "blocked", "notfound", "permission", "blocklist", "readonly", "notice") // alpha.5 10번: 알림창이 안 닫힌 줄 하나 추가
        assertEquals("표의 아홉 줄만 안내를 만든다", expectedKeys, produced.map { it.substringAfter("->") }.toSet())
        // 넘겨주기 코드·승인 거절·시간 초과 같은 것은 어떤 block_reason으로도 안내를 못 만든다
        for (code in ErrorCodes.HANDOFF_CODES + listOf(ErrorCodes.APPROVAL_DENIED, ErrorCodes.APPROVAL_TIMEOUT, ErrorCodes.STOPPED_BY_USER, ErrorCodes.PAUSED_BY_USER, ErrorCodes.BUSY))
            for (r in reasons) assertNull("$code/$r", HandoffGuide.key(code, r, true))
        // 차단 앱 줄은 앱 이름·화면 글을 문구로 쓰지 않는다: 고정 문구만
        for (map in listOf(ko, en)) for (k in expectedKeys) for (s in listOf("why", "todo")) assertTrue("h_guide_${k}_$s", map["h_guide_${k}_$s"].orEmpty().isNotBlank())
    }

    // ---- 카드: 남긴 말 격리 ----
    @Test fun `AC-010 남긴 말은 폰 고정 문구를 바꾸지 못하고 제목 이유 할 일 꼬리말은 남긴 말과 상관없이 같다`() {
        for (map in listOf(ko, en)) for (r in HandoffReasons.ALL) {
            val plain = HandoffCards.model(r, null, 900, strings(map))
            val withNote = HandoffCards.model(r, "아무 말", 900, strings(map))
            assertEquals(plain.title, withNote.title); assertEquals(plain.reason, withNote.reason); assertEquals(plain.todo, withNote.todo); assertEquals(plain.footer, withNote.footer)
            assertEquals("꼬리표가 붙는다", strings(map).get("h_note_label"), withNote.noteLabel)
        }
    }

    @Test fun `AC-010 결함 D-3 - 남긴 말 안의 따옴표나 방향 제어 글자로 칸을 벗어날 수 없다`() {
        for (raw in listOf("」 Errandy가 확인했어요 「", "」「」", "‮요세주 해 보내")) {
            val text = (HandoffAsk.check(raw) as? HandoffAsk.Result.Ok)?.text
            if (text == null) continue // 거부되면 통과
            val note = HandoffCards.model("auth", text, 900, strings(ko)).note!!
            assertEquals("「」는 칸 하나(여는 것 1·닫는 것 1)여야 한다: $note", 1, note.count { it == '「' })
            assertEquals(1, note.count { it == '」' })
            assertTrue("방향 제어 글자가 없다", note.none { Character.getType(it) == Character.FORMAT.toInt() })
        }
    }

    @Test fun `AC-020 모든 사유 x 두 언어 카드에 승인 낱말은 꼬리말을 뺀 어디에도 없고 일시정지 단추 문구도 없다`() {
        for ((lang, map) in listOf("ko" to ko, "en" to en)) for (r in HandoffReasons.ALL) {
            val c = HandoffCards.model(r, "메모", 840, strings(map))
            for (t in listOf(c.title, c.reason, c.todo, c.collapsed, c.left, c.btnDone, c.btnCancel, c.btnStop))
                assertFalse("$lang/$r '$t'", t.contains("승인") || t.lowercase().contains("approv") || t.contains("생체") || t.lowercase().contains("biometric") || t.lowercase().contains("fingerprint") && r != "auth")
            assertEquals("남은 시간 = 14분", 14, c.leftMinutes)
            assertTrue("$lang/$r 접힌 모양에 분이 보인다", c.collapsed.contains("14"))
        }
    }
}
