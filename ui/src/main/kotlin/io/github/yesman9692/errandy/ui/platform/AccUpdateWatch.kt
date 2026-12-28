package io.github.yesman9692.errandy.ui.platform

import android.content.Context
import io.github.yesman9692.errandy.ui.core.AccUpdate
import io.github.yesman9692.errandy.ui.core.PermKey

/** 화면이 접근성 상태를 읽을 때마다 [observe]를 부른다. 판단은 [AccUpdate]. */
internal object AccUpdateWatch {
    fun observe(c: Context, on: Boolean) {
        try {
            val info = c.packageManager.getPackageInfo(c.packageName, 0)
            val prefs = Prefs(c)
            if (on) {
                if (prefs.accOnUpdateTime != info.lastUpdateTime) prefs.accOnUpdateTime = info.lastUpdateTime
                return
            }
            if (!AccUpdate.after(false, prefs.onboardingDone, prefs.accOnUpdateTime, info.firstInstallTime, info.lastUpdateTime)) return
            // 업데이트 뒤 처음 봤을 때 한 번: 예전 기록이 남으면 [켜기]도 해 보기 전에 "그림 보며 풀기"가 맨 앞에 나온다(그때는 ⋮가 없을 수 있다)
            if (prefs.accUpdateHandled != info.lastUpdateTime) {
                prefs.accUpdateHandled = info.lastUpdateTime
                prefs.accHelp = null
                prefs.forgetTriedSettings(PermKey.ACCESSIBILITY.name)
            }
        } catch (_: Exception) {
        }
    }

    fun afterUpdate(c: Context, on: Boolean): Boolean = try {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        val prefs = Prefs(c)
        AccUpdate.after(on, prefs.onboardingDone, prefs.accOnUpdateTime, info.firstInstallTime, info.lastUpdateTime)
    } catch (_: Exception) {
        false
    }
}
