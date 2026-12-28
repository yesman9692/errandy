package io.github.yesman9692.errandy.safety.policy

/**
 * 개발자 옵션 안내 규칙(alpha.5 15번, docs/spec-alpha5.md 5.6): 은행 앱이 개발자 옵션·USB 디버깅 때문에 안 열릴 수 있어 미리 알린다. 끄는 것은 사람이 한다 - 앱은 값을 쓰지 않고 안내만 한다.
 * 안내는 이미 **허용돼 열린** 앱이나 사람이 허용 창에서 허용하는 앱에만 붙는다(허용 안 된 앱은 app_blocked·app_not_found만 답하므로 분류가 새지 않는다).
 */
object DevOptionsRules {
    /** 금융·결제·인증 기본 목록 앱이거나 이름으로 금융 의심이 걸린 앱인가. */
    fun financialOrSuspicious(blockList: BlockListStore, pkg: String?, label: String?): Boolean =
        blockList.isFinancial(pkg) || SuspiciousAppScanner.evaluate(pkg, label).suspicious

    /** 켜짐이 확실([devOn] == true)하고 금융·의심 앱일 때만 안내한다. 모름(null)·꺼짐은 안내 없음. */
    fun shouldWarn(financialOrSuspicious: Boolean, devOn: Boolean?): Boolean = financialOrSuspicious && devOn == true

    /** 결과의 `warning` 낱말(:mcp가 이 낱말일 때만 고정 안내 블록을 붙인다). */
    const val WARNING = "developer_options_on"
}
