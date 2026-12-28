package io.github.yesman9692.errandy.safety.policy

import org.json.JSONObject

/**
 * phone_status에 읽기 전용으로 보여 줄 개발자 옵션 상태 (0.2.5, M-16 ③).
 * 이 값으로 도구를 멈추거나 거부하지 않는다 - 멈추는 손잡이는 사용자가 정한다(무선 adb로 시험 중일 수 있다). 못 읽으면 null.
 */
object DevStatus {
    const val DEVELOPMENT_SETTINGS_ENABLED = "development_settings_enabled"
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    /** USB 디버깅(alpha.5 15번). */
    const val ADB_ENABLED = "adb_enabled"

    /** [read]는 Settings.Global 값을 돌려주는 함수(없거나 못 읽으면 null). */
    fun put(o: JSONObject, read: (String) -> Int?) {
        o.put("developer_options_enabled", flag(read, DEVELOPMENT_SETTINGS_ENABLED))
        o.put("adb_wifi_enabled", flag(read, ADB_WIFI_ENABLED))
        o.put("usb_debugging_enabled", flag(read, ADB_ENABLED))
    }

    /**
     * 개발자 옵션·USB 디버깅·무선 디버깅 가운데 **하나라도** 켜져 있나(alpha.5 15번 A5-FR-050). 하나라도 1이면 true, 읽은 것이 전부 0이면 false,
     * 1이 없는데 못 읽은 키가 있으면 null(모름 - 멈추거나 안내하지 않는다, M-16 ③). 은행 앱이 실제로 무엇을 보는지는 실기 R-11.
     */
    fun isOn(read: (String) -> Int?): Boolean? {
        var unknown = false
        for (k in listOf(DEVELOPMENT_SETTINGS_ENABLED, ADB_ENABLED, ADB_WIFI_ENABLED)) {
            val v = try { read(k) } catch (e: Exception) { null }
            if (v == null) unknown = true else if (v != 0) return true
        }
        return if (unknown) null else false
    }

    private fun flag(read: (String) -> Int?, key: String): Any {
        val v = try { read(key) } catch (e: Exception) { null }
        return if (v == null) JSONObject.NULL else v != 0
    }
}
