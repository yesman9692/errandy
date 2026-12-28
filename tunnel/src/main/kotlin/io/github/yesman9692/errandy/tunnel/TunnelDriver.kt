package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.TunnelUsage

/**
 * 내장 통로 하나(빠른 터널은 별도 프로세스, 다음 차례의 ngrok은 앱 안 라이브러리) — [ErrandyTunnelController]는
 * 이 꼴만 안다. 재시작·상태 알림은 컨트롤러가, 열기·주소 얻기·닫기는 드라이버가 맡는다.
 */
interface TunnelDriver {
    val kind: ChannelKind

    /** true면 `ChannelConfig.secretRef`의 비밀이 있어야 연다. */
    val requiresSecret: Boolean get() = false

    /** 이 빌드·기기에서 쓸 수 있나(프로그램·라이브러리가 APK에 있나). */
    fun available(): Boolean

    /**
     * 터널을 한 번 열고 **닫힐 때까지 붙잡는다**. 공개 주소로 바깥에서 닿을 수 있게 되면 [onReady]를 한 번 부른다.
     * 돌아오면 터널이 끝난 것이고 값은 `TunnelErrors`의 이유. 취소되면 터널을 닫고 던진다.
     * [secret]은 이 호출 동안만 유효하다(돌아오면 컨트롤러가 지운다).
     */
    suspend fun run(localPort: Int, secret: ByteArray?, onReady: (publicBaseUrl: String) -> Unit): String

    /** 이번 달 사용량(V-FR-049, ngrok만). */
    fun usage(): TunnelUsage? = null

    /** 마지막 [run]이 알려 준 이유에 딸린 업체 오류 번호(숫자만, 예 "1234"). 없으면 null. 화면이 "(ERR_NGROK_1234)"로 덧붙인다(NG-FR-34). */
    fun lastDetail(): String? = null

    /**
     * 취소하고 기다릴 만큼 기다렸는데도 터널이 아직 닫혔다고 확신할 수 없으면 true. 이때 컨트롤러는 "꺼짐"이라고 보이지 않는다(열려 있는데 꺼졌다고 하면 안 된다).
     */
    fun mayStillBeOpen(): Boolean = false
}
