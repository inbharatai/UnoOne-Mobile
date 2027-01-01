# UnoOne Mobile verification

## Android 0.13.0 beta 3

**Build 23 · Xiaomi 14, Android 16, ARM64.** The release checker verifies the signing certificate, package ID, release settings, manifest, 22 native libraries and all three recognition assets. The signed app installed over USB using Android Debug Bridge. The phone required approval for the installation. Android opened the full app. The installed base APK matched the 166,580,545-byte release file with SHA-256 `e6519527a795fb82935edea9d60d0f486ee0974380d83d144417a4f755a54054`. On the Xiaomi 14, SmartDeploy downloaded, verified and activated Gemma 4 E2B. After the English pack downloaded, UnoOne ran its recognition and playback checks and reported “English is ready for offline conversations.” The owner granted microphone access. Home showed “Offline model + voice ready”, and a question and reply appeared in the chat. The owner reported that the live interaction was fast. This is a user observation on one phone.

The test harness loaded the APK’s Kotlin PCM converter, TinyASR JNI library, English and Hindi models, Silero VAD and transcript parser on the phone through ADB.

| Set | Recordings | Result |
| --- | ---: | --- |
| English, human recordings | 24 | 6.13% word error rate |
| Hindi, human recordings | 24 | 8.22% word error rate |
| English, synthetic commands | 96 | 74 exact matches |
| English, synthetic names | 96 | 63 exact matches, one empty transcript |

The phone returned an empty transcript for two seconds of silence. The harness passed the transcript “What is the day today?” to UnoOne’s local date handler. It returned “Today is Friday, 1 January 2027.” The English VITS voice synthesized the answer at 22,050 Hz and Android AudioTrack played all 97,840 frames. The test used recorded input and code loaded from the signed APK. The recording test measures recognition and playback. Hands-free wake reliability and live conversation latency still need separate measurements.

The five debug modules ran 2,146 tests with 2,144 passing, two skipped and zero failures. The signed variant’s app unit suite also passed 1,358 tests with two skipped and zero failures. These suites overlap. Android instrumentation tests compiled.

## Earlier releases

The results below describe earlier builds and their original speech engines. The Beta 3 TinyASR results appear above.

### Android 0.13.0 beta 2

**Build 22 · Signed Android beta.** The APK verifier checked the trusted signing certificate, package ID, version, release settings, feature markers, E2B manifest and alignment of 21 ARM64 libraries. The phone ran the same APK as the release. The results below identify the builds tested.

| Package check | Signed release file |
| --- | --- |
| APK | `UnoOne-Mobile-0.13.0-beta.2-arm64.apk` · 97,460,663 bytes |
| SHA-256 | `9de3f226b893e8ac0fe56df64db6cdea52f9ebe06ce0904d60d0cddd6f543cd6` |
| Signing certificate SHA-256 | `93d80402f26520aba2527e69a1e1c706e10bdc02c560be87028275e1935e38cd` |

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
| Build 17 · on-device test | The signed update preserved the model. Its installed SHA-256 matched the release file. The in-app CPU self-test passed all three checks in 17.14 seconds. Home reported offline model and voice ready. After reopening, “Write a short sentence about a blue boat” returned “A blue boat glides across the calm water.” Android retained notification and microphone access and scheduled the next 08:00 worker. |

Build 19 adds the **Auto-speak** switch to Home and shares the existing setting with Conversations. It defaults to on for new users. An explicit off setting is preserved. Automated tests cover the toggle logic, visibility, thread changes, cancellation and chunking. On the Xiaomi, the tester heard the spoken answer to a typed question without pressing the speaker.

