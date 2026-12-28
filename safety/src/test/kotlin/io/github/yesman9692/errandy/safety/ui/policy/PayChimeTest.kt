package io.github.yesman9692.errandy.safety.ui.policy

import android.app.NotificationManager
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 돈 창 알림음: 소리 모드 + 방해 금지 꺼짐일 때만, 돈 창에서만. */
class PayChimeTest {
    @Test fun ringsOnlyInNormalModeWithoutDoNotDisturb() {
        val modes = listOf(AudioManager.RINGER_MODE_SILENT, AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_NORMAL)
        val filters = listOf(NotificationManager.INTERRUPTION_FILTER_UNKNOWN, NotificationManager.INTERRUPTION_FILTER_ALL,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY, NotificationManager.INTERRUPTION_FILTER_NONE, NotificationManager.INTERRUPTION_FILTER_ALARMS)
        for (m in modes) for (f in filters)
            assertEquals("$m $f", m == AudioManager.RINGER_MODE_NORMAL && f == NotificationManager.INTERRUPTION_FILTER_ALL, PayChime.audible(m, f))
    }

    @Test fun onlyTheMoneyWindowRingsAndNotOnTheAlarmStream() {
        val dir = File("src/main/kotlin/io/github/yesman9692/errandy/safety")
        val users = dir.walkTopDown().filter { it.extension == "kt" && it.name != "PayChime.kt" && "PayChime(" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("PayWindow.kt"), users)
        val chime = File(dir, "ui/policy/PayChime.kt").readText()
        assertEquals(false, "USAGE_ALARM" in chime)
    }
}
