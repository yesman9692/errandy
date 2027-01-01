// :app — 조립·ServerService·부팅 수신기·SecretStore 구현(설계서 7.1).
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipInputStream
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.attributes.Attribute

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

/*
 * 서명(설계서 8.3): 서명 정보 파일은 저장소 밖에 두고 환경 변수 ERRANDY_SIGNING_PROPS로 그 경로를 받는다.
 * 파일 내용: storeFile(절대 경로 또는 이 파일 기준 상대 경로), storePassword, keyAlias, keyPassword.
 * 변수가 없거나 파일이 없으면 release는 서명 없이 만든다(빌드는 실패하지 않음).
 */
val signingPropsFile: File? = System.getenv("ERRANDY_SIGNING_PROPS")?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
val signingProps = Properties().apply { signingPropsFile?.inputStream()?.use { load(it) } }

android {
    namespace = "io.github.yesman9692.errandy.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.yesman9692.errandy"
        minSdk = 30
        targetSdk = 35
        versionCode = 36
        versionName = "1.1.0"
        // 기본은 폰용 arm64-v8a만 담는다(글자 읽기 라이브러리 때문에 네 종류를 다 담으면 +17MB). 에뮬레이터는 -Perrandy.abi=x86_64
        ndk { abiFilters += (providers.gradleProperty("errandy.abi").orNull ?: "arm64-v8a").split(",") }
    }

    signingConfigs {
        if (signingPropsFile != null && signingProps.containsKey("storeFile")) {
            create("release") {
                val sf = File(signingProps.getProperty("storeFile"))
                storeFile = if (sf.isAbsolute) sf else signingPropsFile.parentFile.resolve(sf)
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
                enableV1Signing = false   // minSdk 30이라 v1(JAR) 서명은 필요 없다
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        // cloudflared는 실행 파일이라 설치 폴더에 실제 파일로 풀려야 하고(:tunnel), 줄이면(strip) 안 된다
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/libcloudflared.so" }
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/DEPENDENCIES")
        // 시험 고정물의 기준 예시 파일은 APK에 넣지 않는다(앱에 필요 없음 + AGP 증분 자원 병합이 이 jar 항목에서 "Unknown file"로 멈춤).
        resources.excludes += setOf("golden/**")
    }
    // 의존 라이브러리(생체인증 창 등)의 다른 언어 리소스가 섞여 나오지 않게 영어·한국어만 남긴다(docs/spec-i18n.md 5.2, T-13)
    androidResources { localeFilters += listOf("en", "ko") }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // 다국어 시험은 소스의 res·매니페스트를 직접 읽는다 — 값만 바뀌어도 시험을 다시 돌리게 입력으로 알린다
        unitTests.all {
            it.inputs.dir("src/main").withPropertyName("i18nMain")
            // 모듈에 걸친 글 맞춤 시험(CrossModuleI18nTest)은 :safety·:ui의 res도 읽는다
            it.inputs.dir("../safety/src/main/res").withPropertyName("i18nSafetyRes")
            it.inputs.dir("../ui/src/main/res").withPropertyName("i18nUiRes")
        }
    }
    lint { abortOnError = false }
}

/*
 * 자바·코틀린 라이브러리의 라이선스(docs/spec-first-use.md 15.2·15.3). 기준은 실제 의존 목록(<변형>RuntimeClasspath)이다.
 * 사람이 확인한 표 licenses/jvm.tsv와 견줘 없는 것·남는 것·판이 다른 것이 있으면 release는 멈추고 debug는 경고만 한다.
 * jar·aar 안의 META-INF/LICENSE*·NOTICE*도 모아 assets/licenses/app/에 담는다. 저장소 LICENSE가 있으면 assets/licenses/errandy/에 담는다.
 */
abstract class LicensesTask : DefaultTask() {
    /** "그룹:이름<탭>판<탭>파일" — 실제 의존 목록. */
    @get:Input abstract val artifacts: ListProperty<String>
    @get:InputFiles abstract val artifactFiles: ConfigurableFileCollection
    @get:InputDirectory abstract val tableDir: DirectoryProperty
    @get:InputFiles abstract val ownLicense: ConfigurableFileCollection
    @get:Input abstract val strict: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    private val requiredNative = listOf("Android bionic (crt)")

