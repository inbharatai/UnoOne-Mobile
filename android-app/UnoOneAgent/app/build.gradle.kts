plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// GitHub uses the signed accessibilityRelease variant. The normal release target
// remains a separate restricted build. Neither variant grants Android permissions.
val publicBeta = providers.gradleProperty("unoone.publicBeta").orNull == "true"
val includeAccessibilityRelease = publicBeta || providers.gradleProperty("unoone.accessibilityRelease").orNull == "true"

android {
    namespace = "com.unoone.agent"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.unoone.agent"
        minSdk = 28
        targetSdk = 35
        versionCode = 13
        versionName = if (publicBeta) "0.13.0-beta.1" else "0.12.0-beta"
        if (publicBeta) {
            applicationIdSuffix = ".beta"
            versionCode = 20
        }
        // All three integrated brain adapters and the native vault require arm64.
        // Do not package third-party x86/32-bit libraries as misleading partial support.
        // ChromeOS/x86 is intentionally unsupported: the vault and brain JNI have no x86 build.
        //noinspection ChromeOsAbiSupport
        ndk { abiFilters += "arm64-v8a" }
        // Required so instrumented androidTest classes (JUnit4 @Test, ApplicationProvider,
        // androidx.test.ext.junit) are discovered on-device. Without this AGP falls back to the
        // legacy android.test.InstrumentationTestRunner, which cannot load the androidx test
        // classes and fails with INSTRUMENTATION_FAILED / "0 tests".
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes from ~/.unoone/signing.properties (never committed). Debug builds
    // keep the Android debug key, so a build without the properties file still works.
    val signingFile = file(System.getProperty("user.home") + "/.unoone/signing.properties")
    require(!publicBeta || signingFile.isFile) { "Public beta requires a local release signing configuration." }
    val signingProps: Map<String, String> = if (signingFile.exists()) {
        signingFile.readLines()
            .filter { it.contains('=') && !it.trim().startsWith("#") }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    } else emptyMap()
    signingConfigs {
        if (signingFile.exists()) {
            create("release") {
                storeFile = file(signingProps.getValue("storeFile"))
                storePassword = signingProps.getValue("storePassword")
                keyAlias = signingProps.getValue("keyAlias")
                keyPassword = signingProps.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        if (includeAccessibilityRelease) {
            create("accessibilityRelease") {
                initWith(getByName("release"))
                matchingFallbacks += listOf("release")
                isDebuggable = false
                if (!publicBeta) versionNameSuffix = "-accessibility"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // BouncyCastle multi-release OSGi manifest collides with jars
            // carrying the same OSGi metadata.
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        disable += "MissingTranslation"
        disable += "OldTargetApi"
        // Google Maven marks the legacy MediaPipe 0.20230731 artifact as newer than the
        // maintained 0.10.x line. Keep real dependency/native-binary checks enabled.
        disable += "GradleDependency"
        enable += "UnusedResources"
        enable += "IconMissingDensityFolder"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":storage"))
    implementation(project(":modelmanager"))
    implementation(project(":languagepacks"))
    implementation(project(":localbrain"))
    implementation(project(":voice"))
    implementation(project(":agentrouter"))
    implementation(project(":safetyguard"))
    implementation(project(":phonecontrol"))
    implementation(project(":memory"))
    implementation(project(":skills"))
    implementation(project(":observability"))
    implementation(project(":accessibilitycontrol"))
    implementation(project(":vault"))

    val composeBom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.activity:activity-compose:1.9.0")
    // Supported Google on-device authorization; desktop loopback/custom-scheme OAuth is not supported on Android.
    // Exact new product dependency; provenance/SDK licence documented in personal-provider-adapters/README.md.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    val roomVersion = "2.8.4"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // SQLCipher: the Room cache is ciphertext at rest (see di/DatabaseProvider).
    // Community edition per https://www.zetetic.net/sqlcipher/sqlcipher-for-android-community/
    implementation("net.zetetic:sqlcipher-android:4.17.0@aar")
    implementation("androidx.sqlite:sqlite:2.6.2")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // 1.4.2 replaces the old 4-KiB-only image-processing JNI; APK ELF checks enforce 16-KiB alignment.
    val cameraVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraVersion")
    implementation("androidx.camera:camera-camera2:$cameraVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraVersion")
    implementation("androidx.camera:camera-view:$cameraVersion")
    // ProcessCameraProvider exposes Guava's ListenableFuture in its public API. MediaPipe also
    // depends on Guava, so keep the concrete Android artifact on the app compile classpath.
    implementation("com.google.guava:guava:27.0.1-android")


    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.2.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.robolectric:robolectric:4.12")
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    //noinspection GradleDependency -- Google publishes a legacy date-version that sorts above
    // the current 0.10.x line; use the current Tasks release instead.
    androidTestImplementation("com.google.mediapipe:tasks-vision:0.10.35")
    androidTestImplementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcutil-jdk15to18")
    }
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Host-only lifecycle tests execute the unchanged 256 MiB Argon2id Java fallback.
// The arm64 JNI packaged in the APK cannot load into an x86 host test worker.
// Match the vault module's real-crypto test budget; do not relax production admission.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    // The Java Argon2id fallback refuses to run unless ~352 MB of heap is free at call time
    // (256 MB memory-hard buffer + 96 MB headroom). 1400m tripped that guard late in the
    // suite, so vault tests failed in shared runs and passed alone. The product guard stays.
    maxHeapSize = "2048m"
    maxParallelForks = 1
    // Restart the worker periodically so one long suite cannot accumulate the JVM heap the
    // memory-hard vault KDF needs to stay free.
    forkEvery = 25
}
