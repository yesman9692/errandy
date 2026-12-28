// :tunnel — 통로(와이파이·VPN 주소, ngrok·Cloudflare 내장)(설계서 7.1). 갈래 P4가 고친다.
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.yesman9692.errandy.tunnel"
    compileSdk = 35
    defaultConfig { minSdk = 30 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // cloudflared는 저장소에 넣지 않는다 — tunnel/native/build_cloudflared.py가 jni-built/에 만든다.
    // debug는 없어도 빌드되고 실행 때 빠른 터널만 빠진다(BINARY_MISSING). release는 아래 대조를 통과해야 한다.
    sourceSets["main"].jniLibs.srcDir("jni-built/device")       // arm64-v8a
    sourceSets["debug"].jniLibs.srcDir("jni-built/emulator")    // x86_64 — PC 에뮬레이터 시험용
    sourceSets["main"].assets.srcDir("jni-built/assets")       // cloudflared 라이선스 모음(assets/licenses/cloudflared/)
    // ngrok-go(gomobile): tunnel/native/build_ngrok.py가 jni-built-ngrok/에 만든다(저장소에 넣지 않음). AAR은 cloudflared 대조가 막는 jni-built와 다른 폴더에 둔다.
    sourceSets["main"].jniLibs.srcDir("jni-built-ngrok/device")     // arm64-v8a libgojni.so
    sourceSets["debug"].jniLibs.srcDir("jni-built-ngrok/emulator")  // x86_64 libgojni.so — debug에만
    sourceSets["main"].assets.srcDir("jni-built-ngrok/assets")      // ngrok 라이선스 모음(assets/licenses/ngrok/)
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false }
}

kotlin { jvmToolchain(17) }

/** 라이선스 모음(assets/licenses/<묶음>/)이 기록의 SHA-256과 같은지. 계산은 native/license_files.py의 digest와 같다. 옛 꼴의 파일이 남아 있어도 막는다. */
fun licenseProblems(group: String, root: String, lock: Properties): List<String> {
    val dir = file("$root/$group")
    val extra = file(root).listFiles().orEmpty().filter { it != dir }.map { "예상 밖 파일: $it" }
    if (!dir.resolve("index.tsv").isFile) return extra + "$group 라이선스 모음이 없음($dir) — python -I tunnel/native/build_$group.py --licenses-only"
    val md = MessageDigest.getInstance("SHA-256")
    dir.listFiles().orEmpty().sortedBy { it.name }.forEach { md.update(it.name.toByteArray()); md.update(0); md.update(it.readBytes()); md.update(0) }
    val got = md.digest().joinToString("") { "%02x".format(it) }
    return if (lock.getProperty("sha256.licenses") == got) extra else extra + "$group 라이선스 모음의 SHA-256이 기록과 다름(파일 $got)"
}

/*
 * 내장 cloudflared 대조(검수 M-6): 담을 파일이 native/cloudflared.lock의 SHA-256과 같은지 본다.
 * release는 틀리거나 없으면 멈추고, debug는 경고만. jni-built/의 다른 파일도 APK에 실리므로 막는다.
 */
fun cloudflaredProblems(folders: Map<String, String>): List<String> {
    val lock = Properties().apply {
        file("native/cloudflared.lock").takeIf { it.isFile }?.reader()?.use { load(it) }
    }
    val problems = mutableListOf<String>()
    // 기록이 지금 빌드 스크립트의 고정 값으로 만든 것인지(판을 올리고 다시 빌드하지 않은 경우를 막는다).
    val script = file("native/build_cloudflared.py").readText()
    mapOf("version" to "TAG", "commit" to "COMMIT", "go" to "GO_VERSION", "ndk" to "NDK_VERSION").forEach { (key, constant) ->
        val pinned = Regex("(?m)^$constant = \"([^\"]+)\"").find(script)?.groupValues?.get(1)
        if (pinned == null || lock.getProperty(key) != pinned) {
            problems += "cloudflared.lock의 $key(${lock.getProperty(key)})가 빌드 스크립트의 $constant($pinned)와 다름"
        }
    }
    folders.forEach { (folder, abi) ->
        val root = file("jni-built/$folder")
        val binary = root.resolve("$abi/libcloudflared.so")
        root.walk().filter { it.isFile && it != binary }.forEach { problems += "예상 밖 파일: $it" }
        val want = lock.getProperty("sha256.$abi")
        when {
            !binary.isFile -> problems += "$abi cloudflared가 없음($binary) — python -I tunnel/native/build_cloudflared.py --abi $abi"
            want == null -> problems += "cloudflared.lock에 sha256.${abi}가 없음"
            else -> {
                val got = MessageDigest.getInstance("SHA-256").digest(binary.readBytes())
                    .joinToString("") { "%02x".format(it) }
                if (got != want) problems += "$abi cloudflared의 SHA-256이 기록과 다름(기록 $want, 파일 $got)"
            }
        }
    }
    problems += licenseProblems("cloudflared", "jni-built/assets/licenses", lock)
    return problems
}

