// Errandy 루트 빌드 — M0이 쓰고 M6이 정리한다(설계서 7.3). 갈래(P1~P5)는 이 파일을 고치지 않는다.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

/*
 * 모듈 경계 강제(V-AC-001, 설계서 7.1·7.5):
 *  - :contracts 는 표준 라이브러리만(본 코드·시험 고정물). 안드로이드·Ktor·JSON 라이브러리 금지.
 *  - :ui 는 다른 모듈 중 :contracts 만 의존한다(안전 코어·인증·통로를 직접 부르지 못하게).
 * 어기면 설정 단계에서 빌드가 멈춘다. 갈래가 우회하려고 자기 build.gradle.kts를 고쳐도 여기서 걸린다.
 */
gradle.projectsEvaluated {
    val problems = mutableListOf<String>()

    rootProject.findProject(":contracts")?.let { p ->
        val guarded = setOf("api", "implementation", "compileOnly", "runtimeOnly",
            "testFixturesApi", "testFixturesImplementation", "testFixturesCompileOnly", "testFixturesRuntimeOnly")
        p.configurations.filter { it.name in guarded }.forEach { c ->
            c.dependencies.forEach { d ->
                val self = d is ProjectDependency && d.path == ":contracts"   // testFixtures가 본 코드를 보는 것
                val ok = self || (d.group == "org.jetbrains.kotlin" && d.name.startsWith("kotlin-stdlib"))
                if (!ok) problems += ":contracts의 ${c.name}에 ${d.group}:${d.name} — 표준 라이브러리만 허용"
            }
        }
    }

    rootProject.findProject(":ui")?.let { p ->
        p.configurations.forEach { c ->
            c.dependencies.withType(ProjectDependency::class.java).forEach { d ->
                if (d.path != ":contracts" && d.path != ":ui") problems += ":ui의 ${c.name}에 ${d.path} — :ui는 :contracts만 의존(설계서 7.5)"
            }
        }
    }

    if (problems.isNotEmpty()) throw GradleException("모듈 경계 위반:\n  " + problems.joinToString("\n  "))
}
