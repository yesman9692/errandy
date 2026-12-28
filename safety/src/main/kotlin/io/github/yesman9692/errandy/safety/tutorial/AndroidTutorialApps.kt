package io.github.yesman9692.errandy.safety.tutorial

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import io.github.yesman9692.errandy.contracts.TutorialApps
import io.github.yesman9692.errandy.safety.policy.PolicyRuntime

/** 지도(geo 주소를 여는 앱)와 계산기(안드로이드의 계산기 갈래)를 지금 Claude가 다룰 수 있나. 못 읽으면 그 줄을 뺀다. */
internal object AndroidTutorialApps {
    fun read(app: Context): TutorialApps = try {
        val maps = packages(app, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=cafe")))
        val calculators = packages(app, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR))
        val blocked = PolicyRuntime.engine.blockList::isBlocked
        TutorialApps(map = maps.any { !blocked(it) }, calculator = calculators.isNotEmpty() && calculators.all { blocked(it) })
    } catch (_: Exception) {
        TutorialApps(map = false, calculator = false)
    }

    private fun packages(app: Context, intent: Intent): List<String> =
        app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.distinct()
}
