<!-- UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md. -->
# Third-party notices

The original Android tree contains an Apache 2.0 [license](LICENSE). Read the [scope of public changes](../../NOTICE.md). The table below describes selected
dependencies. It is an inventory for review. TinyASR recognition models are bundled. Chat models, the wake word and spoken voices download separately.

| Component | Licence | Where |
|---|---|---|
| llama.cpp (pinned revision, see `localbrain/src/main/cpp/CMakeLists.txt`) | MIT | `localbrain/src/main/cpp/licenses/llama-cpp-LICENSE.txt` |
| stb_image | MIT / public domain | `localbrain/src/main/cpp/licenses/stb-image-source-notice.txt` |
| flatbuffers | Apache-2.0 | `localbrain/src/main/cpp/licenses/flatbuffers-LICENSE.txt` |
| half (FP16) | MIT | `localbrain/src/main/cpp/licenses/half-LICENSE.txt` |
| MNN | Apache-2.0 | `localbrain/src/main/cpp/licenses/MNN-LICENSE.txt` (retained for provenance) |
| TinyASR (recognition engine and model weights) | Apache-2.0 | [Pinned upstream](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) and [license](voice/src/main/cpp/tinyasr/LICENSE) |
| Silero VAD (speech detection) | MIT | [License](voice/src/main/assets/licenses/SileroVAD.txt) |
| sherpa-onnx (wake word, TTS) | Apache-2.0 | https://github.com/k2-fsa/sherpa-onnx |
| LiteRT-LM (on-device runtime for Gemma) | Apache-2.0 (verify upstream) | https://github.com/google-ai-edge/LiteRT-LM |
| AndroidX, Jetpack Compose, Room, WorkManager, Navigation | Apache-2.0 | https://developer.android.com/jetpack |
| Kotlin standard library and coroutines | Apache-2.0 | https://kotlinlang.org |
| Google Play services auth | Google APIs Terms of Service (proprietary) | https://developers.google.com/terms |

## Model weights

- **Gemma 4 E2B** (LiteRT-LM): downloaded by the user from Google's distribution under the Gemma
  Terms of Use. Not redistributed here.
- **GUI-Owl 1.5 4B Instruct** (GGUF): optional, experimental, downloaded by the user. Its model card
  declares MIT while the GGUF metadata declares Apache-2.0; this discrepancy is unresolved and no
  commercial-clearance claim is made. See
  `localbrain/src/main/cpp/licenses/GUI-Owl-NOTICE.txt`.
- **TinyASR** by dkaraush includes the English and Hindi model groups and Silero VAD. Upstream credits [ESPnet YODAS v3](https://huggingface.co/datasets/espnet/yodas3) under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). See the dataset card for individual sources. UnoOne adds a standalone Cargo workspace declaration, an Android JNI bridge and a Gradle build.
- **Sherpa speech packs** are separate downloads. The license of the inference library does not determine the terms of the models, recordings or dictionaries. English uses [Coqui LJSpeech](https://huggingface.co/csukuangfj/vits-coqui-en-ljspeech) and [eSpeak NG data](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models). Review the [upstream project](https://github.com/espeak-ng/espeak-ng) before redistribution.

Model licences remain the property of their authors. UnoOne verifies every downloaded artifact by
SHA-256 before it can be activated.

## Public build

The original Rust vault and its original JNI adapter, pocket recall table and bundled pronunciation archive are excluded from the APK. The English pack now retrieves its dictionary from the upstream release. The public adapter uses RustCrypto Argon2, jni-rs and zeroize. The dependencies are resolved from the public Cargo lockfile. Review their license metadata before redistributing any binary. Retain applicable notices under `localbrain/src/main/cpp/licenses/`.

The Gradle wrapper is distributed under [Apache 2.0](LICENSE). The public checkout pins the Gradle 8.11.1 distribution and verifies the wrapper against [Gradle’s checksums](https://gradle.org/release-checksums/).
