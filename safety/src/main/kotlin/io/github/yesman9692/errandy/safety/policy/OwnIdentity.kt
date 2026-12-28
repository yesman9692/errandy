package io.github.yesman9692.errandy.safety.policy

/**
 * 이 앱 자신이 누구인가(설계서 6.1·6.4: 옛 폰비서의 고정 패키지 문자열 → 실행 중 값).
 * [SafetyWiring.init][io.github.yesman9692.errandy.safety.SafetyWiring]이 앱 Context로 한 번 채운다. 채우기 전(JVM 시험)은 기본 applicationId.
 * - [packageName]: 창·알림·앱 열기에서 "자기 앱"을 가르는 패키지(= applicationId, 디버그 접미가 있으면 그것까지).
 * - [resourcePackage]: 접근성 노드의 뷰 id 이름(`<패키지>:id/own_screen`)의 앞부분. 라이브러리 자원은 앱의 자원 표에 합쳐지므로 앱 쪽 값이다.
 * - [coexistProtected]: 개발판에서 함께 깔린 옛 폰비서처럼 보호 화면으로 볼 남의 패키지(V-FR-035). 공개판 기본 = 빈 집합(U-14),
 *   디버그 소스 묶음(`src/debug/`)만 채운다.
 */
object OwnIdentity {
    const val DEFAULT_PACKAGE = "io.github.yesman9692.errandy"

    @Volatile var packageName: String = DEFAULT_PACKAGE
        private set
    @Volatile var resourcePackage: String = DEFAULT_PACKAGE
        private set
    @Volatile var coexistProtected: Set<String> = emptySet()
        private set

    fun configure(packageName: String, resourcePackage: String = packageName) {
        PackageNames.normalize(packageName)?.let { this.packageName = it }
        if (resourcePackage.isNotBlank()) this.resourcePackage = resourcePackage.trim()
    }

    fun setCoexistProtected(pkgs: Set<String>) { coexistProtected = pkgs.mapNotNull { PackageNames.normalize(it) }.toSet() }

    /** 시험용: 기본값으로 되돌린다. */
    fun resetForTest() { packageName = DEFAULT_PACKAGE; resourcePackage = DEFAULT_PACKAGE; coexistProtected = emptySet() }
}
