package io.github.yesman9692.errandy.ui

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.OwnUiCatalog
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.ui.core.Channels
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.BigStyle
import io.github.yesman9692.errandy.ui.core.Home
import io.github.yesman9692.errandy.ui.core.HomeInput
import io.github.yesman9692.errandy.ui.core.Levels
import io.github.yesman9692.errandy.ui.core.Mood
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 한국어 문구를 단언하는 시험은 언어를 명시한 제공자만 쓴다(JVM 기본 로캘에 기대지 않음, docs/spec-i18n.md T-11). */
private val T: UiTexts get() = TestTexts.ko

class HomeTest {
    private val items = Checklist.items(T, 36)
    private val ready = Checklist.summarize(items, PermKey.values().associateWith { true })
    private val notReady = Checklist.summarize(items, emptyMap())
    private val snap = SafetySnapshot(false, false, true, OperatingMode.FULL, false, true, true, true, 2, emptySet())
    private val up = ChannelState.Up(ChannelKind.CLOUDFLARE_QUICK, "127.0.0.1", 8765, "https://a.example.test")

    private fun input(
        safety: SafetySnapshot = snap,
        server: ServerState = ServerState.Running("127.0.0.1", 8765),
        channel: ChannelState = up,
        windowMs: Long = 0,
        usage: TunnelUsage? = null,
        changed: Boolean = false,
        checklist: io.github.yesman9692.errandy.ui.core.ChecklistSummary = ready,
    ) = HomeInput(safety, server, channel, 2, windowMs, usage, checklist, changed)

    /** 모든 상태 조합에서 홈의 누를 수 있는 요소는 계약 목록 안에만 있고 겹치지 않는다(V-AC-067, HR-AC-21). */
    @Test fun everyActionIsRegisteredInOwnUiCatalog() {
        val bools = listOf(false, true)
        var checked = 0
        val channels = listOf(up, ChannelState.Starting(ChannelKind.NGROK), ChannelState.Failed(ChannelKind.NGROK, "network"), ChannelState.Off)
        for (stopped in bools) for (paused in bools) for (mode in OperatingMode.values()) for (running in bools) for (isReady in bools) for (ch in channels) for (changed in bools) {
            val v = Home.view(T,
                input(
                    safety = snap.copy(stopped = stopped, paused = paused, mode = mode),
                    server = if (running) ServerState.Running("127.0.0.1", 1) else ServerState.Stopped,
                    channel = ch, windowMs = 1000, changed = changed, checklist = if (isReady) ready else notReady,
                ),
            )
            val ids = v.actions.map { it.id }
            assertEquals(ids.size, ids.toSet().size)
            for (id in ids) assertNotNull("$id 가 OwnUiCatalog에 없음", OwnUiCatalog.HOME[id])
            checked++
        }
        assertEquals(256, checked)
    }

    /** 10.6의 2: 기다리는 연결 요청은 다른 알림보다 먼저, 지문을 끈 경고는 그 위 그대로. 끝나면 원래 알림으로 돌아간다. */
    @Test fun waitingConsentComesBeforeOtherNotices() {
        val failed = ChannelState.Failed(ChannelKind.NGROK, "network")
        val before = Home.view(T, input(channel = failed))
        assertFalse(before.consentNotice)
        val v = Home.view(T, input(safety = snap.copy(moneyWithoutFingerprint = true), channel = failed).copy(consentWaiting = true))
        assertTrue(v.consentNotice)
        assertEquals("연결 요청이 기다리고 있어요", v.notice!!.label)
        assertEquals("home_notice_open", v.notice!!.id)
        assertTrue("Claude는 누르지 못한다", Home.isSensitive(v.notice!!.id))
        assertNotNull(v.fingerprints)
        assertNotNull("긴급 정지는 그대로", v.emergencyStop)
        assertEquals("메뉴 줄은 띠와 상관없이 그대로", before.rows.first { it.action.id == "home_channel_change" }, v.rows.first { it.action.id == "home_channel_change" })
        val calm = Home.view(T, input().copy(consentWaiting = true))
        assertEquals("요청만으로 [확인 필요]가 되지 않는다", Home.view(T, input()).rows, calm.rows)
        assertNull(Home.view(T, input()).notice)
    }

