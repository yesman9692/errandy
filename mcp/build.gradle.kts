// :mcp — HTTP 서버·/mcp·공개 도구 16개(설계서 7.1). 갈래 P2가 고친다.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":contracts"))
    api(libs.ktor.server.core)          // McpHttpServer의 extraRoutes가 Ktor Route를 받는다(7.4.1)
    implementation(libs.ktor.server.cio)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    // MCP 코틀린 SDK 서버는 본 코드에서 쓰지 않는다(SSE·Host 검사·주체별 목록·판 내려오기를 직접 — docs/notes/P2.md).
    // 시험에서 SDK 서버(판 거절 꼴 기준선)와 SDK 클라이언트(규약 호환 확인)로 쓴다.

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.cio)
    testImplementation(libs.mcp.kotlin.client)
    testImplementation(libs.mcp.kotlin.server)
}

tasks.test {
    // 실제 시간 130초 긴 호출 시험은 -Perrandy.slowTests=true 일 때만(V-AC-018 실측용).
    systemProperty("errandy.slowTests", (project.findProperty("errandy.slowTests") ?: "false").toString())
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
