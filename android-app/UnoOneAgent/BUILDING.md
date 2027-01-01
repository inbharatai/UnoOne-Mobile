<!-- UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md. -->
# Build UnoOne Mobile

Use **Linux or WSL2**, a 64-bit host and JDK 21. The target is Android 9 or newer running a 64-bit ARM OS. Keep the repository layout intact. Run one Gradle build at a time with at least 16 GB of host RAM recommended.

## Start with the core tests

Install Android SDK command-line tools. Set ANDROID_HOME to your Linux SDK, review the SDK licenses interactively and install the required packages. These commands start in the repository root.

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
sdkmanager --licenses
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
cd android-app/UnoOneAgent
./gradlew --no-parallel --max-workers=2 :core:testDebugUnitTest
```

This path needs no signing account, phone, model weights or Rust toolchain. The first run needs a network connection to fetch Gradle and dependencies. Read the report in `core/build/reports/tests/testDebugUnitTest/index.html`.

## Build a development APK

From the same Gradle folder, install the pinned native toolchain. You will need Rustup, Python 3.11 or newer, a C/C++ host compiler and standard Linux development tools. Cargo runs offline inside Gradle, so fetch locked dependencies first.

```bash
sdkmanager "ndk;27.2.12479018" "cmake;3.22.1"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
rustup toolchain install 1.99.0 --profile minimal
rustup target add --toolchain 1.99.0 aarch64-linux-android
cargo +1.99.0 fetch --locked --manifest-path ../../Cargo.toml
./gradlew --no-parallel --max-workers=2 :vault:testDebugUnitTest :app:assembleDebug
```

The voice module builds TinyASR from the source under `voice/src/main/cpp/tinyasr`. The first build retrieves the pinned English and Hindi models and Silero VAD from upstream. It checks their uncompressed sizes and SHA-256 digests against the model manifest before packaging. For a local build, set `UNOONE_TINYASR_MODELS` to a directory containing the verified, uncompressed `en-ru-uk.tzf`, `hi-mr-ur.tzf` and `silero_vad.onnx` files. The models are shared across variants in the Gradle build directory.

CMake downloads a pinned llama.cpp archive on first use and verifies its SHA-256. Android dependencies also download on first use. The output is `app/build/outputs/apk/debug/app-debug.apk`. The debug build contains developer tools and optional Accessibility support. Use a separate test device, review permissions and keep real credentials out of tests. Stop at any signing conflict. Never uninstall or clear data on a working phone to force an update.

## Public build limits

The standalone [Android JNI adapter](../../packages/android-vault-jni) uses RustCrypto Argon2id with the Android format parameters. Local tests compare it with the Bouncy Castle implementation. This is a separate build from the device-tested internal beta. The original Rust workspace and its external interoperability fixtures are excluded. Tests that require those fixtures report skips. The public repository contains neither the optional recall vectors nor the pronunciation archive. Two vector-dependent tests also skip when the table is absent. See [NOTICE](../../NOTICE.md).

## Modules

| Module | What it owns |
|---|---|
| `core` | domain model, safety tiers, routing, admission, voice grammar |
| `storage` | Room database, encrypted vault, DAOs |
| `modelmanager` | model artifacts, download, admission, activation |
| `languagepacks` | speech packs (ASR, wake word, TTS) |
| `localbrain` | llama.cpp lane (GUI-Owl) + LiteRT adapters |
| `voice` | microphone capture, TinyASR recognition, Sherpa voice and wake word |
| `agentrouter` | planner routing between deterministic rules and the brain |
| `safetyguard` | risk classification and confirmations |
| `phonecontrol` | intents for opening apps, dial, WhatsApp drafts, calendar |
| `memory` | remembered facts and recall |
| `skills` | multi-step user skills |
| `observability` | latency and diagnostics |
| `accessibilitycontrol` | the accessibility service |
| `vault` | encrypted note/message mirror |
| `app` | Compose UI, services, orchestration |

## Tests

With dependencies cached and tools configured, run the relevant suites from the Gradle directory. Omit the offline flag when fetching dependencies for the first time.

```bash
./gradlew --offline --no-parallel --max-workers=1 :core:testDebugUnitTest :voice:testDebugUnitTest :phonecontrol:testDebugUnitTest \
          :localbrain:testDebugUnitTest :app:testDebugUnitTest
```

Run one Gradle build at a time on a 16 GB machine. Concurrent builds can exhaust memory.
The remaining six JVM suites can be run separately.

```bash
./gradlew --offline --no-parallel --max-workers=1 \
  :languagepacks:testDebugUnitTest :modelmanager:testDebugUnitTest \
  :observability:testDebugUnitTest :skills:testDebugUnitTest \
  :storage:testDebugUnitTest :vault:testDebugUnitTest
```

## Verify a signed beta

Release maintainers use a separate package, `com.unoone.agent.beta`, with its own app data. This configuration requires the maintainer’s local signing settings, builds the public JNI adapter and includes an optional, user-enabled Accessibility service. The restricted release target is separate. Keep signing files outside the repository. Debug signing is disabled for release builds.

```bash
./gradlew --no-parallel --max-workers=2 -Punoone.publicBeta=true :app:assembleAccessibilityRelease
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
python3 scripts/verify_beta.py app/build/outputs/apk/accessibilityRelease/app-accessibilityRelease.apk \
  --variant public-beta --certificate "$TRUSTED_SIGNER_SHA256"
```

The verifier checks for the SmartDeploy, offline voice, Gmail and WhatsApp entry points in the compiled APK. These checks can detect a missing control. They cannot verify delivery or account access. Use a certificate fingerprint obtained independently of the APK. Before publishing, run the [physical-device checklist](docs/BETA.md) on the exact verified file. Retain all third-party notices. Testing a local build does not grant redistribution rights.
