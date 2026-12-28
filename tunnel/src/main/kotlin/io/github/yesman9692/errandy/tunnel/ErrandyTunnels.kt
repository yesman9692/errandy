package io.github.yesman9692.errandy.tunnel

import android.content.Context
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.Clock
import io.github.yesman9692.errandy.contracts.SecretStore
import java.io.File

/** :app이 부르는 조립(M6). 컨트롤러 하나를 만들어 앱이 사는 동안 쓴다. */
object ErrandyTunnels {
    const val CLOUDFLARED_FILE = "libcloudflared.so"
    const val NGROK_FILE = "libgojni.so"

    fun create(context: Context, secrets: SecretStore): ErrandyTunnelController {
        val app = context.applicationContext
        val home = File(app.filesDir, "cloudflared").apply { mkdirs() }
        // ⚠️ :app이 네이티브 라이브러리를 설치 폴더에 풀어야(useLegacyPackaging) 이 파일이 생긴다.
        val cloudflared = CloudflaredQuickDriver(File(app.applicationInfo.nativeLibraryDir, CLOUDFLARED_FILE), home)
        // ngrok(NG-FR-5): 라이브러리가 APK에 없으면 available()이 false라 카드가 나오지 않는다.
        val library = File(app.applicationInfo.nativeLibraryDir, NGROK_FILE)
        val ngrok = NgrokDriver(GomobileNgrokEngine(libraryPresent = { library.isFile }), NgrokUsageMeter(PrefsNgrokUsageStore(app), Clock { System.currentTimeMillis() }))
        return ErrandyTunnelController(drivers = listOf(cloudflared, ngrok), secrets = secrets, urls = PrefsUrlMemory(app))
    }
}

/** 지난 공개 주소를 앱 설정에 남긴다(비밀 아님 — 접속은 인증이 막는다). */
class PrefsUrlMemory(context: Context) : PublicUrlMemory {
    private val prefs = context.getSharedPreferences("errandy_tunnel", Context.MODE_PRIVATE)
    override fun load(kind: ChannelKind): String? = prefs.getString("url.${kind.name}", null)
    override fun save(kind: ChannelKind, url: String) { prefs.edit().putString("url.${kind.name}", url).apply() }
}

/** ngrok 이번 달 사용량을 앱 설정에 남긴다(앱을 다시 켜도 이어 센다, NG-FR-40). 숫자뿐이다 — 토큰·주소·요청 내용은 없다. */
class PrefsNgrokUsageStore(context: Context) : NgrokUsageStore {
    private val prefs = context.getSharedPreferences("errandy_ngrok_usage", Context.MODE_PRIVATE)
    override fun load(): NgrokUsageStore.Stored? =
        if (prefs.contains("period")) NgrokUsageStore.Stored(prefs.getLong("period", 0), prefs.getLong("requests", 0), prefs.getLong("bytes_out", 0)) else null
    override fun save(s: NgrokUsageStore.Stored) {
        prefs.edit().putLong("period", s.periodStartMs).putLong("requests", s.requests).putLong("bytes_out", s.bytesOut).apply()
    }
}
