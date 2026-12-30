# UnoOne Mobile verification

## Android 0.13.0 beta 1

The device run used one Xiaomi 14 with Android API 36, an ARM64 OS and unmetered Wi-Fi. It does not establish compatibility on lower-memory phones, other manufacturers or other Android releases.

| Check | Observation |
| --- | --- |
| New installation | Build 14 installed with separate app storage. The package label and launcher resources were checked, and the purple eye was visible in the app. |
| SmartDeploy | The phone downloaded 2,588,147,712 bytes for Gemma 4 E2B. The transfer resumed after a worker retry and a same-package update. Verification and startup completed. |
| Text and memory | A local question about 19 plus 23 returned 42. After saving a bicycle color, the app recalled teal. |
| Local reminder | A synthetic two-minute alert appeared in Android’s notification records after leaving the app. A notification record does not prove that a sound was audible. |
| English voice | Speech components were fetched separately, including the pronunciation archive. The app reported offline model and voice readiness. |
| Mail | The empty mail form recognized a synthetic Gmail address and displayed app-password guidance. No inbox was connected in this test. |
| Build 15 | The same-signer update installed in place. The on-phone APK matched the local SHA-256. Earlier chat and the local model remained available. Automatic startup depends on phone battery settings. |
| Build 16 | The offline voice decoder and microphone guidance changed. E2B loaded on CPU and the load check passed. A separate three-part planner test exposed a generic clarification when an email lacked a recipient. |
| Build 17 · public APK | The signed update preserved the model. Its installed SHA-256 matched the release file. The in-app CPU self-test passed all three checks in 17.14 seconds. Home reported offline model and voice ready. After reopening, “Write a short sentence about a blue boat” returned “A blue boat glides across the calm water.” Android retained notification and microphone access and scheduled the next 08:00 worker. |

