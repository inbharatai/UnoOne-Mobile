# Which terms apply?

| Material | Terms |
| --- | --- |
| Existing Android source in [UnoOneAgent](android-app/UnoOneAgent) | The existing [Apache License 2.0](android-app/UnoOneAgent/LICENSE) and accompanying notices remain intact. |
| Synthetic JSON in [core test resources](android-app/UnoOneAgent/core/src/test/resources/fixtures) | From the Apache-2.0 Android workspace. The [Apache 2.0 terms](android-app/UnoOneAgent/LICENSE) remain in effect. These files run in JVM tests only. |
| New public build integration, public JNI adapter, original additions to Android files marked with a change notice, repository artwork, original root guides and community files | [UnoOne Mobile Community License 1.0](LICENSE), to the extent the contributors control those rights. |
| Third-party or previously licensed material | [Component notices](android-app/UnoOneAgent/THIRD_PARTY_NOTICES.md) and each applicable upstream license continue to govern. The Gradle wrapper is distributed under Apache 2.0. The separately fetched Rust, Android and native dependencies retain their respective terms. |
| UnoOne, the eye symbol and InBharat identity | Use for attribution and accurate references to this project. Do not imply sponsorship or call an unofficial build official. |

The community license is source-available. It allows public contribution forks, local builds and internal use. Ask for written permission to distribute a product containing community-licensed material under a different name. We cannot withdraw rights to use code already received under other licenses.

A visible fork notice can be as simple as this.

> Unofficial development fork of [UnoOne Mobile](https://github.com/inbharatai/UnoOne-Mobile) by InBharat AI. Changes are listed in this fork’s commits. This fork is independently maintained.

## What changed for the public tree

- A standalone Android JNI bridge uses the RustCrypto Argon2 library. The wider vault workspace, its original adapter and external interop fixtures are absent.
- Gradle builds only the public adapter. Kotlin integration tests distinguish optional fixtures from the checks a contributor can run on a clean clone. Personal examples in a small number of tests and comments have been replaced with synthetic names.
- The wrapper JAR matches Gradle 8.11.1. The Gradle distribution checksum is pinned. The launcher uses the purple eye O from the [UnoOne wordmark](brand/README.md).
- The source tree excludes the optional recall vector file and pronunciation archive. English voice setup downloads the pronunciation dictionary separately from Sherpa. A bounded English synonym lookup handles some phrasing changes without the optional vector table. The original private release verifier continues to require the release assets.
- TinyASR sources and model weights use Apache 2.0. Silero VAD uses MIT. The [third-party notices](android-app/UnoOneAgent/THIRD_PARTY_NOTICES.md) include the upstream revision and training data attribution.
- The root guides, repository checks, issue forms and artwork support this public edition. The three `brand/beta-*.png` screenshots show the signed build 19 on an isolated emulator. Media under the Android directory documents an earlier beta.

Do not assume a public source checkout is authorized for app-store upload. See [the contribution guide](CONTRIBUTING.md) for ways to share a change.
