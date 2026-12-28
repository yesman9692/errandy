package io.github.yesman9692.errandy.safety.ui.policy

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import io.github.yesman9692.errandy.safety.policy.BiometricProof

/**
 * 생체인증(안드로이드 기본 BiometricPrompt, API 30+ — 별도 라이브러리 불필요). 성공하면 [BiometricProof]를 만들어 준다.
 * 증표는 이 파일에서만 만든다. 기기 잠금(PIN·패턴)도 허용해 지문 등록이 없는 경우에도 쓸 수 있다.
 */
object BiometricGate {
    fun verify(activity: Activity, title: String, subtitle: String?, description: String? = null, onResult: (BiometricProof?) -> Unit) {
        val builder = BiometricPrompt.Builder(activity).setTitle(title)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        if (subtitle != null) builder.setSubtitle(subtitle)
        if (description != null) builder.setDescription(description)
        val prompt = try { builder.build() } catch (e: Exception) { onResult(null); return }
        // 0.2.21(5.18.1): 인증 창이 떠 있는 동안(90초 만료) 화면 전체가 보호 화면이다 - 밑의 설정 화면이 노드 탭으로 열리지 않게
        io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.biometricStarted()
        io.github.yesman9692.errandy.safety.overlay.WorkSession.fingerprint(true) // 17.1: 지문 창은 어디까지 덮는지 모른다 - 작은 창은 맨 위에
        prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.biometricEnded()
                io.github.yesman9692.errandy.safety.overlay.WorkSession.fingerprint(false)
                onResult(BiometricProof.issueAfterUserVerification(System.currentTimeMillis()))
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                io.github.yesman9692.errandy.safety.tools.screen.OwnGuard.biometricEnded()
                io.github.yesman9692.errandy.safety.overlay.WorkSession.fingerprint(false)
                onResult(null)
            }
        })
    }
}
