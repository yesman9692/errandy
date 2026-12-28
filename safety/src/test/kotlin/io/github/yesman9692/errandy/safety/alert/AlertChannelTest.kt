package io.github.yesman9692.errandy.safety.alert

import android.app.NotificationManager.IMPORTANCE_HIGH
import android.app.NotificationManager.IMPORTANCE_LOW
import android.app.NotificationManager.IMPORTANCE_NONE
import android.media.AudioManager.RINGER_MODE_NORMAL
import android.media.AudioManager.RINGER_MODE_SILENT
import android.media.AudioManager.RINGER_MODE_VIBRATE
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 21절: 진동 모드에서만 조용한 통로. 사용자가 낮춘·끈 통로는 되살리지 않는다. */
class AlertChannelTest {
    @Test fun quietOnlyInVibrateMode() {
        assertTrue(AlertChannel.quiet(RINGER_MODE_VIBRATE, IMPORTANCE_HIGH))
        for (m in listOf(RINGER_MODE_NORMAL, RINGER_MODE_SILENT, null)) assertFalse("$m", AlertChannel.quiet(m, IMPORTANCE_HIGH))
    }

    @Test fun aLoweredOrBlockedChannelStaysTheUsersChoice() {
        assertFalse(AlertChannel.quiet(RINGER_MODE_VIBRATE, IMPORTANCE_LOW))
        assertFalse(AlertChannel.quiet(RINGER_MODE_VIBRATE, IMPORTANCE_NONE))
    }
}
