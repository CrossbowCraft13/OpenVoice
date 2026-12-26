import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing details live outside Git. CI writes this file from repository secrets.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "io.github.crossbowcraft13.openvoice"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.crossbowcraft13.openvoice"
        minSdk = 26
        targetSdk = 36
        versionCode = 20100
        versionName = "2.1.0"
        // -PnextVersion=true builds a newer version, to try updating to it.
        if (project.hasProperty("nextVersion")) {
            versionCode = 990000
            versionName = "99.0.0"
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "UPDATE_FEED", "\"http://127.0.0.1:8099/latest.json\"")
            // x86_64 is for the emulator.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            val forEmulator = project.hasProperty("emulatorAbi")
            signingConfig = signingConfigs.findByName("release") ?: if (forEmulator) signingConfigs.getByName("debug") else null
            isMinifyEnabled = true
            buildConfigField("String", "UPDATE_FEED", "\"https://api.github.com/repos/CrossbowCraft13/OpenVoice/releases/latest\"")
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // -PemulatorAbi=true adds x86_64 so the release build itself can be tried on an emulator.
            ndk {
                abiFilters += "arm64-v8a"
                if (forEmulator) abiFilters += "x86_64"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Already dense, and the speech library maps them straight from the APK.
        noCompress += listOf("onnx", "ort")
    }

    packaging {
        jniLibs {
            // llama.cpp looks for its processor-specific libraries in a real folder.
            useLegacyPackaging = true
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
            pickFirsts += "**/libc++_shared.so"
        }
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    // Android's Log does nothing in unit tests.
    testOptions.unitTests.isReturnDefaultValues = true

    lint {
        abortOnError = true
        disable += listOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

// ---------------------------------------------------------------------------------------------
// Speech library and models. Too big for Git, so they are downloaded once and checked by hash.
// ---------------------------------------------------------------------------------------------

@CacheableTask
abstract class FetchSpeech : DefaultTask() {
    /** URL to SHA-256. */
    @get:Input abstract val downloads: MapProperty<String, String>

    @get:Internal abstract val cache: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    fun fetch(url: String): File {
        val expected = downloads.get().getValue(url)
        val file = cache.get().asFile.apply { mkdirs() }.resolve(url.substringAfterLast('/'))
        if (file.exists() && sha256(file) == expected) return file
        logger.lifecycle("Downloading $url")
        val partial = File(file.path + ".part")
        URI(url).toURL().openStream().use { input -> partial.outputStream().use(input::copyTo) }
        val actual = sha256(partial)
        check(actual == expected) { "$url has hash $actual, expected $expected" }
        partial.copyTo(file, overwrite = true)
        partial.delete()
        return file
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            generateSequence { input.read(buffer).takeIf { it >= 0 } }.forEach { digest.update(buffer, 0, it) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

abstract class FetchSpeechLibrary : FetchSpeech() {
    @TaskAction
    fun run() {
        for (url in downloads.get().keys) fetch(url).copyTo(output.get().file("sherpa-onnx.aar").asFile, overwrite = true)
    }
}

abstract class FetchSpeechModels @Inject constructor(
    private val archives: ArchiveOperations,
    private val files: FileSystemOperations,
) : FetchSpeech() {
    @TaskAction
    fun run() {
        val root = output.get().asFile.apply { deleteRecursively() }.resolve("speech").apply { mkdirs() }
        for (url in downloads.get().keys) {
            val file = fetch(url)
            when {
                "vad" in file.name -> file.copyTo(root.resolve("vad.onnx"))
                "kws" in file.name -> unpack(file, root.resolve("wake")) { name ->
                    when {
                        name == "tokens.txt" -> name
                        name.endsWith(".int8.onnx") -> name.substringBefore('-') + ".onnx"
                        else -> null
                    }
                }
                else -> unpack(file, root.resolve("asr")) { name -> name.takeIf { it.endsWith(".ort") || it == "tokens.txt" } }
            }
        }
        // The wake model insists on this file. The app passes the user's own phrases when it starts listening.
        root.resolve("wake/keywords.txt").writeText("\n")
    }

    private fun unpack(archive: File, into: File, rename: (String) -> String?) {
        files.copy {
            from(archives.tarTree(archives.bzip2(archive)))
            into(into)
            includeEmptyDirs = false
            eachFile {
                val name = if (relativePath.segments.size == 2) rename(name) else null
                if (name == null) exclude() else relativePath = RelativePath(true, name)
            }
        }
    }
}

val sherpa = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val speechCache = File(gradle.gradleUserHomeDir, "openvoice-speech")

val fetchSpeechLibrary = tasks.register<FetchSpeechLibrary>("fetchSpeechLibrary") {
    downloads.put("$sherpa/v2.0.4/sherpa-onnx-2.0.4.aar", "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc")
    cache.set(speechCache)
    output.set(layout.buildDirectory.dir("speech-library"))
}

val fetchSpeechModels = tasks.register<FetchSpeechModels>("fetchSpeechModels") {
    downloads.put("$sherpa/asr-models/silero_vad.int8.onnx", "c36d490aff5ab924ca6c7aeec4d8f6bd3d22db6fa17611b9c5b17eae58ac3a20")
    downloads.put(
        "$sherpa/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2",
        "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a",
    )
    downloads.put(
        "$sherpa/asr-models/sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27.tar.bz2",
        "9ec31b342d8fa3240c3b81b8f82e1cf7e3ac467c93ca5a999b741d5887164f8d",
    )
    cache.set(speechCache)
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchSpeechModels, FetchSpeechModels::output)
    }
}

dependencies {
    implementation(files(fetchSpeechLibrary.map { it.output.file("sherpa-onnx.aar") }))

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Optional helper app for using other apps in the background.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Unpacks the natural voices.
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
}
