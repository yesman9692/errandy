package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.ActivityLog
import io.github.yesman9692.errandy.contracts.ClientRegistry
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.ConnectWindow
import io.github.yesman9692.errandy.contracts.ConsentPresenter
import io.github.yesman9692.errandy.contracts.PublicUrlProvider
import io.github.yesman9692.errandy.contracts.SecretStore

// :auth 공개 API(설계서 7.4.1 — 시그니처 고정).
//
// 조립(:app) 순서 — `registry`에는 반드시 [DeviceRegistry]를 넣는다(토큰 해시가 거기 있다):
//   val registry = DeviceRegistry(secrets, clock, activity, texts, tokenConfirmer)
//   val window = TimedConnectWindow(clock)
//   val deps = OAuthDeps(registry, consent, window, secrets, publicUrl, clock, activity, texts, failureLog)
//   val auth = AuthService(deps)          // Authenticator·ClientRegistry·BearerIssuer·ConnectWindow
//   McpHttpServer(core, auth, clock, listOf({ oauthRoutes(deps) }))

class OAuthDeps(
    val registry: ClientRegistry,
    val consent: ConsentPresenter,
    val window: ConnectWindow,
    val secrets: SecretStore,
    val publicUrl: PublicUrlProvider,
    val clock: Clock,
    val activity: ActivityLog,
    /** 연결 웹 페이지의 글(지금 앱 언어, docs/spec-i18n.md 5.8). */
    val texts: AuthTexts,
    /** V-FR-023 ②: 인증 실패의 1분 묶음(분 시작 시각·상태 코드·경로·건수). */
    val failureLog: (minuteStartMs: Long, status: Int, path: String, count: Int) -> Unit = { _, _, _, _ -> },
) {
    /** `AuthService`와 `oauthRoutes`가 같이 쓰는 상태. */
    internal val shared: AuthShared by lazy { AuthShared(this) }
}
