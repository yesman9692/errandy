package io.github.yesman9692.errandy.ui.platform

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import io.github.yesman9692.errandy.contracts.SafetyComponents
import io.github.yesman9692.errandy.contracts.SafetyScreen
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Checklist
import io.github.yesman9692.errandy.ui.core.ChecklistSummary
import io.github.yesman9692.errandy.ui.core.Consent
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.RuntimeAction

/** 안드로이드에서 권한 상태를 읽고, 허용 화면을 연다. 판정은 [Checklist]. */
object Grants {
    private const val REQUEST_CODE = 41

    fun summary(c: Context, services: UiServices): ChecklistSummary =
        Checklist.summarize(Checklist.items(ResUiTexts(c), Build.VERSION.SDK_INT), read(c, services))

    fun read(c: Context, services: UiServices): Map<PermKey, Boolean> {
        val snap = services.safetyStatus.snapshot()
        val granted = Checklist.items(ResUiTexts(c), Build.VERSION.SDK_INT).associate { item ->
            item.key to try {
                when (item.key) {
                    PermKey.NOTIFICATIONS -> has(c, Manifest.permission.POST_NOTIFICATIONS) && notifications(c).areNotificationsEnabled()
                    PermKey.SCREEN_LOCK -> c.getSystemService(KeyguardManager::class.java).isDeviceSecure
                    PermKey.APP_ACCESS -> snap.blocklistConfirmed
                    PermKey.ACCESSIBILITY -> snap.accessibilityOn ||
                        listed(c, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, SafetyComponents.ACCESSIBILITY_SERVICE)
                    PermKey.NOTIFICATION_ACCESS -> snap.notificationAccessOn ||
                        listed(c, "enabled_notification_listeners", SafetyComponents.NOTIFICATION_LISTENER)
                    PermKey.BATTERY -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
                    PermKey.BIOMETRIC -> c.getSystemService(BiometricManager::class.java)
                        ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
                    PermKey.CALENDAR -> has(c, Manifest.permission.READ_CALENDAR) && has(c, Manifest.permission.WRITE_CALENDAR)
                    PermKey.CONTACTS -> has(c, Manifest.permission.READ_CONTACTS)
                    PermKey.DND -> notifications(c).isNotificationPolicyAccessGranted
                    PermKey.FULL_SCREEN -> Build.VERSION.SDK_INT < 34 || notifications(c).canUseFullScreenIntent()
                }
            } catch (_: Exception) {
                false
            }
        }
        AccUpdateWatch.observe(c, granted[PermKey.ACCESSIBILITY] == true)
        return granted
    }

    private fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun notifications(c: Context) = c.getSystemService(NotificationManager::class.java)
    private fun listed(c: Context, setting: String, cls: String) =
        Checklist.isComponentListed(Settings.Secure.getString(c.contentResolver, setting), c.packageName, cls)