The initial build used the restricted manifest. Build 15 includes the optional Android Accessibility service for everyone. Signer, native ARM64 alignment, non-debuggable status, marker, permission and service export state are checked by [the verifier](android-app/UnoOneAgent/scripts/verify_beta.py). Follow [the signed build guide](android-app/UnoOneAgent/BUILDING.md#verify-a-signed-beta). Device permissions, delivery and audible speech require separate checks.

After microphone permission was granted, the tester heard the correct date on build 15. The tester also reported a recognition error between “day” and “eight.” Build 16 shows when microphone access is missing, considers up to four English recognition paths and finishes the last audio chunk before reading the transcript.

### Speech recognition comparison

A local desktop run used the same pinned English transducer and Sherpa-ONNX 1.13.3. Four synthetic voices (two Indian English, two US English) read 12 short prompts at two speeds. The test compared the earlier single-path decoder to four paths with 240 ms of trailing silence and an explicit end of input.

| Exact matches out of 96 | Earlier | Updated |
| --- | ---: | ---: |
| Lowercase, punctuation removed | 13 | 17 |
| Also count “to day” as “today”, “to morrow” as “tomorrow” and “colour” as “color” | 38 | 56 |

The adjusted count improved from 17 to 24 of 48 Indian English examples and from 21 to 32 of 48 US English examples. These are test-specific counts on generated audio. Real accents, background noise and phone microphones need separate evaluation. The adjustment is for scoring only. The app does not replace every occurrence of “eight”. A narrowly matched spoken question can return the weekday and date from the device clock. Actions, quoted content, names and reminders do not get that correction.

### Phone checks

During the earlier signed-device run, the model answered a fresh local description request after activation. It returned six words for a five-word prompt. The self-test reported a verified Send action and WhatsApp displayed the matching message as Read. A duplicate request was refused. Android scheduled the next morning worker. Neither a queued job nor a one-time self-test verifies both daily slots or a due-title delivery.

| Local automated checks | Passed | Skipped | Failed |
| --- | ---: | ---: | ---: |
| Debug JVM, 11 modules | 2,381 | 14 | 0 |
| Accessibility release app JVM | 1,334 | 2 | 0 |

The suites overlap. The final planning check requests a summary, checks an app-opening proposal and asks for a missing recipient. The last check uses a safe clarification. None of the three actions is executed. The phone’s battery exemption and calendar permission were off. Allow time for the installed-model inventory to refresh after an update or self-test. The code checks below cover older source and remain for comparison. Use the [current build and verification commands](android-app/UnoOneAgent/BUILDING.md#verify-a-signed-beta) for the signed package.

## Previous source verification

[Code checked](https://github.com/inbharatai/UnoOne-Mobile/commit/5f63b8df0cf1439ce73c6919a8e42e3d4949d788) · 30 December 2026 · Local Linux build on WSL2

The public repository can be cloned without an account. The Android build was checked against the exported Git tree on a host with the SDK and dependencies already cached. The first download of all toolchains on a new machine still needs testing.

## Results

| Check | Result |
| --- | --- |
| Developer build | `:app:assembleDebug` completed. Android signature verification and 16 KB ZIP alignment passed. |
| Package | `com.unoone.agent` · Android 9+ · arm64-v8a · development signing only |
| Debug JVM tests | 2,369 passed across 11 modules, 14 skipped, zero failures. |
| Memory | The continuity and restart tests passed with the optional recall table missing. The public fallback requires all content words and at least two different terms. It only suggests matches for a direct recall question. |
| Vault | The public JNI implementation matched the independent Bouncy Castle reference using synthetic input. This is a compatibility test. |
| Repository | The source and media were checked for local references, packaging exclusions and selected credential patterns. No scanner can establish the absence of all private information. |

The public tree omits the original workspace’s interoperability fixtures and a separately distributed vector table. The corresponding tests explicitly report skips. Tests using local, synthetic inputs still run. The [earlier S1 device report](android-app/UnoOneAgent/docs/BETA.md) covers a different build and different resources.

| Module | Passed | Skipped |
| --- | ---: | ---: |
| App | 1,329 | 2 |
| Core | 549 | 0 |
| Language packs | 5 | 0 |
| Local brain | 97 | 0 |
| Model manager | 57 | 0 |
| Observability | 6 | 0 |
| Phone control | 18 | 0 |
| Skills | 23 | 0 |
| Storage | 84 | 0 |
| Vault | 31 | 12 |
| Voice | 170 | 0 |

## Reproduce locally

Check the [build guide](android-app/UnoOneAgent/BUILDING.md) first. The following commands assume provisioned dependencies, a Linux host, JDK 21, the SDK variables in the guide and the pinned Rust toolchain. Start at the repository root.

```bash
python3 tools/check_project.py
cargo +1.99.0 check --offline --locked
cd android-app/UnoOneAgent
./gradlew --offline --no-parallel --max-workers=2 :app:assembleDebug
./gradlew --offline --no-parallel --max-workers=2 \
  :core:testDebugUnitTest :vault:testDebugUnitTest :app:testDebugUnitTest \
  :languagepacks:testDebugUnitTest :modelmanager:testDebugUnitTest \
  :observability:testDebugUnitTest :skills:testDebugUnitTest :storage:testDebugUnitTest \
  :voice:testDebugUnitTest :phonecontrol:testDebugUnitTest :localbrain:testDebugUnitTest
```

Read each module’s `build/reports/tests/testDebugUnitTest/index.html` for results. A smaller check using Python 3.10+, the Android SDK and JDK is available via `bash tools/check_android.sh` from the repository root. The [hosted workflow](https://github.com/inbharatai/UnoOne-Mobile/actions/workflows/checks.yml) covers the repository and core suite only. The table above records local execution. Use the workflow link for the current hosted result.

## Running the core tests from a standalone checkout

The first hosted test run exposed a gap in the original local verification. Four test classes searched parent directories for data. A local checkout could silently reuse files from a larger workspace, while a standalone runner failed 17 tests.

[Core test resources](android-app/UnoOneAgent/core/src/test/resources/fixtures) now include the synthetic model admission cases, 60 authored privacy examples with their expected decisions and metrics, and 14 personal contract records with 35 negative cases. The tests load them from the test classpath. The examples are fictional. Never follow sample links or use any sample contact details. The results measure regression coverage on those examples only.

To run from a fresh clone without Gradle reusing test outputs, follow the SDK setup in the build guide and run `bash tools/check_android.sh --no-build-cache --rerun-tasks`. Expect 549 tests with no skips. No parent workspace, model, account or phone is required.

## What still needs a device

Use a fresh compatible test phone for initial setup, interrupted downloads, voice packs, permissions, low storage, process restarts, reminder timing and an upgrade. Test notification delivery separately from any optional external copy. Never treat a local test result or a prepared draft as proof of a delivered message.

[Report a reproducible bug](https://github.com/inbharatai/UnoOne-Mobile/issues/new?template=bug.yml) · [Report a vulnerability privately](SECURITY.md)
