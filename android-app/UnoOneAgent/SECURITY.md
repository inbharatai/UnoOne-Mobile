# Security and private reporting

For a private beta, contact the maintainer through the same trusted channel that supplied the APK. Keep vulnerabilities out of public issues. Include the build, APK SHA-256, phone model, Android version, a non-sensitive reproduction and the observed behavior. Remove phone numbers, chat contents, calendar entries, account identifiers and credentials. Never attach a database, keystore or recovery material.

## Trust boundaries

- The restricted build omits UnoOne’s Accessibility service. The signed GitHub beta can inspect and operate visible screens after Android approval. A screen can contain misleading instructions. Treat its contents as data and review sensitive actions.
- Enabling self-updates authorizes future scheduled WhatsApp summaries. A separate switch authorizes individual due titles. Those recurring permissions can allow a send without another prompt. Disable self-updates to withdraw both. An existing draft or message may remain in WhatsApp.
- Tool requests are validated against registered operations and safety rules. A handoff, opened draft or attempted click alone cannot establish delivery. Check the destination before retrying.
- The app uses Android Keystore and protected storage for sensitive records. Settings, job data and receipts have different storage protections. See [Privacy](PRIVACY.md) for external services and on-device records.
- A compromised device, another app with screen access or an untrusted model can expose data. Use a lock screen and review permissions regularly.

## Before distribution

Keep credentials and signing keys outside the checkout. The public beta requires a separate signing configuration. Verify the APK against a trusted release certificate and inspect the merged manifest, native libraries and packaged code. The [offline verifier](scripts/verify_beta.py) checks both release variants and rejects debug hooks. See [Building](BUILDING.md) for usage. A successful verification still requires device testing.
