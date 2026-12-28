package io.github.yesman9692.errandy.app

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.yesman9692.errandy.auth.AuthService
import io.github.yesman9692.errandy.auth.DeviceRegistry
import io.github.yesman9692.errandy.auth.OAuthDeps
import io.github.yesman9692.errandy.auth.TimedConnectWindow
import io.github.yesman9692.errandy.auth.oauthRoutes
import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.BearerIssuer
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelState
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectWindow
import io.github.yesman9692.errandy.contracts.PendingConsent
import io.github.yesman9692.errandy.contracts.PublicUrlProvider
import io.github.yesman9692.errandy.contracts.SafetyCore
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.contracts.SafetyScreens
import io.github.yesman9692.errandy.contracts.SafetyStatusReader
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.ServerSetup
import io.github.yesman9692.errandy.contracts.ServerState
import io.github.yesman9692.errandy.contracts.TunnelController
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.contracts.UrlChange
import io.github.yesman9692.errandy.mcp.McpHttpServer
import io.github.yesman9692.errandy.mcp.McpOptions
import io.github.yesman9692.errandy.safety.SafetyRuntime
import io.github.yesman9692.errandy.safety.ui.policy.LevelActivity
import io.github.yesman9692.errandy.tunnel.ErrandyTunnelController
import io.github.yesman9692.errandy.tunnel.ErrandyTunnels
import io.github.yesman9692.errandy.tunnel.PublicUrlChangeListener
import io.github.yesman9692.errandy.ui.ErrandyUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * 앱에 하나뿐인 조립(설계서 7.3 — 누가 누구를 부를지는 여기서만). 서버·통로·인증·안전 코어는 모두 앱 프로세스 범위다.
 * [ServerService]는 프로세스를 살려 두고 상태 알림을 보일 뿐이다. :ui에는 [UiServices]로 내준다.
 */
class AppGraph(private val app: Application) : UiServices {
    override val clock = Clock { System.currentTimeMillis() }
    override val secrets: SecretStore = KeystoreSecretStore(File(app.filesDir, "secrets"))
    val config = PrefsConfigStore(app)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val accessLog = AccessLog(File(app.filesDir, "access.log"), clock, Executors.newSingleThreadExecutor { r ->
        Thread(r, "access-log").apply { isDaemon = true }
    })

    // ── 안전 코어(:safety) ──
    val core: SafetyCore = SafetyRuntime.safetyCore(app)
    override val activityLog: ActivityLog = SafetyRuntime.activityLog(app)
    override val safetyStatus: SafetyStatusReader = SafetyRuntime.statusReader(app)
    override val tutorial = SafetyRuntime.tutorial(app)
    override val safetyScreens: SafetyScreens = object : SafetyScreens {
        override fun open(screen: SafetyScreen) { app.startActivity(SafetyRuntime.screenIntent(app, screen)) }
        // 처음 안내에서 고른 단계를 골라 둔 채 열고 확인 창을 바로 띄운다. 느슨해지면 생체인증(안전 코어).
        override fun openLevel(preselect: Int) {
            app.startActivity(SafetyRuntime.screenIntent(app, SafetyScreen.LEVEL).putExtra(LevelActivity.EXTRA_PRESELECT_LEVEL, preselect).putExtra(LevelActivity.EXTRA_CONFIRM_NOW, true))
        }
    }

    // ── 통로(:tunnel) ──
    private val realTunnel: ErrandyTunnelController = ErrandyTunnels.create(app, secrets)

    // ── 인증(:auth) ──
    /** 연결 웹 페이지·기본 기기 이름의 글(지금 앱 언어). */
    private val authTexts = AppAuthTexts(app)
    private val tokenConfirm = SafetyRuntime.tokenConfirmer(app)
    override val tokenConfirmer: TokenConfirmer get() = tokenConfirm
    private val registry = DeviceRegistry(secrets, clock, activityLog, authTexts, tokenConfirm)
    private val window = TimedConnectWindow(clock)
    private val oauth = OAuthDeps(
        registry, SafetyRuntime.consentPresenter(app), window, secrets,
        PublicUrlProvider { coordinator.publicBaseUrl() }, clock, activityLog, authTexts, accessLog::authFailed,
    )
    private val auth = AuthService(oauth)
    override val clients: ClientRegistry get() = auth
    override val bearerIssuer: BearerIssuer get() = auth
    override val connectWindow: ConnectWindow get() = auth
    override val pendingConsent: PendingConsent = SafetyRuntime.pendingConsent(app)

    // ── 서버(:mcp) ──
    private val server: McpHttpServer = McpHttpServer(
        core, auth, clock, listOf({ oauthRoutes(oauth) }),
        McpOptions(
            accessLog = accessLog::call,
            rejectLog = accessLog::rejected,
            statusExtra = ::statusExtra,
            serverVersion = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "0",
        ),
    )

    val coordinator: ServerCoordinator = ServerCoordinator(realTunnel, server, config, ALLOWED_ORIGINS, scope)

    override val serverSetup: ServerSetup = object : ServerSetup by coordinator {
        override suspend fun apply(cfg: ChannelConfig): ChannelState {
            val job = turnOn(cfg)
            job.join()
            return coordinator.channelState()
        }

        override suspend fun stopAll() = turnOff()
    }

