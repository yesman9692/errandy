package io.github.yesman9692.errandy.safety.direct

import io.github.yesman9692.errandy.safety.policy.PolicyRuntime

/** phone_intent 허용 목록의 하나뿐인 인스턴스(도구와 편집 화면이 같은 저장소를 본다). PolicyRuntime.init 뒤에 부른다. */
object IntentRuntime {
    @Volatile private var inst: IntentAllowList? = null

    @Synchronized
    fun allowList(): IntentAllowList = inst ?: IntentAllowList(PolicyRuntime.store).also { inst = it }
}