    /** [key] 항목을 허용하는 화면·팝업을 연다. */
    fun request(a: Activity, services: UiServices, key: PermKey, consented: Boolean = false) {
        // 접근성 설정으로 가는 길은 모두 동의 글을 거친다(M-5). 온보딩은 같은 글을 화면에 보여 주고 온다.
        if (key == PermKey.ACCESSIBILITY && !consented) {
            val t = ResUiTexts(a)
            AlertDialog.Builder(a)
                .setTitle(Consent.title(t))
                .setMessage(Consent.plainText(t))
                .setNegativeButton(t.get(R.string.ui_common_cancel), null)
                .setPositiveButton(Consent.button(t)) { _, _ -> request(a, services, key, consented = true) }
                .show()
            return
        }
        val app = Uri.parse("package:${a.packageName}")
        when (key) {
            PermKey.NOTIFICATIONS -> runtime(a, arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            PermKey.CALENDAR -> runtime(a, arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            PermKey.CONTACTS -> runtime(a, arrayOf(Manifest.permission.READ_CONTACTS))
            PermKey.APP_ACCESS -> openSafetyScreen(a, services, SafetyScreen.APP_ACCESS)
            PermKey.SCREEN_LOCK -> open(a, Intent(Settings.ACTION_SECURITY_SETTINGS))
            PermKey.BIOMETRIC -> open(a, Intent(Settings.ACTION_BIOMETRIC_ENROLL))
            PermKey.ACCESSIBILITY -> {
                Prefs(a).markTriedSettings(key.name)
                open(a, *accessibilityIntents(a.packageName))
            }
            PermKey.NOTIFICATION_ACCESS -> {
                Prefs(a).markTriedSettings(key.name)
                open(
                    a,
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        ComponentName(a.packageName, SafetyComponents.NOTIFICATION_LISTENER).flattenToString(),
                    ),
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                )
            }
            @Suppress("BatteryLife")
            PermKey.BATTERY -> open(a, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            PermKey.DND -> open(a, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            PermKey.FULL_SCREEN -> if (Build.VERSION.SDK_INT >= 34) open(a, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
        }
    }

    /**
     * 접근성 켜기: 목록이 아니라 Errandy 켜기 화면으로 바로 간다(안 되는 폰은 전체 목록으로).
     * 설정 앱에 항목 강조용 엑스트라(`:settings:fragment_args_key`)도 실어 보낸다 — 삼성에서 안 먹어도 해는 없다.
     * (상수 이름은 API 34부터 공개라 문자열로 적는다.)
     */
    fun accessibilityIntents(pkg: String): Array<Intent> {
        val component = ComponentName(pkg, SafetyComponents.ACCESSIBILITY_SERVICE).flattenToString()
        val highlight = android.os.Bundle().apply { putString(SETTINGS_ARGS_KEY, component) }
        fun Intent.withHighlight() = apply {
            putExtra(SETTINGS_ARGS_KEY, component)
            putExtra(SETTINGS_SHOW_ARGS, highlight)
        }
        return arrayOf(
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra("android.intent.extra.COMPONENT_NAME", component).withHighlight(),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).withHighlight(),
        )
    }

    private const val SETTINGS_ARGS_KEY = ":settings:fragment_args_key"
    private const val SETTINGS_SHOW_ARGS = ":settings:show_fragment_args"

    /** 앱 목록(삼성은 앱 정보를 바로 열면 ⋮가 없고 목록을 거쳐야 있다, 10.4 0-1). */
    fun openAppList(a: Activity) = open(a, Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))

    fun openSettingsHome(a: Activity) = open(a, Intent(Settings.ACTION_SETTINGS))

    fun openAppDetails(a: Activity) = open(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))

    private fun runtime(a: Activity, perms: Array<String>) {
        val prefs = Prefs(a)
        val asked = prefs.asked(perms[0])
        if (Checklist.runtimeAction(asked, a.shouldShowRequestPermissionRationale(perms[0])) == RuntimeAction.OPEN_APP_DETAILS) {
            openAppDetails(a)
        } else {
            prefs.markAsked(perms[0])
            a.requestPermissions(perms, REQUEST_CODE)
        }
    }

    private fun open(a: Activity, vararg intents: Intent) {
        for (i in intents) {
            try {
                a.startActivity(i)
                return
            } catch (_: Exception) {
            }
        }
        try {
            a.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: Exception) {
            toast(a, ResUiTexts(a).get(R.string.ui_grants_settings_failed))
        }
    }

    /**
     * 안전 코어 화면 열기. 화면이 실제로 뜨면 지금 화면이 초점을 잃는다 — 잠시 뒤에도 초점이 그대로면
     * (디버그의 가짜 구현이거나 열기 실패) 열리지 않았다고 알린다.
     */
    fun openSafetyScreen(a: Activity, services: UiServices, screen: SafetyScreen) =
        launchSafety(a) { services.safetyScreens.open(screen) }

    /** 맡길 정도 화면을 [level]이 골라진 채로 연다. 저장은 그 화면에서 사람이 한다. */
    fun openLevel(a: Activity, services: UiServices, level: Int) = launchSafety(a) { services.safetyScreens.openLevel(level) }

    private fun launchSafety(a: Activity, open: () -> Unit) {
        try {
            open()
        } catch (_: Exception) {
            toast(a, ResUiTexts(a).get(R.string.ui_grants_safety_failed))
            return
        }
        Handler(Looper.getMainLooper()).postDelayed({
            if (!a.isFinishing && a.hasWindowFocus()) toast(a, ResUiTexts(a).get(R.string.ui_grants_safety_not_opened))
        }, 900)
    }

    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()
}
