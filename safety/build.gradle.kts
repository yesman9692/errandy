// :safety — 안전 코어(옛 폰비서 정책·화면·직행·알림·승인 창)(설계서 7.1). 갈래 P1가 고친다.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.yesman9692.errandy.safety"
    compileSdk = 35
    defaultConfig { minSdk = 30 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    // 개발판에만: 함께 깔린 옛 앱 이름 목록(git에서 제외한 로컬 파일, 없으면 빈 목록)
    sourceSets.getByName("debug").resources.srcDir(rootProject.file("state/coexist"))
    lint { abortOnError = false }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":contracts"))
    implementation(libs.androidx.core)
    // 승인·연결 승인 창 기다림을 취소할 수 있게(설계서 7.4 취소 규칙 — suspendCancellableCoroutine). 카탈로그 안의 라이브러리
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.orgjson)      // 안드로이드 org.json의 JVM 구현(옛 앱 시험과 같음)

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}

// P1TraceTest이 읽는 로컬 목록(git 제외). 바뀌면 시험을 다시 돌린다.
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.file("state/personal-words.txt"), rootProject.file("state/coexist/errandy-coexist-packages.txt"))
        .withPropertyName("localLists")
}
