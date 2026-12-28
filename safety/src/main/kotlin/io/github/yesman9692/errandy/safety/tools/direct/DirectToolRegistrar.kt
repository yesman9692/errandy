package io.github.yesman9692.errandy.safety.tools.direct

import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.IntentAllowList
import io.github.yesman9692.errandy.safety.tools.ToolRegistry

/** 직행 도구 10개 + 알림 도구 2개 + 범용 인텐트 도구 2개를 레지스트리에 등록한다. 앱 시작 때 한 번 호출. */
object DirectToolRegistrar {
    /** @param intentAllow phone_intent 허용 목록(폰 저장) @param isLocked 잠금·화면 꺼짐 여부 */
    fun registerAll(env: DirectEnv, intentAllow: IntentAllowList, isLocked: () -> Boolean) {
        listOf(
            AlarmSetTool(env), AlarmDismissTool(env), TimerSetTool(env),
            CalendarListTool(env), CalendarAddTool(env),
            ContactsSearchTool(env), MediaTool(env), VolumeTool(env),
            FlashlightTool(env), DndTool(env),
            ActiveNotificationsTool(env), ReplyNotificationTool(env),
            IntentTool(intentAllow, AndroidIntentBackend(env.context, isLocked), env.log::record, env.texts), IntentListTool(intentAllow),
        ).forEach(ToolRegistry::register)
    }
}
