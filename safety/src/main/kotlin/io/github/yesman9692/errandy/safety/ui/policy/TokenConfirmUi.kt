package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.yesman9692.errandy.contracts.Scope
import io.github.yesman9692.errandy.contracts.TokenConfirmMethod
import io.github.yesman9692.errandy.contracts.TokenConfirmResult
import io.github.yesman9692.errandy.contracts.TokenConfirmer
import io.github.yesman9692.errandy.contracts.TokenTicket
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.core.TokenTicketBook
import io.github.yesman9692.errandy.safety.text.ResSafetyTexts
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** 열린 토큰 확인 창 하나. 창은 Intent가 아니라 여기서 내용을 읽는다 — 다른 앱이 가짜 창을 띄우게 할 수 없다. */
internal object TokenConfirmBridge {
    class Pending(val name: String, val scopes: Set<Scope>, val cont: Continuation<TokenConfirmResult>) { @Volatile var resumed = false }
    @Volatile var current: Pending? = null
    @Volatile var finisher: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    const val TIMEOUT_MS = 90_000L

    @Synchronized fun complete(p: Pending, r: TokenConfirmResult) {
        if (p.resumed) return
        p.resumed = true
        if (current === p) current = null
        try { finisher?.invoke() } catch (_: Exception) {}
        p.cont.resume(r)
    }

    fun scheduleTimeout(p: Pending) { main.postDelayed({ if (!p.resumed) complete(p, TokenConfirmResult.Timeout) }, TIMEOUT_MS) }
}

/**
 * 계약 [TokenConfirmer] 구현(HR-FR-1·4~7). 화면 잠금(지문·PIN·패턴)이 없으면 창 없이 거절하고, 있으면 투명한 화면에서 생체인증 창을 띄운다.
 * 증표는 확인이 성공한 길에서만 [TokenTicketBook]이 만든다.
 */
class ActivityTokenConfirmer(private val app: Context) : TokenConfirmer {
    private val book = TokenTicketBook(System::currentTimeMillis)

    override fun method(): TokenConfirmMethod {
        val bio = app.getSystemService(BiometricManager::class.java)
        if (bio != null && bio.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) return TokenConfirmMethod.FINGERPRINT
        val kg = app.getSystemService(KeyguardManager::class.java)
        return if (kg != null && kg.isDeviceSecure) TokenConfirmMethod.SCREEN_LOCK else TokenConfirmMethod.NONE
    }

    override suspend fun ask(displayName: String, scopes: Set<Scope>): TokenConfirmResult {
        if (method() == TokenConfirmMethod.NONE) return TokenConfirmResult.NoScreenLock
        synchronized(TokenConfirmBridge) { if (TokenConfirmBridge.current != null) return TokenConfirmResult.Busy }
        return suspendCancellableCoroutine { cont ->
            val p = TokenConfirmBridge.Pending(displayName, scopes.toSet(), cont)
            synchronized(TokenConfirmBridge) {
                if (TokenConfirmBridge.current != null) { cont.resume(TokenConfirmResult.Busy); return@suspendCancellableCoroutine }
                TokenConfirmBridge.current = p
            }
            TokenConfirmBridge.finisher = null
            TokenConfirmBridge.scheduleTimeout(p)
            cont.invokeOnCancellation { TokenConfirmBridge.complete(p, TokenConfirmResult.Denied) }
            val i = Intent(app, TokenConfirmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            try { app.startActivity(i) } catch (_: Exception) { TokenConfirmBridge.complete(p, TokenConfirmResult.Denied) }
        }
    }

    override fun consume(ticket: TokenTicket, displayName: String, scopes: Set<Scope>): Boolean = book.consume(ticket, displayName, scopes)

    internal fun approve(p: TokenConfirmBridge.Pending) = TokenConfirmBridge.complete(p, TokenConfirmResult.Approved(book.mint(p.name, p.scopes)))
}

/**
 * 투명한 토큰 확인 화면(HR-FR-7). 지문 창만 띄우고, 성공이면 증표를 받아 돌려준다. 취소·실패·뒤로 가기·홈으로 나가기는 모두 거절.
 * 표식이 없는 화면이라 비서에게 보호 화면이고, 성공 길은 [ActivityTokenConfirmer]가 쥔 증표 장부 하나뿐이다.
 */
class TokenConfirmActivity : Activity() {
    private var mine: TokenConfirmBridge.Pending? = null
    private var prompted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = TokenConfirmBridge.current
        if (p == null) { finish(); return }
        mine = p
        TokenConfirmBridge.finisher = { runOnUiThread { if (!isFinishing) finish() } }
    }

    override fun onResume() {
        super.onResume()
        val p = mine
        if (p == null || TokenConfirmBridge.current !== p) { if (!isFinishing) finish(); return }
        if (prompted) return
        prompted = true
        val t = ResSafetyTexts(this)
        val scopeText = t.get(if (p.scopes == setOf(Scope.READ)) R.string.safety_tok_scope_read else R.string.safety_tok_scope_all)
        BiometricGate.verify(this, t.get(R.string.safety_tok_title), p.name + " · " + scopeText) { proof ->
            if (proof == null) TokenConfirmBridge.complete(p, TokenConfirmResult.Denied)
            else (confirmer ?: return@verify TokenConfirmBridge.complete(p, TokenConfirmResult.Denied)).approve(p)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { mine?.let { TokenConfirmBridge.complete(it, TokenConfirmResult.Denied) }; finish() }

    companion object {
        /** 지금 앱의 확인기. [SafetyRuntime]가 만들 때 넣는다. */
        @Volatile internal var confirmer: ActivityTokenConfirmer? = null
    }
}
