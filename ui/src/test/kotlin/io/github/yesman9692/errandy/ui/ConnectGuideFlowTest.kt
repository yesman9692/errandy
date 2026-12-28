package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow.Page
import io.github.yesman9692.errandy.ui.core.ConnectGuideFlow.Step
import io.github.yesman9692.errandy.ui.core.GuideActions
import io.github.yesman9692.errandy.ui.core.GuideStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** spec-connect-guide 9절 JVM 1~7·9~12: 따라 하기의 단계 규칙. */
class ConnectGuideFlowTest {
    private class Store : GuideStore {
        override var guideStep: String? = null
        override var guideKnownIds: Set<String>? = null
    }

    private class Acts(var browser: Boolean = true) : GuideActions {
        var windows = 0
        var copies = 0
        var sites = 0
        var connectors = 0
        override fun openWindow() { windows++ }
        override fun copyAddress() { copies++ }
        override fun openClaudeSite(): Boolean { sites++; return browser }
        override fun openConnectors(): Boolean { connectors++; return browser }
    }

    private val store = Store()
    private val acts = Acts()
    private val flow = ConnectGuideFlow(store, acts)

    private fun up(kind: ChannelKind, https: Boolean = true) =
        ChannelState.Up(kind, "127.0.0.1", 8765, if (https) "https://a.example" else null)

    private fun facts(
        channel: ChannelState = up(ChannelKind.NGROK),
        https: Boolean = channel is ChannelState.Up && channel.publicBaseUrl != null,
        logins: Set<String> = emptySet(),
        tokens: Set<String> = emptySet(),
        window: Boolean = false,
    ) = ConnectGuideFlow.Facts(https, channel, logins + tokens, logins, window)

    private val off = facts(ChannelState.Off)

    @Test fun offOrFailedShowsTheAddressStep() {
        assertEquals(Step.ADDRESS, flow.step(off))
        assertEquals(Step.ADDRESS, flow.step(facts(ChannelState.Failed(ChannelKind.NGROK, "network"))))
        for (kind in listOf(ChannelKind.WIFI, ChannelKind.VPN)) assertEquals(Step.ADDRESS, flow.step(facts(up(kind, https = false))))
    }

    @Test fun startingShowsTheSavedStepAndAnAddressWithoutRecordShowsLogin() {
        val starting = facts(ChannelState.Starting(ChannelKind.CLOUDFLARE_QUICK))
        assertEquals(Step.LOGIN, flow.step(starting))
        store.guideStep = "PASTE"
        assertEquals(Step.PASTE, flow.step(starting))
        store.guideStep = null
        assertEquals(Step.LOGIN, flow.step(facts()))
    }

    @Test fun savedStepSurvivesTheServerGoingDown() {
        store.guideStep = "DIGITS"
        assertEquals(Step.ADDRESS, flow.step(off))
        assertEquals(Step.DIGITS, flow.step(facts()))
    }

    @Test fun ngrokHasFiveStepsOthersFour() {
        assertEquals(5, flow.total(facts()))
        assertEquals(5, flow.total(off))
        val cf = facts(up(ChannelKind.CLOUDFLARE_QUICK))
        assertEquals(4, flow.total(cf))
        store.guideStep = "VISIT"
        assertEquals(Step.DIGITS, flow.step(cf))
        assertEquals(4, flow.number(Step.DIGITS, cf))
        assertEquals(Step.VISIT, flow.step(facts()))
    }

    @Test fun onlyANewLoginDeviceFinishes() {
        flow.enter(false, facts(logins = setOf("old")))
        assertEquals(Step.LOGIN, flow.step(facts(logins = setOf("old"))))
        assertEquals(Step.LOGIN, flow.step(facts(logins = setOf("old"), tokens = setOf("pc"))))
        assertEquals(Step.DONE, flow.step(facts(logins = setOf("old", "new"))))
        assertEquals(null, store.guideStep)
        assertEquals(null, store.guideKnownIds)
        assertEquals("끝은 한 번 뜨면 남는다", Step.DONE, flow.step(facts()))
    }

    @Test fun freshEntryWithAClosedWindowGoesBackToPaste() {
        for (saved in listOf("VISIT", "DIGITS")) {
            store.guideStep = saved
            flow.enter(false, facts(window = false))
            assertEquals("PASTE", store.guideStep)
            store.guideStep = saved
            flow.enter(false, facts(window = true))
            assertEquals(saved, store.guideStep)
        }
        // 되살아난 화면은 enter를 부르지 않는다
        store.guideStep = "DIGITS"
        assertEquals(Step.DIGITS, ConnectGuideFlow(store, acts).step(facts()))
    }

    @Test fun theWindowOpensOnlyFromTheFourButtons() {
        val f = facts()
        flow.enter(false, f)
        flow.step(f)
        flow.openSite()
        flow.loggedIn()
        flow.visited()
        flow.back(f)
        flow.stuck()
        flow.pick(Page.STUCK_TIME)
        flow.back(f)
        flow.resume()
        flow.step(f)
        assertEquals(0, acts.windows)
        flow.paste(f)
        assertEquals(1, acts.windows)
        flow.reopen(f)
        flow.loginAgain(f)
        flow.newAddress(f)
        assertEquals(4, acts.windows)
        // 주소가 없으면 네 단추도 열지 않는다
        flow.paste(off); flow.reopen(off); flow.loginAgain(off); flow.newAddress(off)
        assertEquals(4, acts.windows)
    }