The initial build used the restricted manifest. Build 15 includes the optional Android Accessibility service for everyone. Signer, native ARM64 alignment, non-debuggable status, marker, permission and service export state are checked by [the verifier](android-app/UnoOneAgent/scripts/verify_beta.py). Follow [the signed build guide](android-app/UnoOneAgent/BUILDING.md#verify-a-signed-beta). Device permissions, delivery and audible speech require separate checks.

After microphone permission was granted, the tester heard the correct date on build 15. The tester also reported a recognition error between “day” and “eight.” Build 16 shows when microphone access is missing, considers up to four English recognition paths and finishes the last audio chunk before reading the transcript.

### Earlier speech recognition comparison

This historical desktop test used the English recognizer from the earlier build. Four synthetic voices (two Indian English, two US English) read 12 short prompts at two speeds. The test compared the earlier single-path decoder to four paths with 240 ms of trailing silence and an explicit end of input.

| Exact matches out of 96 | Earlier | Updated |
| --- | ---: | ---: |
| Lowercase, punctuation removed | 13 | 17 |
| Also count “to day” as “today”, “to morrow” as “tomorrow” and “colour” as “color” | 38 | 56 |

The adjusted count improved from 17 to 24 of 48 Indian English examples and from 21 to 32 of 48 US English examples. These are test-specific counts on generated audio. Real accents, background noise and phone microphones need separate evaluation. The adjustment is for scoring only. The app does not replace every occurrence of “eight”. A narrowly matched spoken question can return the weekday and date from the device clock. Actions, quoted content, names and reminders do not get that correction.

### Checking names and commands before sending

A second, separate set used the same four synthetic voices at two speeds for 12 more prompts. The raw decoder missed all eight instances of “Who is Mahatma Gandhi?” and “Open Gmail”. The figures below measure whether the review screen **suggested the intended text** after decoding. They do not measure raw transcription accuracy.

| Spoken prompt | Intended suggestion out of 8 |
| --- | ---: |
| Who is Mahatma Gandhi? | 8 |
| Who was Mahatma Gandhi? | 8 |
| Open WhatsApp | 7 |
| Open Gmail | 5 |

The three ambiguous Gmail results go to editing without an app suggestion. The final rules made no suggestions for 66 unrelated typed control phrases, including shorter names and compound requests. These examples helped tune the rules. A new speaker and an independent set of names could have different results. Suggestions require review and a separate Send. The two live microphone examples below cover one speaker. Regional Android recognition needs separate testing.

### Offline first-run and update checks

A disposable Android API 36 emulator ran in airplane mode with no accounts, no microphone input and no speaker output. It used ARM translation on x86-64 and a 360 dp screen. It cannot qualify E2B inference on an ARM phone.

1. A clean installation of a preliminary build 19 showed **Auto-speak** on. Off survived a restart. Enabling it from Conversations restored it on Home. A two-minute basil reminder appeared in Android’s notification records with the app in the background.
2. The first run exposed an unclear runtime error and a cramped vault button. The revised, signed build 19 installed over the first copy. The installed APK matched its SHA-256. The vault opened and the earlier reminder remained visible with its delivery time. The button fit on one line.
3. Automatic setup explained why the translated environment was unsupported. No model file was downloaded. All seven on-device English choices were visible. English (India) remained selected after reopening Settings. The review switch changed state.
4. A new one-minute garden reminder on the revised build appeared in Android’s notification records after pressing Home. No WhatsApp delivery was attempted. These checks establish notification creation, without testing sound or a locked physical device.

5. During an overloaded cold boot on the translated emulator, Android recorded startup timeouts for multiple apps including UnoOne. Reopening UnoOne displayed its database recovery screen after the interrupted initialization. We preserved the recovery safeguards. Only this empty, disposable emulator profile was reset. **Do not reset an installation containing user data.** Recovery from an interrupted first launch remains an open edge case.
6. On the subsequent clean build 20 run, the vault opened, Auto-speak defaulted to on and SmartDeploy explained the unsupported runtime without downloading the model. We saved a two-minute reminder and enabled notifications through Android’s prompt. Android recorded both that alert and a one-minute background reminder. Both delivery records remained after a cold restart.

### Phone checks

| Test | Evidence |
| --- | --- |
| Build 19 · voice and CPU | The installed APK matched the local checksum. E2B loaded on CPU and passed all three planning checks in 15.07 seconds. The tester heard **42** automatically and confirmed that “Who is Mahatma Gandhi?” and “What is the day today?” both worked through the microphone. |
| WhatsApp · tester report | The tester confirmed an evening summary and a scheduled reminder that reached both Android notifications and the self-chat. We did not repeat the live self-test. |
| Morning summary · previous behavior | The device logged a locked screen four minutes after the scheduled time. The summary was skipped. Local phone alerts and WhatsApp reminder copies use separate workers. |
| Build 20 · update | Android accepted the same-signer APK in place and its installed SHA-256 matched the Build 20 file. One UnoOne beta package was present. Gemma 4 E2B reported **Active** on CPU after verification, with a load time of 5.16 seconds and a smoke check of 8.34 seconds. Home showed model and voice ready with Auto-speak on. The system still reported battery optimization, so automatic loading after a cold restart is unconfirmed. |
| Build 20 · retry tests | Automated checks cover lock, reconnection, the two-hour deadline for both slots, stop, changes to approval and a repeated launch attempt. No new external message was sent for these tests. |

**Build 21 · 31 December 2026**

1. Installed the same-signer release over Build 20. The installed APK matched the hash above. One beta package was present. The app showed offline model and voice ready with Auto-speak on. The existing E2B model and history were retained. The Accessibility service was running and the next summary worker was queued.
2. Typed “top 3 news” in a new chat. The Google News India feed returned three numbered headlines with publishers. This checks the requested count and attribution. The app does not independently verify the reporting.
3. Typed “who is lachit barphukan” in another new chat. The reply used the Wikipedia article for **Lachit Borphukan**, displayed the source URL and showed **Speaking**. This was a typed lookup, not a new accent test.
4. Additional automated tests cover interrupted first launch, transient feed failures, headline counts, name recognition and lookup responses. No further WhatsApp message was sent.

**Build 22 · 31 December 2026**

1. Build 22 installed over Build 21 and matched the signed APK. With battery optimization on, the existing E2B model and voice became ready automatically on both cold app starts. The update kept one installed beta package and the selected model. The initial launch after installation was warm and showed **Model loaded**.
2. The tester then stopped only the beta and reopened it twice. Android reported **COLD** each time with a new process. Both times, Home reached **Offline model + voice ready** with no manual Load or new setup. The Android battery exemption remained off. This tests opening the app on an unlocked screen. A phone reboot and unattended background loading are separate cases.
3. Android showed Accessibility off after the update and restart sequence. After an update or a force stop, check **Android Settings → Accessibility → Downloaded apps → UnoOne Mobile** if you use WhatsApp automation. Android can turn the service off. Review screen access before reconnecting. The owner re-enabled the service. Android then reported it enabled and connected, with the summary job still queued.
4. Six new policy tests exercise verified reuse, missing evidence, foreground and screen checks, isolation of GUI-Owl, the existing battery exemption and protection against repeated interrupted starts.

**Integration evidence.** The phone owner reports testing WhatsApp retry, Gmail sign-in and Calendar. These are first-hand tester reports from the beta program. The Build 22 restart test did not access the accounts, send messages or time a new scheduled delivery. The earlier missed morning summary remains part of the record. For critical events, use an independent alarm.

**Community testing.** [Try GUI-Owl with a non-sensitive screen](https://github.com/inbharatai/UnoOne-Mobile/wiki/Testing-GUI-Owl). The 4B profile is experimental. Only the E2B restart was exercised on this phone.

During the earlier signed-device run, the model answered a fresh local description request after activation. It returned six words for a five-word prompt. The self-test reported a verified Send action and WhatsApp displayed the matching message as Read. A duplicate request was refused. Android scheduled the next morning worker. A queued job alone cannot establish delivery.

| Local automated checks | Passed | Skipped | Failed |
| --- | ---: | ---: | ---: |
| Debug JVM, 11 modules | 2,414 | 14 | 0 |
| Accessibility release app JVM | 1,358 | 2 | 0 |

The suites overlap. Two tests in each suite need the optional private recall table. The public build excludes that table and tests its fallback. Twelve other debug tests depend on external vault interoperability fixtures that were unavailable.

The final planning check requests a summary, checks an app-opening proposal and asks for a missing recipient. The last check uses a safe clarification. None of the three actions is executed. Battery exemption and Calendar were off in the earlier test. Allow time for the installed-model inventory to refresh after an update or self-test. The code checks below cover older source and remain for comparison. Use the [current build and verification commands](android-app/UnoOneAgent/BUILDING.md#verify-a-signed-beta) for the signed package.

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

Repeat setup and live voice tests across more phones. Check interrupted downloads, voice packs, permissions, low storage, process restarts, reminder timing and an in-place upgrade from Beta 2. Test notification delivery separately from any optional external copy. Never treat a local test result or a prepared draft as proof of a delivered message.

[Report a reproducible bug](https://github.com/inbharatai/UnoOne-Mobile/issues/new?template=bug.yml) · [Report a vulnerability privately](SECURITY.md)
