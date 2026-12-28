package io.github.yesman9692.errandy.contracts.testing

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.BearerIssuer
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectWindow
import io.github.yesman9692.errandy.contracts.OperatingMode
import io.github.yesman9692.errandy.contracts.SafetyLevels
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.contracts.SafetyScreens
import io.github.yesman9692.errandy.contracts.SafetySnapshot
import io.github.yesman9692.errandy.contracts.SafetyStatusReader
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.ServerConfig
import io.github.yesman9692.errandy.contracts.ServerControl
import io.github.yesman9692.errandy.contracts.ServerSetup
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelController
import io.github.yesman9692.errandy.contracts.TunnelErrors
import io.github.yesman9692.errandy.contracts.TunnelUsage
import io.github.yesman9692.errandy.contracts.TutorialApps
import io.github.yesman9692.errandy.contracts.TutorialGuide
import io.github.yesman9692.errandy.contracts.PendingConsent
import io.github.yesman9692.errandy.contracts.UiServices
import java.util.concurrent.CopyOnWriteArrayList

/** 정해진 시각에서 시작해 [advance]로만 움직이는 시계. */
class FixedClock(@Volatile var now: Long = 1_765_000_000_000L) : Clock {
    override fun nowMs(): Long = now
    fun advance(ms: Long) { now += ms }
}

/** 메모리 비밀 저장소(값은 복사해 넣고 복사해 꺼낸다). */
class InMemorySecretStore : SecretStore {
    private val map = HashMap<String, ByteArray>()
    @Synchronized override fun put(name: String, value: ByteArray) { map[name] = value.copyOf() }
    @Synchronized override fun get(name: String): ByteArray? = map[name]?.copyOf()
    @Synchronized override fun delete(name: String) { map.remove(name) }
    @Synchronized fun names(): Set<String> = map.keys.toSet()
}

/** 메모리 작업 기록(최근 순으로 돌려줌). */
class InMemoryActivityLog : ActivityLog {
    private val entries = ArrayList<ActivityEntry>()
    @Synchronized override fun append(e: ActivityEntry) { entries += e }
    @Synchronized override fun recent(limit: Int): List<ActivityEntry> = entries.asReversed().take(limit.coerceAtLeast(0))
    @Synchronized fun all(): List<ActivityEntry> = entries.toList()
}

/** 가짜 통로: start는 [failNext]가 있으면 Failed, 아니면 Up(공개 주소는 종류별 가짜). */
class FakeTunnelController(
    @Volatile var supportedKinds: Set<ChannelKind> = ChannelKind.entries.toSet(),
    @Volatile var candidates: List<BindCandidate> = listOf(
        BindCandidate(ChannelKind.WIFI, "192.168.0.10", "wlan0"),
        BindCandidate(ChannelKind.VPN, "100.64.0.10", "tun0"),
    ),
) : TunnelController {
    @Volatile private var current: ChannelState = ChannelState.Off
    private val listeners = CopyOnWriteArrayList<(ChannelState) -> Unit>()
    val started = CopyOnWriteArrayList<ChannelConfig>()
    /** 다음 start를 이 이유(TunnelErrors)로 실패시킨다(한 번). */
    @Volatile var failNext: String? = null
    @Volatile var usageValue: TunnelUsage? = null

    override fun supported(): Set<ChannelKind> = supportedKinds
    override fun bindCandidates(): List<BindCandidate> = candidates

    override suspend fun start(cfg: ChannelConfig): ChannelState {
        started += cfg
        set(ChannelState.Starting(cfg.kind))
        val reason = failNext
        if (reason != null) { failNext = null; set(ChannelState.Failed(cfg.kind, reason)); return current }
        val (bind, public) = when (cfg.kind) {
            ChannelKind.WIFI, ChannelKind.VPN -> (cfg.bindAddress ?: candidates.firstOrNull { it.kind == cfg.kind }?.address
                ?: run { set(ChannelState.Failed(cfg.kind, TunnelErrors.NO_INTERFACE)); return current }) to null
            ChannelKind.USER_TUNNEL -> "127.0.0.1" to cfg.userPublicUrl
            ChannelKind.NGROK -> "127.0.0.1" to "https://fake-dev-domain.ngrok-free.test"
            ChannelKind.CLOUDFLARE_QUICK -> "127.0.0.1" to "https://fake-words.trycloudflare.test"
            ChannelKind.CLOUDFLARE_NAMED -> "127.0.0.1" to "https://phone.example.test"
        }
        set(ChannelState.Up(cfg.kind, bind, cfg.port, public))
        return current
    }

    override suspend fun stop() = set(ChannelState.Off)
    override fun state(): ChannelState = current
    override fun addListener(l: (ChannelState) -> Unit) { listeners += l }
    override fun removeListener(l: (ChannelState) -> Unit) { listeners -= l }
    override fun usage(): TunnelUsage? = usageValue

    /** 시험이 상태를 직접 바꿀 때(예: 터널이 죽음). */
    fun set(s: ChannelState) { current = s; listeners.forEach { it(s) } }
}

/** 가짜 HTTP 서버 제어. */
class FakeServerControl : ServerControl {
    @Volatile private var current: ServerState = ServerState.Stopped
    private val listeners = CopyOnWriteArrayList<(ServerState) -> Unit>()
    val starts = CopyOnWriteArrayList<ServerConfig>()
    @Volatile var failNext: String? = null

