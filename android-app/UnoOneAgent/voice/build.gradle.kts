plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val tinyAsrOutput = layout.buildDirectory.dir("generated/tinyasr")

android {
    namespace = "com.unoone.agent.voice"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    sourceSets.getByName("main").apply {
        jniLibs.srcDir(tinyAsrOutput.map { it.dir("jni") })
        assets.srcDir(tinyAsrOutput.map { it.dir("assets") })
    }

    defaultConfig {
        minSdk = 28
        targetSdk = 35
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

val buildTinyAsr by tasks.registering(Exec::class) {
    val ndk = providers.environmentVariable("ANDROID_NDK_HOME").orNull
        ?: android.sdkDirectory.resolve("ndk/27.2.12479018").absolutePath
    val script = file("scripts/build_tinyasr.py")
    inputs.file(script)
    inputs.dir("src/main/cpp")
    inputs.file("../modelmanager/src/main/assets/models_manifest.json")
    inputs.property("ndk", ndk)
    outputs.dir(tinyAsrOutput)
    commandLine("python3", script, ndk, tinyAsrOutput.get().asFile,
        layout.buildDirectory.dir("rust-tinyasr-target").get().asFile)
}
tasks.named("preBuild").configure { dependsOn(buildTinyAsr) }
tasks.matching { it.name.endsWith("JniLibFolders") || it.name.endsWith("Assets") }
    .configureEach { dependsOn(buildTinyAsr) }

dependencies {
    implementation(project(":core"))
    implementation(project(":modelmanager"))
    implementation(project(":observability"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")

    // ---------------------------------------------------------------------------
    // Sherpa-ONNX supplies offline TTS and keyword spotting.
    //
    // PRIMARY (Maven, auto-resolving): JitPack builds the sherpa-onnx Android AAR
    // (JNI .so for arm64-v8a / armeabi-v7a / x86 / x86_64) from the k2-fsa source.
    // FALLBACK (local AAR): drop the pre-built AAR into voice/libs/ and the fileTree
    // below picks it up. Download from
    //   https://github.com/k2-fsa/sherpa-onnx/releases
    //   → sherpa-onnx-v1.13.3-android.tar.bz2 → extract → sherpa-onnx.aar → voice/libs/
    // ---------------------------------------------------------------------------
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation("com.github.k2-fsa:sherpa-onnx:v1.13.3")

    testImplementation("junit:junit:4.13.2")
}