    /** 13.4: 지문 한 번 없이 돈이 나갈 수 있을 때만 빨간 상자, 둘째 줄은 계획 지문을 따른다. [다시 켜기]는 사람만. */
    @Test fun fingerprintBoxOnlyWhenMoneyCanLeaveWithoutOne() {
        fun view(s: SafetySnapshot) = Home.view(T, input(safety = s))
        assertNull(view(snap).fingerprints)
        assertNull("시작 지문이 켜져 있으면 없다", view(snap.copy(level = 3, inPlanTap = true)).fingerprints)
        val on = view(snap.copy(level = 3, inPlanTap = true, moneyWithoutFingerprint = true, customized = setOf("K37")))
        assertEquals("처음 계획 안이면 지문을 묻지 않아요", on.fingerprints!!.line)
        assertEquals("맡기기 · 지문 꺼짐", on.rows.first { it.action.id == "home_level_open" }.value)
        assertEquals(OwnUiCatalog.Kind.SENSITIVE, OwnUiCatalog.HOME[on.fingerprints!!.restore.id])
        assertTrue(on.fingerprints!!.restore in on.actions)
        val replan = view(snap.copy(level = 1, mode = OperatingMode.READ_ONLY, inPlanTap = true, moneyWithoutFingerprint = true, replanWithoutFingerprint = true))
        assertEquals("단계와 무관하게 보인다", "계획도 Claude가 혼자 바꿀 수 있어요", replan.fingerprints!!.line)
    }

    /** 13.6: 첫 설정의 "여쭤보는 것"·한 줄 소개가 실제 설정을 따라간다. 기본값은 버전 20 그대로. */
    @Test fun levelCardsFollowTheFingerprintSettings() {
        val plain = Levels.all(T)
        assertEquals(plain, Levels.all(T, startOff = false, inPlan = false))
        val off = Levels.all(T, startOff = true)
        assertEquals(plain[0], off[0])
        assertTrue(off[1].ask.startsWith("시작할 때는 여쭙지 않아요"))
        assertTrue(off[2].ask.contains("돈이 나갈 때 지문 한 번"))
        val inPlan = Levels.all(T, startOff = false, inPlan = true)[2]
        assertEquals(plain[1].ask, inPlan.ask)
        assertTrue(inPlan.oneLine.contains("지문 없이"))
        assertFalse(Levels.all(T, startOff = true, inPlan = true)[2].ask.contains("지문"))
    }

    @Test fun sensitiveFlagMatchesCatalog() {
        for ((id, kind) in OwnUiCatalog.HOME) assertEquals(id, kind == OwnUiCatalog.Kind.SENSITIVE, Home.isSensitive(id))
    }

    /** 표식이 붙은 두 화면(메인·설정)에서 누를 수 있는 뷰를 만드는 곳은 `actionView` 한 곳뿐이다(HR-FR-25). */
    @Test fun markedScreensMakeClickableViewsInOnePlaceOnly() {
        for (name in listOf("HomeActivity.kt", "SettingsActivity.kt")) {
            val src = File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/$name").readText()
            assertEquals(name, 1, Regex("setOnClickListener|setOnLongClickListener|setOnTouchListener").findAll(src).count())
            assertFalse(name, Regex("isClickable\\s*=\\s*true|Button\\(|Switch\\(|CheckBox\\(|EditText\\(").containsMatchIn(src))
            assertTrue(name, src.contains("R.id.own_screen"))
            assertTrue(name, src.contains("R.id.own_sensitive"))
        }
    }

    /** 표식은 메인과 설정 둘에만 붙인다(V-FR-033, HR-AC-22). */
    @Test fun onlyHomeAndSettingsCarryTheOwnScreenMarker() {
        val dir = File("src/main/kotlin/io/github/yesman9692/errandy/ui")
        val users = dir.walkTopDown().filter { it.isFile && it.readText().contains("R.id.own_screen") }.map { it.name }.sorted().toList()
        assertEquals(listOf("HomeActivity.kt", "SettingsActivity.kt"), users)
    }

    @Test fun idsAreDeclaredForEveryCatalogEntryAndMarker() {
        val xml = File("src/main/res/values/ui_ids.xml").readText()
        for (id in OwnUiCatalog.HOME.keys + listOf("own_screen", "own_sensitive", "own_sensitive_field", "own_masked")) {
            assertTrue(id, xml.contains("name=\"$id\""))
        }
    }

    @Test fun moodAndHeadlineFollowState() {
        assertEquals(Mood.IDLE, Home.view(T, input()).mood)
        assertEquals(Mood.STOP, Home.view(T, input(safety = snap.copy(stopped = true, paused = true))).mood)
        assertEquals(Mood.SLEEP, Home.view(T, input(safety = snap.copy(paused = true))).mood)
        assertEquals(Mood.SLEEP, Home.view(T, input(server = ServerState.Stopped, channel = ChannelState.Off)).mood)
        assertEquals(Mood.WAIT, Home.view(T, input(channel = ChannelState.Starting(ChannelKind.NGROK))).mood)
    }

