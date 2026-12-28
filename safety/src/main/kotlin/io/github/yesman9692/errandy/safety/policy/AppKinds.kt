package io.github.yesman9692.errandy.safety.policy

/**
 * 앱 이름으로만 정해지는 것(기획서 2.2·결정 D): 자동화 앱(루틴·스마트홈 자동화) 안의 누르기는 늘 묻는다.
 * 전화·설치 앱·소통 앱·시계 앱으로 뜻을 추측하는 규칙은 없다 - 누르기의 뜻은 Claude의 답(`does`)이 정한다.
 */
object AppKinds {
    /**
     * 삼성 루틴 앱(Modes and Routines)과 이름이 루틴인 앱. 미리 "앱 열기" 동작을 만들어 두는 우회를 막으려고 이 앱 안의 쓰기 동작(누르기·입력·밀기)은 승인이다.
     * 패키지 이름에 routine이 들어 있으면 같은 취급(오차단 허용).
     */
    fun isRoutinePackage(pkg: String?): Boolean = PackageNames.normalize(pkg)?.let { p ->
        p.contains("routine") || AUTOMATION_PREFIXES.any { PackageNames.matchesPrefix(p, it) }
    } ?: false

    /** 자동화 앱(루틴과 같은 규칙). 아는 패키지만 넣었다 - 못 넣은 것은 이름의 "routine"으로만 걸린다. */
    internal val AUTOMATION_PREFIXES: List<String> = listOf(
        "com.samsung.android.app.routines", "net.dinglisch.android", "com.arlosoft.macrodroid", "com.llamalab.automate", "com.ifttt.ifttt", "com.joaomgcd",
    )
}
