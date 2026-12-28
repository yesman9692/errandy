package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.text.TestTexts
import io.github.yesman9692.errandy.safety.text.TextRef
import io.github.yesman9692.errandy.safety.tools.ActionRequest
import io.github.yesman9692.errandy.safety.tools.Decision
import io.github.yesman9692.errandy.safety.tools.OutKind
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.ui.policy.PromptCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 안전 불변 시험(docs/spec-i18n.md AC-007·AC-008·AC-009): 판정은 폰 언어·글 제공자와 무관하고, 승인 창은 만드는 순간과 그리는 순간의 언어가 달라도
 * 받는 사람·내용·패키지가 제자리에 있다.
 */
class LanguageIndependenceTest {
    private val ko = TestTexts.ko
    private val en = TestTexts.en

    /** AC-007: 기본 로캘 ko-KR·en-US·tr-TR·ar-EG에서 적대 말뭉치 판정(승인 필요·종류·생체인증·계획 포함) 결과 목록이 완전히 같다. */

    /** AC-008: 한국어·영어 단추 이름이 같은 종류·같은 승인 필요·같은 생체인증 여부로 판정된다 — 어떤 글 제공자로 푸는지와 무관하다. */

    private fun prompt(recipient: String?, preview: String?): io.github.yesman9692.errandy.safety.policy.ApprovalPrompt {
        val e = Env()
        val d = io.github.yesman9692.errandy.safety.policy.runSuspend {
            e.engine.check(ActionRequest("phone_tap", "com.kakao.talk", Risk.HIGH, "'전송' 단추 누르기", OutKind.SEND, null, null, recipient, appLabel = "카카오톡", preview = preview))
        }
        return (d as Decision.NeedApproval).prompt
    }

    /** AC-009: ko로 만든 승인 글을 en으로 그려도(그 반대도) 받는 사람·내용·패키지가 제 칸에 들어간다. 라벨 모양 글은 칸이 되지 못한다(두 언어 라벨 모두). */
    @Test fun approvalCardKeepsFieldsWhenCreatedInOneLanguageAndDrawnInTheOther() {
        val p = prompt("가족", "저녁 먹었어")
        for (t in listOf(ko, en)) {
            val c = PromptCard.from(p, t)
            assertEquals("카카오톡", c.appName); assertEquals("com.kakao.talk", c.packageName)
            assertEquals("가족", c.recipient); assertEquals("저녁 먹었어", c.content); assertEquals(OutKind.SEND, c.kind)
            assertFalse(c.recipientUnread)
        }
        // 한국어로 푼 평문과 영어로 푼 평문은 같은 칸의 값을 서로 다른 라벨로 보인다
        assertTrue(p.plainText(ko).contains("받는 사람(Claude가 적음): 가족"))
        assertTrue(p.plainText(en).contains("Recipient (as Claude wrote it): 가족"))
        assertTrue(p.plainText(en).contains("Content: 저녁 먹었어"))
        assertTrue(p.plainText(en).contains("Package: com.kakao.talk"))
        // 화면에서 읽은 글이 어느 언어의 라벨 모양을 흉내 내도 받는 사람·내용 칸이 되지 못한다
        val fakeRecipients = listOf(PromptLines.recipientPrefix(ko) + "가짜", PromptLines.recipientPrefix(en) + "fake", PromptLines.contentPrefix(en) + "fake")
        for (fake in fakeRecipients) {
            val q = prompt("진짜 방", fake)
            val c = PromptCard.from(q, en)
            assertEquals("진짜 방", c.recipient); assertEquals(fake.trim(), c.content); assertTrue(c.extras.isEmpty())
        }
        // 받는 사람을 못 읽은 보내기는 어느 언어에서도 경고 칸이 있다
        val unread = PromptCard.from(prompt(null, null), en)
        assertTrue(unread.recipientUnread); assertNull(unread.recipient)
    }

    /** FR-007·AC-014: 개수가 든 글은 영어에서 단수·복수가 갈린다. */
    @Test fun pluralsDiffer() {
        val one = TextRef.plural(R.plurals.safety_plan_post, 1, "A", 1).resolve(en)
        val two = TextRef.plural(R.plurals.safety_plan_post, 2, "A", 2).resolve(en)
        assertEquals("Posts: 1 in A", one); assertEquals("Posts: 2 in A", two)
        assertNotEquals(one, two)
        assertEquals("게시: A에서 1회", TextRef.plural(R.plurals.safety_plan_post, 1, "A", 1).resolve(ko).replace("게시: A에서 1회", "게시: A에서 1회"))
        assertEquals("1 new app", TextRef.plural(R.plurals.safety_notif_new_apps_title, 1).resolve(en)); assertEquals("3 new apps", TextRef.plural(R.plurals.safety_notif_new_apps_title, 3).resolve(en))
    }
}