val verifyCloudflaredRelease by tasks.registering {
    doLast {
        val problems = cloudflaredProblems(mapOf("device" to "arm64-v8a"))
        if (problems.isNotEmpty()) throw GradleException("내장 cloudflared 대조 실패:\n  " + problems.joinToString("\n  "))
    }
}
val verifyCloudflaredDebug by tasks.registering {
    doLast { cloudflaredProblems(mapOf("device" to "arm64-v8a", "emulator" to "x86_64")).forEach { logger.warn("w: $it") } }
}
/*
 * 내장 ngrok 대조(NG-FR-1·3·61, NG-AC-9): 담을 파일이 native/ngrok.lock의 SHA-256과 같은지, 판이 빌드 스크립트의 고정 값과 같은지,
 * 라이선스 모음이 있는지 본다. release는 틀리거나 없으면 멈추고(arm64만 담긴다), debug는 경고만(라이브러리 없이도 빌드된다 — 카드가 안 나올 뿐).
 */
fun ngrokProblems(folders: Map<String, String>): List<String> {
    val lock = Properties().apply { file("native/ngrok.lock").takeIf { it.isFile }?.reader()?.use { load(it) } }
    val problems = mutableListOf<String>()
    val script = file("native/build_ngrok.py").readText()
    mapOf("ngrok_go" to "NGROK_GO", "go" to "GO_VERSION", "ndk" to "NDK_VERSION", "mobile" to "MOBILE").forEach { (key, constant) ->
        val pinned = Regex("(?m)^$constant = \"([^\"]+)\"").find(script)?.groupValues?.get(1)
        if (pinned == null || lock.getProperty(key) != pinned) problems += "ngrok.lock의 $key(${lock.getProperty(key)})가 build_ngrok.py의 $constant($pinned)와 다름"
    }
    fun digest(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    folders.forEach { (folder, abi) ->
        val root = file("jni-built-ngrok/$folder")
        val so = root.resolve("$abi/libgojni.so")
        root.walk().filter { it.isFile && it != so }.forEach { problems += "예상 밖 파일: $it" }
        val want = lock.getProperty("sha256.$abi")
        when {
            !so.isFile -> problems += "$abi libgojni.so가 없음($so) — python -I tunnel/native/build_ngrok.py --abi $abi"
            want == null -> problems += "ngrok.lock에 sha256.${abi}가 없음"
            digest(so) != want -> problems += "$abi libgojni.so의 SHA-256이 기록과 다름(기록 $want, 파일 ${digest(so)})"
        }
    }
    val jar = file("jni-built-ngrok/libs/ngrokshell.jar")
    if (!jar.isFile) problems += "ngrokshell.jar가 없음($jar)" else if (lock.getProperty("sha256.jar") != digest(jar)) problems += "ngrokshell.jar의 SHA-256이 기록과 다름"
    problems += licenseProblems("ngrok", "jni-built-ngrok/assets/licenses", lock)
    return problems
}

val verifyNgrokRelease by tasks.registering {
    doLast {
        val problems = ngrokProblems(mapOf("device" to "arm64-v8a"))
        if (problems.isNotEmpty()) throw GradleException("내장 ngrok 대조 실패:\n  " + problems.joinToString("\n  "))
    }
}
val verifyNgrokDebug by tasks.registering {
    doLast { ngrokProblems(mapOf("device" to "arm64-v8a", "emulator" to "x86_64")).forEach { logger.warn("w: $it") } }
}
tasks.matching { it.name == "mergeReleaseJniLibFolders" }.configureEach { dependsOn(verifyCloudflaredRelease, verifyNgrokRelease) }
tasks.matching { it.name == "mergeDebugJniLibFolders" }.configureEach { dependsOn(verifyCloudflaredDebug, verifyNgrokDebug) }

dependencies {
    api(project(":contracts"))
    implementation(libs.kotlinx.coroutines.android)
    // ngrok(NG-FR-1): ngrok-go를 gomobile로 묶은 자바 껍데기(있을 때만 — 없으면 ngrok 카드가 나오지 않는다). 리플렉션으로 불러 컴파일에는 필요 없다.
    file("jni-built-ngrok/libs/ngrokshell.jar").takeIf { it.isFile }?.let { runtimeOnly(files(it)) }

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
