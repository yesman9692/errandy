// :auth — Bearer·OAuth 인가 서버·연결 기기(설계서 7.1). 갈래 P3가 고친다.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

// 연결 웹 페이지 글은 :app의 리소스에 있다(docs/spec-i18n.md 5.3) — 시험이 그 파일을 직접 읽으므로 입력으로 알린다
tasks.test {
    inputs.dir("src/main").withPropertyName("i18nMain")
    inputs.dir("../app/src/main/res").withPropertyName("i18nAppRes")
}

dependencies {
    api(project(":contracts"))
    api(libs.ktor.server.core)          // Route.oauthRoutes(deps)(7.4.1)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(project(":mcp"))  // 시험만: oauthRoutes를 진짜 McpHttpServer에 달아 보는 종단 시험
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
}
