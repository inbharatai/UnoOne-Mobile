# Distribution and optional phone controls

The GitHub beta is a single signed Android package. The release is independent of Google Play.

| Target | Behavior |
| --- | --- |
| `-Punoone.publicBeta=true :app:assembleAccessibilityRelease` | Signed, non-debuggable `com.unoone.agent.beta`. Users can opt into Android Accessibility. Self-updates and individual reminder copies each require consent. |
| `:app:assembleRelease` | Restricted target. The manifest removes the Accessibility service and the native policy rejects screen automation. |
| `:app:assembleDebug` | Development build. Never distribute as the signed beta. |

The build type selects the native policy. In the signed build, the exact host, component, Android binding permission, non-exported service and boolean metadata must match. The service remains disconnected until the user enables it in Android Settings. A preference alone cannot grant system access. Verify that a wrong chat, absent self marker or changed text fails before sending.

## Source policy, not a compliance certificate

Google Play prohibits Accessibility automation that autonomously initiates, plans and executes actions/decisions. Deterministic narrow human-defined automation is distinguished, and verified disability-first accessibility tools have a core-purpose exception. A general assistant with incidental disability benefits does not qualify simply by setting `isAccessibilityTool`.

Sources consulted:
- https://support.google.com/googleplay/android-developer/answer/10964491?hl=en
- https://support.google.com/googleplay/android-developer/answer/16558241?hl=en
- https://developer.android.com/ai/appfunctions

## Verify the artifact

Run `python3 app/distribution/verify_source_boundaries.py` in the Android directory. Check both restricted and optional-service policies in the JVM suites. Use the [signed APK checks](../../BUILDING.md#verify-a-signed-beta) to inspect the final merged manifest, release certificate, native libraries and assets. Confirm permission refusal and revocation on a real device. Check the actual chat before any retry.
