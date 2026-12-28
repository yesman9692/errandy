// :ui — 홈·온보딩·연결 설정·연결 기기·토큰·작업 기록 화면(설계서 7.1). 갈래 P5가 고친다.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.yesman9692.errandy.ui"
    compileSdk = 35
    defaultConfig { minSdk = 30 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // 다국어 시험은 소스의 res를 직접 읽는다 — 값만 바뀌어도 시험을 다시 돌리게 입력으로 알린다(docs/spec-i18n.md 5.10)
        unitTests.all { it.inputs.dir("src/main").withPropertyName("i18nMain") }
    }
    lint { abortOnError = false }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":contracts"))
    // ⛔ 다른 모듈은 :contracts만(루트 build.gradle.kts가 검사 — 설계서 7.5)
    implementation(libs.kotlinx.coroutines.android)   // ServerSetup.apply/stopAll(suspend) 호출

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