    /** :ui용 통로 창구: 상태는 서버까지 뜬 뒤의 값, 시작·정지는 조정자 한 길로. */
    override val tunnel: TunnelController = object : TunnelController {
        private val wrapped = HashMap<(ChannelState) -> Unit, () -> Unit>()
        override fun supported() = realTunnel.supported()
        override fun bindCandidates() = realTunnel.bindCandidates()
        override fun usage() = realTunnel.usage()
        override fun state() = coordinator.channelState()
        // ⚠️서버가 다시 뜨기 전의 값일 수 있다 — 주소 공개에는 state()를 쓴다([UrlChange])
        override fun lastUrlChange(): UrlChange? = config.lastUrlChange
        override suspend fun start(cfg: ChannelConfig) = serverSetup.apply(cfg)
        override suspend fun stop() = serverSetup.stopAll()
        override fun addListener(l: (ChannelState) -> Unit) {
            synchronized(wrapped) {
                if (l in wrapped) return
                val w = { l(coordinator.channelState()) }
                wrapped[l] = w
                coordinator.addListener(w)
            }
        }
        override fun removeListener(l: (ChannelState) -> Unit) {
            synchronized(wrapped) { wrapped.remove(l)?.let { coordinator.removeListener(it) } }
        }
    }

    init {
        wireRevocation(auth, server, core)
        wireNewDeviceNotice(auth) { ErrandyUi.onClientAdded(app, it) }
        server.addListener { if (it is ServerState.Stopped) auth.flushFailureLog() }
        wireWindowCloseOnServerStop(auth, server)
        realTunnel.addUrlChangeListener(PublicUrlChangeListener { kind, previous, current ->
            config.lastUrlChange = UrlChange(kind, previous, current, clock.nowMs())
            ErrandyUi.notifyAddressChanged(app)
        })
        watchNetwork()
    }

    /** 켜기: 조정자에 먼저 맡기고(서비스의 다시 켜기와 겹치지 않게) 서비스를 올린다. */
    fun turnOn(cfg: ChannelConfig): Job = coordinator.submit(cfg).also { ServerService.start(app) }

    suspend fun turnOff() {
        coordinator.stopAll()
        app.stopService(Intent(app, ServerService::class.java))
    }

    fun turnOffFromOutside() { scope.launch { turnOff() } }

    /** 접근성 지킴이(30초)·앱 화면이 부른다: 사람이 켜 둔 상태인데 서비스가 없으면 올린다. */
    fun keepAlive() {
        if (!config.desiredOn) return
        if (!ServerService.running) ServerService.start(app)
        coordinator.resume()
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val main = Handler(Looper.getMainLooper())
        val settled = Runnable {
            scope.launch {
                runCatching { realTunnel.onNetworkChanged() }   // 묶어 둔 주소가 사라졌으면 실패로
                coordinator.onNetworkChanged()                   // 닫혀 있으면 다시 연다
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun later() { main.removeCallbacks(settled); main.postDelayed(settled, 3_000) }
            override fun onAvailable(network: Network) = later()
            override fun onLost(network: Network) = later()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = later()
        }
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), callback)
        } catch (e: Exception) {
            Log.w(TAG, "네트워크 알림을 받지 못함: ${e.javaClass.simpleName}")
        }
    }

    /** `phone_status`의 `connection`에 덧붙일 값(설계서 4.2 1행). `kind` 등 :mcp가 쓰는 이름은 피한다. */
    private fun statusExtra(): String? {
        val up = coordinator.channelState() as? ChannelState.Up ?: return null
        val o = JSONObject().put("channel", up.kind.name.lowercase())
        coordinator.address()?.let { o.put("address", it) }
        if (realTunnel.usage()?.warn == true) o.put("tunnel_usage_warning", true)
        return o.toString()
    }

    companion object {
        const val TAG = "Errandy"
        /** 브라우저가 `Origin`을 보낼 때 받을 곳(C-10 — 실기에서 확인). 서버끼리의 호출은 보통 `Origin`이 없다. */
        val ALLOWED_ORIGINS = setOf("https://claude.ai", "https://claude.com")
    }
}

/** 앱 홈을 여는 알림용 인텐트. */
internal fun openHomeIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, ErrandyUi.homeIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/**
 * 서버가 꺼지거나 실패하면 열려 있던 새 기기 받기도 닫는다(HR-FR-49). 화면이 떠 있지 않아도 지켜지게 서버 쪽에서 건다:
 * 5분 안에 서버가 다시 켜져도 창이 열린 채로 남지 않는다.
 */
internal fun wireWindowCloseOnServerStop(window: io.github.yesman9692.errandy.contracts.ConnectWindow, server: io.github.yesman9692.errandy.contracts.ServerControl) {
    server.addListener { if (it !is ServerState.Running) window.close() }
}

/**
 * 연결 기기를 어디서 끊어도(사람 끊기·전부 끊기·갱신 토큰 재사용, V-FR-012): 그 기기가 띄운 채 기다리는 승인 창을 닫고
 * (실행 중 호출 취소 — 승인해도 실행되지 않는다) 그 기기의 작업 승인을 없앤다.
 */
internal fun wireNewDeviceNotice(registry: ClientRegistry, notify: (io.github.yesman9692.errandy.contracts.ConnectedClient) -> Unit) {
    registry.addListener {
        if (it is ClientEvent.Added) {
            // 새로 등록된 때만 한 번(HR-FR-9). 이미 있는 기기가 다시 붙거나 갱신할 때는 Added가 아니다
            runCatching { registry.list().firstOrNull { c -> c.id == it.id }?.let(notify) }
        }
    }
}

internal fun wireRevocation(registry: ClientRegistry, server: McpHttpServer, core: SafetyCore) {
    registry.addListener {
        if (it is ClientEvent.Revoked) {
            runCatching { server.cancelClient(it.id) }
            core.onClientRevoked(it.id)
        }
    }
}
