<!-- UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md. -->
# UnoOne Mobile · Earlier S1 device guide

[Public project](../../README.md) · [Public build instructions](BUILDING.md) · [Contribute](../../CONTRIBUTING.md)

This guide records an earlier internal release. Use the [current beta guide](../../README.md#1-check-your-phone) for setup. The new package downloads pronunciation data and uses an independent Android vault adapter with basic local recall. The version numbers, test evidence and distribution notes below refer to the earlier build.

![UnoOne on Android with a spoken answer, a microphone and shortcuts for daily tasks](docs/media/unoone-s1.png)

**0.12.0-beta · Build 13 · Android 9+ · arm64-v8a · Private test candidate**

Ask a question out loud, remember a detail for later or set a reminder without leaving the conversation. UnoOne runs the assistant on your phone. You can start without an UnoOne account. Optional downloads, online lookups and sharing with other apps can use a network.

**For local review only.** Keep both signed builds private until they pass device testing and the maintainer clears distribution rights. [See the remaining checks](#beta-status).

[Watch the guides](#watch-the-guides) · [Get started](#get-started) · [WhatsApp setup](#whatsapp-self-updates) · [Gmail](#gmail) · [Beta status](#beta-status) · [Build from source](BUILDING.md)

## Watch the guides

| [![Play Your first conversation](docs/media/tour.png)](https://www.inbharat.ai/unoone/mobile#watch-tour) | [![Play Reminders to WhatsApp](docs/media/reminders.png)](https://www.inbharat.ai/unoone/mobile#watch-reminders) | [![Play From UnoOne to Calculator](docs/media/device.png)](https://www.inbharat.ai/unoone/mobile#watch-device) |
| :--- | :--- | :--- |
| **[Your first conversation · 30 s](https://www.inbharat.ai/unoone/mobile#watch-tour)**<br>Set up a model, ask a question, replay an answer and save a note. | **[Reminders to WhatsApp · 36 s](https://www.inbharat.ai/unoone/mobile#watch-reminders)**<br>Review the two approvals and see what can happen when a reminder is due. | **[From UnoOne to Calculator · 10 s](https://www.inbharat.ai/unoone/mobile#watch-device)**<br>See the phone switch from Local Models to Calculator. |

All three clips are silent. The tour uses earlier beta screenshots. The WhatsApp guide illustrates the flow. The phone clip is a recovered recording from an earlier build with recreated timing and calculator history hidden. [Read the transcripts](docs/GUIDES.md) or open `docs/watch.html` from the extracted folder to watch offline.

## Get started

**Choose the right package first.** The default choice for a first test is **Restricted**. The **Accessibility** variant is for private testing of approved actions in other apps. Both use `com.unoone.agent`. Neither has Play approval.

| Build | Chat, memory and alerts | WhatsApp |
| --- | --- | --- |
| Restricted | Available | Manual drafts |
| Private Accessibility | Available | Optional summaries and individual reminder copies to your own chat |
| Debug | Development only | Development testing only |

### Before you install

Use the **OPEN-FIRST.html** page in the extracted test kit for a phone checklist and an offline APK checksum comparison. The file stays on your device. Use a second trusted channel to confirm the expected fingerprint and release signer.

| Requirement | What to check |
| --- | --- |
| Android | Android 9 or newer, with a 64-bit ARM operating system (`arm64-v8a`). These APKs exclude 32-bit Android and x86. |
| Memory | The default Gemma 4 E2B model has an 8 GB RAM minimum and a 12 GB recommendation. Device Check also considers available resources before loading. |
| Downloads | Allow about 2.6 GB for the default model, extra workspace for staging and separate space for voice packs. Use unmetered Wi-Fi. |
| Updating | Keep the existing app and data. Use the same signing certificate. If Android reports a conflict, stop and check with the maintainer. |

### First run

1. Extract the kit and open the verified APK in Files on an approved test phone. Review Android’s prompts. If Android blocks the install, share the error privately with the maintainer.
2. Tap **Automatic model setup** on Home if offered. Confirm the device and download prompts. Open **Model status** to check progress and activation. Transfer on a metered connection requires your decision. [Model and language options](MODELS.md)
3. For voice, review **Offline Languages**. Automatic voice setup checks for a validated, unmetered connection and respects **Offline-only**. A staged pack still needs review. A verified pack can be used offline.
4. Allow notifications for alerts, the microphone for speech and calendar read access for your agenda. Leave optional access off until you need it.
5. Ask “What is the date today?” by typing or tapping the microphone. For hands-free use, enable listening, say “Hey Uno”, wait for the cue and then speak.

**If a download stops**, check free space and the connection. Reopen UnoOne on unmetered Wi-Fi. Look in **Model status** before resuming. An interrupted transfer may reuse verified files or partial data. Follow any separate activation prompt. Keep the existing model in place.

### Try a short routine

| Say or type | What to check |
| --- | --- |
| “Remember that my bicycle is teal.” | Reopen UnoOne and ask “What color is my bicycle?” |
| “Remind me in 2 minutes to water the basil.” | Review the time, check **Reminders** and wait for the phone notification. |
| “Remind me every day at 9 AM to stretch.” | Check that the entry repeats. Pause or cancel it after testing. |
| “What is on my calendar today?” | Compare the answer with your calendar. A missing permission can leave events unreadable. |
| “Write a short story about a lighthouse.” | Tap **Read last reply** for one answer. In the current beta, **Auto-speak** on Home starts on for new typed replies. Switch it off in private settings or shared spaces. Use **Stop reading** to interrupt playback. |

While a task is running, the newest follow-up waits in the queue. A notice tells you when it replaces a previous one. **Stop** cancels current work and the queued request. Manage future alerts separately in **Reminders**.

## Screenshots

| [![Conversation with a question about photosynthesis and the Read last reply button](docs/media/chat.png)](docs/media/chat.png) | [![Shopping list saved from the chat](docs/media/notes.png)](docs/media/notes.png) | [![Navigation drawer with conversations, reminders, notes and memory](docs/media/library.png)](docs/media/library.png) | [![Local Models screen with Gemma 4 E2B and resource information](docs/media/models.png)](docs/media/models.png) |
| :---: | :---: | :---: | :---: |
| Ask and listen | Save a note | Find it later | Check a model |

Select a screen for the full-resolution capture. These examples come from a previous device run. Labels and available controls can vary by build.

## WhatsApp self-updates

**Automatic WhatsApp updates are limited to your own chat in the private Accessibility build.** For other people, UnoOne prepares a draft. Check the recipient and message in WhatsApp, then tap **Send** yourself. This beta has no QR pairing and cannot take commands from WhatsApp. Ask questions in UnoOne.

1. Use the private Accessibility build. Open **Message yourself** in WhatsApp. In Android Settings, review the disclosure before enabling UnoOne’s Accessibility service. It can read and act on visible screens.
2. In UnoOne, go to **Settings → Safety & approvals**. Enter your own full number with country code in **My WhatsApp number (for self-updates)**. Allow notifications and turn **Offline-only** off for this integration.
3. Enable **Auto-send my updates to myself** for summaries scheduled at **08:00** and **20:00** local time. They can include reminders, calendar details and names of apps with recent notifications.
4. Optionally enable **Send each due reminder to my WhatsApp**. Each eligible timed alert can copy its exact title after the local notification. This switch starts off. Use titles you are comfortable sharing with WhatsApp and linked devices.

**To turn it off**, disable individual copies or turn off self-updates to revoke both approvals. Editing the number also disables both. Drafts and sent messages already passed to WhatsApp may remain.

**Delivery depends on Android and WhatsApp.** Keep the phone awake and unlocked. Before opening a draft, a daily summary can retry for up to two hours after its scheduled time if the phone is locked or Accessibility is disconnected. Android controls retry timing. Once UnoOne attempts to open WhatsApp it will not replay that summary. An individual reminder has its own short retry window. UnoOne can retry briefly before opening a draft, checks the self-chat and draft, and records an attempt before tapping send. Identical attempts to that recipient are suppressed for two hours. If a summary is missed, check **Logs**. If Android disconnected UnoOne, review **Accessibility** in Android Settings. If the screen changes or a check fails, inspect the draft and receipt in WhatsApp before retrying. The phone alert works independently. Use a separate alarm for critical deadlines.

## Gmail

Open **Mail accounts** from the drawer. This connection uses read-only IMAP. For Gmail, create a dedicated app password if your account supports one. Google requires 2-Step Verification and recommends Sign in with Google where available. See [Google’s app password guidance](https://support.google.com/accounts/answer/185833?hl=en).

1. Enter your address and the dedicated app password directly on the phone. Keep credentials out of chat, screenshots and issue reports.
2. Tap **Connect and test**. UnoOne checks that Gmail opens the inbox read-only before storing a password. Sign-in does not download individual message headers.
3. Ask “Check my mail” when you have privacy. The assistant may read results aloud. To send a draft, review it in your email app and press Send yourself.

If the option is missing in your Google account, skip the integration. To disconnect, use **Remove** next to that address in UnoOne. You can also revoke its app password in your Google account.

## Beta status

**29 December 2026 · One Android 16 phone running the development build.** An in-place update preserved the saved memory, Gmail connection and both WhatsApp approvals. The phone uses a different signing key from the two release APKs. Do not uninstall the app or clear its data to switch builds.

| Area | Evidence from this repair |
| --- | --- |
| Conversations | Fixed typed requests rejected during voice use, missing replies, a full task journal blocking new work and follow-ups disappearing while busy. |
| Reminders and memory | Reminders entered on Home now reach the scheduler or a review prompt. Two timed alerts fired. UnoOne recalled a saved fact after multiple updates. |
| WhatsApp | One approved reminder copy showed **Read** in WhatsApp Business. An earlier 20:00 summary was skipped when Accessibility disconnected. After the fix, the service reconnected and Android queued the next 08:00 summary. Delivery at both times still needs confirmation. |
| Voice | Moved readiness checks off the main thread, tightened wake detection and restored the ready state after playback. Speech prepares the next segment while the current one plays. Generating the text still takes time. |
| Setup and mail | Automatic voice setup waits for a suitable connection. A model download tracks its own job. Fixed the Android parser error that prevented Gmail sign-in. |
| Gmail on the phone | The saved account reopened after the final update and fetched recent inbox headers read-only. No email was sent. |
| Local checks | 2,381 debug JVM tests passed across 11 modules. The restricted app passed 1,302 and skipped 30 automation cases. The private Accessibility app passed 1,330. These suites overlap. All 83 Rust tests passed. App lint was clear. Other modules had 14 warnings and no lint errors. |
| Android checks | All 107 portable tests passed against the installed development APK, including Gmail and GUI-Owl parsing. They overlap the local tests. The full Android instrumentation suite compiled but has not run. |

### Before sharing the beta

- Test each signed APK on separate test hardware. Check a clean install, real model download, interrupted download and resume, permissions, low storage and an in-place upgrade.
- Confirm both daily summaries in WhatsApp and check reminder behavior after reboot, time-zone changes, screen lock and battery restrictions. Keep a backup alarm for important reminders.
- Review distribution rights for the Rust vault, JNI adapter, recall vectors and speech pronunciation data before distributing source or APKs.

Read the [beta notes and acceptance checklist](docs/BETA.md) before inviting testers. See [Privacy](PRIVACY.md) for data handling and [Security](SECURITY.md) for private reporting.
