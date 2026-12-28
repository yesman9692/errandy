package io.github.yesman9692.errandy.safety

/**
 * 개발판 전용(V-FR-035, U-14): 함께 깔린 옛 앱의 창을 보호 화면으로 본다 — 새 비서가 옛 앱의 승인 창을 누르지 못하게.
 * 공개판(release)은 빈 목록(같은 이름의 파일이 `src/release/`에 있다). 패키지 이름은 git에서 제외한 로컬 파일
 * `state/coexist/errandy-coexist-packages.txt`(한 줄에 하나)에서 빌드에 담는다. 파일이 없으면 빈 목록이다.
 */
internal object CoexistDefaults {
    fun packages(): Set<String> =
        CoexistDefaults::class.java.classLoader?.getResourceAsStream("errandy-coexist-packages.txt")
            ?.bufferedReader(Charsets.UTF_8)
            ?.useLines { lines -> lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet() }
            ?: emptySet()
}
