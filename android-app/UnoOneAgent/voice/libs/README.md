# Sherpa-ONNX speech runtime (optional local AAR)

UnoOne uses **Sherpa-ONNX** for spoken replies and the wake word. The primary resolution
path is the Maven dependency declared in `../build.gradle.kts`:

```kotlin
implementation("com.github.k2-fsa:sherpa-onnx:v1.13.3")
```

JitPack builds the native Android AAR (JNI `.so` for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`)
from the [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) source on demand.

## Local AAR fallback

If you prefer a pre-built AAR (faster, deterministic, no JitPack build) — this is the path
recommended by the sherpa-onnx project itself for native artifacts:

1. Download the Android archive from the
   [sherpa-onnx releases page](https://github.com/k2-fsa/sherpa-onnx/releases):
   `sherpa-onnx-v1.13.3-android.tar.bz2` (or the matching release for the pinned version).
2. Extract it and locate the pre-built `sherpa-onnx.aar` (or build it from
   `android/SherpaOnnxAar/` with the NDK).
3. Place the `.aar` file in **this directory** (`voice/libs/`).

The `fileTree("libs")` dependency in `../build.gradle.kts` picks it up automatically:

```kotlin
implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
```

Only one source is needed — keep the Maven coordinate **or** the local AAR. Having both is
harmless (Gradle deduplicates), but the AAR takes precedence on the compile classpath.

## Offline speech models

[The model guide](../../MODELS.md) describes the English pack. The app verifies the downloaded Sherpa wake-word files and the VITS voice before activation. TinyASR uses a separate Rust library and bundled, hash-verified recognition models. See [build instructions](../../BUILDING.md) for local model caching.

The shared voice module opens and tests the exact staged models before committing the language selection. The existing speech runtime stays available until the new set passes these checks. The app retains previous files during upgrades.

[Test results](../../../../TESTING.md)