    override suspend fun start(cfg: ServerConfig) {
        starts += cfg
        val reason = failNext
        set(if (reason != null) { failNext = null; ServerState.Failed(reason) } else ServerState.Running(cfg.bindAddress, cfg.port))
    }
    override suspend fun stop() = set(ServerState.Stopped)
    override fun state(): ServerState = current
    override fun addListener(l: (ServerState) -> Unit) { listeners += l }
    override fun removeListener(l: (ServerState) -> Unit) { listeners -= l }
    fun set(s: ServerState) { current = s; listeners.forEach { it(s) } }
}

/** 가짜 연결 설정: 통로 → 서버 순서로 가짜들을 부른다. 서버를 다시 띄울 때마다 [serverRestarts]가 는다(작업 승인 소멸 지점). */
class FakeServerSetup(
    val tunnel: FakeTunnelController = FakeTunnelController(),
    val server: FakeServerControl = FakeServerControl(),
) : ServerSetup {
    @Volatile private var saved: ChannelConfig? = null
    @Volatile var serverRestarts = 0; private set

    override fun savedConfig(): ChannelConfig? = saved

    override suspend fun apply(cfg: ChannelConfig): ChannelState {
        saved = cfg
        server.stop()
        serverRestarts++
        val st = tunnel.start(cfg)
        if (st is ChannelState.Up) server.start(ServerConfig(st.bindAddress, st.port, st.publicBaseUrl, emptySet()))
        return st
    }

    override suspend fun stopAll() { server.stop(); tunnel.stop() }
    override fun serverState(): ServerState = server.state()
    override fun channelState(): ChannelState = tunnel.state()
}

/** 가짜 안전 상태(기본 = 첫 설치 직후: 단계 1 지켜보기·읽기 전용·허용 목록 미저장·권한 꺼짐). */
class FakeSafetyStatusReader(
    @Volatile var snapshot: SafetySnapshot = SafetySnapshot(
        stopped = false, paused = false, blocklistConfirmed = false, mode = OperatingMode.READ_ONLY,
        planActive = false, accessibilityOn = false, notificationAccessOn = false, screenLockSet = true,
        level = SafetyLevels.MIN, customized = emptySet(),
    ),
) : SafetyStatusReader {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile var emergencyStops = 0; private set

    override fun snapshot(): SafetySnapshot = snapshot
    override fun emergencyStop() { emergencyStops++; update(snapshot.copy(stopped = true)) }
    override fun addListener(l: () -> Unit) { listeners += l }
    override fun removeListener(l: () -> Unit) { listeners -= l }
    fun update(s: SafetySnapshot) { snapshot = s; listeners.forEach { it() } }
}

/** 가짜 안전 코어 화면 열기(연 화면만 기록). */
class FakeSafetyScreens : SafetyScreens {
    val opened = CopyOnWriteArrayList<SafetyScreen>()
    override fun open(screen: SafetyScreen) { opened += screen }
}

class FakeTutorialGuide : TutorialGuide {
    var armed: Int? = null
    var passedSteps: Set<Int> = emptySet()
    override fun arm(step: Int, last: Boolean, openedPkg: String?) { armed = step }
    override fun seen() {}
    override fun cancel() { armed = null }
    override fun passed(): Set<Int> = passedSteps
    override fun apps(): TutorialApps = TutorialApps(map = true, calculator = true)
}

/** 가짜 기다리는 연결 요청: [leftMs]가 남은 시간, [opened]가 창을 연 횟수. */
class FakePendingConsent : PendingConsent {
    @Volatile var leftMs = 0L
    @Volatile var opened = 0
    override fun remainingMs(): Long = leftMs
    override fun open() { if (leftMs > 0) opened++ }
}

/** :ui 시험·디버그 앱용 가짜 묶음. 서로 이어져 있다(발급 → 연결 기기 목록, 연결 설정 → 통로·서버). */
class FakeUiServices(
    /** 시험은 [FixedClock], 디버그 앱은 실제 시계(`Clock { System.currentTimeMillis() }`). */
    override val clock: Clock = FixedClock(),
    val fakeClients: FakeClientRegistry = FakeClientRegistry(clock),
    val fakeSetup: FakeServerSetup = FakeServerSetup(),
    override val safetyStatus: FakeSafetyStatusReader = FakeSafetyStatusReader(),
    override val safetyScreens: FakeSafetyScreens = FakeSafetyScreens(),
    override val activityLog: InMemoryActivityLog = InMemoryActivityLog(),
    override val secrets: InMemorySecretStore = InMemorySecretStore(),
    override val connectWindow: ConnectWindow = FakeConnectWindow(clock),
    override val tutorial: TutorialGuide = FakeTutorialGuide(),
    override val pendingConsent: FakePendingConsent = FakePendingConsent(),
) : UiServices {
    override val serverSetup: ServerSetup get() = fakeSetup
    override val tunnel: TunnelController get() = fakeSetup.tunnel
    override val clients: ClientRegistry get() = fakeClients
    override val bearerIssuer: FakeBearerIssuer = FakeBearerIssuer(fakeClients, clock = clock)
    override val tokenConfirmer: TokenConfirmer get() = bearerIssuer.confirmer
}
