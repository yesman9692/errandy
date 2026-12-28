package io.github.yesman9692.errandy.auth

import io.github.yesman9692.errandy.contracts.AuthResult
import io.github.yesman9692.errandy.contracts.ClientEvent
import io.github.yesman9692.errandy.contracts.IssuedToken
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.testing.FakeConsentPresenter
import io.github.yesman9692.errandy.contracts.testing.FakeTokenConfirmer
import io.github.yesman9692.errandy.contracts.testing.FixedClock
import io.github.yesman9692.errandy.contracts.testing.InMemoryActivityLog
import io.github.yesman9692.errandy.contracts.testing.InMemorySecretStore

/** 저장 실패·횟수를 볼 수 있는 저장소. */
class FlakyStore(private val inner: InMemorySecretStore = InMemorySecretStore()) : SecretStore {
    var puts = 0
    var failGet = false
    var failPut = false
    var failDelete = false
    override fun put(name: String, value: ByteArray) {
        if (failPut) throw IllegalStateException("put 실패")
        puts++
        inner.put(name, value)
    }
    override fun get(name: String): ByteArray? {
        if (failGet) throw IllegalStateException("get 실패")
        return inner.get(name)
    }
    override fun delete(name: String) {
        if (failDelete) throw IllegalStateException("delete 실패")
        inner.delete(name)
    }
    fun text(): String = inner.get(DeviceRegistry.STORE_NAME)?.toString(Charsets.UTF_8).orEmpty()
}

data class Line(val minute: Long, val status: Int, val path: String, val count: Int)

/** :app과 같은 순서로 조립한 :auth 한 벌(시계·저장소·기록은 가짜). */
class Rig(
    val store: FlakyStore = FlakyStore(),
    val clock: FixedClock = FixedClock(1_765_000_020_000L),   // 분의 정확한 시작
    var publicUrl: String? = null,
    val consent: FakeConsentPresenter = FakeConsentPresenter.approveAll(),
    /** 연결 페이지·기본 기기 이름의 언어. 단언이 한국어 문구를 쓰는 시험은 한국어(기본)로 고정한다. */
    val texts: AuthTexts = TestTexts.ko,
    /** 토큰 만들기 확인(HR-FR-3). 시험은 [issue]로 확인을 거친 것으로 치고 만든다. */
    val confirmer: FakeTokenConfirmer = FakeTokenConfirmer(clock),
) {
    val activity = InMemoryActivityLog()
    val lines = ArrayList<Line>()
    val registry = DeviceRegistry(store, clock, activity, texts, confirmer)
    val window = TimedConnectWindow(clock)
    val deps = OAuthDeps(
        registry, consent, window, store, { publicUrl }, clock, activity, texts,
        { m, s, p, c -> lines += Line(m, s, p, c) },
    )
    val auth = AuthService(deps)
    val events = ArrayList<ClientEvent>()

    init {
        auth.addListener { events += it }
    }

    fun issue(name: String = "PC", scopes: Set<Scope> = Scope.entries.toSet()): IssuedToken = auth.issue(name, scopes, confirmer.mint(name, scopes))

    /** 발급하고 바로 머리말 꼴로. */
    fun header(name: String = "PC"): String = "Bearer " + String(issue(name).plaintext)

    fun status(header: String?, remote: String? = "127.0.0.1"): Int = when (val r = auth.authenticate(header, remote)) {
        is AuthResult.Ok -> 200
        is AuthResult.Denied -> r.httpStatus
    }

    internal fun wrong(remote: String? = "127.0.0.1") = auth.decide("Bearer wrong-token", remote)
}
