// UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.unoone.agent.vault"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/vaultJni"))

    defaultConfig {
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packagingOptions {
        // BouncyCastle's multi-release OSGi manifest collides with jars that
        // already carry the same OSGi metadata.
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
}

// Deliberately build the real arm64 library, never silently package a fake or
// stale prebuilt. Pinned Rust/NDK + --locked --offline; provision dependencies
// and rustup target aarch64-linux-android before invoking Gradle.
//
// Windows dev-host seam (explicit opt-in only, never silent): set the user-level
// Gradle property unoone.vaultPrebuiltDir to a directory produced by a real
// Linux/macOS build (it must contain arm64-v8a/libunoone_android_vault_jni.so).
// The arm64 Exec is skipped entirely and the caller-owned directory is added to
// jniLibs; a missing or renamed .so fails the build loudly. Without the
// property, behavior is exactly the fail-closed Linux/macOS-host build.
val vaultRepo = rootProject.projectDir.resolve("../..").canonicalFile
val nativeVaultOutput = layout.buildDirectory.dir("generated/vaultJni")
// Build the public JNI adapter from the locked source even if a developer has
// configured an unrelated private binary in their user-level gradle.properties.
val prebuiltVaultDir = if (providers.gradleProperty("unoone.publicBeta").orNull == "true") null
    else providers.gradleProperty("unoone.vaultPrebuiltDir").orNull?.takeIf { it.isNotBlank() }
if (prebuiltVaultDir != null) {
    val dir = rootProject.file(prebuiltVaultDir)
    val so = dir.resolve("arm64-v8a/libunoone_android_vault_jni.so")
    require(so.isFile) {
        "unoone.vaultPrebuiltDir must contain arm64-v8a/libunoone_android_vault_jni.so (missing: $so); " +
            "remove the property to build the native vault for real on a Linux/macOS host."
    }
    logger.lifecycle("vault: using opted-in prebuilt arm64 vaultJni from $dir (native Exec skipped by explicit request)")
    android.sourceSets.getByName("main").jniLibs.srcDir(dir)
} else {
    val buildNativeVault by tasks.registering(Exec::class) {
        val ndk = providers.environmentVariable("ANDROID_NDK_HOME").orNull
            ?: android.sdkDirectory.resolve("ndk/27.2.12479018").absolutePath
        inputs.files(vaultRepo.resolve("Cargo.toml"), vaultRepo.resolve("Cargo.lock"))
        inputs.dir(vaultRepo.resolve("packages/android-vault-jni"))
        // Android public bridge uses RustCrypto directly.
        inputs.property("rustToolchain", "1.99.0")
        inputs.property("ndkVersion", "27.2.12479018")
        outputs.dir(nativeVaultOutput)
        commandLine("bash", vaultRepo.resolve("packages/android-vault-jni/scripts/build-android.sh"),
            nativeVaultOutput.get().asFile.absolutePath,
            layout.buildDirectory.dir("rust-vault-target").get().asFile.absolutePath, ndk)
    }
    tasks.named("preBuild").configure { dependsOn(buildNativeVault) }
    tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }
        .configureEach { dependsOn(buildNativeVault) }
}

val nativeVaultHost = layout.buildDirectory.dir("rust-vault-host")
val buildNativeVaultHost by tasks.registering(Exec::class) {
    inputs.files(vaultRepo.resolve("Cargo.toml"), vaultRepo.resolve("Cargo.lock"))
    inputs.dir(vaultRepo.resolve("packages/android-vault-jni"))
    // No external vault source tree required.
    outputs.dir(nativeVaultHost.map { it.dir("debug") })
    commandLine("cargo", "+1.99.0", "build", "--manifest-path", vaultRepo.resolve("Cargo.toml"),
        "--locked", "--offline", "-j1", "-p", "unoone-android-vault-jni", "--target-dir", nativeVaultHost.get().asFile)
}
tasks.withType<Test>().configureEach {
    dependsOn(buildNativeVaultHost)
    jvmArgs("-Djava.library.path=${nativeVaultHost.get().asFile}/debug")
    // Existing Bouncy Castle reference-vector tests still exercise Java Argon2.
    maxHeapSize = "1400m"
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    testImplementation("junit:junit:4.13.2")
    // Vault unlock (Argon2id + XChaCha20-Poly1305) in production, and the
    // cross-platform contract vectors in tests.
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
}