    /** HR-AC-40: 4.1 표의 여섯 상태(와 두 상태가 겹친 경우) 모두 큰 단추가 하나이고 표와 같다. */
    @Test fun bigButtonFollowsTheSixStateTable() {
        fun big(i: HomeInput) = Home.view(T, i).let { it.big.id to it.big.label }
        assertEquals("home_resume_from_stop" to "정지 풀기", big(input(safety = snap.copy(stopped = true))))
        assertEquals("home_server_toggle" to "연결 취소", big(input(channel = ChannelState.Starting(ChannelKind.NGROK), server = ServerState.Stopped)))
        assertEquals("home_checklist_open" to "남은 설정 마치기", big(input(checklist = notReady, server = ServerState.Stopped, channel = ChannelState.Off)))
        assertEquals("home_server_toggle" to "연결 켜기", big(input(server = ServerState.Stopped, channel = ChannelState.Off)))
        assertEquals("home_open_claude" to "Claude 열기", big(input(safety = snap.copy(paused = true))))
        assertEquals("home_open_claude" to "Claude 열기", big(input()))
        // 겹침: 정지가 가장 먼저, 여는 중이 설정 남음보다 먼저, 설정 남음이 서버 꺼짐보다 먼저
        assertEquals("home_resume_from_stop", big(input(safety = snap.copy(stopped = true, paused = true), checklist = notReady, channel = ChannelState.Starting(ChannelKind.NGROK))).first)
        assertEquals("home_server_toggle", big(input(checklist = notReady, channel = ChannelState.Starting(ChannelKind.NGROK))).first)
        assertEquals("home_checklist_open", big(input(checklist = notReady, server = ServerState.Stopped)).first)
        assertEquals(BigStyle.WHITE, Home.view(T, input(channel = ChannelState.Starting(ChannelKind.NGROK))).bigStyle)
        assertEquals(BigStyle.PRIMARY, Home.view(T, input()).bigStyle)
    }

    @Test fun noDeviceAsksToConnectBeforeServerState() {
        for (server in listOf(ServerState.Stopped, ServerState.Running("127.0.0.1", 1))) {
            val v = Home.view(T, input(server = server, channel = ChannelState.Off).copy(clients = 0))
            assertEquals("home_connect_guide", v.big.id)
            assertEquals(OwnUiCatalog.Kind.SENSITIVE, OwnUiCatalog.HOME[v.big.id])
        }
        assertEquals("home_resume_from_stop", Home.view(T, input(safety = snap.copy(stopped = true)).copy(clients = 0)).big.id)
        assertEquals("home_checklist_open", Home.view(T, input(checklist = notReady).copy(clients = 0)).big.id)
    }

    @Test fun menuIsAlwaysTheSameFiveRows() {
        val ids = listOf("home_level_open", "home_app_access_open", "home_channel_change", "home_activity_open", "home_settings_open")
        for (v in listOf(Home.view(T, input()), Home.view(T, input(safety = snap.copy(stopped = true))), Home.view(T, input(checklist = notReady, server = ServerState.Stopped)))) {
            assertEquals(ids, v.rows.map { it.action.id })
        }
    }

    @Test fun rowValuesFollowTheSpec() {
        fun rows(i: HomeInput) = Home.view(T, i).rows.associate { it.action.id to it.value }
        assertEquals("함께하기", rows(input())["home_level_open"])
        assertEquals("바꾼 항목 수는 홈에 안 적는다", "함께하기", rows(input(safety = snap.copy(customized = setOf("K1", "K2"))))["home_level_open"])
        assertEquals("보기만", rows(input(safety = snap.copy(level = 1, mode = OperatingMode.READ_ONLY)))["home_level_open"])
        assertEquals("함께하기 · 돈은 안 함", rows(input(safety = snap.copy(moneyOff = true)))["home_level_open"])
        assertEquals("돈 안 함은 함께하기에서만", "맡기기", rows(input(safety = snap.copy(level = 3, moneyOff = true)))["home_level_open"])
        assertEquals("켜짐 · 2대", rows(input())["home_channel_change"])
        assertEquals("꺼짐", rows(input(server = ServerState.Stopped, channel = ChannelState.Off))["home_channel_change"])
        assertEquals("여는 중", rows(input(channel = ChannelState.Starting(ChannelKind.NGROK), server = ServerState.Stopped))["home_channel_change"])
        assertEquals("새 기기 기다리는 중", rows(input(windowMs = 60_000))["home_channel_change"])
        assertEquals("확인 필요", rows(input(changed = true))["home_channel_change"])
        assertNull(rows(input())["home_activity_open"])
        assertEquals("권한 모두 켜짐", rows(input())["home_settings_open"])
        assertEquals("6개", rows(input(safety = snap.copy(allowedApps = 6)))["home_app_access_open"])
        assertNull("못 읽으면 숫자 없이", rows(input())["home_app_access_open"])
        assertEquals("멈춰 있음", rows(input(safety = snap.copy(stopped = true)))["home_channel_change"])
        assertEquals("${notReady.pendingRequired.size}개 남음", rows(input(checklist = notReady))["home_settings_open"])
    }