    /** 화면 코드에서 5분을 여는 곳은 GuideActions.openWindow 하나뿐이다. */
    @Test fun theScreenHasOneWayToOpenTheWindow() {
        val screen = File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/ConnectGuideActivity.kt").readText()
        assertEquals(1, Regex("""connectWindow\.open\(""").findAll(screen).count())
        assertEquals(0, Regex("""openWindow\(\)(?! =)""").findAll(screen).count())
    }

    @Test fun pasteAdvancesOnlyWhenTheBrowserOpened() {
        store.guideStep = "PASTE"
        acts.browser = false
        flow.paste(facts())
        assertEquals("PASTE", store.guideStep)
        acts.browser = true
        flow.paste(facts())
        assertEquals("VISIT", store.guideStep)
        flow.paste(facts(up(ChannelKind.CLOUDFLARE_QUICK)))
        assertEquals("DIGITS", store.guideStep)
    }

    @Test fun backGoesOneStepAndClosesAtTheStart() {
        val f = facts()
        store.guideStep = "DIGITS"
        assertTrue(flow.back(f)); assertEquals("VISIT", store.guideStep)
        assertTrue(flow.back(f)); assertEquals("PASTE", store.guideStep)
        assertTrue(flow.back(f)); assertEquals("LOGIN", store.guideStep)
        assertFalse(flow.back(f))
        assertFalse(flow.back(off))
        store.guideStep = "DIGITS"
        assertTrue(flow.back(facts(up(ChannelKind.CLOUDFLARE_QUICK)))); assertEquals("PASTE", store.guideStep)
    }

    @Test fun troublePagesCloseWhenTheAddressIsGone() {
        flow.stuck()
        flow.pick(Page.STUCK_LOGIN)
        assertEquals(Step.ADDRESS, flow.step(off))
        assertEquals(Page.STEPS, flow.page)
    }

    @Test fun waitingLineEndsWithoutReopening() {
        val t = TestTexts.ko
        assertTrue(ConnectGuideFlow.waitLine(t, 100_000).startsWith(t.get(R.string.ui_cn_accept_waiting)))
        assertEquals(t.get(R.string.ui_cg_wait_over), ConnectGuideFlow.waitLine(t, 0))
        assertEquals(0, acts.windows)
    }

    @Test fun enteringFromTheAddressCardOpensNothingAndItsButtonLeadsToStepThree() {
        flow.enter(true, facts(logins = setOf("old")))
        assertEquals(Page.STUCK_ADDRESS, flow.page)
        assertEquals(0, acts.windows)
        assertEquals(0, acts.copies)
        assertFalse("뒤로는 연결 화면으로", flow.back(facts()))
        assertTrue(flow.newAddress(facts(logins = setOf("old"))))
        assertEquals(1, acts.windows)
        assertEquals(1, acts.copies)
        assertEquals(Page.STEPS, flow.page)
        assertEquals(Step.PASTE, flow.step(facts(logins = setOf("old"))))
    }

    @Test fun fromTheCardOnlyANewNumberFinishes() {
        flow.enter(true, facts(logins = setOf("old")))
        assertEquals(Step.PASTE, flow.step(facts(logins = setOf("old"))))
        assertEquals("지워져도 끝이 아님", Step.PASTE, flow.step(facts()))
        assertEquals(Step.DONE, flow.step(facts(logins = setOf("old", "new"))))
    }

    @Test fun staleRecordIsRewrittenWhenEnteringFromTheCard() {
        store.guideKnownIds = emptySet()
        flow.enter(true, facts(logins = setOf("old")))
        assertEquals(setOf("old"), store.guideKnownIds)
        assertEquals(Step.PASTE, flow.step(facts(logins = setOf("old"))))
        // 되살아난 화면은 다시 적지 않는다(enter를 부르지 않음)
        assertEquals(Step.DONE, ConnectGuideFlow(store, acts).step(facts(logins = setOf("old", "new"))))
    }

    /** 9절 9번: 그림 속 글은 실제 쪽·승인 창의 글과 같다(두 언어). */
    @Test fun pictureTextsMatchTheRealPages() {
        fun read(path: String, key: String): String =
            Regex("""<string name="$key">([^\n]*?)</string>""").find(File(path).readText())?.groupValues?.get(1) ?: error("$path $key")
        for (dir in listOf("values", "values-ko")) {
            val guide = "src/main/res/$dir/ui_guide_strings.xml"
            val connect = "src/main/res/$dir/ui_connect_strings.xml"
            val auth = "../app/src/main/res/$dir/app_auth_strings.xml"
            val safety = "../safety/src/main/res/$dir/safety_screens2_strings.xml"
            assertEquals(read(auth, "app_auth_start_title"), read(guide, "ui_cg_s5_page"))
            assertEquals(read(auth, "app_auth_start_button"), read(guide, "ui_cg_s5_page_btn"))
            assertEquals(read(auth, "app_auth_phone_accept"), read(connect, "ui_cn_accept"))
            assertEquals(read(safety, "safety_con_title"), read(guide, "ui_cg_s5_win"))
            assertEquals(read(safety, "safety_common_approve_fingerprint"), read(guide, "ui_cg_s5_win_btn"))
        }
    }
}
