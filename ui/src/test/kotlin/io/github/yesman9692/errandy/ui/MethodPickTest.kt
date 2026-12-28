package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.ui.core.MethodPick
import io.github.yesman9692.errandy.ui.core.MethodPick.Card
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** spec-connect-guide 13.7 JVM 1~3·6: 연결 방식 고르기. */
class MethodPickTest {
    @Test fun whereTurningOnLeads() {
        fun d(from: String?, k: ChannelKind) = MethodPick.destination(from, k)
        for (k in listOf(ChannelKind.NGROK, ChannelKind.CLOUDFLARE_QUICK)) {
            org.junit.Assert.assertEquals(MethodPick.Dest.GUIDE, d("onboarding", k))
            org.junit.Assert.assertEquals(MethodPick.Dest.BACK, d("guide", k))
        }
        org.junit.Assert.assertEquals(MethodPick.Dest.TOKEN, d("onboarding", ChannelKind.WIFI))
        org.junit.Assert.assertEquals(MethodPick.Dest.TOKEN, d("guide", ChannelKind.WIFI))
        org.junit.Assert.assertEquals(MethodPick.Dest.CONNECT_ADVANCED, d("onboarding", ChannelKind.VPN))
        org.junit.Assert.assertEquals(MethodPick.Dest.CONNECT_ADVANCED, d("onboarding", ChannelKind.USER_TUNNEL))
        org.junit.Assert.assertEquals(MethodPick.Dest.CONNECT, d("guide", ChannelKind.VPN))
        org.junit.Assert.assertEquals(MethodPick.Dest.BACK, d("guide", ChannelKind.USER_TUNNEL))
        for (k in ChannelKind.values()) org.junit.Assert.assertEquals(MethodPick.Dest.CONNECT, d(null, k))
    }

    private val ko = TestTexts.ko
    private val all = ChannelKind.values().filter { it != ChannelKind.CLOUDFLARE_NAMED }.toSet()
    private val none = MethodPick.Choice()

    private fun up(kind: ChannelKind) = ChannelState.Up(kind, "127.0.0.1", 8765, "https://a.example")
    private fun first(channel: ChannelState, saved: ChannelKind?, supported: Set<ChannelKind> = all) =
        MethodPick.refresh(none, channel, saved, supported)

    @Test fun nothingSavedSelectsNgrok() {
        assertEquals(Card.NGROK, first(ChannelState.Off, null).selected)
        assertNull(MethodPick.inUse(ChannelState.Off))
    }

    @Test fun runningOrStartingMethodIsSelectedAndMarked() {
        for (state in listOf(ChannelState.Starting(ChannelKind.CLOUDFLARE_QUICK), up(ChannelKind.CLOUDFLARE_QUICK))) {
            assertEquals(Card.QUICK, first(state, ChannelKind.NGROK).selected)
            assertEquals(Card.QUICK, MethodPick.inUse(state))
        }
    }

    @Test fun savedMethodIsSelectedWithoutTheBadge() {
        assertEquals(Card.PC, first(ChannelState.Off, ChannelKind.WIFI).selected)
        assertNull(MethodPick.inUse(ChannelState.Off))
    }

    @Test fun advancedMethodSelectsNoCardAndDisablesTheButton() {
        for (kind in listOf(ChannelKind.VPN, ChannelKind.USER_TUNNEL)) {
            val choice = first(up(kind), kind)
            assertNull(choice.selected)
            assertTrue(MethodPick.usingAdvanced(up(kind), kind))
            assertEquals(R.string.ui_mp_go_none, MethodPick.goLabel(choice.selected))
        }
        assertFalse(MethodPick.usingAdvanced(up(ChannelKind.NGROK), ChannelKind.VPN))
    }

    @Test fun buildWithoutNgrokSelectsTheFirstCard() {
        val supported = all - ChannelKind.NGROK
        assertEquals(listOf(Card.QUICK, Card.PC), MethodPick.cards(supported))
        assertEquals(Card.QUICK, first(ChannelState.Off, null, supported).selected)
        assertEquals(Card.QUICK, first(ChannelState.Off, ChannelKind.NGROK, supported).selected)
    }

    @Test fun expandingAndCollapsingKeepTheSelection() {
        var choice = first(ChannelState.Off, null)
        choice = MethodPick.toggle(choice, Card.QUICK)
        choice = MethodPick.toggle(choice, Card.PC)
        assertEquals(setOf(Card.QUICK, Card.PC), choice.open)
        assertEquals(Card.NGROK, choice.selected)
        choice = MethodPick.toggle(choice, Card.QUICK)
        assertEquals(setOf(Card.PC), choice.open)
        assertEquals(Card.NGROK, choice.selected)
    }

    @Test fun userChoiceSurvivesStateRefresh() {
        val picked = MethodPick.select(first(ChannelState.Off, null), Card.PC)
        val after = MethodPick.refresh(picked, up(ChannelKind.NGROK), ChannelKind.NGROK, all)
        assertEquals(Card.PC, after.selected)
    }

    /** 13.7-2: 고르기 화면에는 켜기·끄기·저장을 부르는 코드가 없다. */
    @Test fun pickerNeverStartsStopsOrSavesAnything() {
        val dir = File("src/main/kotlin/io/github/yesman9692/errandy/ui")
        for (name in listOf("core/MethodPick.kt", "screens/MethodPickView.kt", "screens/ConnectMethodActivity.kt")) {
            val code = File(dir, name).readText()
            for (call in listOf(".apply(cfg", "serverSetup.apply", "stopAll", "secrets.put", "setup.apply")) {
                assertFalse("$name: $call", code.contains(call))
            }
        }
    }

    @Test fun goButtonFollowsTheChoice() {
        assertEquals(R.string.ui_mp_go_ngrok, MethodPick.goLabel(Card.NGROK))
        assertEquals(R.string.ui_mp_go_quick, MethodPick.goLabel(Card.QUICK))
        assertEquals(R.string.ui_mp_go_pc, MethodPick.goLabel(Card.PC))
    }

    @Test fun everyMethodSaysWhereTheScreenContentPasses() {
        for (kind in all) assertTrue(kind.name, MethodPick.passes(ko, kind).first.isNotBlank())
        assertEquals(ko.get(R.string.ui_fs_pass_ngrok), MethodPick.passes(ko, ChannelKind.NGROK).second)
        assertEquals(ko.get(R.string.ui_fs_pass_cf), MethodPick.passes(ko, ChannelKind.CLOUDFLARE_QUICK).second)
        assertNotNull(MethodPick.passes(ko, ChannelKind.WIFI).first)
        val detail = File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/ConnectMethodDetailActivity.kt").readText()
        // 방식마다 passes() 칸: ngrok 저장됨·새로 넣기, Cloudflare, PC만, VPN, 직접 띄운 통로
        assertEquals(6, Regex("""(?<![.\w])passes\(\),|rows\.add\(passes\(\)\)|group\(passes\(\)\)""").findAll(detail).count())
        assertTrue("PC만에는 암호화 주의", detail.contains("ui_cn_wifi_warn_lead"))
    }

    @Test fun pickerShowsRemainingRequiredSettings() {
        val screen = File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/ConnectMethodActivity.kt").readText()
        assertTrue(screen.contains("if (d.left > 0)") && screen.contains("ui_onb_connect_left"))
    }
}