    @TaskAction
    fun run() {
        val table = tableDir.get().asFile
        val rows = table.resolve("jvm.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        val problems = mutableListOf<String>()
        rows.filter { it.size != 7 }.forEach { problems += "jvm.tsv의 칸 수가 7이 아님: ${it.firstOrNull()}" }
        val known = rows.filter { it.size == 7 }.associateBy { it[0] }
        val actual = sortedMapOf<String, Pair<String, MutableSet<File>>>()
        artifacts.get().forEach { line ->
            val (name, version, path) = line.split('\t')
            actual.getOrPut(name) { version to mutableSetOf() }.second += File(path)
        }
        actual.forEach { (name, v) ->
            val row = known[name]
            when {
                row == null -> problems += "표에 없음: $name ${v.first}"
                row[1] != v.first -> problems += "판이 다름: $name 표 ${row[1]} / 실제 ${v.first}"
            }
        }
        (known.keys - actual.keys).forEach { problems += "표에만 있음: $it" }
        // 의존 목록에 안 나오는 네이티브 조각(licenses/native.tsv). 빠지면 안 되는 줄은 여기 적는다.
        val native = table.resolve("native.tsv").takeIf { it.isFile }?.readLines().orEmpty()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        requiredNative.filter { name -> native.none { it.size == 7 && it[0] == name } }.forEach { problems += "native.tsv에 없음: $it" }
        native.filter { it.size == 7 }.forEach { row ->
            row[6].split(',').filterNot { table.resolve("text/$it").isFile }.forEach { problems += "글 파일이 없음: $it" }
        }
        if (problems.isNotEmpty()) {
            val text = "라이선스 표(app/licenses/jvm.tsv)와 의존 목록이 다릅니다:\n  " + problems.joinToString("\n  ")
            if (strict.get()) throw GradleException(text) else logger.warn("w: $text")
        }

        val out = outputDir.get().asFile
        out.deleteRecursively()
        val dir = out.resolve("licenses/app").apply { mkdirs() }
        fun put(text: String): String {
            val data = (text.replace("\r\n", "\n").trimEnd() + "\n").toByteArray()
            val name = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }.take(16) + ".txt"
            dir.resolve(name).writeBytes(data)
            return name
        }
        val index = StringBuilder()
        actual.forEach { (name, v) ->
            val row = known[name]
            val files = linkedSetOf<String>()
            if (row != null) {
                val head = listOf(row[3], row[4], row[5]).filter { it.isNotBlank() }
                if (head.isNotEmpty()) files += put(head.joinToString("\n"))
            }
            v.second.sortedBy { it.name }.forEach { file -> bundledNotices(file).forEach { files += put(it) } }
            if (row != null) files += put(table.resolve("text/${row[6]}").readText())
            index.append(name).append('\t').append(v.first).append('\t').append(files.joinToString(",")).append('\n')
        }
        native.filter { it.size == 7 }.forEach { row ->
            val files = linkedSetOf(put(listOf(row[3], row[4], row[5]).filter { it.isNotBlank() }.joinToString("\n")))
            row[6].split(',').map { table.resolve("text/$it") }.filter { it.isFile }.forEach { files += put(it.readText()) }
            index.append(row[0]).append('\t').append(row[1]).append('\t').append(files.joinToString(",")).append('\n')
        }
        dir.resolve("index.tsv").writeText(index.toString())
        ownLicense.files.filter { it.isFile }.forEach { f ->
            out.resolve("licenses/errandy").apply { mkdirs() }.resolve("LICENSE.txt").writeText(f.readText().replace("\r\n", "\n"))
        }
    }

    /** jar·aar(안의 classes.jar 포함)의 META-INF 라이선스·NOTICE 글. NOTICE를 먼저. */
    private fun bundledNotices(file: File): List<String> {
        val pattern = Regex("META-INF/(.*/)?(NOTICE|LICENSE|LICENCE|COPYING)[^/]*", RegexOption.IGNORE_CASE)
        val found = sortedMapOf<String, String>()
        fun read(stream: InputStream) {
            val zip = ZipInputStream(stream)
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (e.name == "classes.jar") read(zip.readBytes().inputStream())
                else if (pattern.matches(e.name) && !e.name.endsWith(".class")) {
                    val order = if (e.name.substringAfterLast('/').startsWith("NOTICE", true)) "0" else "1"
                    found["$order ${e.name}"] = zip.readBytes().decodeToString()
                }
            }
        }
        if (file.isFile) file.inputStream().use { read(it) }
        return found.values.toList()
    }
}

androidComponents {
    onVariants { variant ->
        // jar는 모든 의존의 코드, aar은 aar 맨 위의 META-INF를 보려고(자바 라이브러리에는 aar 꼴이 없어 lenient)
        val views = listOf("jar", "aar").map { type ->
            variant.runtimeConfiguration.incoming.artifactView {
                isLenient = type == "aar"
                componentFilter { it is ModuleComponentIdentifier }
                attributes { attribute(Attribute.of("artifactType", String::class.java), type) }
            }.artifacts
        }
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<LicensesTask>("verifyLicenses$name") {
            views.forEach { view ->
                artifacts.addAll(view.resolvedArtifacts.map { set ->
                    set.mapNotNull { a -> (a.id.componentIdentifier as? ModuleComponentIdentifier)?.let { "${it.group}:${it.module}\t${it.version}\t${a.file.absolutePath}" } }
                })
                artifactFiles.from(view.artifactFiles)
            }
            tableDir.set(layout.projectDirectory.dir("licenses"))
            ownLicense.from(rootProject.file("LICENSE"))
            strict.set(variant.buildType == "release")
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LicensesTask::outputDir)
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":contracts"))
    implementation(project(":safety"))
    implementation(project(":mcp"))
    implementation(project(":auth"))
    implementation(project(":tunnel"))
    implementation(project(":ui"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(testFixtures(project(":contracts")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