    /** HR-AC-41: 띠가 세 가지 겹쳐도 하나만 보이고(서버 실패 > 주소 바뀜 > 사용량), 긴급 정지 자리는 같다. */
    @Test fun atMostOneNoticeAndTheStopBarDoesNotMove() {
        val usage = TunnelUsage(0, 19_000, 0, 20_000, null)
        val all = Home.view(T, input(server = ServerState.Failed("port"), usage = usage, changed = true))
        assertEquals("home_notice_open", all.notice!!.id)
        assertTrue(all.notice!!.label.contains("port"))
        assertTrue(Home.view(T, input(usage = usage, changed = true)).notice!!.label.contains("다시 등록"))
        assertTrue(Home.view(T, input(usage = usage)).notice!!.label.contains("무료 한도"))
        assertNull(Home.view(T, input()).notice)
        val few = Home.view(T, input())
        assertEquals(few.emergencyStop, all.emergencyStop)
        for (v in listOf(few, all)) assertFalse((v.rows.map { it.action } + v.big).any { it.id == "home_emergency_stop" })

        val src = File("src/main/kotlin/io/github/yesman9692/errandy/ui/screens/HomeActivity.kt").readText()
        assertTrue("정지 막대는 스크롤 밖(뿌리)에", src.contains("root.addView(stopBar"))
        assertEquals("정지 단추는 한 번만 만들고 막대에만", 1, Regex("home_emergency_stop\", Home.emergencyStopLabel").findAll(src).count())
        assertFalse(src.contains("column.addView(stopBar"))
        assertFalse(src.contains("dynamic.addView(stopBar"))
    }

    @Test fun stoppedHidesEmergencyStop() {
        assertNull(Home.view(T, input(safety = snap.copy(stopped = true))).emergencyStop)
        assertNotNull(Home.view(T, input()).emergencyStop)
    }

    @Test fun selfUiNoteShowsOnlyWhenClaudeCanSeeTheHome() {
        // 단계와 상관없이 K33을 켠 경우(기본 꺼짐이라 "바꾼 것"에 든다)만 보인다
        for (lv in 1..3) assertNull(Home.view(T, input(safety = snap.copy(level = lv))).selfUiNote)
        for (lv in 1..3) assertEquals("Claude가 이 화면을 볼 수 있어요", Home.view(T, input(safety = snap.copy(level = lv, customized = setOf("K33")))).selfUiNote)
        assertNull(Home.view(T, input(safety = snap.copy(customized = setOf("K1")))).selfUiNote)
    }

    /** 빠른 터널이 여는 중이면 오래 걸릴 수 있다는 안내를 제목 아래에 보이고, 그동안에도 취소할 수 있다(HR-FR-43). */
    @Test fun startingQuickTunnelExplainsTheWaitAndOffersCancel() {
        val starting = ChannelState.Starting(ChannelKind.CLOUDFLARE_QUICK)
        val v = Home.view(T, input(server = ServerState.Stopped, channel = starting, checklist = notReady))
        assertTrue(v.subline.contains("15분") && v.subline.contains("같은 와이파이"))
        assertEquals("연결 취소", v.big.label)
        assertTrue(v.big.enabled)
        assertTrue(Channels.acceptsRequest(starting, inFlight = true))
        assertFalse(Channels.acceptsRequest(ChannelState.Off, inFlight = true))
        assertTrue(Channels.acceptsRequest(ChannelState.Off, inFlight = false))
        assertTrue(Channels.acceptsRequest(ChannelState.Failed(ChannelKind.WIFI, "network"), inFlight = true))
        assertNull(Channels.startingNote(T, ChannelState.Starting(ChannelKind.WIFI)))
    }

    /** HR-FR-46: 주소·운영 모드 글·사용량·[새로 고침]은 메인에서 뺐다. */
    @Test fun homeNoLongerShowsAddressModeUsageOrRefresh() {
        val usage = TunnelUsage(0, 10, 0, 20_000, 1L shl 30)
        val v = Home.view(T, input(usage = usage))
        val text = listOf(v.headline, v.subline) + v.rows.flatMap { listOfNotNull(it.action.label, it.value) }
        assertFalse(text.joinToString(" "), text.any { it.contains("example") || it.contains("이번 달 요청") })
        assertFalse(v.actions.any { it.id == "home_refresh" })
    }

    @Test fun addressChangeIsOnlyForQuickTunnelAfterFirstSight() {
        assertFalse(Home.addressChanged(up, null))
        assertFalse(Home.addressChanged(up, "https://a.example.test"))
        assertTrue(Home.addressChanged(up, "https://old.example.test"))
        assertFalse(Home.addressChanged(up.copy(kind = ChannelKind.NGROK), "https://old.example.test"))
        assertFalse(Home.addressChanged(ChannelState.Off, "https://old.example.test"))
    }
}
