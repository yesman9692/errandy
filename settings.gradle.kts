pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "errandy"

// 모듈(설계서 7.1). 각 모듈 폴더는 한 갈래만 고친다(7.3).
include(":contracts")   // M0 — 모듈 사이 계약(동결)
include(":mcp")         // P2
include(":auth")        // P3
include(":safety")      // P1
include(":tunnel")      // P4
include(":ui")          // P5
include(":app")         // M0 빈 조립 → M6
