<!-- UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md. -->
<div align="center">

<img src="brand/header.svg" width="100%" alt="UnoOne Mobile by InBharat AI — Voice, memory and reminders on Android" />

**Ask a question aloud. Remember a detail across chats. Get a reminder while you work.**

[![Download the signed UnoOne Mobile Beta 3 APK for Android](brand/download-android.svg)](https://github.com/inbharatai/UnoOne-Mobile/releases/download/v0.13.0-beta.3/UnoOne-Mobile-0.13.0-beta.3-arm64.apk)

**Developer preview · Beta 3 · Build 23 · 166.58 MB** &nbsp; · &nbsp; [Release notes](https://github.com/inbharatai/UnoOne-Mobile/releases/tag/v0.13.0-beta.3) &nbsp; · &nbsp; [SHA-256](https://github.com/inbharatai/UnoOne-Mobile/releases/download/v0.13.0-beta.3/SHA256SUMS.txt) &nbsp; · &nbsp; [Test results](TESTING.md)

[![UnoOne Mobile Community License 1.0](brand/license.svg)](LICENSE)

[Install](#1-check-your-phone) · [SmartDeploy](#2-start-your-local-model) · [Voice](#3-save-a-detail-and-hear-a-reply) · [Web](#get-a-sourced-answer) · [WhatsApp](#5-connect-your-whatsapp-self-chat) · [Gmail](#6-add-gmail-and-calendar) · [Videos](#watch-the-walkthroughs) · [Build](#build-and-test) · [Wiki](https://github.com/inbharatai/UnoOne-Mobile/wiki) · [Report a bug](https://github.com/inbharatai/UnoOne-Mobile/issues/new?template=bug.yml)

</div>

> **Developer preview for Android.** Beta 3 is the full UnoOne Mobile app for testing on compatible phones across brands. We tested [Android Debug Bridge (ADB) over USB](#install-over-usb-with-adb) for installation. Android can block an APK downloaded outside Google Play until you approve its source. Installation prompts and restrictions vary by phone.
>
> **Our next goal** is a consumer Android release with a tested installation flow that works directly on the phone.

UnoOne runs chat on your Android phone without an UnoOne account. Begin with a local model and reminders. Add offline voice, Gmail, Calendar or WhatsApp when you need them. Model downloads and online lookups use the network. With the reader on, “Who is …?” can send a name to Wikipedia. Choose **Offline only** before asking about private matters.

> **Already using the signed beta?** [Download Build 23](https://github.com/inbharatai/UnoOne-Mobile/releases/download/v0.13.0-beta.3/UnoOne-Mobile-0.13.0-beta.3-arm64.apk) and use the [ADB update command](#install-over-usb-with-adb). Keep the existing installation. After updating, tap **Set up offline voice** and review the English pack. The app uses TinyASR for offline recognition and keeps the previous files. If Android reports a conflict, stop and check the package and signer before going further.
>
> After an update or a force stop, check **Android Settings → Accessibility → Downloaded apps → UnoOne Mobile** if you use WhatsApp automation. Android can turn the service off. Review screen access before reconnecting.

**What’s new in Beta 3?** UnoOne Mobile now uses TinyASR for offline speech recognition. The full app includes local chat, notes, reminders, memory and optional connections to Gmail, Calendar and WhatsApp.

| Speech feature | How it works |
| --- | --- |
| Speech to text | TinyASR runs on the phone. The microphone and hands-free commands use the same offline recognizer. |
| Speech to speech | UnoOne processes the transcript locally for offline requests. The English VITS voice reads the answer aloud. |
| Wake word | The English pack adds **Hey Uno** detection and the pronunciation dictionary. |
| Languages | English is ready for offline conversations. Hindi recognition is bundled for testing. Hindi speech output and other voice packs are still in testing. |

**New here?** Start on a phone running Android 9 or later with a 64-bit ARM operating system. Gemma 4 E2B needs at least 8 GB of RAM and a separate 2.59 GB download. Use unmetered Wi-Fi.

| [![Auto-speak and the SmartDeploy button on Home](brand/beta-home.png)](brand/beta-home.png) | [![India English and review before sending in Settings](brand/beta-voice.png)](brand/beta-voice.png) | [![Water basil reminder with Android delivery time](brand/beta-reminders.png)](brand/beta-reminders.png) |
| :---: | :---: | :---: |
| **1 · Set up the model** | **2 · Check what UnoOne heard** | **3 · Confirm delivery** |

These are build 19 screens from a clean Android emulator. The voice example shows the optional India setting. The phone reminder uses fictional data. [See what was tested](TESTING.md).

## 1. Check your phone

| Before you install | What you need |
| --- | --- |
| Android | Android 9 or later with a 64-bit ARM operating system (`arm64-v8a`) |
| RAM for Gemma 4 E2B | 8 GB minimum, 12 GB recommended. Available memory also matters. |
| First download | Unmetered Wi-Fi and space for a 2.59 GB model, temporary files and optional voice packs |

Download the [signed Beta 3 APK](https://github.com/inbharatai/UnoOne-Mobile/releases/download/v0.13.0-beta.3/UnoOne-Mobile-0.13.0-beta.3-arm64.apk) and compare its SHA-256 with the [published checksum](https://github.com/inbharatai/UnoOne-Mobile/releases/download/v0.13.0-beta.3/SHA256SUMS.txt). The package is `com.unoone.agent.beta`.

### Install over USB with ADB

1. Install [Android SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools) on a trusted computer. Keep the APK in the folder where you run these commands.
2. Enable **USB debugging** in **Developer options** on your test phone. Connect it with a USB data cable, unlock it and approve the computer’s debugging request.
3. Run `adb devices` and check that your phone appears with status `device`. If it says `unauthorized`, check the phone for a confirmation prompt.
4. Install the signed APK. The `-r` option updates an existing installation with the same signer and preserves app data.

```bash
adb install -r UnoOne-Mobile-0.13.0-beta.3-arm64.apk
```

5. Approve the installation on the phone if prompted. Some devices ask for separate USB installation approval. After ADB reports `Success`, open **UnoOne Mobile**. You can disconnect USB and turn off debugging after installation.
6. If Android reports a signing conflict, stop and keep the existing installation and data.

**Installing directly on the phone?** Android may ask you to allow [installation from that source](https://developer.android.com/distribute/marketing-tools/alternative-distribution) when you open the APK in Files. Device policies can restrict installation. We tested the USB route for this build.

## 2. Start your local model

![SmartDeploy checks memory, downloads Gemma 4 E2B on Wi-Fi, verifies the file and tries a local reply.](brand/smartdeploy.svg)

1. Open UnoOne and enable the assistant. SmartDeploy can start the Gemma download on unmetered Wi-Fi. If it hasn’t started, tap **Automatic model setup** on Home and review the download.
2. Open **Model status** to watch progress. SmartDeploy checks available resources, downloads Gemma 4 E2B, verifies its size and SHA-256, then tries to start it locally.
3. In **Ask UnoOne**, type *What is 19 plus 23?* Look for **42**. Try *Describe a tiger* to check a longer reply.
4. For a deeper check, select **Model status → Run Self-Test**. Wait for the result next to the model. It checks a summary, an app-opening request and a draft with a missing recipient. It does not open another app or send an email.

**Setup unavailable?** Check **Model status** before trying another download. SmartDeploy checks the runtime and installed memory before starting an automatic transfer. An incompatible processor or too little installed RAM needs a different device. For a network interruption, reconnect to unmetered Wi-Fi. A low free-memory warning can clear after closing other apps. Accessibility is optional for local chat.

**Returning after a restart?** Keep **Gemma 4 E2B** selected. Once it has loaded and passed its check on this phone, reopen UnoOne with the screen unlocked. Even with battery optimization on, UnoOne can reload E2B from storage if enough memory is free. Leave the app open until the model is ready. If startup was interrupted or this is your first load, open **Model status** and load E2B manually once. **Review battery use** is optional and can increase power use. Android can still reclaim memory.

### Which model should I use?

| I want to… | Choose | What happens |
| --- | --- | --- |
| Chat, draft or plan on a phone | **Gemma 4 E2B** · default · 2.59 GB | Tap **Automatic model setup** on Home. E2B fits a smaller memory budget than the desktop models. SmartDeploy checks this phone before it starts. |
| Try screen tasks | **GUI-Owl 1.5 4B** · experimental · 2.95 GB | Open **Model status → Planning profile**, select GUI-Owl and review the download on its card. Both model and vision files must verify. Startup checks available memory. Review each device permission separately. |
| Check offline voice availability | **Settings → Appearance & voice → Manage offline languages** | English is available for offline voice. Hindi recognition is included for testing. The Hindi voice pack and other languages are still in testing. |
| Import another language model | [**UnoOne Power for Windows**](https://github.com/inbharatai/UnoOne-Power) | Power accepts compatible GGUF files. Mobile Beta 3 supports the two profiles above. |

One profile runs at a time. Switching keeps your installed files. **[Help test GUI-Owl](https://github.com/inbharatai/UnoOne-Mobile/wiki/Testing-GUI-Owl)** on a spare or non-sensitive screen. Return to E2B for everyday use and check **Resident brain**.

## 3. Save a detail and hear a reply

![Example chat. Save the fact that your bicycle is teal, open a new conversation and ask about its color.](brand/conversation.svg)

- **Memory** — Say or type *Remember that my bicycle is teal.* Start a new conversation and ask *What color is my bicycle?* Saved facts and conversation history are separate. Basic recall works best with direct questions using the original words.
- **Voice** — Tap **Set up offline voice**, select **English → Download** and review the pack. If setup is waiting, let SmartDeploy finish the Gemma download first. Choose **Accept · unmetered only** to use Wi-Fi. TinyASR is included in the APK. UnoOne downloads the Hey Uno wake word, English voice and pronunciation dictionary (about 195 MB total). After setup, tap the microphone and ask *What time is it?* Grant microphone access when you want to speak. If the status says **Model ready · mic off**, tap the microphone. If Android no longer prompts you, tap **Review microphone permission** and open **Permissions → Microphone**. You can keep typing without microphone access.
- **Hearing typed replies** — **Auto-speak is on by default** for new typed replies in the open chat. An earlier choice to switch it off is preserved. People nearby may hear them. Switch it off on Home before asking about private information. Conversations uses the same setting. **Stop reading** interrupts the current reply. **Read last reply** plays one answer manually. Long replies are read in parts, up to 2,400 characters.
- **If UnoOne mishears you** — Let the cue finish and wait until the mic is listening. On **Settings → Appearance & voice**, enable **Review voice before sending** to edit mic input before tapping Send. A close match to a supported name or app can also show **Check what I heard**. Choosing a suggestion only fills an empty chat box. Check the wording and tap **Send** yourself.
- **Accents** — On Android 12 or later, the **Microphone** picker also offers English regions for Android’s on-device recognizer. Availability depends on the phone and installed offline languages. Select **UnoOne offline** to return to the downloaded voice pack. Regional input and review apply to the mic button. For hands-free use, say *Hey Uno*, wait for the cue and ask your question. Stop commands and active approval prompts keep their usual behavior.

### Get a sourced answer

| Try saying or typing | What to expect |
| --- | --- |
| *Top 3 news* | Up to three Google News headlines with publishers in chat. Treat headlines as leads and check the original reports. |
| *Who is Lachit Barphukan?* | With online reading enabled, UnoOne checks Wikipedia for the name and follows a confirmed title redirect. The answer includes a source link when a matching introduction is available. |
| *Research solar energy* | A briefing using public headlines and background information, with source links. |
| *Search Google for museums in Pune* | Opens Google Search in Chrome. Read the results in the browser. A browser launch cannot confirm an answer. |

**Choose what goes online.** The in-app reader starts on and may send personal names to Wikipedia. Turn it off in **Settings → Advanced → Optional in-app research reader** to stop automatic name lookups. Use **Offline only** to block web lookups, including explicit searches. [Web guide and troubleshooting](https://github.com/inbharatai/UnoOne-Mobile/wiki/Web-lookups)

## 4. Try a two-minute reminder

![A local Android alert works independently. Optional self-chat summaries and copies of individual titles use separate switches.](brand/reminder-route.svg)

1. Open **Reminders → Turn on** and allow notifications.
2. Ask *Remind me in two minutes to water the basil.* Check the title and due time in **Reminders**.
3. Return to the Android home screen. Look for the notification there first. [Follow the full two-minute test](https://github.com/inbharatai/UnoOne-Mobile/wiki/The-two-minute-reminder-test).

Android can delay background work. Use a separate alarm for critical deadlines. Daily WhatsApp summaries are separate from audible alarms. UnoOne only attempts a spoken priority alert when a summary has more than four reminders.

## 5. Connect your WhatsApp self-chat

The signed beta includes these options for everyone. Each person uses their own number. **Android Accessibility can read visible content and operate other apps.** Leave it off if you only want local reminders or manual drafts.

1. Find **Message yourself** in WhatsApp. In UnoOne open **Settings → Safety & approvals** and review **Android Accessibility**. On Xiaomi, look under **Accessibility → General → Downloaded apps → UnoOne Mobile**. Return to UnoOne and look for **Accessibility connected**.
2. Enter your own number including the country code in **My WhatsApp number**. The first switch becomes available with a valid number. WhatsApp needs **Offline-only** turned off.
3. Enable **Auto-send my updates to myself** only if you want summaries at **8 AM and 8 PM** local time. They may include reminders, calendar titles and times, and names of apps with recent notifications.
4. Tap **Test my WhatsApp setup**, check the last four digits and confirm **Send one test**. Keep the phone unlocked and WhatsApp in front. **Wait five seconds without pressing Send.** UnoOne checks the English *Message yourself* label, the chat title and the exact draft before it presses Send.
5. Check the actual bubble and receipt in WhatsApp. To copy each eligible reminder title when due, also turn on **Send each due reminder to my WhatsApp**. Linked devices may display these messages.

**If the phone is locked at 8**

For a morning or evening summary, UnoOne checks again for up to two hours after the scheduled time. For example, a missed 8 AM check can still run before 10 AM if Android schedules a retry while the phone is unlocked and Accessibility is connected. UnoOne never unlocks the phone. The window closes as soon as UnoOne attempts to open WhatsApp. Check any draft yourself. The separate due-reminder copy has a shorter window, and Android alerts work independently. Use a separate alarm for critical deadlines.

**To stop**, switch off individual copies or disable daily updates to revoke both. Editing the number also revokes both approvals. You can revoke Accessibility in Android Settings. A draft may remain if verification fails. Never retry an uncertain send without checking WhatsApp first. Identical recent attempts can be blocked for two hours.

Messages to other people use manual review. QR pairing and incoming WhatsApp commands are unavailable. [Read the self-chat guide](https://github.com/inbharatai/UnoOne-Mobile/wiki/Reminders-and-WhatsApp).

## 6. Add Gmail and Calendar

| Option | Connect | Check |
| --- | --- | --- |
| Gmail | Open **Email** on Home or **Mail accounts** in the side panel. Enter your email and a dedicated [Google app password](https://support.google.com/accounts/answer/185833?hl=en) directly on the phone if your account supports it. | Tap **Connect and test**. UnoOne checks read-only inbox access before saving. Ask *Check my mail* in private. Use **Remove** to disconnect. |
| Calendar | Allow read access when you ask for your schedule. | Ask *What’s on my calendar today?* Compare with a test event. Without permission, summaries can’t include your agenda. |

Never put a password in chat, a screenshot or a bug report. Replies may be audible. [What stays on the phone](android-app/UnoOneAgent/PRIVACY.md) · [Setup help](https://github.com/inbharatai/UnoOne-Mobile/wiki/Troubleshooting)

## Watch the walkthroughs

| [![A question about photosynthesis with a playback control](android-app/UnoOneAgent/docs/media/chat.png)](android-app/UnoOneAgent/docs/media/chat.png) | [![A shopping list saved from a conversation](android-app/UnoOneAgent/docs/media/notes.png)](android-app/UnoOneAgent/docs/media/notes.png) | [![Menu for conversations, notes and reminders](android-app/UnoOneAgent/docs/media/library.png)](android-app/UnoOneAgent/docs/media/library.png) | [![Gemma 4 E2B model size and memory requirements](android-app/UnoOneAgent/docs/media/models.png)](android-app/UnoOneAgent/docs/media/models.png) |
| :---: | :---: | :---: | :---: |
| **Ask and listen** | **Save a note** | **Find it later** | **Check your phone** |

| [![Your first conversation](android-app/UnoOneAgent/docs/media/tour.png)](https://www.inbharat.ai/unoone/mobile#watch-tour) | [![Reminders to WhatsApp](android-app/UnoOneAgent/docs/media/reminders.png)](https://www.inbharat.ai/unoone/mobile#watch-reminders) | [![Opening Calculator](android-app/UnoOneAgent/docs/media/device.png)](https://www.inbharat.ai/unoone/mobile#watch-device) |
| :---: | :---: | :---: |
| [Your first conversation · 30 s](https://www.inbharat.ai/unoone/mobile#watch-tour) | [Reminders to WhatsApp · 36 s](https://www.inbharat.ai/unoone/mobile#watch-reminders) | [Opening Calculator · 10 s](https://www.inbharat.ai/unoone/mobile#watch-device) |

The four gallery screenshots and three silent clips in this section show an earlier development build. The WhatsApp guide uses illustrations. The Calculator recording was retimed and its history hidden. [Read the transcripts](android-app/UnoOneAgent/docs/GUIDES.md) or open `android-app/UnoOneAgent/docs/watch.html` from an extracted copy to watch all three offline.

The animated guides above are illustrations. Each has written steps and a still view for readers who prefer reduced motion.

## Build and test

**Start with the repository check.** Git and Python 3.10+ are enough. It verifies local links, branding, packaging rules and the Gradle wrapper. No Android SDK or phone is needed.

```bash
git clone https://github.com/inbharatai/UnoOne-Mobile.git
cd UnoOne-Mobile
python3 tools/check_project.py
```

**Run the Android core tests.** On Linux or WSL2, [set up JDK 21 and Android SDK 35](android-app/UnoOneAgent/BUILDING.md#start-with-the-core-tests), then run this from the repository root. The first Gradle run downloads dependencies.

```bash
bash tools/check_android.sh
```

For a debug APK, follow the [native build instructions](android-app/UnoOneAgent/BUILDING.md#build-a-development-apk). Use a separate test phone. Stop at a signing conflict and keep the existing installation and data intact.

## After an update

| What you see | What to do |
| --- | --- |
| **Model not loaded** | Check the installed file in **Model status**. A verified model can be loaded without another download. Android may still restrict automatic startup. |
| **Optional device control is off** | For automatic self-chat only, check **Accessibility connected** in UnoOne. Android can disconnect a service during an update even if its switch looks on. Review the permission and switch it off and back on if you still want it. |
| **Local data recovery required** | Close safely and preserve the installation. Avoid uninstalling, clearing storage or replacing keys. [Report the startup issue](https://github.com/inbharatai/UnoOne-Mobile/issues/new?template=bug.yml) with your model and Android version. Never attach a database or account details. |

## What we’ve verified

| Check | Result |
| --- | --- |
| [TinyASR on Xiaomi 14](TESTING.md) | The signed app activated Gemma 4 E2B and passed the English offline voice checks. The phone owner confirmed a responsive live voice exchange. A separate test ran 240 recordings on the phone and played UnoOne’s spoken answer to a date question. |
| [Earlier app upgrade](TESTING.md) | Build 22 installed over Build 21 and matched the signed APK. With battery optimization on, the existing E2B model and voice became ready automatically on both cold app starts. |
| Web lookups · Build 21 | “Top 3 news” returned three attributed Google News headlines. “Who is Lachit Barphukan?” found the Wikipedia biography under the spelling **Lachit Borphukan** and started reading it aloud. |
| Local chat and voice · earlier builds | In beta testing, SmartDeploy downloaded and verified E2B. The tester heard **42** automatically and confirmed both a question about Gandhi and a question about today’s day. |
| Tester reports | The device owner tested WhatsApp retry, Gmail sign-in and Calendar. They also confirmed an evening summary and a reminder in both Android and WhatsApp. An earlier morning summary was missed while locked. Delivery depends on Android scheduling, an unlocked phone and connected Accessibility. |
| [Offline emulator](TESTING.md#offline-first-run-and-update-checks) | Fresh setup, update in place, shared Auto-speak setting, regional input picker, unsupported-device guidance and two background reminders. Audio and the E2B model were unavailable in the emulator. |
| Automated tests | Build 23 passed 2,144 debug tests across five modules with two skipped. See the test report for the signed variant and earlier builds. |
| Community testing | [GUI-Owl screen tasks](https://github.com/inbharatai/UnoOne-Mobile/wiki/Testing-GUI-Owl), regional Android speech and E2B startup on other phones, especially devices with less free memory. [Device checklist](android-app/UnoOneAgent/docs/BETA.md) |

[Reproduce the checks](TESTING.md#reproduce-locally) · [GitHub Actions](https://github.com/inbharatai/UnoOne-Mobile/actions/workflows/checks.yml) · [Build differences](NOTICE.md) · [Roadmap](ROADMAP.md)

## Make your first contribution

| If you like… | Pick a task | Start in |
| --- | --- | --- |
| Android reliability | [Test a reminder across midnight in India](https://github.com/inbharatai/UnoOne-Mobile/issues/3) | [Reminder scheduling](android-app/UnoOneAgent/app/src/main/java/com/unoone/agent/life) |
| Indian languages | [Translate the tour into Hindi](https://github.com/inbharatai/UnoOne-Mobile/issues/1) | [Video transcripts](android-app/UnoOneAgent/docs/GUIDES.md) |
| On-device models | [Help someone recover from low storage](https://github.com/inbharatai/UnoOne-Mobile/issues/2) | [Model manager](android-app/UnoOneAgent/modelmanager) |

[First issues](https://github.com/inbharatai/UnoOne-Mobile/labels/good%20first%20issue) · [Request a feature](https://github.com/inbharatai/UnoOne-Mobile/issues/new?template=feature.yml) · [Ask in Discussions](https://github.com/inbharatai/UnoOne-Mobile/discussions) · [Report a security issue privately](SECURITY.md)

## License and forks

The **[UnoOne Mobile Community License 1.0](LICENSE)** covers original project additions, artwork, root guides and the public JNI adapter. You can study, build, test, modify for personal or internal use, report bugs and send pull requests.

- **Sharing a development fork?** Mark it unofficial, link to this repository, identify your changes and keep the applicable notices. [Copy a sample fork notice](NOTICE.md).
- **Distributing a product?** Get written permission before redistributing builds, offering a hosted service or shipping a renamed product containing community-licensed material.
- **Working on existing Android code?** Its [Apache 2.0 license](android-app/UnoOneAgent/LICENSE) still applies. Dependencies and other upstream components keep their own terms. [Check the scope of each license](NOTICE.md).

[InBharat AI](https://github.com/inbharatai) · [Brand assets](brand/README.md) · [Get help](SUPPORT.md) · [Community standards](CODE_OF_CONDUCT.md) · [License FAQ](https://github.com/inbharatai/UnoOne-Mobile/wiki/License-and-contributions)
