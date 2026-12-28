// :contracts — 모듈 사이 계약(설계서 7.4). M0이 만들고 동결한다. 바꾸려면 계약 변경 절차(7.3).
// 본 코드와 시험 고정물 모두 표준 라이브러리만 쓴다(루트 build.gradle.kts가 검사).
plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-test-fixtures`
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}

// 기준 예시 파일 목록(golden/files.txt)을 빌드 때 만든다 — 실행 중에 jar 안 폴더를 훑지 않아도 되게.
val goldenDir = layout.projectDirectory.dir("src/testFixtures/resources/golden")
val goldenIndexDir = layout.buildDirectory.dir("generated/golden-index")
val goldenIndex by tasks.registering {
    inputs.dir(goldenDir).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(goldenIndexDir)
    doLast {
        val root = goldenDir.asFile
        val lines = root.walkTopDown().filter { it.isFile && it.name.endsWith(".json") }
            .map { "golden/" + it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()
        val out = goldenIndexDir.get().file("golden/files.txt").asFile
        out.parentFile.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
sourceSets.named("testFixtures") { resources.srcDir(goldenIndex) }

// 개인 흔적 검사의 낱말 파일(git 제외). 생기거나 바뀌면 시험을 다시 돈다
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.file("state/personal-words.txt")).withPropertyName("personalWords")
}
