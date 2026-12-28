package io.github.yesman9692.errandy.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.github.yesman9692.errandy.ui.screens.ConnectActivity
import io.github.yesman9692.errandy.ui.screens.ConnectMethodActivity
import io.github.yesman9692.errandy.ui.screens.ConnectMethodDetailActivity

/**
 * 개발판 전용: 공개 안 된 안쪽 화면을 adb로 열어 그림을 찍는다(`am start -n …/.ScreenOpenActivity --es screen connect|guide_ai|guide_pc|reconnect|method|adv|detail_ngrok|detail_quick|detail_wifi|detail_vpn|detail_user`).
 * DUMP 권한으로 막혀 adb shell만 부를 수 있다. 값·토큰은 다루지 않는다.
 */
class ScreenOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = intent.getStringExtra("screen").orEmpty()
        val to = when {
            screen == "connect" -> Intent(this, ConnectActivity::class.java)
            screen == "guide_ai" -> Intent(this, ConnectActivity::class.java).putExtra(ConnectActivity.EXTRA_GROUP, "claude_ai")
            screen == "guide_pc" -> Intent(this, ConnectActivity::class.java).putExtra(ConnectActivity.EXTRA_GROUP, "pc")
            screen == "reconnect" -> Intent(this, ConnectActivity::class.java).putExtra(ConnectActivity.EXTRA_RECONNECT, true)
            screen == "app_access" -> {
                (application as io.github.yesman9692.errandy.contracts.UiServicesProvider).uiServices.safetyScreens.open(io.github.yesman9692.errandy.contracts.SafetyScreen.APP_ACCESS)
                null
            }
            screen == "method" -> Intent(this, ConnectMethodActivity::class.java)
            screen == "adv" -> Intent(this, ConnectMethodActivity::class.java).putExtra(ConnectMethodActivity.EXTRA_ADVANCED, true)
            screen.startsWith("detail_") -> Intent(this, ConnectMethodDetailActivity::class.java).putExtra(
                ConnectMethodDetailActivity.EXTRA_KIND,
                when (screen.removePrefix("detail_")) {
                    "ngrok" -> "NGROK"; "wifi" -> "WIFI"; "vpn" -> "VPN"; "user" -> "USER_TUNNEL"; else -> "CLOUDFLARE_QUICK"
                },
            )
            else -> null
        }
        if (to != null) startActivity(to)
        finish()
    }
}
