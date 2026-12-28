package io.github.yesman9692.errandy.contracts

// ── 1. 주체(누가 불렀나) — 인증 층(:auth)만 만든다. 요청 인자에서 만들지 않는다(V-FR-014) ──

/** 연결 기기 ID. `[A-Za-z0-9_-]{1,64}`. 작업 승인(계획 미리 승인)의 창구 식별자로 쓰인다. */
@JvmInline
value class ClientId(val value: String) {
    init {
        require(value.length in 1..64 && value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }) {
            "ClientId는 [A-Za-z0-9_-]{1,64}"
        }
    }
    override fun toString(): String = value
}

enum class ClientKind { BEARER, OAUTH }

/** 권한 묶음(설계서 4.3). READ = 보기(읽기 + 보려고 하는 이동), ACT = 조작, DIRECT_WRITE = 직행 쓰기. */
enum class Scope { READ, ACT, DIRECT_WRITE }

data class Principal(
    val clientId: ClientId,
    /** 사람이 지은 이름(Bearer) 또는 "리다이렉트 호스트 · 클라이언트 이름(참고용)"(OAuth). */
    val displayName: String,
    val kind: ClientKind,
    val scopes: Set<Scope>,
)
